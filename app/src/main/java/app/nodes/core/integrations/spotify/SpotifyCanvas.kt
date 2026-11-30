/*
 * Copyright (C) 2026 The Spartial Music Authors.
 * Licensed under GPL-3.0-or-later. See LICENSE.
 */

package app.nodes.core.integrations.spotify

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import app.nodes.core.cover.AnimatedCover
import app.nodes.core.cover.AnimatedCoverProvider
import app.nodes.core.cover.CoverProviderIds
import app.nodes.core.integrations.IntegrationPreferences
import app.nodes.core.integrations.IntegrationSecrets
import app.nodes.core.model.Track
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * Spotify's Canvas: the short looping video the phone app plays behind a
 * cover.
 *
 * There is no public API for it. The web player asks for one with the
 * listener's own session, so this walks the same door: an `sp_dc` cookie the
 * listener connected on the Spotify screen is applied to an offscreen WebView,
 * the real player page mints a bearer token for itself, and that token is used
 * to search and to fetch the canvas. The token is not forged: a signed
 * `/api/token` request is documented in BitChord as answering 200 with a
 * token that every endpoint then rejects with a 429.
 *
 * This is deliberately the one unofficial source in the app - it is recorded
 * in SPOTIFY.md, it is off until the listener connects Spotify, and every
 * failure here is "no canvas" rather than an error the player can see.
 */
@Singleton
class SpotifyCanvas @Inject constructor(
    @ApplicationContext private val context: Context,
    private val client: OkHttpClient,
    private val secrets: IntegrationSecrets,
    private val prefs: IntegrationPreferences,
) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val tokenMutex = Mutex()

    @Volatile private var accessToken: String? = null
    @Volatile private var accessTokenExpiresAt: Long = 0L
    @Volatile private var clientId: String? = null

    @Volatile private var clientToken: String? = null
    @Volatile private var clientTokenExpiresAt: Long = 0L

    @Volatile private var session: Session? = null

    private val cache = object : LinkedHashMap<String, AnimatedCover?>(16, 0.75f, true) {
        override fun removeEldestEntry(entry: MutableMap.MutableEntry<String, AnimatedCover?>) =
            size > MAX_CACHE
    }

    val hasCookie: Boolean get() = secrets.get(IntegrationSecrets.SPOTIFY_SP_DC) != null

    /** Null when Canvas is off, unconfigured, or Spotify simply has no canvas. */
    suspend fun find(track: Track): AnimatedCover? {
        synchronized(cache) { if (cache.containsKey(track.id)) return cache[track.id] }
        val found = runCatching { lookup(track) }.getOrNull()
        synchronized(cache) { cache[track.id] = found }
        return found
    }

    fun invalidate() {
        synchronized(cache) { cache.clear() }
        accessToken = null
        accessTokenExpiresAt = 0L
        clientToken = null
        clientTokenExpiresAt = 0L
    }

    private suspend fun lookup(track: Track): AnimatedCover? {
        val settings = prefs.flow.first()
        if (!settings.spotifyCanvas) return null
        if (track.title.isBlank() || track.artist.isBlank()) return null

        val cookie = secrets.get(IntegrationSecrets.SPOTIFY_SP_DC) ?: return null
        val token = accessToken(cookie) ?: return null
        val clientToken = clientToken() ?: return null

        val trackId = searchTrackId(track, token, clientToken) ?: return null
        val url = canvasUrl(trackId, token, clientToken) ?: return null
        return AnimatedCover(url = url, providerId = CoverProviderIds.SPOTIFY_CANVAS)
    }

    private suspend fun accessToken(cookie: String): String? {
        val now = System.currentTimeMillis()
        accessToken?.let { if (now < accessTokenExpiresAt - 30_000L) return it }
        return tokenMutex.withLock {
            val stillNow = System.currentTimeMillis()
            accessToken?.let { if (stillNow < accessTokenExpiresAt - 30_000L) return@withLock it }
            val harvested = withContext(Dispatchers.Main) { harvest(cookie) } ?: return@withLock null
            accessToken = harvested.token
            accessTokenExpiresAt = harvested.expiresAt
            clientId = harvested.clientId
            harvested.token
        }
    }

    /**
     * The second header these endpoints now demand next to the bearer. Minted
     * from the client id the token response carried and the version the web
     * player publishes for itself. Best effort: without it the requests below
     * are answered with a 429 and this returns no canvas.
     */
    private fun clientToken(): String? {
        val now = System.currentTimeMillis()
        clientToken?.let { if (now < clientTokenExpiresAt - 30_000L) return it }
        val cid = clientId ?: return null
        val info = session() ?: return null

        val payload = buildJsonObject {
            putJsonObject("client_data") {
                put("client_version", info.clientVersion)
                put("client_id", cid)
                putJsonObject("js_sdk_data") {
                    put("device_brand", "unknown")
                    put("device_model", "unknown")
                    put("os", "android")
                    put("os_version", android.os.Build.VERSION.RELEASE.orEmpty())
                    put("device_id", info.deviceId)
                    put("device_type", "smartphone")
                }
            }
        }
        val request = Request.Builder()
            .url(CLIENT_TOKEN_URL)
            .post(payload.toString().toByteArray(Charsets.UTF_8).toRequestBody(JSON_MEDIA_TYPE))
            .header("Accept", "application/json")
            .header("User-Agent", BROWSER_UA)
            .build()
        val body = runCatching {
            client.newCall(request).execute().use { response ->
                if (response.isSuccessful) response.body?.string() else null
            }
        }.getOrNull() ?: return null
        val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull() ?: return null
        if (root["response_type"]?.jsonPrimitive?.contentOrNull != "RESPONSE_GRANTED_TOKEN_RESPONSE") {
            return null
        }
        val granted = root["granted_token"]?.jsonObject ?: return null
        val token = granted["token"]?.jsonPrimitive?.contentOrNull ?: return null
        val ttl = granted["expires_after_seconds"]?.jsonPrimitive?.contentOrNull?.toLongOrNull() ?: 3600L
        clientToken = token
        clientTokenExpiresAt = now + ttl * 1000L
        return token
    }

    /** The web player's own client version and device id, read once per process. */
    private fun session(): Session? {
        session?.let { return it }
        val request = Request.Builder().url("https://open.spotify.com").header("User-Agent", BROWSER_UA).build()
        val pair = runCatching {
            client.newCall(request).execute().use { response ->
                val html = response.body?.string()
                val spT = response.headers("Set-Cookie").firstNotNullOfOrNull { header ->
                    Regex("sp_t=([^;]+)").find(header)?.groupValues?.get(1)
                }
                html to spT
            }
        }.getOrNull() ?: return null
        val html = pair.first ?: return null
        val config = Regex("<script id=\"appServerConfig\" type=\"text/plain\">([^<]+)</script>")
            .find(html)?.groupValues?.get(1) ?: return null
        val version = runCatching {
            val decoded = String(android.util.Base64.decode(config, android.util.Base64.DEFAULT), Charsets.UTF_8)
            json.parseToJsonElement(decoded).jsonObject["clientVersion"]?.jsonPrimitive?.contentOrNull
        }.getOrNull() ?: return null
        val info = Session(version, pair.second ?: UUID.randomUUID().toString())
        session = info
        return info
    }

    private fun searchTrackId(track: Track, token: String, clientToken: String): String? {
        val query = "${track.title} ${track.artist}"
        val url = "https://api.spotify.com/v1/search?q=${encode(query)}&type=track&limit=10"
        val body = getJson(url, token, clientToken) ?: return null
        val items = body["tracks"]?.jsonObject?.get("items")?.jsonArray ?: return null
        val wantedTitle = normalise(track.title)
        val wantedArtist = normalise(track.artist)
        return items.asSequence()
            .mapNotNull { it.jsonObject }
            .firstOrNull { item ->
                val name = normalise(item["name"]?.jsonPrimitive?.contentOrNull.orEmpty())
                val artists = item["artists"]?.jsonArray
                    ?.joinToString(" ") { it.jsonObject["name"]?.jsonPrimitive?.contentOrNull.orEmpty() }
                    .orEmpty()
                val artist = normalise(artists)
                name == wantedTitle && (artist.contains(wantedArtist) || wantedArtist.contains(artist))
            }
            ?.get("id")?.jsonPrimitive?.contentOrNull
    }

    /**
     * The protobuf request the web player sends, hand-encoded: it is one string
     * in one message, and pulling in a codegen dependency for that is not worth
     * the build time. The reply is scanned for the `*.cnvs.mp4` URL it carries;
     * a field-number change shows up as "no canvas" rather than a crash.
     */
    private fun canvasUrl(trackId: String, token: String, clientToken: String): String? {
        val payload = message(1, message(1, "spotify:track:$trackId".toByteArray(Charsets.UTF_8)))
        val request = Request.Builder()
            .url(CANVAS_URL)
            .post(payload.toRequestBody(BINARY_MEDIA_TYPE))
            .header("Authorization", "Bearer $token")
            .header("Client-Token", clientToken)
            .header("User-Agent", APP_UA)
            .header("Accept", "*/*")
            .build()
        val bytes = runCatching {
            client.newCall(request).execute().use { response ->
                if (response.isSuccessful) response.body?.bytes() else null
            }
        }.getOrNull() ?: return null
        val text = String(bytes, Charsets.ISO_8859_1)
        return CANVAS_REGEX.find(text)?.value
    }

    private fun getJson(url: String, token: String, clientToken: String): kotlinx.serialization.json.JsonObject? {
        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $token")
            .header("Client-Token", clientToken)
            .header("User-Agent", BROWSER_UA)
            .header("Accept", "application/json")
            .build()
        val body = runCatching {
            client.newCall(request).execute().use { response ->
                if (response.isSuccessful) response.body?.string() else null
            }
        }.getOrNull() ?: return null
        return runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull()
    }

    private fun encode(value: String): String =
        java.net.URLEncoder.encode(value, "UTF-8")

    private fun normalise(value: String): String =
        value.lowercase().filter { it.isLetterOrDigit() }

    /** tag + length + payload, varint length as protobuf requires. */
    private fun message(field: Int, payload: ByteArray): ByteArray {
        val tag = (field shl 3) or 2
        val out = ArrayList<Byte>(payload.size + 4)
        var value = tag
        while (true) {
            val b = value and 0x7F
            value = value ushr 7
            out.add(((if (value != 0) b or 0x80 else b)).toByte())
            if (value == 0) break
        }
        var length = payload.size
        while (true) {
            val b = length and 0x7F
            length = length ushr 7
            out.add(((if (length != 0) b or 0x80 else b)).toByte())
            if (length == 0) break
        }
        return out.toByteArray() + payload
    }

    @SuppressLint("SetJavaScriptEnabled")
    private suspend fun harvest(cookie: String): HarvestedToken? {
        val deferred = CompletableDeferred<HarvestedToken?>()
        val cookies = CookieManager.getInstance().apply {
            setAcceptCookie(true)
            setCookie("https://open.spotify.com/", "sp_dc=$cookie; Domain=.spotify.com; Path=/; Secure")
            setCookie("https://accounts.spotify.com/", "sp_dc=$cookie; Domain=.spotify.com; Path=/; Secure")
            flush()
        }
        // A token the page already has cached in its own storage would keep the
        // hook from seeing a fresh mint; only Spotify's storage is cleared.
        runCatching { WebStorage.getInstance().deleteOrigin("https://open.spotify.com") }
        runCatching { WebStorage.getInstance().deleteOrigin("https://accounts.spotify.com") }

        val pageUrl = java.util.concurrent.atomic.AtomicReference<String?>(null)
        var webView: WebView? = null
        return try {
            webView = WebView(context).apply {
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.userAgentString = BROWSER_UA
                cookies.setAcceptThirdPartyCookies(this, true)
                addJavascriptInterface(TokenBridge(deferred) { pageUrl.get() }, BRIDGE)
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, url: String): Boolean =
                        !isSpotifyHost(url)

                    override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                        super.onPageStarted(view, url, favicon)
                        pageUrl.set(url)
                        view.evaluateJavascript(HOOK, null)
                    }

                    override fun onPageFinished(view: WebView, url: String?) {
                        super.onPageFinished(view, url)
                        pageUrl.set(url)
                        view.evaluateJavascript(HOOK, null)
                    }
                }
                loadUrl("https://open.spotify.com/")
            }
            withTimeoutOrNull(HARVEST_TIMEOUT_MS) { deferred.await() }
        } finally {
            runCatching {
                webView?.removeJavascriptInterface(BRIDGE)
                webView?.stopLoading()
                webView?.destroy()
            }
        }
    }

    private inner class TokenBridge(
        private val deferred: CompletableDeferred<HarvestedToken?>,
        private val pageUrl: () -> String?,
    ) {
        @JavascriptInterface
        fun onTokenPayload(payload: String?) {
            if (payload.isNullOrBlank() || deferred.isCompleted) return
            if (!isSpotifyHost(pageUrl())) return
            runCatching {
                val root = json.parseToJsonElement(payload).jsonObject
                val token = root["accessToken"]?.jsonPrimitive?.contentOrNull
                val anonymous = root["isAnonymous"]?.jsonPrimitive?.contentOrNull?.toBooleanStrictOrNull() ?: false
                // The page mints an anonymous token before the cookie applies;
                // that one cannot read a canvas, so keep waiting.
                if (token.isNullOrBlank() || anonymous) return
                val expiresAt = root["accessTokenExpirationTimestampMs"]?.jsonPrimitive?.contentOrNull
                    ?.toLongOrNull()?.takeIf { it > System.currentTimeMillis() }
                    ?: (System.currentTimeMillis() + DEFAULT_LIFETIME_MS)
                deferred.complete(
                    HarvestedToken(token, expiresAt, root["clientId"]?.jsonPrimitive?.contentOrNull),
                )
            }
        }
    }

    private fun isSpotifyHost(url: String?): Boolean {
        if (url == null) return false
        val host = runCatching { java.net.URI(url).host?.lowercase() }.getOrNull() ?: return false
        return host == "open.spotify.com" || host == "accounts.spotify.com" || host.endsWith(".spotify.com")
    }

    private data class HarvestedToken(val token: String, val expiresAt: Long, val clientId: String?)
    private data class Session(val clientVersion: String, val deviceId: String)

    internal companion object {
        private const val BRIDGE = "SpartialSpotifyToken"
        private const val HARVEST_TIMEOUT_MS = 20_000L
        private const val DEFAULT_LIFETIME_MS = 3_600_000L
        private const val MAX_CACHE = 64
        private const val CLIENT_TOKEN_URL = "https://clienttoken.spotify.com/v1/clienttoken"
        private const val CANVAS_URL = "https://spclient.wg.spotify.com/canvaz-cache/v0/canvases"
        private const val BROWSER_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) " +
                "Chrome/122.0.0.0 Safari/537.36"

        /** spclient turns the web player's own UA away and expects a phone app's. */
        private const val APP_UA = "Spotify/9.0.34.593 iOS/18.4 (iPhone15,3)"
        private val JSON_MEDIA_TYPE = "application/json".toMediaType()
        private val BINARY_MEDIA_TYPE = "application/octet-stream".toMediaType()
        private val CANVAS_REGEX = Regex("""https://[^"'\s]+.cnvs.mp4""")

        private const val HOOK = """
            (function () {
              if (window.__spartialTokenHook) return;
              window.__spartialTokenHook = true;
              var report = function (body) {
                try { SpartialSpotifyToken.onTokenPayload(body); } catch (e) {}
              };
              var isToken = function (u) {
                try { return String(u).indexOf('/api/token') !== -1; } catch (e) { return false; }
              };
              var origFetch = window.fetch;
              if (origFetch) {
                window.fetch = function (input, init) {
                  var url = (input && input.url) ? input.url : input;
                  var result = origFetch.apply(this, arguments);
                  if (isToken(url)) {
                    try {
                      result.then(function (res) {
                        res.clone().text().then(report).catch(function () {});
                      }).catch(function () {});
                    } catch (e) {}
                  }
                  return result;
                };
              }
              var origOpen = XMLHttpRequest.prototype.open;
              XMLHttpRequest.prototype.open = function (method, url) {
                this.__spartialUrl = url;
                return origOpen.apply(this, arguments);
              };
              var origSend = XMLHttpRequest.prototype.send;
              XMLHttpRequest.prototype.send = function () {
                var xhr = this;
                try {
                  xhr.addEventListener('load', function () {
                    if (isToken(xhr.__spartialUrl)) {
                      try { report(xhr.responseText); } catch (e) {}
                    }
                  });
                } catch (e) {}
                return origSend.apply(this, arguments);
              };
            })();
        """
    }
}

/** Binds [SpotifyCanvas] into the cover pipeline. */
@Singleton
class SpotifyCanvasProvider @Inject constructor(
    private val canvas: SpotifyCanvas,
) : AnimatedCoverProvider {
    override val id: String = CoverProviderIds.SPOTIFY_CANVAS

    override suspend fun find(track: Track): AnimatedCover? = canvas.find(track)
}

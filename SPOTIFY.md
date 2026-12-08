# Spotify, Last.fm and Discord

Spartial Music plays YouTube Music. The integrations in Settings are ways to
bring an account's *choices* in, or to send *what is playing* out - never a
second audio source.

## Last.fm

Scrobbling through `ws.audioscrobbler.com/2.0/`, signed with the API key and
shared secret from `local.properties`. Two sign-in routes, both keeping only the
session key: Last.fm's own grant page inside the app (the app sees only the code
that comes back), or the documented `auth.getMobileSession` with your Last.fm
username and password, sent once over HTTPS to Last.fm and never stored.
Either way the session key lives in `EncryptedSharedPreferences`.

A track is scrobbled after the lesser of **half its duration** and **four
minutes**, which is Last.fm's own rule, counted from the player's position so a
pause does not count and a seek back does not count twice. Tracks shorter than
30 seconds are never scrobbled, and nothing is sent while "Scrobble tracks" is
off.

## Spotify (web session, unofficial)

- Sign-in: Spotify's own login page, shown inside the app. The app keeps only
  the `sp_dc` session cookie that page sets, in `EncryptedSharedPreferences`, and
  exchanges it for the short-lived token the web player mints for itself. No
  Spotify app, Client ID or secret is registered or shipped, so no
  developer-account allow-list is involved. The flow is modelled on
  [BitChord](https://github.com/kushagrasinghx/BitChord) (GPL-3.0), credited in
  [THIRD_PARTY_LICENSES.md](THIRD_PARTY_LICENSES.md).
- Token: the cookie is applied to an offscreen `WebView` that loads
  `open.spotify.com`, and the `/api/token` reply the player's own bundle fetches
  is read off the page. Anonymous tokens are ignored, because they cannot read a
  library. This replaced the old `get_access_token` endpoint, which Spotify put
  behind a TOTP check only its web player can compute.
- Read: the web player's own **Pathfinder GraphQL** endpoint
  (`api-partner.spotify.com/pathfinder/v2/query`) for the account name,
  playlists, playlist tracks and the Canvas lookup, paired with a client token
  from `clienttoken.spotify.com` - these queries answer 429 without one. The
  documented `api.spotify.com/v1` endpoints are not called at all: they refuse a
  cookie-minted token with 429 since Spotify's December 2025 restrictions.
- Write: nothing.
- Playback: Spotify gives no audio to third-party apps, so each track is matched
  to YouTube Music by title, artist and duration and played there. A track that
  does not match is left out of the queue; there is no silent substitution.
- Recommendations: Spotify's recommendation endpoint is closed to new apps, so
  "the same recommendations" means the account's own algorithmic playlists -
  Discover Weekly, Daily Mixes, Release Radar and the rest - which is exactly
  what the Spotify app puts on Home. Spartial shows them under "Made for you on
  Spotify" and plays them through YouTube Music.

## Spotify Canvas (unofficial, opt-in)

Canvas is the looping video behind a track in Spotify's phone app. **There is no
public API for it**, and Spotify's terms do not promise one. The maintainer has
allowed this narrow, unofficial lookup using the listener's own Spotify web
session. It is disclosed here and in [PRIVACY.md](PRIVACY.md).

The implementation is in `core/cover/SpotifyCanvasCoverProvider.kt`,
`core/integrations/spotify/SpotifyCanvasMatcher.kt`, and
`core/integrations/spotify/SpotifyApi.kt`:

1. The listener signs in on Spotify's own page inside the app. Only the `sp_dc`
   cookie is kept, encrypted; the manual paste route remains available if the
   WebView cannot render. The app exchanges the cookie with Spotify's web-player
   token endpoint. It never sees or stores the Spotify password.
2. With **Animated covers** enabled, the app runs Spotify's own track search
   through Pathfinder and sends only the current track title and artist. A
   conservative matcher requires an exact
   normalized title and primary-artist match, uses album and duration as
   confidence checks, and rejects ambiguous candidates. A mismatch or uncertain
   result leaves the static artwork in place.
3. Only after a confident match, the app requests the Canvas URL from Spotify's
   unofficial Pathfinder GraphQL endpoint, using a client token minted by
   `clienttoken.spotify.com`. URLs are accepted only from HTTPS `*.scdn.co`
   hosts. The video is streamed to Media3 for playback; it is not downloaded or
   cached by the app.
4. The result uses the existing **Animated covers** preference in Reel and Now
   Playing. It is muted, released when the screen is hidden, and suppressed on
   metered networks unless the listener has enabled mobile data for animated
   covers. Reduced motion and playback errors fall back to static artwork.

Spotify can change the token flow or rotate the persisted-query hash at any
time. If any step fails, the answer is simply "no Canvas"; music playback and
static artwork continue normally. Disconnecting Spotify deletes the stored
session and stops future lookups. The implementation is informed by the
Pathfinder reference in [THIRD_PARTY_LICENSES.md](THIRD_PARTY_LICENSES.md).

## Discord

OAuth PKCE with redirect `spartial://oauth/discord` and the presence scope.
The app opens Discord's gateway WebSocket from the device and sends a
`PRESENCE_UPDATE` with the current track: title, artist, album, elapsed time and
optionally one button. Nothing is read back, and no server of ours is involved.

Presence stops when playback stops; the switch in Settings removes it entirely.

## Building with them

Last.fm and Discord credentials are optional build configuration; Spotify
Canvas requires a connected Spotify web session and the existing Animated
covers preference. Without those, the app behaves as before and shows static
artwork. See `local.properties.example`.

## Disclaimers

Not affiliated with Spotify AB, Last.fm Limited or Discord Inc. Each service's
own terms apply to your use of it. Spotify's official API can change or be
withdrawn, and the Spotify web-session path - sign-in, playlists and Canvas - is
unofficial and may break without notice; the
rest of the player does not depend on either.

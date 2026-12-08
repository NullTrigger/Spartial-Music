# Third-party licences

Every runtime dependency of Spartial Music, with its licence. Versions are pinned in
[`gradle/libs.versions.toml`](gradle/libs.versions.toml); update this file when you
add or bump a dependency.

> All listed components are compatible with distributing Spartial Music under
> GPL-3.0-or-later. Apache-2.0 and BSD code can be combined with GPL-3.0; none of
> these libraries impose a copyleft weaker than, or incompatible with, the GPL.

## Build tooling (not distributed in the APK)

| Component | Version | Licence |
| --- | --- | --- |
| Android Gradle Plugin | 9.5.0 | Apache-2.0 |
| Gradle | 9.6.1 | Apache-2.0 |
| Kotlin Gradle Plugin | 2.2.10 (bundled with AGP) | Apache-2.0 |
| KSP (Kotlin Symbol Processing) | 2.2.10-2.0.2 | Apache-2.0 |
| Dagger Hilt Gradle plugin | 2.60.1 | Apache-2.0 |

## Runtime — AndroidX / Compose

| Component | Licence |
| --- | --- |
| androidx.core:core-ktx | Apache-2.0 |
| androidx.core:core-splashscreen | Apache-2.0 |
| androidx.activity:activity-compose | Apache-2.0 |
| androidx.lifecycle:{runtime-ktx, runtime-compose, viewmodel-compose} | Apache-2.0 |
| androidx.navigation:navigation-compose | Apache-2.0 |
| androidx.compose:compose-bom, ui, foundation, material3 | Apache-2.0 |
| androidx.compose.material:material-icons-extended | Apache-2.0 |
| androidx.media3:{exoplayer, session, common, datasource-okhttp} | Apache-2.0 |
| androidx.room:{runtime, ktx, compiler} | Apache-2.0 |
| androidx.datastore:datastore-preferences | Apache-2.0 |
| androidx.security:security-crypto (EncryptedSharedPreferences) | Apache-2.0 |
| androidx.hilt:hilt-navigation-compose | Apache-2.0 |
| androidx.annotation, androidx.collection, androidx.tracing, androidx.profileinstaller (transitive) | Apache-2.0 |

## Runtime — libraries

| Component | Version | Licence |
| --- | --- | --- |
| Dagger / Hilt (`com.google.dagger:hilt-android`) | 2.60.1 | Apache-2.0 |
| Kotlin standard library + kotlinx-coroutines | 2.2.x / 1.11.0 | Apache-2.0 |
| kotlinx-serialization-json | 1.9.0 | Apache-2.0 |
| OkHttp | 5.5.1 | Apache-2.0 |
| Retrofit + kotlinx-serialization converter | 2.11.0 | Apache-2.0 |
| Coil (`io.coil-kt:coil-compose`) | 2.7.0 | Apache-2.0 |
| Android YouTube Player (`com.pierfrancescosoffritti.androidyoutubeplayer:core`) | 12.1.2 | Apache-2.0 |
| Google Play Services Auth | 21.6.0 | Android Software Development Kit License (proprietary, redistributable in apps) |
| Google Play Services Cast Framework (`play-services-cast-framework`, gms flavour only) | 22.3.1 | Android Software Development Kit License (proprietary, redistributable in apps) |
| androidx.media3:media3-cast + androidx.mediarouter:mediarouter (gms flavour only) | 1.11.1 / 1.8.1 | Apache-2.0 |
| desugar_jdk_libs | 2.1.5 | GPL-2.0 with the Classpath Exception |

## Test-only

| Component | Licence |
| --- | --- |
| JUnit 4 | Eclipse Public License 1.0 |
| androidx.test.ext:junit, espresso-core | Apache-2.0 |
| kotlinx-coroutines-test | Apache-2.0 |

## Services (not bundled)

| Service | Terms |
| --- | --- |
| YouTube Data API v3 | [YouTube API Services Terms](https://developers.google.com/youtube/terms/api-services-terms-of-service), [Google Privacy Policy](https://policies.google.com/privacy) |
| YouTube InnerTube (`youtubei`), unofficial and the default source in this fork | Not covered by the YouTube API Services Terms. See [YOUTUBE.md](YOUTUBE.md) |

## Fonts and images

Spartial Music bundles **no** third-party fonts or artwork. Typography uses the
platform's sans and serif families; cover art is either fetched from the provider
or generated procedurally. The app icon and the logo, wordmark and banner in
`branding/` are the project's own branding, supplied for Spartial Music and
distributed under GPL-3.0-or-later; see [NOTICE.md](NOTICE.md) and
[branding/README.md](branding/README.md).

## Credits

Thanks to the Android open-source community, and in particular to the projects
that made modern Compose media apps practical: AndroidX Media3, Compose, Hilt,
Coil, Retrofit and kotlinx.serialization.

Spartial Music also implements YouTube's private InnerTube protocol in
`core/source/youtubemusic/`. That client was written for Spartial Music; the
protocol details — client names and versions, context fields, and the fact that
the `ANDROID_VR` client returns plain audio URLs — were learned from GPL-3.0
projects in this space, credited here:

| Project | Licence | What Spartial Music uses |
| --- | --- | --- |
| [Metrolist](https://github.com/MetrolistGroup/Metrolist) | GPL-3.0 | InnerTube protocol reference; Listen Together room protocol and wire field numbers |
| InnerTune / OuterTune | GPL-3.0 | InnerTube protocol reference |
| [Glossy](https://github.com/JAY01-CYBER/Glossy) | GPL-3.0 | InnerTube protocol reference, WebView sign-in study, the Spotify web-session sign-in and its paste-the-`sp_dc`-value fallback in `core/integrations/spotify/SpotifyApi.kt` and the Integrations screen (the shape of its `SpotifyLoginScreen` and `SpotifyTokenLoginScreen`, reimplemented here), the Listen Together wire protocol (`metroserver-worker/src/protocol.js`), and the lyrics provider set: the TTML handling in `core/lyrics/providers/Ttml.kt` and the KuGou/Paxsenix/LyricsPlus/BetterLyrics endpoints are written to match its `betterlyrics/`, `kugou/` and `paxsenix/` modules, which derive from ViMusic and BetterLyrics upstream. Also the queue's autoplay continuation from the `next` response, the tiered lyrics race in `core/data/LyricsRepository.kt`, and the "Auto-sync with account" design followed by `core/sync/YouTubeSync.kt`: the incremental like push, the liked-songs pull, `playlist/create` + `browse/edit_playlist` copying, and the `videostatsPlaybackUrl` ping that writes listening history |
| [ViMusic](https://github.com/vfsfitvnm/ViMusic) | GPL-3.0 | Upstream of the KuGou lyrics search the KuGou provider follows |
| [BetterLyrics](https://github.com/boiduthewise/betterlyrics) | GPL-3.0 | Upstream of the TTML parsing the `Ttml` object follows |
| [Manrope](https://github.com/googlefonts/manrope) | SIL OFL 1.1 | The app typeface (`res/font/manrope.ttf` variable font); licence at `docs/fonts/MANROPE-OFL.txt` |
| [Haze](https://github.com/chrisbanes/haze) | Apache-2.0 | The real backdrop blur behind the floating bar and mini player on API 31+ |
| [Phosphor Icons](https://github.com/phosphor-icons/core) | MIT | The navigation bar's glyphs at fill and regular weight, converted to vector drawables in `res/drawable/ic_nav_*.xml` |
| [Wolframe-spotify-canvas](https://github.com/squeeeezy/Wolframe-spotify-canvas) | MIT | Pathfinder Canvas request shape, persisted-query pattern and client-token exchange used as protocol research; independently implemented in Kotlin |
| [BeatWave](https://github.com/vortexapps67/BeatWave) | GPL-3.0 | The Spotify web-session sign-in in `core/integrations/spotify/SpotifyTokenHarvest.kt` and `ui/screens/settings/IntegrationLoginActivity.kt` follows its WebView login and `sp_dc` token flow; reimplemented here, no code copied |
| [BitChord](https://github.com/kushagrasinghx/BitChord) | GPL-3.0 | The Spotify web-player read path in `core/integrations/spotify/SpotifyApi.kt` (Pathfinder persisted queries, client-token exchange, playlist page shape) and the `/api/token` WebView harvest in `SpotifyTokenHarvest.kt`; ported and adapted to this app's Hilt and coroutine structure |

Spartial Music talks to three more services through their own HTTP APIs, none of
which are redistributed: the Last.fm scrobbling API
(`ws.audioscrobbler.com`), Spotify's web-player services
(`api-partner.spotify.com`, `clienttoken.spotify.com` and the Canvas CDN), and
Discord's OAuth and gateway. Their terms still apply to your use of them; see
[SPOTIFY.md](SPOTIFY.md) and [PRIVACY.md](PRIVACY.md).

No source file from those projects is copied verbatim into Spartial Music. The
Listen Together codec in `core/session/ProtobufWire.kt` and
`ListenTogetherProtocol.kt` is an independent Kotlin implementation of the same
on-the-wire format - it has to be byte-compatible to talk to the same servers,
so it follows their field numbering closely. Both projects are GPL-3.0, the same
licence as this one, so that derivation is compatible.

If you port code from a project under a different licence, keep that file's
header, keep the GPL-3.0 licence, and add the project to this table.

InnerTube is not a licensed API. Bundling a client for it does not grant any
right to YouTube's content, and it does not put this project inside the YouTube
API Services Terms; the trade-offs are written down in [YOUTUBE.md](YOUTUBE.md).

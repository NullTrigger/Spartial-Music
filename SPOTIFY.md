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
  exchanges it for the short-lived token the web player mints for itself
  (`open.spotify.com/get_access_token`). No Spotify app, Client ID or secret is
  registered or shipped, so no developer-account allow-list is involved. The
  flow is modelled on [BeatWave](https://github.com/vortexapps67/BeatWave)
  (GPL-3.0), credited in [THIRD_PARTY_LICENSES.md](THIRD_PARTY_LICENSES.md).
- Read: `/v1/me`, `/v1/me/playlists`, `/v1/playlists/{id}/items` - playlist
  metadata only.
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
allowed one narrow exception to the rule in `AnimatedCover.kt` that forbids
private endpoints and another service's cookies; it is recorded in this file
and disclosed in [PRIVACY.md](PRIVACY.md).

How it works, and why it is isolated in
`core/integrations/spotify/SpotifyCanvas.kt`:

1. On the Integrations screen the listener signs in on Spotify's own web page
   inside the app - the same web session that reads playlists. Only the `sp_dc`
   cookie is read, and it is stored encrypted.
   The page is offered a normal Chrome user agent, third-party cookies and an
   uncached load, because Spotify's sign-in host answers an embedded WebView
   differently, and the sheet is drawn in the app's own window rather than a
   dialog window, which some devices never paint. It loads the same
   `accounts.spotify.com/login?continue=...open.spotify.com/` URL the reference
   player uses. If it
   still cannot render - no WebView package, or a captcha that will not load -
   the same dialog takes the `sp_dc` value by hand instead, which is the fallback
   BitChord uses; it never asks the app to sign in on the listener's behalf.
2. An offscreen WebView loads `open.spotify.com` with that cookie and hooks the
   page's own `/api/token` response. The token is the player's, not a forged
   one - a signed request is reported to answer 200 with a token that every
   endpoint then rejects with 429, so forging is not attempted.
3. The track is looked up through `api.spotify.com/v1/search` with that token and
   a client token minted from `clienttoken.spotify.com`, then the canvas video
   URL is read from the `canvaz-cache` response.
4. The result is an `AnimatedCover` like any other, so it flows through
   `CoverResolver` and obeys the same animated-cover setting.

If any step fails the answer is simply "no canvas". Last.fm, playlists and
Discord share no code with this path and cannot be affected by it. Forget the
session on the same screen to delete the cookie; the app then stops asking.

The lookup is modelled on [BitChord](https://github.com/kushagrasinghx/BitChord)
(GPL-3.0), credited in [THIRD_PARTY_LICENSES.md](THIRD_PARTY_LICENSES.md).

## Discord

OAuth PKCE with redirect `spartial://oauth/discord` and the presence scope.
The app opens Discord's gateway WebSocket from the device and sends a
`PRESENCE_UPDATE` with the current track: title, artist, album, elapsed time and
optionally one button. Nothing is read back, and no server of ours is involved.

Presence stops when playback stops; the switch in Settings removes it entirely.

## Building with them

All four keys are optional. With none of them set the app behaves exactly as
before: the Integrations screen says "Not configured in this build" and no
provider is registered for Canvas. See `local.properties.example`.

## Disclaimers

Not affiliated with Spotify AB, Last.fm Limited or Discord Inc. Each service's
own terms apply to your use of it. Spotify's official API can change or be
withdrawn, and the Spotify web-session path - sign-in, playlists and Canvas - is
unofficial and may break without notice; the
rest of the player does not depend on either.

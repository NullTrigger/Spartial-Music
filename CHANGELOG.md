# Changelog

All notable changes to Spartial Music are documented here. The format follows
[Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and the project uses
[Semantic Versioning](https://semver.org/).

## [Unreleased]

> 🎵 **The latest update**
>
> YouTube Music playlists now show up in “Add to playlist” and can be pinned.
> The equalizer is now one response curve, with bass boost and virtualizer
> sliders that no longer wait for a track to appear, and it can be saved to a
> file or read back from one.
> Sign-in takes you straight to avatar selection, and your account name becomes
> your profile name. A notification now points you to a new APK when one is
> published, and Home takes its colour from the poster in the hero banner. The
> floating tab bar is a flat dark pill, and the selected tab wears the colour of
> whatever is playing.
>
> ![Spartial Music update](docs/update-banner.png)

### ✨ Added

- The **Discord community server** (`https://discord.gg/YcmeNZJh`) is reachable
  from the app: a row in Settings → About → Community, a card on the onboarding
  "all set" screen beside Telegram and GitHub, and a chat button on the sign-in
  screen for anyone a provider's own login page leaves stuck. Links open in your
  browser with `ACTION_VIEW`; no SDK, no account, no presence leak.

- Settings → Integrations: Last.fm scrobbling with Last.fm's own half-track or
  four-minute rule, Spotify sign-in through the browser, and a Discord "listening
  to" presence. Every credential is stored in Android's encrypted preferences and
  each integration can be disconnected on its own.
- Spotify playlists in Library ("From Spotify") and Spotify's algorithmic
  playlists on Home ("Made for you on Spotify"). Tracks are matched to YouTube
  Music and played there, because Spotify gives no audio to other apps; a track
  that does not match is left out rather than substituted.
- Optional animated covers from Spotify's Canvas, with an in-app Spotify web
  session the listener connects themselves. Canvas has no public API, so this is
  documented as unofficial in SPOTIFY.md and PRIVACY.md and can be turned off or
  forgotten at any time.
- Home now carries the hero poster's colour: the banner dissolves into the
  dominant tone of whichever song it is showing, and that colour bleeds down
  into the page beneath it. When the poster changes - by swipe or by
  auto-advance - the gradient cross-fades to the new song's tone. It scrolls
  with the banner, respects the system reduced-motion setting, and is Home
  alone: no other screen is tinted by it.
- Export and import of the equalizer's settings from the equalizer screen:
  one versioned JSON file holding the curve, the bands it was written for, the
  preset and both effect levels. Importing resamples the curve at this
  device's own bands, so a curve shaped on a 3-band phone keeps its shape on a
  10-band tablet instead of spraying five numbers across ten sliders. A file
  that is not an equalizer file, or comes from a newer app, is refused with
  the reason and changes nothing.
- A notification when a newer APK is published to GitHub Releases. The app checks
  twice a day and once at launch, then opens the matching APK download.
- Lyrics provider credit: the source that answered is always shown under the
  lyrics.
- "Additional lyric sources (third-party, unlicensed)" setting group for the
  NetEase, KuGou and Paxsenix sources, with a disclosure of what is sent and
  what is not licensed.
- User-imported `.txt` lyric sidecars next to `.lrc`, both tried before any
  network source.
- "Content and takedowns" link on the About screen.
- Glossy's queue model: **Play next** inserts after the playing track, **Add to
  queue** appends, and the queue is no longer rebuilt from the list a track came
  from; the optional duplicate guard drops the older copy of a track instead of
  queueing it twice.
- The queue continues from the playing track's own up-next radio when it runs
  low, instead of from a stale related list.
- Home "From your searches" turns each recent search into an artist, album or
  track suggestion, ranked the way Glossy ranks its search suggestions.
- Lyrics are fetched from up to three sources at once and the first synced
  answer wins within a short window; the next track's lyrics are fetched in the
  background so they are ready when it starts.
- Settings → Content: **Auto-sync with account** (off by default) with **Sync
  now**, keeping the signed-in account's likes, listening history and copied
  playlists in step at most every 30 minutes.

### 🔄 Changed

- Discord and Last.fm sign in on their own pages inside the app instead of
  handing the whole flow to a browser: the consent sheet stops the redirect
  before it loads and the app reads the grant straight out of it. Last.fm's
  password sign-in sits beside it as the fallback, Discord can still be handed
  to a browser where its redirect reaches the app's link filter, and the "Not
  configured in this build" rows are gone - client IDs and keys live in
  `local.properties`, where they always did, and a missing one now says so when
  you tap Connect rather than replacing the whole section.

- The floating tab bar is a flat dark slab with a lighter capsule: no blur, no
  frost, no tinted glass, and no morph when the list scrolls. The colour of the
  track that is playing belongs to the selection alone - the selected tab's
  glyph and label take it, sampled from its artwork with the player's own
  palette sampler, and it cross-fades when the song changes or the bubble moves.
  Unselected tabs are white outlines that fill in as the bubble arrives, so the
  bar is one glyph set at two weights, and the Reel icon moves onto the same grid
  as the rest. With nothing loaded the bar is monochrome. Glass stays where it
  earns its place: the mini player and the Now Playing capsules.
- A signed-in account's display name now replaces the default "Listener" profile
  name; a name the user chose is never overwritten. Existing signed-in installs
  adopt the account name the next time the app starts.
- NetEase, KuGou and Paxsenix lyrics are **off by default** and only queried
  when the user switches them on; a one-time settings migration turns them off
  on updated installs to match fresh ones. Community sources (BetterLyrics,
  LyricsPlus, LRCLIB, SimpMusic, Lyrics.ovh) and the video's own captions
  remain on.
- Lyrics sources are reordered within their group only, so the community and
  third-party lists stay separate.
- The "Show which source was used" lyric toggle is gone; the credit is always
  visible.
- Autoplay continuation ("keep the queue going") is **on by default**; it can
  still be switched off in Playback settings.
- Unlike Glossy, the account sync starts off: every part of it writes to a real
  account, so it waits for the switch.

### 🐛 Fixed

- The Spotify sign-in sheet could come up as a grey rectangle that never painted:
  its WebView lived in a dialog window, which is a separate surface from the
  app's own. Both in-app sign-in sheets are now drawn in the activity window,
  the way a full screen page is, and Spotify's is the URL the reference player
  loads (`accounts.spotify.com/login?continue=…/open.spotify.com/`) with an
  uncached load, so the `sp_dc` cookie lands on `spotify.com` and can be read
  back.
- The About screen's update check now recognises the signed APK names produced
  by the release workflow, so a published APK is no longer reported as missing.
- YouTube Music playlists were missing from the "Add to playlist" picker, which
  listed only local playlists. The picker now merges the signed-in account's
  playlists and refreshes them when it opens.
- YouTube Music playlists had no Pin action in their overflow menu; pinning is
  now offered for remote playlists as well as local ones.
- The equalizer's row of band sliders is now one response curve: the device's
  bands are the points, a smooth line runs through them, and the area down to
  the 0 dB line is washed. Touch picks the nearest band and the drag moves that
  one, so the frequency labels under the axis name exactly the cell you hold.
  Labels stay single-line, so nothing shifts at ±10 dB or ±15 dB.
- Bass boost and the virtualizer have sliders on the equalizer screen whether
  or not a track is playing. They used to appear only once an audio session
  attached, which read as a missing feature; on a device that offers neither,
  the slider sits at rest with the reason written under it.
- The equalizer could report "not available on this device" after one early
  audio-session failure. It now declares the required audio-settings permission
  and retries when playback becomes ready.
- A successful sign-in could leave the welcome screen stuck on "Sign in with
  Google"; Google and WebView logins now go straight to avatar selection.
- Home's banner led with the provider's front page, so a promotional video row
  filled a third of the screen with the song's name burnt into the artwork. The
  carousel now starts from the artists this device listens to, then recent
  plays, and only pads from the feed.
- "From your searches" answered the query instead of continuing it: searching
  "one love" filled the row with songs called One Love. It is now the radio
  around the best match, minus every row that answers the query by name.
- The infinite queue mixed the home feed's first rows into each batch, which is
  how unrelated trending and devotional videos ended up after one Punjabi song.
  Queue growth is the playing song's own radio only - no home-feed picks, no
  song name twice, no artist the queue just played, one song per artist and per
  album in a batch.
- "Up next" now asks YouTube Music for the song's own autoplay radio
  (`RDAMVM…`) rather than a bare video id, which could answer with the watch
  page's related-video layout and parse to nothing.

### 🔒 Security

- Play services auth is `gmsImplementation` only; the `foss` flavour uses a
  stub and contains no Google binary.
- The encrypted YouTube Music session cookie (`innertube_session`) is excluded
  from cloud backup and device transfer.
- The login JavaScript bridge ignores calls unless the page host is
  `music.youtube.com` or `accounts.google.com`.
- `okhttp-logging` is no longer a dependency.

### 🛡️ Privacy

- Listen Together ships with no default server; the first connection shows a
  one-time notice of exactly what is sent and that the server is third-party.
- Library export/import: one versioned JSON file under the user's control,
  merged by id, with no credential fields.

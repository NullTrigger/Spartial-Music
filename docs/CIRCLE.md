# Circle — social tab (Phase 1)

Circle is the social space in Spartial Music, reached from the bottom tab bar
where the old Reel tab used to be. Phase 1 is **UI and local data only**: there
is no backend, no account and no network call. When the real service arrives in
Phase 2, the screens and view models do not have to change.

## What Phase 1 ships

- **Stories row** — one song shared per user for 24 hours. Your own story sits
  first, with a dashed "+" tile until you post one. Unseen stories carry the
  warm-to-violet ring; opened stories turn grey. A music-note badge marks a
  story that has a song.
- **Story viewer** — full-screen, tap right/left to move between stories, swipe
  down to close, and a play button that starts the song through the app's
  `PlaybackController`.
- **World chat** — a flat message list with replies (a quoted strip plus a reply
  count), and shared song cards. Post from the pinned composer; the music-note
  button turns the currently playing song into a card. The header's live marker
  only appears once somebody has posted, because the count is the number of
  distinct posters in this session.
- **Add story** — the "Add story" pill posts the currently playing song, and the
  now-playing track menu gained an "Add to story" entry. If no song is playing
  the app says "Play a song first".
- **Profile** — a display name (2–24 characters) and an optional logo. The logo
  is picked with the system photo picker (no storage permission), downscaled to
  at most 256x256 and stored as a JPEG under `filesDir/circle/`. Without a logo
  the avatar is a gradient letter. The profile is also editable from Settings.
  A picture that cannot be decoded keeps the previous avatar and says so, and
  the avatar folder is pruned to the saved picture once the profile is saved.

## Repository boundary

The UI talks only to `core/circle/CircleRepository`:

```kotlin
interface CircleRepository {
    val profile: Flow<CircleProfile?>
    val stories: Flow<List<CircleStory>>
    val messages: Flow<List<CircleMessage>>
    val liveCount: Flow<Int>

    suspend fun updateProfile(displayName: String, avatarPath: String?)
    suspend fun postStory(track: Track): Boolean
    suspend fun sendMessage(text: String?, sharedTrack: CircleTrack?, replyToId: String?): Boolean
}
```

`LocalCircleRepository` is the Phase 1 implementation, bound in `di/CircleModule`:

- the **profile** is persisted in a dedicated DataStore file (`circle_profile`);
- **stories and messages** live in memory for the session — they are gone when
  the process ends, which is expected for Phase 1;
- nothing is seeded: both lists start empty, so the UI only ever shows the
  profile on this device and the songs and posts made from it.

A track is stored as a `CircleTrack` snapshot — provider, provider id, title,
artist and artwork — so a shared card keeps its identity even if the catalogue
changes, while still being playable.

## How "Add to story" flows

Both entry points request through `AddToStoryBus`. The app shell owns the result:
if a Circle profile exists it posts the story; if not it opens the profile editor
first and posts once the profile is created. Profiles and stories are handled no
differently whether the request came from the player menu or the Circle header.

## Phase 2

Phase 2 replaces `LocalCircleRepository` with a networked implementation behind
the same interface:

- profiles and avatars move to the service (the local file becomes a cache);
- stories and world chat are fetched and posted over the network, with the live
  count coming from the server;
- the local in-memory session gives way to real data;
- the repository binding in `di/CircleModule` changes — nothing in
  `ui/screens/circle` needs to, because it depends only on the interface.

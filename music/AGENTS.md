# AGENTS.md — music/ (':music')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside `music/` + allowed shared modules. Do not root-scan.

_Install: ./install music (dev by default)._
- Gradle: :music / dir: music/
- Package roots present: ui, data, platform, intents, service, sync
- Entry files: MainActivity.kt (sole launcher; routes watches to WearMainActivity), Route.kt, Navigation.kt, ui/WearMainActivity.kt
- Deps: :library:room, :library:image, :sdk:cast, :library:media, :library:wearlink, :library:log, Wear Compose (material + foundation)
- Metadata: metadata_data/music.md (present)
- Rust: no / screenshotTest: yes

## Overview
**Purpose:** Offline M3Y music player — local library by song/album/artist/playlist, synced lyrics from file tags, Cast to TV, Android Auto. No network permission at all.
**Key features:**
- Library scan into Room (`Music`/`Album`/`Artist`/`Playlist`) with `SyncWorker`; now-playing + queue + shuffle, wide-layout player
- Embedded + synced lyrics views; playlist CRUD as dialog routes (`CreatePlaylistDialog`, `DeletePlaylistDialog`, `RenamePlaylistDialog`, `AddToPlaylistDialog` with `DialogPage()` metadata and stateless contents under `ui/dialogs/`); audio-preview + play/search assistant intents + capped assistant reads (now-playing summary, playlist names/counts ≤10, playlist track titles ≤10, search capped at 20 hits)
- Playback in `service/PlaybackService` (local) / `CastingPlayer` (remote via `:sdk:cast`); `MusicLibraryTree` exposes the Auto tree
**Architecture / data-flow:** `ui/` tabs + now-playing → `platform/MusicViewModel` (+ `MusicUiContract`) + `platform/PlaybackManager` → `data/MusicRepository` over Room + `service/PlaybackService`; `platform/CastPlayback` + `service/CastQueue` take over when casting.
**Entry points + reading order:** `Route` → `MainActivity.kt` → `Navigation.kt` → `ui/MusicTabsScreen.kt` → `platform/PlaybackManager.kt` → `service/PlaybackService.kt` → `data/MusicRepository.kt`.
**Gotchas:**
- Playback state lives in the service, not the ViewModel — UI binds, never owns. The watch UI is bound the same way: it renders phone-reported state from `data/WearMusicStore` and sends ops, never owns playback.
- Cast and local are separate player paths sharing one queue model; test handoff, not just each side
- While casting, the TV plays single resources and knows no repeat/shuffle: `CastQueue` honours the phone's repeat mode on a TV `ended` (repeat-one re-offers the same track, repeat-all wraps via the local queue, shuffle order comes from the local timeline)

## One APK, two form factors (phone + watch)
This module is the single Music APK for phones and watches: same
`applicationId = "dev.astatin3.ma.music"` and signing on both, as the
WearLink handshake requires. The manifest deliberately declares no
`android.hardware.type.watch` feature (required=true would block
phones; required=false is disallowed for this feature), plus
touchscreen not-required and
`com.google.android.wearable.standalone=false`; distribution is
sideload/F-Droid, not Play's watch channel, so the APK installs on
phones and watches alike. `platform/FormFactor.kt` reads
`PackageManager.FEATURE_WATCH` at runtime: `MainActivity` (the sole
launcher entry) forwards watches to `ui/WearMainActivity` before any
phone state loads; phones get the tab UI. The phone-only entry points
gate on the same signal: `sync/WearMusicSync.start` (phone conduit
client node) is a no-op on a watch, and `service/PlaybackService` creates no
player or session on a watch.

## Wear sync (Watch conduit client)
**Protocol:** shared wire types live in `:library:wearlink` at `com.vayunmathur.library.wearlink.music.WearMusicProtocol`; the golden-JSON tests in this module pin the shared code's wire format.
- Page snapshots: conduit data item (`/music/page`, phone -> watch), requested by message (`/music/page-request`, watch -> phone)
- Now-playing: conduit data item (`/music/playback`, phone -> watch)
- Watch state: conduit data item (`/music/watch-state`, watch -> phone)
- Playback/library ops: conduit message (`/music/op`, watch -> phone)
- Search: conduit message (`/music/search-request`, watch -> phone)
- **Transport: Watch conduit client** — phone side `sync/WearMusicSync.kt` and watch side `sync/WearLinkBridge.kt` both use `WearLinkClientNode` (Messenger to the Watch app's `watch_conduit` service, appId `music`); this app owns no RFCOMM link and holds no Bluetooth permission for this channel, so neither entry activity prompts for Bluetooth. With the Watch app absent the node reports `NotInstalled`/`Unavailable` and the sync stays idle; playback state republishes on conduit `Connected`, and pending watch ops resend on `Connected`. `FormFactor` picks the side at runtime, so only one of the two nodes runs on a given device.

## Watch experience (in this module)
- `ui/WearMainActivity` routes `ui/WearRoute` (home / albums / artists / playlists / now playing / queue / search / add-to-playlist / settings) over the phone's pages, rendered from cached page snapshots + streamed playback state in `data/WearMusicStore` (`wear-music-pages.json`), so visited pages work offline.
- The phone owns the catalog and is the only audio player: the watch stores no music files and no whole catalog, and every playback action is an op executed by the phone's playback service; the watch UI reflects the phone-reported state and never claims an unconfirmed result.
- Watch listing screenshots are the `group = "wear"` previews in `src/screenshotTest/.../ui/WearMetadataPreviews.kt`, collected by `:music:metadata` into `metadata_data/photos/music/wear/`; phone shots use the `phone` bucket.

## Key files
### Root — entry + navigation
- dev/astatin3/ma/music/MainActivity.kt
- dev/astatin3/ma/music/Navigation.kt
- dev/astatin3/ma/music/Route.kt
### data/ — Room library
- dev/astatin3/ma/music/data/MusicDatabase.kt
- dev/astatin3/ma/music/data/MusicRepository.kt
- dev/astatin3/ma/music/data/Music.kt
- dev/astatin3/ma/music/data/Album.kt
- dev/astatin3/ma/music/data/Artist.kt
- dev/astatin3/ma/music/data/Playlist.kt
### platform/ — ViewModel, playback glue, lyrics
- dev/astatin3/ma/music/platform/MusicViewModel.kt
- dev/astatin3/ma/music/platform/MusicUiContract.kt
- dev/astatin3/ma/music/platform/PlaybackManager.kt
- dev/astatin3/ma/music/platform/CastPlayback.kt
- dev/astatin3/ma/music/platform/Lyrics.kt
- dev/astatin3/ma/music/platform/EmbeddedLyrics.kt
- dev/astatin3/ma/music/platform/SyncWorker.kt
- dev/astatin3/ma/music/platform/Util.kt
- dev/astatin3/ma/music/platform/FormFactor.kt — watch detection (`FEATURE_WATCH`)
### service/ — playback + Auto tree + cast queue
- dev/astatin3/ma/music/service/PlaybackService.kt
- dev/astatin3/ma/music/service/MusicLibraryTree.kt
- dev/astatin3/ma/music/service/CastingPlayer.kt
- dev/astatin3/ma/music/service/CastQueue.kt
### sync/ — wear companion sync (both sides, one APK)
- dev/astatin3/ma/music/sync/WearMusicSync.kt — phone conduit client node; page publish, playback stream, op execution
- dev/astatin3/ma/music/sync/WearLinkBridge.kt — watch conduit client node; page/playback receive, op send, watch-state publish
### Watch experience (ui/ + data/)
- dev/astatin3/ma/music/ui/WearMainActivity.kt — watch entry
- dev/astatin3/ma/music/ui/WearRoute.kt, WearMusicRoot.kt, WearHomeScreen.kt, WearPageLoader.kt, WearNowPlayingScreen.kt, WearTrackListScreen.kt, WearAlbumListScreen.kt, WearArtistListScreen.kt, WearPlaylistListScreen.kt, WearQueueScreen.kt, WearSearchScreen.kt, WearAddToPlaylistScreen.kt, WearSettingsScreen.kt
- dev/astatin3/ma/music/data/WearMusicStore.kt — visited page snapshots + latest playback state (`wear-music-pages.json`)
### intents/ — assistant playback IPC
- dev/astatin3/ma/music/intents/PlayIntent.kt
- dev/astatin3/ma/music/intents/SearchIntent.kt
- dev/astatin3/ma/music/intents/NowPlayingIntent.kt — `music_get_now_playing` (`NowPlayingData`)
- dev/astatin3/ma/music/intents/GetPlaylistsIntent.kt — `music_get_playlists` (names/counts, cap 10)
- dev/astatin3/ma/music/intents/GetPlaylistTracksIntent.kt — `music_get_playlist_tracks` (titles, cap 10)
- dev/astatin3/ma/music/intents/AudioPreviewActivity.kt
### ui/ + ui/components/ + ui/dialogs/ — library, player, playlists
- dev/astatin3/ma/music/ui/MusicTabsScreen.kt
- dev/astatin3/ma/music/ui/HomeScreen.kt
- dev/astatin3/ma/music/ui/SongsScreen.kt
- dev/astatin3/ma/music/ui/SongScreen.kt
- dev/astatin3/ma/music/ui/AlbumScreen.kt
- dev/astatin3/ma/music/ui/AlbumDetailScreen.kt
- dev/astatin3/ma/music/ui/AlbumDetailContent.kt
- dev/astatin3/ma/music/ui/ArtistScreen.kt
- dev/astatin3/ma/music/ui/ArtistDetailScreen.kt
- dev/astatin3/ma/music/ui/PlaylistScreen.kt
- dev/astatin3/ma/music/ui/PlaylistDetailScreen.kt
- dev/astatin3/ma/music/ui/NowPlayingScreen.kt
- dev/astatin3/ma/music/ui/NowPlayingColumn.kt
- dev/astatin3/ma/music/ui/NowPlayingQueue.kt
- dev/astatin3/ma/music/ui/NowPlayingWideLayout.kt
- dev/astatin3/ma/music/ui/LyricsView.kt
- dev/astatin3/ma/music/ui/components/NowPlayingBar.kt
- dev/astatin3/ma/music/ui/components/PlayingBottomBar.kt
- dev/astatin3/ma/music/ui/components/PlayShuffleRow.kt
- dev/astatin3/ma/music/ui/components/ShufflePlayFab.kt
- dev/astatin3/ma/music/ui/components/NewPlaylistFab.kt
- dev/astatin3/ma/music/ui/components/AddToPlaylistButton.kt
- dev/astatin3/ma/music/ui/components/MusicTabsBar.kt
- dev/astatin3/ma/music/ui/components/TrackListItem.kt
- dev/astatin3/ma/music/ui/AlbumsContent.kt
- dev/astatin3/ma/music/ui/ArtistsContent.kt
- dev/astatin3/ma/music/ui/PlaylistsContent.kt
- dev/astatin3/ma/music/ui/AlbumDetailContent.kt
- dev/astatin3/ma/music/ui/ArtistDetailContent.kt
- dev/astatin3/ma/music/ui/PlaylistDetailContent.kt
- dev/astatin3/ma/music/ui/dialogs/AddToPlaylistDialog.kt
- dev/astatin3/ma/music/ui/dialogs/AddToPlaylistDialogContent.kt
- dev/astatin3/ma/music/ui/dialogs/CreatePlaylistDialog.kt
- dev/astatin3/ma/music/ui/dialogs/DeletePlaylistDialogContent.kt
- dev/astatin3/ma/music/ui/dialogs/RenamePlaylistDialogContent.kt

## Verify (this module only)
```
./gradlew :music:compileDevKotlin
./gradlew :music:lint :music:lintVitalRelease
./gradlew :music:testDevUnitTest
./gradlew :music:checkMetadata
```

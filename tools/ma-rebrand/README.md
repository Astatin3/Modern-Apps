# ma-rebrand

The `ma/main` branch is a fork of the music and camera apps, published under
`dev.astatin3.ma`. It tracks upstream but renames both apps mechanically so the
fork installs side by side with upstream.

The fork also ships `gallery/` under `dev.astatin3.ma.gallery` with its own
application id. It is not an upstream rename, but `gallery` is listed in
`renormalize.py`'s `TEXT_SCOPES` so the rebrand invariant covers it too.

## What the fork changes

| Upstream | Fork |
| :--- | :--- |
| `com.vayunmathur.music` | `dev.astatin3.ma.music` |
| `com.vayunmathur.camera` | `dev.astatin3.ma.camera` |

- **Source packages**: every `com/vayunmathur/{music,camera}` source directory
  moves to `dev/astatin3/ma/{music,camera}`; package and import lines, manifest
  FQCNs, and `applicationId` are rewritten to match.
- **Module namespace**: `music/build.gradle.kts` and `camera/build.gradle.kts`
  each override the build-logic-derived namespace with
  `namespace = "dev.astatin3.ma.<app>"`.
- **Room schema**: `music/schemas/com.vayunmathur.music.data.MusicDatabase`
  becomes `music/schemas/dev.astatin3.ma.music.data.MusicDatabase`.
- **JNI symbols**: camera's Rust exports change from
  `Java_com_vayunmathur_camera_*` to `Java_dev_astatin3_ma_camera_*`, matching
  the moved `StitchNative` package.
- **Camera test FQCNs**: the `rustNativeTests` class lists in
  `camera/build.gradle.kts` are rewritten to the new package.
- **Auto references**: `auto`'s `<queries>` entry and its
  `CarAppDiscovery`/`CarApps`/`MediaPlaybackMonitor`/`MetadataPreviews`
  package and class strings point at `dev.astatin3.ma.music`.

## What stays unchanged and why

- **`com.vayunmathur.music.permissions.ACCESS_MUSIC`**: the signature
  permission name is kept verbatim, so the fork's music keeps the same
  permission contract.
- **WearLink app-ids** (`"music"`, `"camera"`) and assistant tool names
  (`music_get_now_playing` and friends) are plain strings, not packages.
- **Shared `com.vayunmathur.library*`, `com.vayunmathur.permission*`,
  `com.vayunmathur.cast*`, `com.vayunmathur.sdk*` and
  `com.vayunmathur.testsupport*` strings** belong to shared modules that the
  fork does not rename.
- **`build-logic`**: its derived `com.vayunmathur${path}` namespace stays; the
  module script overrides it.
- **`openassistant`** is untouched and still targets
  `com.vayunmathur.music.intents.*`, so OpenAssistant's music tools do not reach
  the fork's music app.

## Upstream sync workflow

- Remotes: `origin` is the astatin3 fork mirroring upstream; `upstream` is
  vayun-mathur.
- `git fetch origin` (or `git fetch upstream`).
- `tools/ma-rebrand/sync.sh origin/main` merges the fetched ref with
  `--no-ff --no-commit`, resolves conflicts inside the rename scope by taking
  the upstream side, runs `renormalize.py`, stages the rename scope, and commits
  the merge.
- Conflicts outside the rename scope stop the script; resolve them by hand,
  then run `tools/ma-rebrand/renormalize.py` and commit.
- `python3 tools/ma-rebrand/renormalize.py --check` is the invariant: it exits 0
  only when the tree is fully renormalized.
- Never rebase the long-lived `ma/main` branch; always merge upstream in.

## Fresh install / data loss

A new `applicationId` is a different app to Android. The fork installs side by
side with upstream and carries nothing over: the music library database and
playlists, music and camera settings/DataStore, and the Room database under
`/data/data/dev.astatin3.ma.music/` all start empty. There is no in-place
upgrade from a `com.vayunmathur.*` build; export what you need first.

## Signing

The fork signs with its own key through the `RELEASE_STORE_FILE`,
`RELEASE_STORE_PASSWORD`, `RELEASE_KEY_ALIAS` and `RELEASE_KEY_PASSWORD` Gradle
properties. Phone and watch APKs must come from the same build and key for the
WearLink handshake. Because the
`com.vayunmathur.music.permissions.ACCESS_MUSIC` signature permission name is
kept, the fork's music cannot be installed alongside upstream's music when they
are signed with different keys (`INSTALL_FAILED_DUPLICATE_PERMISSION`), and
upstream apps signed with another key (OpenAssistant) cannot be granted it.

## Verify

```
python3 tools/ma-rebrand/renormalize.py --check
./gradlew :music:compileDevKotlin :camera:compileDevKotlin :auto:compileDevKotlin
./gradlew :music:ktlintCheck :camera:ktlintCheck :auto:ktlintCheck --continue
./gradlew :music:testDevUnitTest :camera:testDevUnitTest
./check structure
```

# 0079 — Deleting a gallery item crashed: the viewer built its delete request from the generic file collection

Status: fixed
Area: gallery
Commit: 297bc1f041

## Symptom

Tapping delete in the viewer (then confirming the app's delete dialog) crashed the gallery app
instead of showing the system delete prompt:

```
java.lang.IllegalArgumentException: All requested items must be Media items
    at android.provider.MediaStore.createDeleteRequest(MediaStore.java:1721)
    at dev.astatin3.ma.gallery.NavigationKt.deleteFile(Navigation.kt:580-598)
```

## Expected

Deleting a MediaStore image or video shows the system "Allow Gallery to delete…" prompt and removes
the item.

## Actual

Every item URI was `content://media/external/file/<id>` (the generic files collection), which
`MediaStore.createDeleteRequest` rejects for photos and videos.

## Repro

Open the gallery, open any MediaStore photo/video in the viewer, tap Delete and confirm the app's
dialog. On the test device (OnePlus 5T, Android 15) this throws the exception above and the app
dies.

## Evidence

- Decompiled the device's MediaProvider (`analysis/medp/classes.dex.txt`): `createRequest(String,
  Bundle)` (offset `304648`) validates each URI with `LocalUriMatcher.matchUri(uri, false)` against
  the allowed set `{2=images/media/#, 101=audio/media/#, 111=audio/playlists/#, 201=video/media/#,
  701=files/#}`; a collection URI with no id throws "All requested items must be referenced by
  specific ID", a non-matching URI throws "All requested items must be Media items".
- Match 701 (`*/file/#`) is only accepted when `isSubtitleFile(uri)` is true (the row's `media_type`
  is `5`); an image/video row under `content://media/external/file/<id>` fails that check and
  produces the exact exception from the crash.
- `gallery/src/main/java/dev/astatin3/ma/gallery/platform/ItemUris.kt` — `contentUri(item)` built
  `Files.getContentUri(Volume.EXTERNAL)` for every kind.
- `gallery/src/main/java/dev/astatin3/ma/gallery/platform/BurstFrames.kt` — `mediaStoreFrames`
  built frame URIs from `Files.getContentUri(Volume.EXTERNAL)` as well.
- `gallery/src/main/java/dev/astatin3/ma/gallery/Navigation.kt:560-600` — `ViewerActions.delete` /
  `deleteFile` pass those URIs to `MediaStore.createDeleteRequest`.

## Fix

`ItemUris.contentUri` appends the item id to the row's typed collection instead:
`Images.Media.EXTERNAL_CONTENT_URI` for `Kind.STILL`, `Video.Media.EXTERNAL_CONTENT_URI` for
`Kind.VIDEO` and `Kind.MOTION` (a motion clip is a video row); `ItemUris.collectionForMediaType`
picks the collection for a raw `media_type`, and `BurstFrames.mediaStoreFrames` projects
`MEDIA_TYPE` and builds each frame URI with it. Viewer, editor, sharing, thumbnails and the delete
request all go through `ItemUris`, so they use the same typed URIs the provider expects. The
exception is not caught; the wrong URI shape is gone.

Verified on the device: opening a captured clip in the viewer, tapping Delete and confirming shows
the system MediaProvider prompt "Allow Gallery to delete this video?" ("Allow"/"Deny"), and Allow
deletes the row and file with no crash (empty crash buffer). New Robolectric test
`gallery/src/test/java/dev/astatin3/ma/gallery/platform/ItemUrisTest.kt` pins the shapes: still →
`content://media/external/images/media/42`, video → `.../video/media/42`, motion → `.../video/media/42`,
SAF document passes through, `burst:` id → null, and `collectionForMediaType` for image/video/other.
`./gradlew :gallery:compileDevKotlin :gallery:testDevUnitTest :gallery:lint` is green (ItemUrisTest
6 tests, 0 failures).

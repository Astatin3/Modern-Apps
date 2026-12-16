# 0065 — MediaStore rows are inserted visible while their bytes are still being written

Status: open
Area: camera
Commit: —

## Symptom

A gallery opened (or a media observer firing) during a save can see and try to open a row whose
file is empty or half-written, and a save that is cancelled mid-write leaves that partial row
behind: cleanup is a post-hoc delete on the failure path only.

## Expected

The row is hidden until its bytes are complete (`IS_PENDING = 1`, cleared after the write), and any
failure or cancellation deletes it.

## Actual

No camera source sets `IS_PENDING`. Every still and video insert publishes the row immediately and
writes into it.

## Evidence

- `camera/src/main/java/dev/astatin3/ma/camera/data/MediaStoreSaver.kt` — `contentValues` and the
  video insert/copy; no `IS_PENDING` anywhere in `camera/src/main`.
- Same class as gallery issue 0056 (queries ignore `IS_PENDING`).

## Notes

Fix direction: `IS_PENDING = 1` in `contentValues`, `resolver.update(uri, ..., IS_PENDING = 0)`
after the write closes, delete on failure/cancellation. minSdk is 31, so the column is always
available.

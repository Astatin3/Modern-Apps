# 0081 — Gallery cold start took several seconds: SQLCipher keyed the database four times

Status: fixed
Area: gallery
Commit: 46768e6dfc

## Symptom

Launching Gallery after a force-stop showed the dark loading screen for several seconds before the
grid appeared. Screenshot sampling measured the grid first visible about 5.6 s after launch on the
test device; the app was not busy scanning media yet.

## Expected

The library grid appears shortly after the launch window, with the encrypted database keyed once.

## Actual

Three concurrent first queries (the root snapshots combine three Room flows) opened three SQLCipher
connections, and enabling WAL reopened the primary connection, so the 256,000-iteration PBKDF2
key derivation (~1.2 s each) ran three to four times in series before the media scan even started.

## Repro

`adb shell am force-stop dev.astatin3.ma.gallery`, launch it, and watch `logcat` for
`I/SQLiteConnection: Database keying operation returned:0` while sampling screenshots.

## Evidence

- Device logcat on a cold start showed `Database keying operation returned:0` at 18.875, 20.150,
  21.400 and 22.619 with `SQLiteConnectionPool.waitForConnection ... 1.158s` monitor contention.
- Decompiled `net.zetetic:sqlcipher-android:4.20.0`: `SQLCipherDriver.hasConnectionPool()` returns
  `true`, so Room 3 uses its passthrough pool and ignores `setSingleConnectionPool()`. SQLCipher's
  `SQLiteConnectionPool.setMaxConnectionPoolSizeLocked()` picks
  `SQLiteGlobal.getWALConnectionPoolSize()` (default 10) when the WAL flag is set.
- `JournalModeStatement.step()` calls `SQLiteDatabase.enableWriteAheadLogging()` when
  `PRAGMA journal_mode = WAL` returns `wal`; that calls `SQLiteConnectionPool.reconfigure()`,
  which reopens the primary connection because the open flag changed — one more key derivation.
- After pinning the pool and opening with WAL already set: one
  `Database keying operation returned:0` line, grid visible at ~2.3 s.

## Fix

`library/room/.../SqlCipher.kt` pins `SQLiteGlobal.setWALConnectionPoolSize(1)` alongside
`setSingleConnectionPool()`, and `WalSqlCipherDriver.java` opens the database with
`OPEN_READWRITE | CREATE_IF_NECESSARY | ENABLE_WRITE_AHEAD_LOGGING` so SQLCipher sets WAL on its one
connection and Room's `PRAGMA journal_mode = WAL` sees the flag already set and does not reopen it.
WAL is kept (matching the pre-Room-3 single connection). Verified with `:library:room` compile, unit
tests and lint, `:gallery` compile, unit tests, lint and AAR metadata check, and on device: single
keying log, grid visible at ~2.3 s (was ~5.6 s), item tap opens the viewer.

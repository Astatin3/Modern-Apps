# AGENTS.md — library/room/ (':library:room')

> Scoped supplement. Global rules in root `AGENTS.md` apply. Stay inside `library/room/` + allowed shared modules. Do not root-scan.

- Gradle: :library:room / dir: library/room/
- Package roots present: (pure-Kotlin Room3 + SQLCipher wiring — single package)
- Entry files: RoomRepository.kt (no MainActivity/Route — library)
- Deps: :library (permission-free; SqlCipherDbCodec implements base's DbBackupCodec)
- Metadata: metadata_data/library-room.md (absent — libraries have none by design)
- Rust: no / screenshotTest: no

## Overview
**Purpose:** Room 3 + SQLCipher wiring for every app database. Apps never call `buildDatabase()` — they subclass `RoomRepository` and apply `implementRoom(libs)`.
**How to use:** `abstract class XxxRepository : RoomRepository` → `implementRoom(libs)` in the module build file → committed schemas under the app's `schemas/` (read single files only, never scan).
**Entry points:** `RoomRepository.kt` → `SqlCipher.kt`.
**Gotchas:** The literal string `androidx.room.` is lint-flagged even in comments — write `Room` in prose. Schema migrations must be tested with the actual old DB, not fresh installs. The SQLCipher driver reports `hasConnectionPool() = true`, so Room hands pooling to the driver and its own pool settings are inert: the one-connection rule lives in `SQLiteGlobal.setWALConnectionPoolSize(1)` and `WalSqlCipherDriver` (opens with `ENABLE_WRITE_AHEAD_LOGGING`, so enabling WAL does not reopen the connection), both because SQLCipher derives the page key (~1 s at 256,000 PBKDF2 iterations) on every connection it opens, once per concurrent first query and once more per reopen.

## Key files
- com/vayunmathur/library/room/RoomRepository.kt — subclass this, never `buildDatabase()`
- com/vayunmathur/library/room/SqlCipher.kt
- com/vayunmathur/library/room/WalSqlCipherDriver.java
- com/vayunmathur/library/room/SqlCipherDbCodec.kt

## Verify (this module only)
```
./gradlew :library:room:compileDevKotlin
./gradlew :library:room:lint
```

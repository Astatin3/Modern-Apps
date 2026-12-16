package com.vayunmathur.library.room;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.sqlite.SQLiteConnection;

import net.zetetic.database.DatabaseErrorHandler;
import net.zetetic.database.sqlcipher.SQLiteDatabase;
import net.zetetic.database.sqlcipher.SQLiteDatabaseHook;
import net.zetetic.database.sqlcipher.driver.SQLCipherConnection;
import net.zetetic.database.sqlcipher.driver.SQLCipherDriver;

/**
 * The SQLCipher driver, opening the database with WAL already enabled.
 *
 * <p>The stock {@code SQLCipherDriver} opens without
 * {@code ENABLE_WRITE_AHEAD_LOGGING}, so the first
 * {@code PRAGMA journal_mode = WAL} (Room sets it on open) lands in SQLCipher's
 * {@code enableWriteAheadLogging()}, which reconfigures the pool by closing
 * and reopening the primary connection. Reopening derives the key a second
 * time - another ~1 s on an old device. Passing the flag at open makes
 * SQLCipher enter WAL while opening its one connection, and the same PRAGMA
 * then finds the flag already set and returns immediately.
 *
 * <p>{@code hasConnectionPool()} stays {@code true} (SQLCipher pools
 * internally); the pool size is pinned in {@code SqlCipher.kt}. Written in Java
 * because Kotlin cannot extend {@code SQLCipherDriver} without clashing the
 * inherited platform {@code hasConnectionPool()} with the property accessor
 * from {@code androidx.sqlite.SQLiteDriver}'s metadata.
 */
final class WalSqlCipherDriver extends SQLCipherDriver {
    private final byte[] passphrase;
    private final SQLiteDatabaseHook hook;
    private final DatabaseErrorHandler handler;

    WalSqlCipherDriver(
            @NonNull byte[] passphrase,
            @Nullable SQLiteDatabaseHook hook,
            @Nullable DatabaseErrorHandler handler) {
        super(passphrase, hook, handler);
        this.passphrase = passphrase;
        this.hook = hook;
        this.handler = handler;
    }

    @NonNull
    @Override
    public SQLiteConnection open(@NonNull String fileName) {
        SQLiteDatabase database = SQLiteDatabase.openDatabase(
                fileName,
                passphrase,
                null,
                SQLiteDatabase.OPEN_READWRITE
                        | SQLiteDatabase.CREATE_IF_NECESSARY
                        | SQLiteDatabase.ENABLE_WRITE_AHEAD_LOGGING,
                handler,
                hook);
        return new SQLCipherConnection(database);
    }
}

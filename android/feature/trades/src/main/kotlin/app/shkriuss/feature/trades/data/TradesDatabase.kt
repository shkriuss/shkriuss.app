package app.shkriuss.feature.trades.data

import android.content.Context
import androidx.room3.Database
import androidx.room3.RoomDatabase
import androidx.room3.migration.Migration
import app.shkriuss.core.data.ChangeCounter
import app.shkriuss.core.data.DatabaseFile
import app.shkriuss.core.data.SecureDelete
import app.shkriuss.core.data.systemSqliteDatabaseBuilder
import app.shkriuss.core.sync.SyncBatchRow
import app.shkriuss.core.sync.SyncDamagedRow
import app.shkriuss.core.sync.SyncSeenRow
import app.shkriuss.core.sync.SyncSendRow
import app.shkriuss.core.sync.SyncStateRow
import app.shkriuss.core.sync.SyncStreamRow
import app.shkriuss.core.sync.SyncTakenRow

/**
 * Trades' one database, `trades.db`, on the system SQLite
 * (docs/apps/trades/spec.md, "Data"). Three record tables, `trade`, `fill`
 * and `settings`, and the [ChangeCounter]. Every write goes through a
 * `RecordWriter` (`TradesRepository`). The seven `sync_` tables of
 * `core/sync-client` are there from the first version (ADR 0044), and only
 * its `SyncStore` writes them.
 *
 * Trades wipes the content of deleted records (ADR 0042), so the database
 * is opened with SQLite's `secure_delete` on ([SecureDelete]).
 *
 * A schema change bumps [Database.version], adds a step to
 * [TradesMigrations], a migration test, and the exported schema file
 * (docs/architecture/data.md, "How to change a schema").
 */
@Database(
    version = 1,
    entities = [
        TradeEntity::class,
        FillEntity::class,
        SettingsEntity::class,
        ChangeCounter::class,
        SyncStateRow::class,
        SyncSendRow::class,
        SyncTakenRow::class,
        SyncSeenRow::class,
        SyncDamagedRow::class,
        SyncBatchRow::class,
        SyncStreamRow::class,
    ],
)
abstract class TradesDatabase : RoomDatabase() {
    /** The trades. */
    abstract fun trades(): TradeDao

    /** Their buys and sells. */
    abstract fun fills(): FillDao

    /** The settings records. */
    abstract fun settings(): SettingsDao

    /** How the app opens its database. */
    companion object {
        /** The file name, in the app's database folder. */
        const val FILE_NAME: String = "trades.db"

        /** The file `trades.db`. Trades stores no files beside it. No damage deletes it (docs/architecture/data.md, "A damaged file"). */
        fun file(context: Context): DatabaseFile = DatabaseFile(context, FILE_NAME, folders = emptyList())

        /** Opens [file], `trades.db`, with every migration and `secure_delete` on. Room stops if a step is missing. Nothing is ever deleted. */
        fun open(file: DatabaseFile): TradesDatabase =
            systemSqliteDatabaseBuilder<TradesDatabase>(file)
                .addMigrations(*TradesMigrations.All.toTypedArray())
                .addCallback(SecureDelete)
                .build()
    }
}

/** The migrations of [TradesDatabase], one for each version step. Version 1 is the first, so there is none yet. */
object TradesMigrations {
    /** Every migration, for the database builder and the migration tests. */
    val All: List<Migration> = emptyList()
}

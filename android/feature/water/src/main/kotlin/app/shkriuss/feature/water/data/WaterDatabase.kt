package app.shkriuss.feature.water.data

import android.content.Context
import androidx.room3.Database
import androidx.room3.RoomDatabase
import androidx.room3.migration.Migration
import app.shkriuss.core.data.ChangeCounter
import app.shkriuss.core.data.DatabaseFile
import app.shkriuss.core.data.systemSqliteDatabaseBuilder
import app.shkriuss.core.sync.SyncBatchRow
import app.shkriuss.core.sync.SyncDamagedRow
import app.shkriuss.core.sync.SyncSeenRow
import app.shkriuss.core.sync.SyncSendRow
import app.shkriuss.core.sync.SyncStateRow
import app.shkriuss.core.sync.SyncStreamRow
import app.shkriuss.core.sync.SyncTables
import app.shkriuss.core.sync.SyncTakenRow

/**
 * Water's one database, `water.db`, on the system SQLite
 * (docs/apps/water/spec.md, "The database"). Three record tables share one
 * [ChangeCounter]. Every write goes through a `RecordWriter`
 * ([WaterRepository]). The seven `sync_` tables of `core/sync-client` hold
 * the state of sync on this phone; only its `SyncStore` writes them
 * (ADR 0044).
 *
 * A schema change bumps [Database.version], adds a step to
 * [WaterMigrations], a migration test, and the exported schema file
 * (docs/architecture/data.md, "How to change a schema").
 */
@Database(
    entities = [
        IntakeEntity::class,
        GoalEntity::class,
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
    version = 2,
)
abstract class WaterDatabase : RoomDatabase() {
    /** The drinks. */
    abstract fun intake(): IntakeDao

    /** The changes of the daily goal. */
    abstract fun goals(): GoalDao

    /** The settings records. */
    abstract fun settings(): SettingsDao

    /** How the app opens its database. */
    companion object {
        /** The file name, in the app's database folder. */
        const val FILE_NAME: String = "water.db"

        /** The file `water.db`. Water stores no files beside it. No damage deletes it (docs/architecture/data.md, "A damaged file"). */
        fun file(context: Context): DatabaseFile = DatabaseFile(context, FILE_NAME, folders = emptyList())

        /** Opens [file], `water.db`, with every migration. Room stops if a step is missing; nothing is ever deleted. */
        fun open(file: DatabaseFile): WaterDatabase =
            systemSqliteDatabaseBuilder<WaterDatabase>(file)
                .addMigrations(*WaterMigrations.All.toTypedArray())
                .build()
    }
}

/** The migrations of [WaterDatabase], one for each version step. */
object WaterMigrations {
    /** Version 2 adds the seven `sync_` tables, empty. It changes no record, no change number and not the counter. */
    val From1To2: Migration = Migration(1, 2) { connection -> SyncTables.createAll(connection) }

    /** Every migration, for the database builder and the migration tests. */
    val All: List<Migration> = listOf(From1To2)
}

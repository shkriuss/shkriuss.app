package app.shkriuss.feature.repairs.data

import android.content.Context
import androidx.room3.Database
import androidx.room3.RoomDatabase
import androidx.room3.migration.Migration
import app.shkriuss.core.data.ChangeCounter
import app.shkriuss.core.data.DatabaseWithFiles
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
 * The one database of Repairs, `repairs.db`, on the system SQLite
 * (docs/apps/repairs/spec.md, "Data"): the tables `thing`, `entry` and
 * `photo`, the [ChangeCounter], and the seven `sync_` tables of
 * `core/sync-client`, which are there from the first version (ADR 0044) and
 * which only its `SyncStore` writes. Every other write goes through a
 * `RecordWriter`.
 *
 * Repairs wipes the content of deleted records (ADR 0042), so the database
 * is opened with SQLite's `secure_delete` on ([SecureDelete]).
 *
 * A change of the schema bumps [Database.version] and adds a step to
 * [RepairsMigrations], a migration test and the exported schema file
 * (docs/architecture/data.md, "How to change a schema").
 */
@Database(
    version = 1,
    entities = [
        ThingEntity::class,
        EntryEntity::class,
        PhotoEntity::class,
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
abstract class RepairsDatabase : RoomDatabase() {
    /** The things. */
    abstract fun things(): ThingDao

    /** The entries. */
    abstract fun entries(): EntryDao

    /** The photos of the entries. */
    abstract fun photos(): PhotoDao

    /** How the app opens its database. */
    companion object {
        /** The file name, in the app's database folder. */
        const val FILE_NAME: String = "repairs.db"

        /** The folder of the photos' streams, in the no-backup files folder. It never changes: under another name an update would find no photo. */
        const val PHOTOS_FOLDER: String = "photos"

        /**
         * The file of the database together with the folder of the photos,
         * so that both go aside when the file is damaged
         * (docs/architecture/data.md, "A damaged file"). The app class makes
         * one, and gives the same one to [open] and to `RepairsServices`.
         */
        fun file(context: Context): DatabaseWithFiles = DatabaseWithFiles(context, FILE_NAME, PHOTOS_FOLDER)

        /** Opens [file] with every migration and with `secure_delete` on. A missing migration stops Room; it never deletes anything. */
        fun open(file: DatabaseWithFiles): RepairsDatabase =
            systemSqliteDatabaseBuilder<RepairsDatabase>(file)
                .addMigrations(*RepairsMigrations.All.toTypedArray())
                .addCallback(SecureDelete)
                .build()
    }
}

/** The migrations of [RepairsDatabase], one for each step of its version. Version 1 is the first one, so there is none yet. */
object RepairsMigrations {
    /** Every migration, for the database builder and the migration tests. */
    val All: List<Migration> = emptyList()
}

package app.shkriuss.feature.shelf.data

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
 * Shelf's one database, `shelf.db`, on the system SQLite
 * (docs/apps/shelf/spec.md, "Data"). Three record tables, `place`, `item`
 * and `photo`, and the [ChangeCounter]. Every write goes through a
 * `RecordWriter` (`ShelfRepository`, `PhotoFiles`). The seven `sync_`
 * tables of `core/sync-client` are there from the first version
 * (ADR 0044), and only its `SyncStore` writes them.
 *
 * Shelf wipes the content of deleted records (ADR 0042), so the database
 * is opened with SQLite's `secure_delete` on ([SecureDelete]).
 *
 * A schema change bumps [Database.version], adds a step to
 * [ShelfMigrations], a migration test, and the exported schema file
 * (docs/architecture/data.md, "How to change a schema").
 */
@Database(
    version = 1,
    entities = [
        PlaceEntity::class,
        ItemEntity::class,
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
abstract class ShelfDatabase : RoomDatabase() {
    /** The places. */
    abstract fun places(): PlaceDao

    /** The items. */
    abstract fun items(): ItemDao

    /** The photos of the items. */
    abstract fun photos(): PhotoDao

    /** How the app opens its database. */
    companion object {
        /** The file name, in the app's database folder. */
        const val FILE_NAME: String = "shelf.db"

        /** The folder of the photos' streams, in the no-backup files folder. An update that named another would find none of them. */
        const val PHOTOS_FOLDER: String = "photos"

        /**
         * The file `shelf.db`, with the folder of the photos, which goes
         * aside with a damaged database. No damage deletes either
         * (docs/architecture/data.md, "A damaged file"). The app makes one,
         * for [open] and for `ShelfServices`.
         */
        fun file(context: Context): DatabaseWithFiles = DatabaseWithFiles(context, FILE_NAME, PHOTOS_FOLDER)

        /** Opens [file], `shelf.db`, with every migration and `secure_delete` on. Room stops if a step is missing. Nothing is ever deleted. */
        fun open(file: DatabaseWithFiles): ShelfDatabase =
            systemSqliteDatabaseBuilder<ShelfDatabase>(file)
                .addMigrations(*ShelfMigrations.All.toTypedArray())
                .addCallback(SecureDelete)
                .build()
    }
}

/** The migrations of [ShelfDatabase], one for each version step. Version 1 is the first, so there is none yet. */
object ShelfMigrations {
    /** Every migration, for the database builder and the migration tests. */
    val All: List<Migration> = emptyList()
}

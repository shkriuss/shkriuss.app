package app.shkriuss.feature.meals.data

import android.content.Context
import androidx.room3.Database
import androidx.room3.RoomDatabase
import androidx.room3.migration.Migration
import app.shkriuss.core.data.ChangeCounter
import app.shkriuss.core.data.DatabaseFile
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
import app.shkriuss.feature.meals.MealsServices

/**
 * Meals' one database, `meals.db`, on the system SQLite
 * (docs/apps/meals/spec.md, "As in Water, Tasks and Notes", the
 * database). Two record tables, `meal` and `photo`, and the
 * [ChangeCounter]. Every write goes through a `RecordWriter`
 * (`MealsRepository`). The seven `sync_` tables of `core/sync-client` are
 * there from the first version and hold the state of sync on this phone;
 * only its `SyncStore` writes them (ADR 0044).
 *
 * Meals wipes the content of deleted records (ADR 0042), so the database
 * is opened with SQLite's `secure_delete` on ([SecureDelete]): the bytes a
 * write clears are written over in `meals.db`. After a wipe, and at every
 * start, `MealsRepository` moves the write-ahead file into `meals.db` and
 * cuts it to zero.
 *
 * A schema change bumps [Database.version], adds a step to
 * [MealsMigrations], a migration test, and the exported schema file
 * (docs/architecture/data.md, "How to change a schema").
 */
@Database(
    entities = [
        MealEntity::class,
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
    version = 1,
)
abstract class MealsDatabase : RoomDatabase() {
    /** The meals. */
    abstract fun meals(): MealDao

    /** The photos of the meals. */
    abstract fun photos(): PhotoDao

    /** How the app opens its database. */
    companion object {
        /** The file name, in the app's database folder. */
        const val FILE_NAME: String = "meals.db"

        /** The file `meals.db`, and the folder with the photos. No damage deletes them (docs/architecture/data.md, "A damaged file"). */
        fun file(context: Context): DatabaseWithFiles = DatabaseWithFiles(context, FILE_NAME, MealsServices.PHOTOS_FOLDER)

        /** Opens [file], `meals.db`, with every migration and `secure_delete` on. Room stops if a step is missing; nothing is ever deleted. */
        fun open(file: DatabaseFile): MealsDatabase =
            systemSqliteDatabaseBuilder<MealsDatabase>(file)
                .addMigrations(*MealsMigrations.All.toTypedArray())
                .addCallback(SecureDelete)
                .build()
    }
}

/** The migrations of [MealsDatabase], one for each version step. Version 1 is the first, so there is none yet. */
object MealsMigrations {
    /** Every migration, for the database builder and the migration tests. */
    val All: List<Migration> = emptyList()
}

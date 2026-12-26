package app.shkriuss.feature.budget.data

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
 * Budget's one database, `budget.db`, on the system SQLite
 * (docs/apps/budget/spec.md, "As in Water, Tasks and Notes", the
 * database). Four record tables, `category`, `entry`, `month_limit` and
 * `settings`, and the [ChangeCounter]. Every write goes through a
 * `RecordWriter` (`BudgetRepository`). The seven `sync_` tables of
 * `core/sync-client` are there from the first version and hold the state
 * of sync on this phone; only its `SyncStore` writes them (ADR 0044).
 *
 * Budget wipes the content of deleted records (ADR 0042), so the database
 * is opened with SQLite's `secure_delete` on ([SecureDelete]). After a
 * wipe, and at every start, `BudgetRepository` moves the write-ahead file
 * into `budget.db` and cuts it to zero.
 *
 * A schema change bumps [Database.version], adds a step to
 * [BudgetMigrations], a migration test, and the exported schema file
 * (docs/architecture/data.md, "How to change a schema").
 */
@Database(
    entities = [
        CategoryEntity::class,
        EntryEntity::class,
        MonthLimitEntity::class,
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
    version = 1,
)
abstract class BudgetDatabase : RoomDatabase() {
    /** The categories. */
    abstract fun categories(): CategoryDao

    /** The entries. */
    abstract fun entries(): EntryDao

    /** The limits of the categories. */
    abstract fun limits(): MonthLimitDao

    /** The settings records. */
    abstract fun settings(): SettingsDao

    /** How the app opens its database. */
    companion object {
        /** The file name, in the app's database folder. */
        const val FILE_NAME: String = "budget.db"

        /** The file `budget.db`. Budget stores no files beside it. No damage deletes it (docs/architecture/data.md, "A damaged file"). */
        fun file(context: Context): DatabaseFile = DatabaseFile(context, FILE_NAME, folders = emptyList())

        /** Opens [file], `budget.db`, with every migration and `secure_delete` on. Room stops if a step is missing; nothing is ever deleted. */
        fun open(file: DatabaseFile): BudgetDatabase =
            systemSqliteDatabaseBuilder<BudgetDatabase>(file)
                .addMigrations(*BudgetMigrations.All.toTypedArray())
                .addCallback(SecureDelete)
                .build()
    }
}

/** The migrations of [BudgetDatabase], one for each version step. Version 1 is the first, so there is none yet. */
object BudgetMigrations {
    /** Every migration, for the database builder and the migration tests. */
    val All: List<Migration> = emptyList()
}

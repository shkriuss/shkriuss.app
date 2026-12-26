package app.shkriuss.feature.tasks.data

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
 * Tasks' one database, `tasks.db`, on the system SQLite
 * (docs/apps/tasks/spec.md, "As in Water and Reminders", the database).
 * Two record tables, `task_list` and `task`, and the [ChangeCounter].
 * Every write goes through a `RecordWriter` (`TasksRepository`). The
 * seven `sync_` tables of `core/sync-client` hold the state of sync on
 * this phone; only its `SyncStore` writes them (ADR 0044).
 *
 * A schema change bumps [Database.version], adds a step to
 * [TasksMigrations], a migration test, and the exported schema file
 * (docs/architecture/data.md, "How to change a schema").
 */
@Database(
    entities = [
        TaskListEntity::class,
        TaskEntity::class,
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
abstract class TasksDatabase : RoomDatabase() {
    /** The lists. */
    abstract fun lists(): TaskListDao

    /** The tasks. */
    abstract fun tasks(): TaskDao

    /** How the app opens its database. */
    companion object {
        /** The file name, in the app's database folder. */
        const val FILE_NAME: String = "tasks.db"

        /** The file `tasks.db`. Tasks stores no files beside it. No damage deletes it (docs/architecture/data.md, "A damaged file"). */
        fun file(context: Context): DatabaseFile = DatabaseFile(context, FILE_NAME, folders = emptyList())

        /** Opens [file], `tasks.db`, with every migration. Room stops if a step is missing; nothing is ever deleted. */
        fun open(file: DatabaseFile): TasksDatabase =
            systemSqliteDatabaseBuilder<TasksDatabase>(file)
                .addMigrations(*TasksMigrations.All.toTypedArray())
                .build()
    }
}

/** The migrations of [TasksDatabase], one for each version step. */
object TasksMigrations {
    /** Version 2 adds the seven `sync_` tables, empty. It changes no record, no change number and not the counter. */
    val From1To2: Migration = Migration(1, 2) { connection -> SyncTables.createAll(connection) }

    /** Every migration, for the database builder and the migration tests. */
    val All: List<Migration> = listOf(From1To2)
}

package app.shkriuss.feature.calendar.data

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
 * Calendar's one database, `calendar.db`, on the system SQLite
 * (docs/apps/calendar/spec.md, "As in the other apps", the database). Four
 * record tables, `calendar`, `event`, `occurrence` and `settings`, and the
 * [ChangeCounter]. Every write goes through a `RecordWriter`
 * (`CalendarRepository`). The seven `sync_` tables of `core/sync-client`
 * are there from the first version and hold the state of sync on this
 * phone; only its `SyncStore` writes them (ADR 0044).
 *
 * Calendar wipes the content of deleted records (ADR 0042), so the
 * database is opened with SQLite's `secure_delete` on ([SecureDelete]).
 *
 * A schema change bumps [Database.version], adds a step to
 * [CalendarMigrations], a migration test, and the exported schema file
 * (docs/architecture/data.md, "How to change a schema").
 */
@Database(
    entities = [
        CalendarEntity::class,
        EventEntity::class,
        OccurrenceEntity::class,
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
abstract class CalendarDatabase : RoomDatabase() {
    /** The calendars that the user made. */
    abstract fun calendars(): CalendarDao

    /** The events. */
    abstract fun events(): EventDao

    /** The occurrences that were changed or cancelled on their own. */
    abstract fun occurrences(): OccurrenceDao

    /** The settings records. */
    abstract fun settings(): SettingsDao

    /** How the app opens its database. */
    companion object {
        /** The file name, in the app's database folder. */
        const val FILE_NAME: String = "calendar.db"

        /** The file `calendar.db`. Calendar stores no files beside it. No damage deletes it (docs/architecture/data.md, "A damaged file"). */
        fun file(context: Context): DatabaseFile = DatabaseFile(context, FILE_NAME, folders = emptyList())

        /** Opens [file], `calendar.db`, with every migration and `secure_delete` on. Room stops if a step is missing; nothing is ever deleted. */
        fun open(file: DatabaseFile): CalendarDatabase =
            systemSqliteDatabaseBuilder<CalendarDatabase>(file)
                .addMigrations(*CalendarMigrations.All.toTypedArray())
                .addCallback(SecureDelete)
                .build()
    }
}

/** The migrations of [CalendarDatabase], one for each version step. Version 1 is the first, so there is none yet. */
object CalendarMigrations {
    /** Every migration, for the database builder and the migration tests. */
    val All: List<Migration> = emptyList()
}

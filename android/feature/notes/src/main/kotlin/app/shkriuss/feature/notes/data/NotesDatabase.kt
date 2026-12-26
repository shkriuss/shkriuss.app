package app.shkriuss.feature.notes.data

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
import app.shkriuss.core.sync.SyncTables
import app.shkriuss.core.sync.SyncTakenRow
import app.shkriuss.feature.notes.NotesServices

/**
 * Notes' one database, `notes.db`, on the system SQLite
 * (docs/apps/notes/spec.md, "As in Water and Tasks", the database). Two
 * record tables, `note` and `attachment`, and the [ChangeCounter]. Every
 * write goes through a `RecordWriter` (`NotesRepository`). The seven
 * `sync_` tables of `core/sync-client` hold the state of sync on this
 * phone; only its `SyncStore` writes them (ADR 0044).
 *
 * Notes wipes the content of deleted records (ADR 0042), so the database
 * is opened with SQLite's `secure_delete` on ([SecureDelete]): the bytes
 * a write clears are written over in `notes.db`. After a wipe, and at
 * every start, `NotesRepository` moves the write-ahead file into
 * `notes.db` and cuts it to zero.
 *
 * A schema change bumps [Database.version], adds a step to
 * [NotesMigrations], a migration test, and the exported schema file
 * (docs/architecture/data.md, "How to change a schema").
 */
@Database(
    entities = [
        NoteEntity::class,
        AttachmentEntity::class,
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
abstract class NotesDatabase : RoomDatabase() {
    /** The notes. */
    abstract fun notes(): NoteDao

    /** The files of the notes. */
    abstract fun attachments(): AttachmentDao

    /** How the app opens its database. */
    companion object {
        /** The file name, in the app's database folder. */
        const val FILE_NAME: String = "notes.db"

        /** The file `notes.db`, and the folder with the files of the notes. No damage deletes them (docs/architecture/data.md, "A damaged file"). */
        fun file(context: Context): DatabaseFile = DatabaseFile(context, FILE_NAME, folders = listOf(NotesServices.ATTACHMENTS_FOLDER))

        /** Opens [file], `notes.db`, with every migration and `secure_delete` on. Room stops if a step is missing; nothing is ever deleted. */
        fun open(file: DatabaseFile): NotesDatabase =
            systemSqliteDatabaseBuilder<NotesDatabase>(file)
                .addMigrations(*NotesMigrations.All.toTypedArray())
                .addCallback(SecureDelete)
                .build()
    }
}

/** The migrations of [NotesDatabase], one for each version step. */
object NotesMigrations {
    /** Version 2 adds the seven `sync_` tables, empty. It changes no record, no change number and not the counter. */
    val From1To2: Migration = Migration(1, 2) { connection -> SyncTables.createAll(connection) }

    /** Every migration, for the database builder and the migration tests. */
    val All: List<Migration> = listOf(From1To2)
}

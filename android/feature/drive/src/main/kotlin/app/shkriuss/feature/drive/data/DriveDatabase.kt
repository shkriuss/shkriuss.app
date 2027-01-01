package app.shkriuss.feature.drive.data

import android.content.Context
import androidx.room3.Database
import androidx.room3.RoomDatabase
import androidx.room3.migration.Migration
import app.shkriuss.core.data.ChangeCounter
import app.shkriuss.core.data.DatabaseWithFiles
import app.shkriuss.core.data.SecureDelete
import app.shkriuss.core.data.systemSqliteDatabaseBuilder

/**
 * Drive's one database, `drive.db`, on the system SQLite
 * (docs/apps/drive/spec.md, "Data"). Two record tables, `folder` and
 * `file`, and the [ChangeCounter]. Every write goes through a
 * `RecordWriter` (`DriveRepository`, `DriveFiles`). Drive does not sync, so
 * it has no `sync_` tables ("Sync", point 1).
 *
 * Drive wipes the content of deleted records (ADR 0042), so the database
 * is opened with SQLite's `secure_delete` on ([SecureDelete]).
 *
 * A schema change bumps [Database.version], adds a step to
 * [DriveMigrations], a migration test, and the exported schema file
 * (docs/architecture/data.md, "How to change a schema").
 */
@Database(version = 1, entities = [FolderEntity::class, FileEntity::class, ChangeCounter::class])
abstract class DriveDatabase : RoomDatabase() {
    /** The folders. */
    abstract fun folders(): FolderDao

    /** The files. */
    abstract fun files(): FileDao

    /** How the app opens its database. */
    companion object {
        /** The file name, in the app's database folder. */
        const val FILE_NAME: String = "drive.db"

        /** The folder of the files' streams, in the no-backup files folder. An update that named another would find none of them. */
        const val FILES_FOLDER: String = "files"

        /**
         * The file `drive.db`, with the folder of the streams, which goes
         * aside with a damaged database. No damage deletes either
         * (docs/architecture/data.md, "A damaged file"). The app makes one,
         * for [open] and for `DriveServices`.
         */
        fun file(context: Context): DatabaseWithFiles = DatabaseWithFiles(context, FILE_NAME, FILES_FOLDER)

        /** Opens [file], `drive.db`, with every migration and `secure_delete` on. Room stops if a step is missing. Nothing is ever deleted. */
        fun open(file: DatabaseWithFiles): DriveDatabase =
            systemSqliteDatabaseBuilder<DriveDatabase>(file)
                .addMigrations(*DriveMigrations.All.toTypedArray())
                .addCallback(SecureDelete)
                .build()
    }
}

/** The migrations of [DriveDatabase], one for each version step. Version 1 is the first, so there is none yet. */
object DriveMigrations {
    /** Every migration, for the database builder and the migration tests. */
    val All: List<Migration> = emptyList()
}

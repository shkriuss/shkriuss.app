package app.shkriuss.feature.photos.data

import android.content.Context
import androidx.room3.Database
import androidx.room3.RoomDatabase
import androidx.room3.migration.Migration
import app.shkriuss.core.data.ChangeCounter
import app.shkriuss.core.data.DatabaseWithFiles
import app.shkriuss.core.data.SecureDelete
import app.shkriuss.core.data.systemSqliteDatabaseBuilder

/**
 * The one database of Photos, `photos.db`, on the system SQLite
 * (docs/apps/photos/spec.md, "Data"). Three record tables, `photo`, `album`
 * and `album_photo`, and the [ChangeCounter]. Every write goes through a
 * `RecordWriter` (`PhotosRepository`, `PhotoFiles`). Photos does not sync,
 * so it has no `sync_` tables ("Sync").
 *
 * Photos wipes the content of deleted records (ADR 0042), so the database
 * is opened with SQLite's `secure_delete` on ([SecureDelete]).
 *
 * A schema change bumps [Database.version], adds a step to
 * [PhotosMigrations], a migration test, and the exported schema file
 * (docs/architecture/data.md, "How to change a schema").
 */
@Database(version = 1, entities = [PhotoEntity::class, AlbumEntity::class, AlbumPhotoEntity::class, ChangeCounter::class])
abstract class PhotosDatabase : RoomDatabase() {
    /** The photos and videos. */
    abstract fun photos(): PhotoDao

    /** The albums. */
    abstract fun albums(): AlbumDao

    /** Which photo is in which album. */
    abstract fun entries(): AlbumPhotoDao

    /** How the app opens its database. */
    companion object {
        /** The file name, in the app's database folder. */
        const val FILE_NAME: String = "photos.db"

        /** The folder of the photos' streams, in the no-backup files folder. An update that named another would find none of them. */
        const val FILES_FOLDER: String = "files"

        /**
         * The file `photos.db`, with the folder of the streams, which goes
         * aside with a damaged database. No damage deletes either
         * (docs/architecture/data.md, "A damaged file"). The app makes one,
         * for [open] and for `PhotosServices`.
         */
        fun file(context: Context): DatabaseWithFiles = DatabaseWithFiles(context, FILE_NAME, FILES_FOLDER)

        /** Opens [file], `photos.db`, with every migration and `secure_delete` on. Room stops if a step is missing. Nothing is ever deleted. */
        fun open(file: DatabaseWithFiles): PhotosDatabase =
            systemSqliteDatabaseBuilder<PhotosDatabase>(file)
                .addMigrations(*PhotosMigrations.All.toTypedArray())
                .addCallback(SecureDelete)
                .build()
    }
}

/** The migrations of [PhotosDatabase], one for each version step. Version 1 is the first, so there is none yet. */
object PhotosMigrations {
    /** Every migration, for the database builder and the migration tests. */
    val All: List<Migration> = emptyList()
}

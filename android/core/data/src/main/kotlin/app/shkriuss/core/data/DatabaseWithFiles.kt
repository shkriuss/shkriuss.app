package app.shkriuss.core.data

import android.content.Context
import java.io.File
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.Dispatchers

/**
 * The [DatabaseFile] of an app whose records name files, such as photos.
 * It names the folder of those files once, for both uses: [filesFolder] is
 * where the app keeps them, and the same folder goes aside with a damaged
 * database.
 *
 * An app makes one, and gives it to its database and to the store of
 * `core/photos`, which takes its folder only from here. The app's function
 * that opens the database takes this type too, and no [DatabaseFile]: then
 * an app that names no folder does not compile. It would otherwise lose
 * its files: beside the empty database that **Start empty** leaves, the
 * next start deletes them as files that no record needs
 * (docs/architecture/data.md, "A damaged file").
 */
class DatabaseWithFiles(
    context: Context,
    name: String,
    /** The name of the folder, in the no-backup files folder. */
    folder: String,
    clock: Clock = Clock.System,
    work: CoroutineContext = Dispatchers.IO,
) : DatabaseFile(context, name, listOf(folder), clock, work) {
    /** The folder of the files that the records name. It may not exist yet. */
    val filesFolder: File = File(context.noBackupFilesDir, folder)
}

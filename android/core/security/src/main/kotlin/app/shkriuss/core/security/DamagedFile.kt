package app.shkriuss.core.security

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.shkriuss.core.crypto.BlobException
import app.shkriuss.core.crypto.ShkCrypto
import app.shkriuss.core.data.DatabaseFile
import app.shkriuss.core.data.Remains
import app.shkriuss.core.data.SetAsideFile
import java.io.IOException
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Deletes the old file keys that an app kept for a damaged file
 * ([app.shkriuss.core.crypto.KeySetup.finishFileKeyMove]), once it is
 * certain that none is put aside any more. [DamagedFileSection] calls it
 * after each file the user deletes. An app that stores files calls it at
 * each start too: a stop after the last deletion leaves the keys behind,
 * and so does a key that could not be deleted then.
 */
suspend fun deleteUnneededFileKeys(file: DatabaseFile, crypto: ShkCrypto) {
    if (file.mayHaveSetAside()) return
    withContext(Dispatchers.IO) {
        try {
            crypto.setup.deleteKeptFileKeys()
        } catch (_: BlobException) {
            // The next start tries again.
        } catch (_: IOException) {
            // As above.
        }
    }
}

/**
 * An app's own words about its damaged file, since each app names what it
 * holds: tasks, notes, drinks (docs/apps/water/spec.md, "A damaged file").
 * The words that are the same in every app are in this module.
 */
class DamagedFileWords(
    /** "The file with your tasks is damaged". */
    @param:StringRes val title: Int,
    /** What follows from it, and that nothing was deleted. */
    @param:StringRes val body: Int,
    /** The text of "Start empty?": what the app starts with, and what stays on the phone, if anything does. */
    @param:StringRes val startEmpty: Int,
    /** The text of "Delete the damaged file?", with the date it was put aside as `%1$s`. Null for [Remains.NOTHING], of which nothing goes aside. */
    @param:StringRes val delete: Int?,
    /** The same words for a file that is empty or gone, for each of the [Remains] that the app can have. */
    val lost: Map<Remains, DamagedFileWords> = emptyMap(),
) {
    /** The words for a file of which only [remains] are left, or for one that is there if that is null. */
    internal fun of(remains: Remains?): DamagedFileWords = lost[remains] ?: this
}

/** What an app shows of its damaged file: the question in place of its screens, and the section of Settings. */
internal data class DamagedFileScreen(
    /** True while **Try again** checks the file. */
    val checking: Boolean = false,
    /** True while "Start empty?" is open. */
    val askingToStart: Boolean = false,
    /** True once the app has to start again: the file is fine, or goes aside at that start. */
    val startAgain: Boolean = false,
    /** The files that were put aside, the newest first. Settings shows a row for each. */
    val setAside: List<SetAsideFile> = emptyList(),
    /** The file that "Delete the damaged file?" is open for, or null. */
    val askingToDelete: SetAsideFile? = null,
)

/**
 * The ViewModel of an app's damaged database [file], the same in every app
 * with a database. [DamagedFileGate] and [DamagedFileSection] make it. With
 * the last file that was put aside, the old file keys that [crypto] kept
 * for it go too.
 */
internal class DamagedFileViewModel(
    private val file: DatabaseFile,
    private val crypto: ShkCrypto,
    private val work: CoroutineContext = EmptyCoroutineContext,
) : ViewModel() {
    private val screen = MutableStateFlow(DamagedFileScreen())

    /** What shows. */
    val state: StateFlow<DamagedFileScreen> = screen.asStateFlow()

    init {
        // Something goes aside only while the app starts, so one read is enough.
        viewModelScope.launch(work) { readSetAside() }
    }

    /**
     * **Try again**: checks the file once more, and starts the app again if
     * it is fine. The words "Checking the file" show for a moment at least:
     * otherwise a file that is still damaged would look like a button that
     * does nothing.
     */
    fun tryAgain() {
        if (screen.value.checking || screen.value.startAgain) return
        screen.update { it.copy(checking = true) }
        viewModelScope.launch(work) {
            val fine = async { file.tryAgain() }
            delay(SHOWN_MILLIS)
            val startAgain = fine.await()
            screen.update { it.copy(checking = false, startAgain = startAgain) }
        }
    }

    /** **Start empty**: asks first. */
    fun askToStart() = screen.update { it.copy(askingToStart = true) }

    /** **Start empty** in the question: the file goes aside when the app starts again, which is at once. */
    fun startEmpty() {
        viewModelScope.launch(work) { if (file.startEmpty()) screen.update { it.copy(startAgain = true) } }
    }

    /** **Delete the damaged file**: asks first. */
    fun askToDelete(aside: SetAsideFile) = screen.update { it.copy(askingToDelete = aside) }

    /** **Delete** in the question. If something of it stays, its row stays too. */
    fun delete(aside: SetAsideFile) {
        viewModelScope.launch(work) {
            file.delete(aside)
            deleteUnneededFileKeys(file, crypto)
            readSetAside()
        }
    }

    /** The open question closes. */
    fun closeQuestion() = screen.update { it.copy(askingToStart = false, askingToDelete = null) }

    private suspend fun readSetAside() {
        val aside = file.setAside()
        screen.update { it.copy(setAside = aside) }
    }

    private companion object {
        const val SHOWN_MILLIS = 700L
    }
}

package app.shkriuss.feature.drive

import android.database.SQLException
import app.shkriuss.core.photos.files.FileNameProblem
import app.shkriuss.core.photos.files.FileNames
import app.shkriuss.core.photos.files.NameText
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Why the dialog of a name did not save: the words under its field (docs/apps/drive/spec.md, "Naming"). */
enum class NameProblem {
    /** "Enter a name." */
    EMPTY,

    /** "Use at most 255 characters." */
    TOO_LONG,

    /** "A name cannot hold “/”." */
    SLASH,

    /** "Choose another name." */
    DOTS,

    /** "This folder already has an item with this name." */
    TAKEN,

    /** "Drive keeps 5,000 folders." */
    TOO_MANY,

    /** "Folders go 20 levels deep. Choose another place." */
    TOO_DEEP,

    /** "Could not save the name. Try again." */
    NOT_SAVED,
    ;

    /** True if it goes as soon as the name is another one. */
    internal val isAboutTheName: Boolean get() = this in EMPTY..TAKEN
}

/** What the dialog of a name shows: "New folder" or "Rename" (docs/apps/drive/spec.md, "Naming"). */
data class NameScreen(
    /** The item as it was when the dialog opened, or null for a new folder. */
    val item: DriveItem?,
    /** The `id` of the folder that a new folder comes into, or [FIRST_LEVEL]. */
    val place: String,
    /** **Name**, as typed. */
    val name: String,
    /** The words under the field, once a Save was refused. */
    val problem: NameProblem? = null,
    /** True while Save writes. The dialog then takes no other press and no change. */
    val isSaving: Boolean = false,
) {
    /**
     * What is selected when **Rename** opens: of a file, the part before its
     * ending, so that typing keeps that. Null for a new folder, and once
     * another name is typed: the field starts anew after the app lock.
     */
    val selectedAtStart: IntRange?
        get() = item?.takeIf { it.name == name }?.let { 0 until if (it.isFolder) it.name.length else FileNames.endingOf(it.name) }
}

/**
 * The dialog for **New folder** and **Rename**, over whatever shows. The
 * writes run in [writes], which lives as long as the app, so that a press
 * counts also when the screen goes at once. If the item went away
 * meanwhile, or the folder that the new one was to be in, [onGone] says so.
 */
class NameDialog internal constructor(
    private val repository: DriveRepository,
    private val writes: CoroutineScope,
    private val work: CoroutineContext,
    private val onGone: () -> Unit,
) {
    private val dialog = MutableStateFlow<NameScreen?>(null)

    /** The dialog, or null while it is not open. */
    val state: StateFlow<NameScreen?> = dialog.asStateFlow()

    /** **New folder** in the folder [place], or on the [FIRST_LEVEL]. A second press opens no other dialog. */
    fun openNew(place: String) {
        dialog.compareAndSet(null, NameScreen(item = null, place = place, name = ""))
    }

    /** **Rename** of [item], as the screen shows it. */
    fun openRename(item: DriveItem) {
        dialog.compareAndSet(null, NameScreen(item, item.place, item.name))
    }

    /** The user typed in **Name**. What was wrong with the name before says nothing of this one. */
    fun onNameChange(typed: String) = dialog.update { open ->
        if (open == null || open.isSaving) return@update open
        val name = NameText.oneLine(typed)
        open.copy(name = name, problem = if (open.problem?.isAboutTheName == true) problemOf(name) else open.problem)
    }

    /** **Save**. With a wrong name, or if the write is refused, the dialog stays and says why. */
    fun save() {
        val open = dialog.value?.takeUnless { it.isSaving } ?: return
        val problem = problemOf(open.name)
        val next = if (problem == null) open.copy(problem = null, isSaving = true) else open.copy(problem = problem)
        if (!dialog.compareAndSet(open, next) || !next.isSaving) return
        writes.launch(work) {
            val answer = write(open, NameText.toStore(open.name))
            dialog.value = answer.problem?.let { open.copy(problem = it) }
            if (answer == Answer.IS_GONE) onGone()
        }
    }

    /** What the write said. Without a [problem] the dialog closes. */
    private enum class Answer(val problem: NameProblem?) {
        SAVED(null),
        IS_GONE(null),
        TAKEN(NameProblem.TAKEN),
        TOO_MANY(NameProblem.TOO_MANY),
        TOO_DEEP(NameProblem.TOO_DEEP),
        REFUSED(NameProblem.NOT_SAVED),
    }

    private suspend fun write(open: NameScreen, name: String): Answer = try {
        when (if (open.item == null) repository.addFolder(open.place, name) else repository.rename(open.item.id, name)) {
            NameSaved.DONE -> Answer.SAVED
            NameSaved.TAKEN -> Answer.TAKEN
            NameSaved.TOO_MANY -> Answer.TOO_MANY
            NameSaved.TOO_DEEP -> Answer.TOO_DEEP
            NameSaved.IS_GONE -> Answer.IS_GONE
        }
    } catch (_: SQLException) {
        Answer.REFUSED
    }

    /** **Cancel**, Back or a tap outside: the dialog closes, and nothing is written. While Save writes, the answer of the write decides. */
    fun cancel() = dialog.update { open -> open?.takeIf { it.isSaving } }

    private fun problemOf(name: String): NameProblem? = when (FileNames.problemOf(name)) {
        FileNameProblem.EMPTY -> NameProblem.EMPTY
        FileNameProblem.TOO_LONG -> NameProblem.TOO_LONG
        FileNameProblem.SLASH -> NameProblem.SLASH
        FileNameProblem.DOTS -> NameProblem.DOTS
        null -> null
    }
}

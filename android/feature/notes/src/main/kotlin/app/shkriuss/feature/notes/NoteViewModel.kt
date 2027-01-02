package app.shkriuss.feature.notes

import android.database.SQLException
import android.os.SystemClock
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.shkriuss.core.data.readEach
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** One file row of a note: the file, and its state once it is known (docs/apps/notes/spec.md, "A note", point 4). */
data class FileRowState(val file: NoteFile, val state: FileState?)

/** Why a change to a field was refused: the words under it until the next change. */
enum class FieldProblem {
    /** "A title has at most 200 characters." */
    TITLE_TOO_LONG,

    /** "A note has at most 100,000 characters." */
    TEXT_TOO_LONG,
}

/** What an open note shows (docs/apps/notes/spec.md, "A note"). */
data class NoteState(
    /** True until the note is read. */
    val loading: Boolean = true,
    /** True while the last read of the note itself failed. */
    val noteFailed: Boolean = false,
    /** True while the last read of its files, or of the state of one, failed. */
    val filesFailed: Boolean = false,
    /** The title as typed. Spaces at both ends go when it is saved. */
    val title: String = "",
    /** The text and its selection. */
    val body: TextEdit = TextEdit("", 0),
    /** The words under the field whose change was refused, until the next change. */
    val problem: FieldProblem? = null,
    /** True for the line above the title: "Could not save the note. Notes tries again." */
    val saveFailed: Boolean = false,
    /** True if the note is pinned: the menu offers **Unpin**. */
    val pinned: Boolean = false,
    /** True once the note is stored. A new note is not until it has a title, a text or a file: until then **Pin** is turned off. */
    val stored: Boolean = false,
    /** The shown files, oldest first. */
    val files: List<FileRowState> = emptyList(),
    /** True once the files were read: before, an image view that is not among [files] may only not be read yet. */
    val filesLoaded: Boolean = false,
    /** The files that wait to be added to this note or are being added. */
    val adding: List<AddingFile> = emptyList(),
    /** True while **Save a copy** writes: the dialog "Saving a copy". The fraction, or null before it starts. */
    val copying: Float? = null,
    /** True for the question "This note is not saved", with **Try again** and **Discard changes**. */
    val askUnsaved: Boolean = false,
    /** True once the note closed: the screen goes back to the list. */
    val closed: Boolean = false,
) {
    /**
     * True while the database cannot be read: `ShkErrorState`, "Could not
     * open your notes." What is typed stays, and the database is read
     * again until that works. The note and its files are read apart, and a
     * read of one that works says nothing about the other.
     */
    val failed: Boolean
        get() = noteFailed || filesFailed
}

/**
 * A change to [text] that was refused, and the text it was made on. The
 * keyboard goes on with [text] until the field shows the next frame.
 */
private class Refused(val text: String, val madeOn: String?)

/** What a change made on [madeOn] was made on in truth: a text that was refused was never in the note, so what came before it. */
private fun Refused?.baseOf(madeOn: String?): String? = if (this != null && madeOn == text) this.madeOn else madeOn

/**
 * One open note: its title and text, saved by themselves, its formatting,
 * its files, **Pin**, **Delete note** and closing (docs/apps/notes/spec.md,
 * "A note", "Saving", "Formatting" and "Files"). [noteId] is a stored note,
 * or the reserved `id` of a new one (`NotesRepository.reserveNoteId`).
 *
 * Notes saves one second after the last change, at least every 10 seconds
 * while changes go on without a pause, and when the note closes or Notes
 * leaves the screen or locks ([saveNow]). [wait] and [elapsed] are the
 * pause and the clock of those times, which tests control. [work] runs
 * the reads and writes. [lasting] is a scope that outlives the screen,
 * the one of `NotesServices`: the save when Notes leaves the screen, the
 * one when the screen goes, and every pressed change run there, so that
 * the end of this ViewModel never cuts them off. [fileKeysUsable] is true
 * while Notes is on the screen and the gate of the app lock is open: the
 * states of the files are read only then, and read again each time it
 * turns true, because reading one loads the file keys, and nothing new may
 * load them while Notes is locked or away from the screen. When it turns
 * false, a read of the states that runs stops after the file it reads.
 *
 * Sync can write a new version of the note while it is open. With
 * nothing typed waiting to be saved, the note shows it at once; with
 * something typed, the screen keeps it, and its save wins. Only a version
 * newer than every one this note wrote or showed counts, by its change
 * number (docs/apps/notes/spec.md, "Sync", an open note). A save while
 * the note stays open pokes nothing at once: [poke] tells the Sync app
 * once it closes, or Notes leaves the screen, and 15 minutes after the
 * first save that wrote since the last poke, if the note is still open
 * then (spec, "Sync", pokes).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class NoteViewModel(
    private val repository: NotesRepository,
    private val adds: FileAdds,
    private val reader: FileReader,
    private val snackbars: NotesSnackbars,
    /** The note that is open. */
    val noteId: String,
    private val lasting: CoroutineScope,
    private val work: CoroutineContext = Dispatchers.IO,
    private val wait: suspend (Long) -> Unit = { delay(it) },
    private val fileKeysUsable: Flow<Boolean> = flowOf(true),
    private val poke: () -> Unit = {},
    /** Waits the 15 minutes between a save that wrote and the poke of a note that stays open. Tests end it by hand. */
    private val pokeWait: suspend (Long) -> Unit = { delay(it) },
    private val elapsed: () -> Long = SystemClock::elapsedRealtime,
) : ViewModel() {
    private val shown = MutableStateFlow(NoteState())

    /** What the note shows now. */
    val state: StateFlow<NoteState> = shown.asStateFlow()

    /** One save at a time. A close waits for the save that runs. */
    private val saving = Mutex()
    private var saveTimer: Job? = null

    /** When the first change since the last save was made, by [elapsed], or null when everything is saved. */
    @Volatile
    private var firstUnsaved: Long? = null

    /** Counts the changes, so that a save knows whether one came while it wrote. Changes come on the main thread. */
    @Volatile
    private var changes = 0L

    /** The count of [changes] that the last save, or **Discard changes**, took in. */
    @Volatile
    private var savedThrough = 0L

    /** Asks for the states of the files again, as after a screen of `core/security`. */
    private val checkAgain = MutableStateFlow(0)

    /** True once the note was stored: a later read that finds it deleted closes it. */
    @Volatile
    private var wasStored = false

    /** The highest change number of the note that this screen read, showed or wrote. An older version never shows. */
    private val known = AtomicLong(0)

    /** True once a save wrote since the last poke. */
    private val wroteSincePoke = AtomicBoolean(false)

    /** The poke that waits while the note stays open, after a save that wrote, under [pokeLock]. */
    private var pokeTimer: Job? = null
    private val pokeLock = Any()

    /** Held by each change typed and by [follow], so that nothing typed comes between its look and its change. */
    private val edits = Any()

    /**
     * The newest version that came while something typed waited to be
     * saved, under [edits]. Once the save is done, it shows if it is newer
     * than what the save wrote: so a version that came between the save's
     * write and the end of its count is not lost.
     */
    private var deferred: Note? = null

    @Volatile
    private var closing = false

    /** The last change of the title, and of the text, if it was refused. Changes come on the main thread. */
    private var refusedTitle: Refused? = null
    private var refusedBody: Refused? = null

    init {
        viewModelScope.launch(work) { read() }
        viewModelScope.launch(work) { watchFiles() }
        viewModelScope.launch(work) {
            adds.adding.collect { all -> shown.update { it.copy(adding = all.filter { file -> file.noteId == noteId }) } }
        }
    }

    private suspend fun read() {
        // Not while the note, closed, is looked at again for being empty, and no such look after.
        snackbars.opening(noteId)
        var opened = false
        repository.note(noteId).collect { read ->
            // A read that fails: the screen shows that it cannot open the notes, not an old state. The next one that works goes on.
            val note = read.getOrElse {
                shown.update { it.copy(loading = false, noteFailed = true) }
                return@collect
            }
            if (opened) changedTo(note) else open(note)
            opened = true
            shown.update { it.copy(noteFailed = false) }
        }
    }

    /** The first read that worked gave [stored], or null for a note that is not stored: a new one opens empty, and one that is gone closes. */
    private fun open(stored: Note?) {
        if (stored == null && !repository.isNewNote(noteId)) {
            shown.update { it.copy(loading = false, closed = true) }
            return
        }
        wasStored = stored != null
        stored?.let { saw(it.changeNumber) }
        shown.update {
            it.copy(
                loading = false,
                title = stored?.title.orEmpty(),
                body = TextEdit(stored?.body.orEmpty(), 0),
                pinned = stored?.pinned == true,
                stored = stored != null,
            )
        }
    }

    /** A later read gave [note]. A restore, or sync, can delete the note while it is open: it closes. Pin follows the stored note. */
    private fun changedTo(note: Note?) {
        if (note != null) {
            wasStored = true
            follow(note)
            shown.update { it.copy(pinned = note.pinned, stored = true) }
        } else if (wasStored && !closing) {
            cancelTimer()
            shown.update { it.copy(closed = true) }
        }
    }

    /** The note's version [changeNumber] was read, shown or written here. */
    private fun saw(changeNumber: Long) {
        known.accumulateAndGet(changeNumber) { a, b -> maxOf(a, b) }
    }

    /**
     * A version of the note that the database gives: if it is newer than
     * every one this screen read, showed or wrote, and nothing typed waits
     * to be saved, the note shows its title and text. The cursor keeps its
     * place, or goes to the end of a shorter text, and never into the
     * middle of a character ([NoteText.place]). While something typed
     * waits, the version is kept for the end of the save ([afterSave]).
     */
    internal fun follow(note: Note) {
        synchronized(edits) {
            if (note.changeNumber <= known.get() || closing) return
            // Something typed waits, or a save writes it: its save wins, unless this version is newer than what it writes.
            if (changes != savedThrough) {
                if (note.changeNumber > (deferred?.changeNumber ?: 0)) deferred = note
                return
            }
            saw(note.changeNumber)
            val now = shown.value
            if (note.title == NoteText.savedTitle(now.title) && note.body == now.body.text) return
            val cursor = NoteText.place(note.body, now.body.start)
            shown.update { it.copy(title = note.title, body = TextEdit(note.body, cursor), problem = null) }
        }
    }

    private suspend fun watchFiles() {
        // Each time the keys may be used again, the states are read again: read while locked, every file would seem unusable.
        // Once they may not, a read that runs stops after the file it reads: the null cancels it, and no read of another file starts.
        val stored = repository.filesOf(noteId)
        combine(stored, checkAgain, fileKeysUsable, reader.streamsMovedIn) { files, _, usable, _ -> files.takeIf { usable } }
            .flatMapLatest { files -> files?.let(::rowsOf) ?: emptyFlow() }
            .collect { read ->
                read.fold(
                    { rows -> shown.update { it.copy(files = rows, filesLoaded = true, filesFailed = false) } },
                    // The files cannot be read: the note shows "Could not open your notes." rather than no files.
                    { shown.update { it.copy(filesFailed = true) } },
                )
            }
    }

    /** The rows of [files], or the failure of the read that did not give them. The states are read until each is known. */
    private fun rowsOf(files: Result<List<NoteFile>>): Flow<Result<List<FileRowState>>> = files.fold(
        { stored -> flowOf(stored).readEach(::readStates) },
        { flowOf(Result.failure(it)) },
    )

    /**
     * The state of each of [files]. The flow that started this read may not
     * have heard yet that the gate closed, for example when a stream that
     * sync moved in reached it first. So before each file the read waits
     * until the gate is open, by its present value: no read starts while it
     * is closed. When the flow hears that it closed, its null ends the wait.
     * If the gate opens again before the flow heard it close, the flow
     * sends nothing new, so the read goes on then, and the rows come right.
     */
    private suspend fun readStates(files: List<NoteFile>): List<FileRowState> {
        val rows = ArrayList<FileRowState>(files.size)
        for (file in files) {
            fileKeysUsable.first { it }
            rows += FileRowState(file, reader.stateOf(file))
        }
        return rows
    }

    /** Reads the state of each file again, as when Notes comes back from a screen of `core/security`. */
    fun checkFilesAgain() {
        checkAgain.update { it + 1 }
    }

    /**
     * The title field changed to [typed]. A change past 200 characters is
     * refused, and the field keeps what it had. So is a change once the
     * note began to close: its last save has taken in what it shows.
     * [madeOn] is the text that the change was made on, as in
     * [onBodyChange].
     */
    fun onTitleChange(typed: String, madeOn: String? = null) {
        val base = refusedTitle.baseOf(madeOn)
        refusedTitle = null
        if (typed == base) return
        synchronized(edits) {
            if (closing) return
            val kept = NoteText.title(typed)
            if (NoteText.length(kept) > NoteLimits.MOST_TITLE) {
                refusedTitle = Refused(typed, base)
                shown.update { it.copy(problem = FieldProblem.TITLE_TOO_LONG) }
                return
            }
            if (kept == shown.value.title) return
            shown.update { it.copy(title = kept, problem = null) }
            changed()
        }
    }

    /**
     * The text field changed to [edit]. Line breaks are kept as `\n` and
     * control characters other than tab go. Enter at the end of an item
     * starts the next one. A change past 100,000 characters is refused.
     *
     * [madeOn] is the text that the field or the keyboard made the change
     * on. When [edit] holds that same text, only the cursor or the
     * selection moved: it moves on the text the note holds now, which a
     * version from sync, or Enter in a list, may have replaced before the
     * field showed it, and nothing is saved. So a cursor move never brings
     * back a text that sync replaced (docs/apps/notes/spec.md, "Sync", an
     * open note). The text that the field showed would not do: a letter
     * that is typed and deleted before the next frame brings it back too,
     * and that is no cursor move. A text that was refused was never in the
     * note: a letter that is refused and deleted again changes nothing.
     */
    fun onBodyChange(edit: TextEdit, madeOn: String? = null) {
        // Enter can be refused for the mark it would add. The same text without it fits, and once the note holds it, it is not refused.
        val base = if (madeOn == shown.value.body.text) madeOn else refusedBody.baseOf(madeOn)
        if (edit.text == madeOn || edit.text == base) {
            moveSelection(edit.start, edit.end)
            return
        }
        val cleaned = TextEdit(
            NoteText.body(edit.text),
            NoteText.body(edit.text.substring(0, edit.start.coerceIn(0, edit.text.length))).length,
            NoteText.body(edit.text.substring(0, edit.end.coerceIn(0, edit.text.length))).length,
        )
        val before = shown.value.body
        val taken = take(NoteFormatting.afterEnter(before, cleaned) ?: cleaned)
        refusedBody = if (taken) null else Refused(edit.text, base)
    }

    /** **Heading** on the bar. */
    fun heading() = apply(NoteFormatting.toggleLineMark(shown.value.body, LineKind.HEADING))

    /** **Bulleted list** on the bar. */
    fun bullets() = apply(NoteFormatting.toggleLineMark(shown.value.body, LineKind.BULLET))

    /** **Numbered list** on the bar. */
    fun numbers() = apply(NoteFormatting.toggleNumbers(shown.value.body))

    /** **Checklist** on the bar. */
    fun checklist() = apply(NoteFormatting.toggleChecklist(shown.value.body))

    /** **Bold** on the bar. */
    fun bold() = apply(NoteFormatting.toggleInline(shown.value.body, "**"))

    /** **Italic** on the bar. */
    fun italic() = apply(NoteFormatting.toggleInline(shown.value.body, "*"))

    /** A tap on the box of a checklist item that starts at [boxStart]: it is ticked or opened again. The cursor does not move. */
    fun toggleBox(boxStart: Int) {
        val body = shown.value.body
        apply(body.copy(text = NoteFormatting.toggleBox(body.text, boxStart)))
    }

    /** Only the cursor or the selection moved, to [start] and [end], on the text the note holds now. Nothing is saved. */
    private fun moveSelection(start: Int, end: Int) {
        synchronized(edits) {
            if (closing) return
            shown.update {
                val text = it.body.text
                // The places come from the text that the field drew, which can hold other characters there.
                it.copy(body = TextEdit(text, NoteText.place(text, start), NoteText.place(text, end)))
            }
        }
    }

    private fun apply(edit: TextEdit) {
        take(edit)
    }

    /** The note's text and selection become [edit]. False if it is refused, because it is too long. */
    private fun take(edit: TextEdit): Boolean {
        synchronized(edits) {
            // The note began to close, and its last save has taken in what it shows: a later change would be lost.
            if (closing) return true
            if (NoteText.length(edit.text) > NoteLimits.MOST_BODY) {
                shown.update { it.copy(problem = FieldProblem.TEXT_TOO_LONG) }
                return false
            }
            val textChanged = edit.text != shown.value.body.text
            shown.update { it.copy(body = edit, problem = if (textChanged) null else it.problem) }
            if (textChanged) changed()
            return true
        }
    }

    /** A change to save: one second after the last change, and at least 10 seconds after the first one since the last save. */
    private fun changed() {
        changes++
        val now = elapsed()
        val first = firstUnsaved ?: now.also { firstUnsaved = it }
        val pause = minOf(PAUSE_MILLIS, MOST_UNSAVED_MILLIS - (now - first)).coerceAtLeast(0)
        saveTimer?.cancel()
        saveTimer = viewModelScope.launch(work) {
            wait(pause)
            saveNow()
        }
    }

    private fun cancelTimer() {
        saveTimer?.cancel()
        saveTimer = null
    }

    /**
     * Saves what is typed now, in one transaction, if anything changed
     * since the last save. A save that the database refuses changes
     * nothing: the line "Could not save the note" shows, and Notes tries
     * again at the next change. True if everything is saved. Notes calls
     * it when the note closes, another note opens, or Notes leaves the
     * screen or locks.
     */
    suspend fun saveNow(): Boolean = saving.withLock {
        val counted = changes
        if (counted == savedThrough) return@withLock true
        val now = shown.value
        val saved = try {
            repository.save(noteId, NoteText.savedTitle(now.title), now.body.text, ::saw)
        } catch (_: SQLException) {
            shown.update { it.copy(saveFailed = true) }
            return@withLock false
        }
        if (saved == Saved.WRITTEN) {
            wasStored = true
            wroteSincePoke.set(true)
            pokeLater()
        }
        savedThrough = counted
        if (changes == counted) firstUnsaved = null
        afterSave()
        shown.update { it.copy(saveFailed = false) }
        if (saved == Saved.GONE && !closing) shown.update { it.copy(closed = true) }
        true
    }

    /** A version that came while the save ran shows now, if it is newer than what the save wrote and nothing else waits. */
    private fun afterSave() {
        synchronized(edits) {
            val waiting = deferred ?: return
            deferred = null
            follow(waiting)
        }
    }

    /** Notes leaves the screen or locks: what is typed is saved, also if the screen goes meanwhile. Then the Sync app is poked, if a save wrote. */
    fun leftScreen() {
        cancelTimer()
        lasting.launch(work) {
            saveNow()
            pokeIfWritten()
        }
    }

    /** Pokes the Sync app once for the saves that wrote since the last poke. */
    private fun pokeIfWritten() {
        if (wroteSincePoke.getAndSet(false)) poke()
    }

    /**
     * After a save that wrote: unless a poke waits already, the Sync app
     * is poked 15 minutes later for what the saves wrote by then, if the
     * note did not close or leave the screen first. So a note left open
     * goes to other phones at most 15 minutes after an edit, and typing
     * pokes at most once every 15 minutes.
     */
    private fun pokeLater() {
        synchronized(pokeLock) {
            if (pokeTimer != null) return
            pokeTimer = viewModelScope.launch(work) {
                pokeWait(POKE_OPEN_NOTE_MILLIS)
                // The timer is gone before it pokes: a save that notes its write from now on starts the next one.
                synchronized(pokeLock) { pokeTimer = null }
                pokeIfWritten()
            }
        }
    }

    /**
     * Back, another note, or the destination changes: the note closes
     * after its save. If the save fails, the question "This note is not
     * saved" asks first. A note that is empty then, with no file and no
     * file being added to it, and to which no file was ever added, is
     * deleted and wiped, with no snackbar.
     */
    fun close() {
        if (closing || shown.value.closed) return
        // From here no change is taken, so the save holds all that the note shows when it closes.
        closing = true
        cancelTimer()
        viewModelScope.launch(work) {
            if (saveAll()) {
                finishClosing()
            } else {
                closing = false
                shown.update { it.copy(askUnsaved = true) }
            }
        }
    }

    /** Saves until nothing typed is left unsaved, also a change that came while a save wrote. False if a save failed. */
    private suspend fun saveAll(): Boolean {
        while (true) {
            if (!saveNow()) return false
            if (changes == savedThrough) return true
        }
    }

    /**
     * The screen went without closing the note: what is typed and not
     * saved yet is saved. Then a new note is given up once no add can make
     * it any more; one that the save made stays.
     */
    override fun onCleared() {
        cancelTimer()
        lasting.launch(work) {
            saveAll()
            pokeIfWritten()
            if (repository.isNewNote(noteId)) adds.giveUpNewNoteAfterAdds(noteId)
        }
    }

    /** **Try again** in "This note is not saved". */
    fun tryAgain() {
        shown.update { it.copy(askUnsaved = false) }
        close()
    }

    /**
     * The question "This note is not saved" was dismissed, by Back or a tap
     * beside it: the note stays open with what is typed, and Notes tries to
     * save again at the next change.
     */
    fun keepEditing() {
        shown.update { it.copy(askUnsaved = false) }
    }

    /** **Discard changes** in "This note is not saved": the note closes with what was saved last. */
    fun discard() {
        closing = true
        shown.update { it.copy(askUnsaved = false) }
        savedThrough = changes
        firstUnsaved = null
        viewModelScope.launch(work) { finishClosing() }
    }

    private suspend fun finishClosing() {
        closing = true
        // Written down before anything is looked at, so that an Undo or an add that ends meanwhile looks at the note again:
        // a removed file whose Undo is open keeps an empty note, and so do files still being added to it.
        snackbars.closedKept(noteId)
        val stillAdding = adds.isAddingTo(noteId)
        try {
            when {
                // The adds decide: their first file makes or keeps the note; once the last one ends, a new note no add made is
                // given up, and a stored note that is empty then is deleted.
                stillAdding -> if (repository.isNewNote(noteId)) adds.giveUpNewNoteAfterAdds(noteId)
                repository.findNote(noteId) == null -> repository.giveUpNewNote(noteId)
                else -> if (repository.deleteIfEmpty(noteId)) snackbars.forget(noteId)
            }
        } catch (_: SQLException) {
            // The empty note stays. It shows as "Empty note" in the list.
        }
        pokeIfWritten()
        shown.update { it.copy(closed = true) }
    }

    /**
     * **Pin** or **Unpin**: the press carries the state it showed. What is
     * typed is saved first, so a new note is made. It runs in [lasting], as
     * [delete] does.
     */
    fun setPinned(shownPinned: Boolean) {
        lasting.launch(work) {
            if (!saveNow()) return@launch
            try {
                repository.setPinned(noteId, shownPinned)
            } catch (_: SQLException) {
                snackbars.show(NotesMessage.CouldNotChange)
            }
        }
    }

    /**
     * **Delete note**: what is typed is saved first, so that **Undo**
     * brings it back; if that save fails, nothing is deleted. The note
     * closes, with "Note deleted" and **Undo**. A new note that is not made
     * yet is given up. Pressed twice, it deletes once. It runs in [lasting],
     * so a delete that waits for its turn goes on when this screen goes.
     */
    fun delete() {
        if (closing || shown.value.closed) return
        closing = true
        cancelTimer()
        // Read where the press arrives: a leave while the save or the delete waits for other work ends its Undo.
        val pressed = snackbars.leaveCount()
        lasting.launch(work) {
            if (!saveAll()) {
                // What is typed is not saved: the note stays open with it, and its line says so (spec, "A write fails").
                closing = false
                snackbars.show(NotesMessage.CouldNotChange)
                return@launch
            }
            try {
                val deleted = snackbars.offer(pressed, deleting = noteId) { repository.deleteNote(noteId)?.let(NotesMessage::NoteDeleted) }
                if (deleted == null) repository.giveUpNewNote(noteId)
                shown.update { it.copy(closed = true) }
            } catch (_: SQLException) {
                closing = false
                snackbars.show(NotesMessage.CouldNotChange)
            }
        }
    }

    /** The picker gave [picked] for **Add a file**. They are added after every file picked before, when Notes may make their keys. */
    fun addFiles(picked: List<PickedFile>, notTried: Int = 0) {
        adds.add(noteId, picked, notTried)
    }

    /**
     * **Remove** on [file]: "File removed", with **Undo**. Pressed twice, it
     * removes once. It runs in [lasting], so a remove that waits for its
     * turn goes on when the destination changes and this screen goes: its
     * Undo then ends at once (docs/apps/notes/spec.md, "Files").
     */
    fun removeFile(file: NoteFile) {
        // Read where the press arrives: a leave while the remove waits for other work ends its Undo.
        val pressed = snackbars.leaveCount()
        lasting.launch(work) {
            try {
                snackbars.offer(pressed) { repository.removeFile(file.id)?.let(NotesMessage::FileRemoved) }
            } catch (_: SQLException) {
                snackbars.show(NotesMessage.CouldNotChange)
            }
        }
    }

    /**
     * **Save a copy** of the file [fileId] into [target], once the picker
     * answers, also after Android stopped Notes while the picker was open
     * and before the files are read again. The dialog "Saving a copy"
     * shows at once, before the file is looked up, so no second copy
     * starts meanwhile. A file that is gone by then gets no copy, and the
     * document stays ([refuse]).
     */
    fun saveCopyOf(fileId: String, target: CopyTarget) {
        if (!startCopy(target)) return
        viewModelScope.launch(work) {
            val file = try {
                repository.filesOf(noteId).first().getOrThrow().firstOrNull { it.id == fileId }
            } catch (_: SQLException) {
                null
            }
            if (file != null) {
                copy(file, target)
            } else {
                shown.update { it.copy(copying = null) }
                refuse(target)
            }
        }
    }

    /** **Save a copy** of [file] into [target], under the dialog "Saving a copy". One copy at a time. */
    fun saveCopy(file: NoteFile, target: CopyTarget) {
        if (!startCopy(target)) return
        viewModelScope.launch(work) { copy(file, target) }
    }

    /**
     * Shows "Saving a copy" for [target] and gives true. While another copy
     * is saved, gives false and refuses [target], so that the user hears
     * of its document: one copy at a time.
     */
    private fun startCopy(target: CopyTarget): Boolean {
        var started = false
        shown.update {
            started = it.copying == null
            if (started) it.copy(copying = 0f) else it
        }
        if (!started) viewModelScope.launch(work) { refuse(target) }
        return started
    }

    private suspend fun copy(file: NoteFile, target: CopyTarget) {
        val result = reader.saveCopy(file, target) { written ->
            val fraction = if (file.size == 0L) 1f else written.toFloat() / file.size
            shown.update { it.copy(copying = fraction.coerceIn(0f, 1f)) }
        }
        shown.update { it.copy(copying = null) }
        if (result == CopyResult.BUSY) refuse(target) else snackbars.show(NotesMessage.Copy(result))
        if (result == CopyResult.DAMAGED || result == CopyResult.DAMAGED_PART_LEFT) checkFilesAgain()
    }

    /**
     * No copy goes into [target], and Notes never deletes its document
     * ([CopyTarget]). One whose provider does not say it is empty, as a
     * file the user chose to replace, stays as it was: "Could not save the
     * copy." An empty one stays too, and the message asks the user to
     * delete it there.
     */
    private suspend fun refuse(target: CopyTarget) {
        val asItWas = target.keptAsItWas(opened = false)
        snackbars.show(NotesMessage.Copy(if (asItWas) CopyResult.FAILED else CopyResult.FAILED_PART_LEFT))
    }

    private companion object {
        /** A save comes this long after the last change. */
        const val PAUSE_MILLIS = 1_000L

        /** And at the latest this long after the first change since the last save. */
        const val MOST_UNSAVED_MILLIS = 10_000L

        /** A note that stays open pokes the Sync app this long after a save that wrote: 15 minutes, as Sync's own runs. */
        const val POKE_OPEN_NOTE_MILLIS = 900_000L
    }
}

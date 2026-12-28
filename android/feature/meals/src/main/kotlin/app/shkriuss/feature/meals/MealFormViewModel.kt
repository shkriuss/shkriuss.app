package app.shkriuss.feature.meals

import android.database.SQLException
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.shkriuss.core.data.TRY_AGAIN_MILLIS
import app.shkriuss.core.photos.CapturedPhoto
import app.shkriuss.core.photos.PhotoAdded
import app.shkriuss.core.photos.PhotoAdds
import app.shkriuss.core.photos.PhotoCamera
import app.shkriuss.core.photos.PhotoForm
import app.shkriuss.core.photos.PhotoProblem
import app.shkriuss.core.photos.PhotoSource
import app.shkriuss.core.photos.files.CopyResult
import app.shkriuss.core.photos.files.CopyTarget
import app.shkriuss.core.photos.files.FileState
import app.shkriuss.core.photos.files.NewFile
import app.shkriuss.core.photos.files.StreamReader
import app.shkriuss.core.photos.files.keptAsItWas
import java.io.IOException
import java.time.LocalDate
import java.util.Locale
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.withContext

/** What a form opened with: the start of a new meal, or the stored meal. A Save compares with it (docs/apps/meals/spec.md, "The meal form", rule 4). */
data class MealFormValues(
    /** The kind. */
    val kind: MealKind,
    /** What you ate, as stored. */
    val name: String,
    /** The day and time. */
    val dayTime: DayTime,
    /** The note, as stored. */
    val note: String,
)

/**
 * The meal form, "New meal" ([mealId] null) or "Edit meal"
 * (docs/apps/meals/spec.md, "The meal form"). It keeps what the user
 * typed while the phone is turned, and while Android stops Meals in the
 * background, but for its new photos.
 */
data class MealForm(
    /** The meal being edited, or null for a new one. */
    val mealId: String?,
    /** The chosen kind. */
    val kind: MealKind,
    /** The field **What you ate**, as typed. */
    val name: String,
    /** The date. */
    val day: LocalDate,
    /** The time, in minutes after midnight. */
    val minuteOfDay: Int,
    /** The field **Note**, as typed. */
    val note: String,
    /** What the form opened with. */
    val start: MealFormValues,
    /** The stored photos removed in the form. Save marks them deleted. */
    val removed: Set<String> = emptySet(),
    /** The photos made in the form, in the order they were made. Save writes their records. */
    val newPhotos: List<NewFile> = emptyList(),
    /** After a Save with a name that is too long: "A name has at most 100 characters." */
    val nameProblem: TextProblem? = null,
    /** After a Save with a note that is too long: "A note has at most 500 characters." */
    val noteProblem: TextProblem? = null,
    /** After a Save with a changed date and time later than the current minute: "That time has not come yet." */
    val timeLater: Boolean = false,
    /** Counts the Saves refused for a wrong field. At each one the screen shows the first wrong field, which may be out of sight. */
    val refusals: Int = 0,
    /** After a Save that the database refused: "Could not save the meal. Try again.", above the buttons. */
    val saveFailed: Boolean = false,
    /** True while Save writes. Another Save does nothing then, and the form takes no change. */
    val saving: Boolean = false,
    /** "Meals was stopped, so the new photos were not kept. Add them again.": Android stopped Meals while the form held new photos. */
    val photosLost: Boolean = false,
    /** Which opening of a form this is, counted from 1: two forms with the same values are not the same form. */
    val opening: Int = 0,
    /** The `id` of a record that Save makes now, the new meal or a new photo, or null: once it is stored, the Save was written. */
    val makes: String? = null,
) {
    /** True for "Edit meal", which also offers **Delete**. */
    val isEdit: Boolean
        get() = mealId != null

    /** The date and the time, as one. */
    val dayTime: DayTime
        get() = DayTime(day, minuteOfDay)
}

/** One square of **Photos**: a stored photo, or a new one, with its state once it is read. */
data class FormPhoto(
    /** Its `id`. */
    val id: String,
    /** The JPEG's length in bytes. */
    val size: Long,
    /** True for a new photo of the form. */
    val isNew: Boolean,
    /** Whether it can be opened, or null while that is read: it shows no image then. */
    val state: FileState?,
)

/** What the form shows. */
data class MealFormScreen(
    /** The form, while it is open. */
    val form: MealForm? = null,
    /** The photos it shows: the stored ones in photo order, without those removed, then its new photos in the order they were made. */
    val photos: List<FormPhoto> = emptyList(),
    /** True while a photo is being made, or the camera or the picker is open: **Take a photo**, **Choose photos** and Save are off. */
    val adding: Boolean = false,
    /** True while a photo is being made: a square with a progress circle, and "Adding a photo" under the buttons. */
    val making: Boolean = false,
    /** How many more photos the meal takes, a photo being made counted. The picker asks for at most that many. */
    val freePlaces: Int = 0,
    /** The index in [photos] of the photo the photo view shows, or null. "Photo 2 of 3". */
    val viewing: Int? = null,
    /** True while **Save a copy** writes: one copy at a time. */
    val copying: Boolean = false,
    /** True while "Discard your changes?" asks. */
    val askDiscard: Boolean = false,
    /** True if the database could not be read: "Could not open your meals." The form keeps what was typed. */
    val failed: Boolean = false,
    /** Today, the last day the date picker offers, also when the day changes while it is open. */
    val today: LocalDate = MealDays.FIRST,
    /** Counts the forms opened. The screen starts each form afresh by it. */
    val opening: Int = 0,
) {
    /** True while **Take a photo** and **Choose photos** may be pressed. */
    val canAddPhotos: Boolean
        get() = form != null && !form.saving && !adding && freePlaces > 0
}

/**
 * The ViewModel of the meal form, a bottom sheet at every width, which
 * Today and a day open: a new meal from **Add a meal**, an existing one
 * from a tap on its row (docs/apps/meals/spec.md, "The meal form"). It
 * checks the form as the spec says, writes through [repository], makes
 * photos one at a time through [adds], and shows its snackbars in
 * [snackbars].
 *
 * New photos belong to the form until its Save writes them: **Cancel**,
 * **Discard**, **Delete**, a meal deleted elsewhere and a photo's
 * **Remove** drop them, and their streams go at once. A photo that is
 * made after its form closed is dropped too, and until it is made no
 * other photo is added, since the camera's file is one. The photo adds, the drops
 * and the saves run in [lasting], the scope of `MealsServices`, so that
 * the end of this ViewModel never cuts them off. [afterClose] runs after
 * each form closed: the move of the file keys goes on then.
 *
 * The form, but not its new photos, is kept in [saved]. A form that
 * Android brings back after it stopped Meals says that its new photos
 * were not kept ([MealForm.photosLost]). A form whose Save was writing
 * then comes back only if that Save was not written: saving it again would
 * add its meal or its photos twice ([MealForm.makes]).
 *
 * [fileKeysUsable] is true while Meals is on the screen and its gate is
 * open: the states of the photos are read only then, as in Notes.
 *
 * [camera] holds the capture file, and says when this run waits for the
 * camera: from **Take a photo** until the camera returns, cannot start,
 * or the form closes. The camera provider opens the capture file only
 * then.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MealFormViewModel(
    private val repository: MealsRepository,
    private val adds: PhotoAdds,
    private val camera: PhotoCamera,
    private val reader: StreamReader,
    private val snackbars: MealsSnackbars,
    private val today: MealsToday,
    private val saved: SavedStateHandle,
    private val lasting: CoroutineScope,
    private val work: CoroutineContext = EmptyCoroutineContext,
    private val fileKeysUsable: Flow<Boolean> = flowOf(true),
    private val afterClose: suspend () -> Unit = {},
) : ViewModel(), PhotoForm {
    private val form = MutableStateFlow<MealForm?>(null)
    private val opened = MutableStateFlow(0)
    private val flags = MutableStateFlow(Flags())

    /** What the form shows that is not a field. */
    private data class Flags(
        val choosing: Boolean = false,
        val cameraOpen: Boolean = false,
        val making: Boolean = false,
        /**
         * A form that closed still has work: a photo being made, or the
         * drop of what it held. Or the capture file of a camera that gave
         * no photo still has to go. No photo is added until it ends, since
         * the camera's file is one.
         */
        val draining: Boolean = false,
        val viewingId: String? = null,
        val copying: Boolean = false,
        val askDiscard: Boolean = false,
    )

    /** What the form reads: the open form, its photos and their states, and whether the last read of its meal failed. */
    private data class Reads(
        val open: MealForm?,
        val photos: List<FormPhoto>?,
        val states: Map<String, FileState>?,
        val mealUnread: Boolean,
    )

    /** A photo waiting to be made: [batch] is the pick it came in, [opening] the form it belongs to. */
    private class Waiting(val source: PhotoSource, val batch: Long, val opening: Int)

    /** Guards [queue], [batches], [running], [current], [dropping], [cleared], [addingFor] and each new opening. */
    private val lock = Any()
    private val queue = ArrayDeque<Waiting>()
    private var batches = 0L
    private var running = false

    /** The photo being made now, or null. */
    private var current: Waiting? = null

    /** How many closed forms are still dropping what they held, and cameras that gave no photo their capture file. */
    private var dropping = 0

    /** True once the ViewModel is cleared: a refused Save opens no form again. */
    private var cleared = false

    /** The form that opened the camera or the picker, by its opening: what returns adds to that form only. */
    @Volatile private var addingFor = -1

    /** Asks for the states of the photos again, as after a screen of `core/security`. */
    private val checkAgain = MutableStateFlow(0)

    /** True while the last read of the open meal failed: the form says so until a read works. */
    private val mealUnread = MutableStateFlow(false)

    /**
     * The stored photos of the open meal, in photo order, read again after
     * each write; null while they cannot be read, until a read works. Each
     * read is one for the whole form: with one of its own, the [states]
     * could miss a failure that the photos did not, and a photo would wait
     * for its state with no word of why.
     */
    private val stored: Flow<List<Photo>?> = form.map { it?.mealId }.distinctUntilChanged().flatMapLatest { id ->
        if (id == null) {
            flowOf(emptyList())
        } else {
            repository.photosOf(id).map { it.getOrNull() }
        }
    }.shareIn(viewModelScope + work, SharingStarted.Eagerly, replay = 1)

    private val shownPhotos: Flow<List<FormPhoto>?> = combine(stored, form) { photos, open ->
        if (photos == null) return@combine null
        val removed = open?.removed.orEmpty()
        photos.filter { it.id !in removed }.map { FormPhoto(it.id, it.size, isNew = false, state = null) } +
            open?.newPhotos.orEmpty().map { FormPhoto(it.id, it.size, isNew = true, state = null) }
    }

    /**
     * The state of each shown photo, read only while the keys may be used,
     * and again each time they may, and after each stream that sync or a
     * restore moved in. Null while the database cannot be read for it: the
     * form says so, and it is tried again every [TRY_AGAIN_MILLIS].
     */
    private val states: Flow<Map<String, FileState>?> =
        combine(
            shownPhotos.map { list -> list.orEmpty().map { it.id to it.size } }.distinctUntilChanged(),
            fileKeysUsable,
            checkAgain,
            reader.streamsMovedIn,
        ) { photos, usable, _, _ ->
            photos.takeIf { usable }
        }.transformLatest { photos ->
            while (true) {
                val read = try {
                    photos?.let { readStates(it) }.orEmpty()
                } catch (_: SQLException) {
                    null
                }
                emit(read)
                if (read != null) break
                delay(TRY_AGAIN_MILLIS)
            }
        }

    /** What the form shows. */
    val state: StateFlow<MealFormScreen> = combine(
        combine(form, shownPhotos, states, mealUnread) { open, photos, read, unread -> Reads(open, photos, read, unread) },
        flags,
        today.reading,
        opened,
    ) { (open, photos, read, unread), flag, clock, opening ->
        val shown = photos.orEmpty().map { it.copy(state = read?.get(it.id)) }
        val used = shown.size + if (flag.making) 1 else 0
        MealFormScreen(
            form = open,
            photos = shown,
            adding = flag.making || flag.cameraOpen || flag.choosing || flag.draining,
            making = flag.making,
            freePlaces = (MealLimits.MOST_PHOTOS_PER_MEAL - used).coerceAtLeast(0),
            viewing = flag.viewingId?.let { id -> shown.indexOfFirst { it.id == id }.takeIf { it >= 0 } },
            copying = flag.copying,
            askDiscard = flag.askDiscard,
            failed = photos == null || read == null || unread,
            today = clock.today,
            opening = opening,
        )
    }.stateIn(viewModelScope + work, SharingStarted.Eagerly, MealFormScreen())

    init {
        val kept = keptForm()
        val made = saved.get<String>(MAKES)
        if (kept != null && made == null) restore(kept)
        // A meal deleted anywhere closes a form open on it. A read that fails closes nothing: [state] shows it until a
        // read works. The last read is looked at again when the form changes: a form whose Save was writing when its
        // meal was deleted closes once the database refused that Save.
        viewModelScope.launch(work) {
            form.map { it?.mealId }.distinctUntilChanged().collectLatest { id ->
                mealUnread.value = false
                if (id != null) {
                    combine(repository.meal(id), form) { read, _ -> read }.collect { read ->
                        mealUnread.value = read.isFailure
                        if (read.isSuccess && read.getOrNull() == null) closeIfOpenOn(id)
                    }
                }
            }
        }
        // The form, but not its new photos, outlives a stop of Meals. On the main thread: Android reads the saved state there.
        viewModelScope.launch {
            // Until it is known whether the Save was written, [saved] stays as it is, for another stop.
            if (kept != null && made != null && mayComeBack(made)) restore(kept)
            combine(form, flags) { open, flag -> open to flag }.collect { (open, flag) -> keep(open, flag) }
        }
        // A photo that the photo view shows and that goes, removed in the form or deleted by sync, closes the view.
        viewModelScope.launch(work) {
            combine(shownPhotos, flags) { photos, flag -> photos to flag.viewingId }.collect { (photos, id) ->
                if (id != null && photos != null && photos.none { it.id == id }) flags.update { it.copy(viewingId = null) }
            }
        }
    }

    /**
     * **Add a meal** on [day], or on today with null: the form opens at
     * the start the spec gives, with the kind of that time. At 50,000
     * shown meals no form opens, and the snackbar says so. Nor does one
     * while the meals cannot be counted: Save does not count them again.
     * The clock is read at the press.
     */
    fun openNew(day: LocalDate?) {
        if (form.value != null) return
        val opening = opened.value
        viewModelScope.launch(work) {
            val count = try {
                repository.shownMealCount()
            } catch (_: SQLException) {
                snackbars.show(MealsMessage.CouldNotChange)
                return@launch
            }
            if (count >= MealLimits.MOST_MEALS) {
                snackbars.show(MealsMessage.MealsFull)
                return@launch
            }
            val start = today.check().newMealStart(day)
            // Only if no other form opened meanwhile.
            open(MealForm(null, MealKind.at(start.minuteOfDay), "", start.day, start.minuteOfDay, "", MealFormValues(MealKind.at(start.minuteOfDay), "", start, "")), opening)
        }
    }

    /**
     * A tap on [meal]'s row: its form, as the meal is stored now. A meal
     * deleted in that moment opens nothing (spec, "A press twice or
     * late"). If the meal cannot be read, the form opens with the row's
     * values: its Save says so if the database stays closed.
     */
    fun openEdit(meal: Meal) {
        if (form.value != null) return
        val opening = opened.value
        viewModelScope.launch(work) {
            val stored = try {
                repository.findMeal(meal.id)
            } catch (_: SQLException) {
                meal
            } ?: return@launch
            val values = MealFormValues(stored.kind, stored.name, DayTime(stored.day, stored.minuteOfDay), stored.note)
            // Only if no other form opened meanwhile.
            open(MealForm(stored.id, stored.kind, stored.name, stored.day, stored.minuteOfDay, stored.note, values), opening)
        }
    }

    /** The user chose [kind]. */
    fun onKindChange(kind: MealKind) = change { it.copy(kind = kind) }

    /** The user typed in **What you ate**. Line breaks and control characters become spaces. A shown problem follows what is typed. */
    fun onNameChange(typed: String) = change { open ->
        val name = MealText.name(typed)
        open.copy(name = name, nameProblem = open.nameProblem?.let { MealText.nameProblem(name) })
    }

    /** The user typed in **Note**. A shown problem follows what is typed. */
    fun onNoteChange(typed: String) = change { open ->
        val note = MealText.note(typed)
        open.copy(note = note, noteProblem = open.noteProblem?.let { MealText.noteProblem(note) })
    }

    /** The user pressed **Date**: the clock is read again, so the date picker does not end at a day read up to a minute before. */
    fun onDatePress() {
        today.check()
    }

    /** The user picked [day] in `ShkDatePicker`, from 1 Jan 1970 to today. */
    fun onDayChange(day: LocalDate) = change { open ->
        val held = day.coerceIn(MealDays.FIRST, MealDays.LAST)
        open.copy(day = held, timeLater = open.timeLater && isRefused(open, DayTime(held, open.minuteOfDay)))
    }

    /** The user picked [minuteOfDay] in `ShkTimePicker`. */
    fun onTimeChange(minuteOfDay: Int) = change { open ->
        val held = minuteOfDay.coerceIn(MealLimits.MINUTES)
        open.copy(minuteOfDay = held, timeLater = open.timeLater && isRefused(open, DayTime(open.day, held)))
    }

    /** True if the time picker refuses [minuteOfDay] on the form's day, with "That time has not come yet." */
    fun refusesTime(minuteOfDay: Int): Boolean {
        val open = form.value ?: return false
        return isRefused(open, DayTime(open.day, minuteOfDay))
    }

    /**
     * True if [open] cannot take [dayTime]: it is not the date and time the
     * form opened with, and it is later than the current minute (spec, "The
     * meal form", rule 2).
     */
    private fun isRefused(open: MealForm, dayTime: DayTime): Boolean = dayTime != open.start.dayTime && today.check().isLater(dayTime)

    /**
     * **Save**. A wrong field shows its words and nothing is written. Save
     * does nothing while a photo is being made. An edited meal with no
     * change closes and writes nothing. Otherwise it writes only what
     * changed and closes; a new meal shows "Meal added". A write the
     * database refuses keeps the form open with what was typed and its
     * new photos.
     */
    fun save() {
        val open = form.value ?: return
        if (open.saving || isAdding()) return
        val checked = open.copy(
            nameProblem = MealText.nameProblem(open.name),
            noteProblem = MealText.noteProblem(open.note),
            timeLater = isRefused(open, open.dayTime),
            saveFailed = false,
        )
        if (checked.nameProblem != null || checked.noteProblem != null || checked.timeLater) {
            form.value = checked.copy(refusals = open.refusals + 1)
            return
        }
        val name = MealText.savedName(open.name)
        val note = MealText.savedNote(open.note)
        val changes = MealChanges(
            kind = open.kind.takeIf { it != open.start.kind },
            name = name.takeIf { it != open.start.name },
            dayTime = open.dayTime.takeIf { it != open.start.dayTime },
            note = note.takeIf { it != open.start.note },
            newPhotos = open.newPhotos,
            removedPhotoIds = open.removed,
        )
        if (open.mealId != null && changes.isEmpty) {
            close(open)
            return
        }
        val made = if (open.mealId == null) repository.reserveMealId() else open.newPhotos.firstOrNull()?.id
        val writing = checked.copy(saving = true, makes = made)
        form.value = writing
        // At once, before the write starts: if Android stops Meals after it, the form that comes back can look for it.
        keep(writing, flags.value)
        lasting.launch(work) {
            try {
                if (open.mealId == null) {
                    repository.addMeal(NewMeal(open.kind, name, open.dayTime, note, open.newPhotos, id = made))
                    // Also when its sheet was swiped away while it wrote: the meal is added.
                    form.compareAndSet(writing, null)
                    snackbars.show(MealsMessage.MealAdded)
                } else if (repository.saveMeal(open.mealId, changes, turns = snackbars) == Saved.GONE) {
                    // The meal was deleted in that moment: nothing was written, and its new photos go.
                    repository.dropNewPhotos(open.newPhotos)
                    form.compareAndSet(writing, null)
                } else {
                    form.compareAndSet(writing, null)
                }
                afterClose()
            } catch (_: SQLException) {
                // Nothing changed. Only the form that was saved stays open, with what was typed and its new photos.
                stayOpen(writing, checked.copy(saveFailed = true))
            }
        }
    }

    /**
     * The save of [writing] wrote nothing: its form stays open as
     * [refused]. If [dismissSheet] closed it while it wrote, it opens
     * again, unless another form opened since: then its new photos go.
     */
    private suspend fun stayOpen(writing: MealForm, refused: MealForm) {
        val next = writing.opening + 1
        val keptOpen = synchronized(lock) {
            when {
                // The ViewModel went while the Save wrote: no form opens in it again.
                cleared -> false.also { form.compareAndSet(writing, null) }
                form.compareAndSet(writing, refused) -> true
                opened.value == writing.opening && form.compareAndSet(null, refused.copy(opening = next)) -> true.also { opened.value = next }
                else -> false
            }
        }
        if (keptOpen) return
        repository.dropNewPhotos(refused.newPhotos)
        afterClose()
    }

    /**
     * **Delete** in "Edit meal": the form closes at once, so a second press
     * does nothing, its new photos go, the meal is marked deleted with its
     * photos, and the snackbar "Meal deleted" offers Undo. While Save
     * writes it does nothing. A write the database refuses changes
     * nothing, and the snackbar says so.
     */
    fun delete() {
        val open = form.value ?: return
        if (open.saving) return
        val id = open.mealId ?: return
        // Read where the press arrives: a leave while the delete waits for other work ends its Undo.
        val pressed = snackbars.leaveCount()
        close(open)
        lasting.launch(work) {
            try {
                snackbars.offer(pressed, deleting = id) { repository.deleteMeal(id)?.let(MealsMessage::MealDeleted) }
            } catch (_: SQLException) {
                snackbars.show(MealsMessage.CouldNotChange)
            }
        }
    }

    /** **Cancel**: the form closes, nothing is written, and its new photos go. While Save writes it does nothing. */
    fun cancel() {
        val open = form.value ?: return
        if (open.saving) return
        close(open)
    }

    /**
     * Back, a swipe down or a tap outside: with no change the form closes as
     * with **Cancel**; with a change it asks "Discard your changes?". A new
     * meal whose Save the database refused counts as one, also with nothing
     * typed: it was to be saved. While Save writes, nothing happens: the
     * form closes when the write ends. Returns true if the form closed.
     */
    fun requestClose(): Boolean {
        val open = form.value ?: return true
        if (open.saving) return false
        if (hasChange(open) || (open.saveFailed && !open.isEdit)) {
            flags.update { it.copy(askDiscard = true) }
            return false
        }
        close(open)
        return true
    }

    /** **Discard** in "Discard your changes?": the form closes as with **Cancel**. */
    fun discard() {
        flags.update { it.copy(askDiscard = false) }
        cancel()
    }

    /** **Keep editing** in "Discard your changes?", or the dialog was dismissed: the form stays as it was. */
    fun keepEditing() = flags.update { it.copy(askDiscard = false) }

    /**
     * The sheet of the form is gone from the screen, after Back, a swipe
     * down or a tap outside. While Save writes, the form closes at once,
     * and that save goes on: if the database refuses it, the form opens
     * again with what was typed and says so, unless another form opened
     * meanwhile. Otherwise it is [requestClose], also if the database
     * refused the save in this very moment.
     */
    fun dismissSheet() {
        while (true) {
            val open = form.value ?: return
            if (!open.saving) {
                requestClose()
                return
            }
            // The save can end between the look and the close: then the form is looked at again.
            if (form.compareAndSet(open, null)) return
        }
    }

    /** **Remove** on the photo [id]: a stored one is removed when Save writes; a new one goes at once. Once only. */
    fun removePhoto(id: String) {
        // Only a stored photo that the form shows is marked removed: a second press on a new photo that went finds nothing.
        val shownStored = state.value.photos.any { it.id == id && !it.isNew }
        var dropped: NewFile? = null
        change { open ->
            val photo = open.newPhotos.firstOrNull { it.id == id }
            when {
                photo != null -> {
                    dropped = photo
                    open.copy(newPhotos = open.newPhotos - photo)
                }
                shownStored -> open.copy(removed = open.removed + id)
                else -> open
            }
        }
        dropped?.let { photo -> lasting.launch(work) { repository.dropNewPhotos(listOf(photo)) } }
    }

    /**
     * **Choose photos**: the number of photos the picker may give, at most
     * the free places, or null when no picker may open now: a photo is
     * being made, the camera or a picker is open, Save writes, or the meal
     * is full. A second press finds the picker open.
     */
    override fun choosePhotos(): Int? {
        val places = state.value.freePlaces
        return if (startAdding { it.copy(choosing = true) }) places else null
    }

    /**
     * The picker returned [picked], in the picked order, or nothing. They
     * are made one at a time, each counted when it starts. Photos for a
     * form that closed since the picker opened are not added.
     */
    override fun photosPicked(picked: List<PhotoSource>) {
        flags.update { it.copy(choosing = false) }
        val opening = addingFor
        if (picked.isEmpty() || !isOpenFor(opening)) return
        enqueue(picked, opening)
    }

    /**
     * **Take a photo**: makes the empty capture file, and returns true if
     * the camera may start. False while a photo is being made, the camera
     * or a picker is open, Save writes, or the meal is full: a second
     * press finds the camera open. A capture file that cannot be made says
     * so.
     */
    override fun takePhoto(): Boolean {
        if (!startAdding { it.copy(cameraOpen = true) }) return false
        return try {
            camera.newCapture()
            camera.start()
            true
        } catch (_: IOException) {
            flags.update { it.copy(cameraOpen = false) }
            snackbars.tell(MealsMessage.NotAdded(PhotoProblem.CameraNotStarted))
            false
        }
    }

    /**
     * Marks the picker or the camera open by [opening], in one step with
     * the look at whether a photo may be added now, so that two presses
     * never both pass, and keeps which form opened it. True if it did.
     */
    private fun startAdding(opening: (Flags) -> Flags): Boolean {
        val places = state.value.freePlaces
        var started = false
        // Under the lock, so no form opens between the look and the opening that it keeps.
        synchronized(lock) {
            flags.update { flag ->
                started = form.value?.saving == false && !flag.making && !flag.draining && !flag.cameraOpen && !flag.choosing && places > 0
                if (started) opening(flag) else flag
            }
            if (started) addingFor = opened.value
        }
        return started
    }

    /** The camera could not start: no camera app takes the photo. The capture file goes. */
    override fun noCameraApp() {
        camera.end()
        dropCapture()
        snackbars.tell(MealsMessage.NotAdded(PhotoProblem.NoCameraApp))
    }

    /**
     * The camera returned. The capture file decides, not the answer
     * [tookPhoto]: Android says "cancelled" for a camera app that crashed
     * too, so what the file holds is added whatever the answer. An empty
     * file goes, and only if the camera said that it took a photo, the
     * snackbar says that it gave none. When this run of Meals did not
     * start the camera, or when the form that started it closed, the
     * capture file goes and nothing is added.
     */
    override fun cameraReturned(tookPhoto: Boolean) {
        // The provider opens the capture file no more, also for a camera app that writes after it returned.
        camera.end()
        val wasOpen = flags.value.cameraOpen
        val opening = addingFor
        val photo = CapturedPhoto(camera.capture)
        val wasLeft = !tookPhoto && photo.isEmpty()
        if (wasLeft || !wasOpen || !isOpenFor(opening)) {
            dropCapture()
            return
        }
        flags.update { it.copy(cameraOpen = false) }
        enqueue(listOf(photo), opening)
    }

    /**
     * The camera gave no photo that is used: its capture file goes. Until
     * it is gone no photo is added: the next photo of the camera has the
     * same file, and a late removal would take that photo away.
     */
    private fun dropCapture() {
        synchronized(lock) {
            dropping++
            flags.update { it.copy(cameraOpen = false, draining = true) }
        }
        lasting.launch(work) {
            try {
                camera.removeCapture()
            } finally {
                dropEnded()
            }
        }
    }

    /** A tap on the photo [id]: the photo view shows it. */
    fun openPhoto(id: String) = flags.update { it.copy(viewingId = id) }

    /** Back in the photo view: the form shows again. */
    fun closePhoto() = flags.update { it.copy(viewingId = null) }

    /**
     * The name **Save a copy** offers for the photo the view shows:
     * `meal-2026-12-16-1305-2.jpg`, the form's date and time and the
     * photo's number. Null when no photo shows.
     */
    override fun copyName(): String? {
        val screen = state.value
        val open = screen.form ?: return null
        val index = screen.viewing ?: return null
        val time = "%02d%02d".format(Locale.ROOT, open.minuteOfDay / 60, open.minuteOfDay % 60)
        return "meal-${open.day}-$time-${index + 1}.jpg"
    }

    override val isCopying: Boolean
        get() = state.value.copying

    /** **Save a copy** of the photo the view shows into [target], then the snackbar says how it went. One copy at a time. */
    fun saveCopy(target: CopyTarget) {
        val screen = state.value
        val photo = screen.viewing?.let { screen.photos.getOrNull(it) } ?: return
        saveCopyOf(photo.id, target)
    }

    /**
     * **Save a copy** of the photo [photoId] into [target], then the
     * snackbar says how it went. One copy at a time. By the photo's id, as
     * in Notes: after Android stopped Meals, the answer of "create
     * document" comes before the form has read its photos again, and its
     * view is gone. A photo that is not found then, such as a new photo,
     * which a stop does not keep, saves nothing, and the snackbar says so.
     * So does a copy pressed while one of an earlier screen is still being
     * written. After a copy that met damage the form reads the states of
     * its photos again: **Save a copy** goes.
     */
    override fun saveCopyOf(photoId: String, target: CopyTarget) {
        var started = false
        flags.update { flag ->
            started = !flag.copying
            if (started) flag.copy(copying = true) else flag
        }
        if (!started) return
        val shown = state.value.photos.firstOrNull { it.id == photoId }?.let { it.id to it.size }
        val mealId = form.value?.mealId
        lasting.launch(work) {
            try {
                val photo = shown ?: mealId?.let { storedPhoto(it, photoId) }
                val result = if (photo == null) refusedCopy(target) else reader.saveCopy(photo.first, photo.second, target)
                snackbars.tell(MealsMessage.Copy(if (result == CopyResult.BUSY) refusedCopy(target) else result))
                if (result == CopyResult.DAMAGED || result == CopyResult.DAMAGED_PART_LEFT) checkPhotosAgain()
            } finally {
                flags.update { it.copy(copying = false) }
            }
        }
    }

    /** The `id` and the size of the shown photo [photoId] of the meal [mealId], or null if it is not shown or cannot be read. */
    private suspend fun storedPhoto(mealId: String, photoId: String): Pair<String, Long>? =
        repository.photosOf(mealId).first().getOrNull()?.firstOrNull { it.id == photoId }?.let { it.id to it.size }

    /** What a copy that wrote nothing says: the document the picker made stays, empty or as it was. */
    private fun refusedCopy(target: CopyTarget): CopyResult =
        if (target.keptAsItWas(opened = false)) CopyResult.FAILED else CopyResult.FAILED_PART_LEFT

    /** Reads the state of each photo again, as when Meals comes back from a screen of `core/security`. */
    fun checkPhotosAgain() = checkAgain.update { it + 1 }

    override fun onCleared() {
        // The form goes with its screen: it closes, and what it held is dropped in the scope that outlives it. One that
        // is saving ends by its write.
        val closing = synchronized(lock) {
            cleared = true
            form.value?.takeIf { !it.saving && form.compareAndSet(it, null) }
        }
        closing?.let(::dropAll)
    }

    /**
     * Opens [next], unless a form is open or another form opened since
     * [since], the count of openings at the press: then it opens nothing.
     * The look is under the lock, so a refused Save that opens its form
     * again on another thread never comes between the look and the
     * opening, and its form is never replaced.
     */
    private fun open(next: MealForm, since: Int) {
        synchronized(lock) {
            if (form.value != null || opened.value != since) return
            form.value = next.copy(opening = since + 1)
            flags.update { Flags(draining = running || dropping > 0, copying = it.copying) }
            opened.value = since + 1
        }
    }

    /** Closes [open], drops its new photos and the photos that wait, and removes the capture file of a camera still open. */
    private fun close(open: MealForm) {
        if (!form.compareAndSet(open, null)) return
        dropAll(open)
    }

    /**
     * Drops the new photos of [open], which closed, and the photos that
     * wait. A photo being made goes on, and is dropped when it is made:
     * until then no photo can be added. The capture file goes, also while
     * a photo is being made from it (spec, "Taking a photo", point 7). A
     * copy being written goes on, and still counts: one copy at a time.
     */
    private fun dropAll(open: MealForm) {
        val cameraOpen = flags.value.cameraOpen
        // The capture file goes: the provider opens it no more for the camera of a form that closed.
        if (cameraOpen) camera.end()
        val (waiting, makingFromCamera) = synchronized(lock) {
            // Under the lock, so the end of the adds or of another drop never comes between the counts and the flags.
            dropping++
            flags.update { Flags(draining = true, copying = it.copying) }
            (queue.toList() to (current?.source?.fromCamera == true)).also { queue.clear() }
        }
        lasting.launch(work) {
            try {
                if (cameraOpen || makingFromCamera || waiting.any { it.source.fromCamera }) camera.removeCapture()
                repository.dropNewPhotos(open.newPhotos)
            } finally {
                dropEnded()
            }
            afterClose()
        }
    }

    /** One of the [dropping] ended. After the last, and once no photo is being made, photos can be added again. */
    private fun dropEnded() = synchronized(lock) {
        dropping--
        if (!running && dropping == 0) flags.update { it.copy(draining = false) }
    }

    /** True while a photo is being made, or the camera or a picker is open. */
    private fun isAdding(): Boolean = flags.value.let { it.making || it.cameraOpen || it.choosing }

    /** True if [open] differs from what it opened with: a field, a removed photo or a new one. */
    private fun hasChange(open: MealForm): Boolean =
        open.kind != open.start.kind ||
            MealText.savedName(open.name) != open.start.name ||
            open.dayTime != open.start.dayTime ||
            MealText.savedNote(open.note) != open.start.note ||
            open.removed.isNotEmpty() ||
            open.newPhotos.isNotEmpty()

    /** The meal [id] is deleted. A form open on it closes and its new photos go. One that is saving ends by its write. */
    private fun closeIfOpenOn(id: String) {
        val open = form.value ?: return
        if (open.mealId == id && !open.saving) close(open)
    }

    /** Changes the open form by [edit]. While Save writes, the form takes no change. */
    private fun change(edit: (MealForm) -> MealForm) {
        form.update { open -> open?.let { if (it.saving) it else edit(it) } }
    }

    /** Puts [sources] in the queue as one batch, for the form of [opening], and starts the adds if none runs. */
    private fun enqueue(sources: List<PhotoSource>, opening: Int) {
        val start = synchronized(lock) {
            val batch = ++batches
            sources.forEach { queue.addLast(Waiting(it, batch, opening)) }
            flags.update { it.copy(making = true) }
            if (running) false else true.also { running = true }
        }
        if (start) lasting.launch(work) { runAdds() }
    }

    private suspend fun runAdds() {
        while (true) {
            val next = synchronized(lock) {
                queue.removeFirstOrNull().also {
                    current = it
                    if (it == null) {
                        running = false
                        flags.update { flag -> flag.copy(making = false, draining = dropping > 0) }
                    }
                }
            } ?: return
            try {
                addOne(next)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // A database that refuses, or anything else: the photo is not added, and those after it still wait.
                if (isFor(next)) snackbars.tell(MealsMessage.NotAdded(PhotoProblem.CouldNotAdd))
            } finally {
                if (next.source.fromCamera) camera.removeCapture()
            }
        }
    }

    /** True while the form that [waiting] came for is open. */
    private fun isFor(waiting: Waiting): Boolean = isOpenFor(waiting.opening)

    /** True while the form of [opening] is open. */
    private fun isOpenFor(opening: Int): Boolean = form.value?.opening == opening

    /** Makes the photo of [waiting], if its form is still open and the meal has room, and gives it to the form. */
    private suspend fun addOne(waiting: Waiting) {
        if (!isFor(waiting)) return
        val open = checkNotNull(form.value)
        val stored = open.mealId?.let { repository.shownPhotosOf(it) }.orEmpty()
        if (stored.count { it.id !in open.removed } + open.newPhotos.size >= MealLimits.MOST_PHOTOS_PER_MEAL) {
            snackbars.tell(MealsMessage.NotAdded(PhotoProblem.NoPlaceLeft(1 + dropBatch(waiting.batch))))
            return
        }
        when (val added = adds.make(waiting.source) { usedBytes() }) {
            is PhotoAdded.Kept -> keepOrDrop(added.photo, waiting)
            is PhotoAdded.Refused -> if (isFor(waiting)) {
                if (added.problem == PhotoProblem.AllFull) dropBatch(waiting.batch)
                snackbars.tell(MealsMessage.NotAdded(added.problem))
            }
        }
    }

    /** Gives [photo] to the form that [waiting] came for, or drops it if that form closed meanwhile. */
    private suspend fun keepOrDrop(photo: NewFile, waiting: Waiting) {
        var kept = false
        form.update { open ->
            kept = open != null && !open.saving && open.opening == waiting.opening
            if (kept) checkNotNull(open).copy(newPhotos = open.newPhotos + photo, photosLost = false) else open
        }
        if (!kept) {
            repository.dropNewPhotos(listOf(photo))
            afterClose()
        }
    }

    /** Takes the rest of [batch] off the queue. Returns how many it took. */
    private fun dropBatch(batch: Long): Int = synchronized(lock) {
        val rest = queue.filter { it.batch == batch }
        queue.removeAll(rest.toSet())
        rest.size
    }

    /** The bytes of the shown photos, less those removed in the form, with its new photos: the 2 GB counts them. */
    private suspend fun usedBytes(): Long {
        val open = form.value ?: return 0
        val removedBytes = open.mealId?.let { id -> repository.shownPhotosOf(id).filter { it.id in open.removed }.sumOf { it.size } } ?: 0
        return repository.shownBytes() - removedBytes + open.newPhotos.sumOf { it.size }
    }

    /** The state of each of [photos], waiting before each until the keys may be used, as in Notes. */
    private suspend fun readStates(photos: List<Pair<String, Long>>): Map<String, FileState> {
        val read = HashMap<String, FileState>(photos.size)
        for ((id, size) in photos) {
            fileKeysUsable.first { it }
            read[id] = reader.stateOf(id, size)
        }
        return read
    }

    /**
     * Keeps [open] in [saved], with whether it held a new photo, a photo
     * being made or an open camera, which a stop loses, and while Save
     * writes with the `id` of a record that it makes. A closed form keeps
     * nothing there: what was typed leaves Android's saved state with it.
     */
    private fun keep(open: MealForm?, flag: Flags) {
        saved[OPEN] = open != null
        if (open == null) {
            FORM_KEYS.forEach { saved.remove<Any>(it) }
            return
        }
        saved[MEAL_ID] = open.mealId
        saved[KIND] = open.kind.code
        saved[NAME] = kept(open.name)
        saved[DAY] = open.day.toEpochDay()
        saved[MINUTE] = open.minuteOfDay
        saved[NOTE] = kept(open.note)
        saved[START_KIND] = open.start.kind.code
        saved[START_NAME] = open.start.name
        saved[START_DAY] = open.start.dayTime.day.toEpochDay()
        saved[START_MINUTE] = open.start.dayTime.minuteOfDay
        saved[START_NOTE] = open.start.note
        saved[REMOVED] = ArrayList(open.removed)
        saved[LOST] = open.photosLost || open.newPhotos.isNotEmpty() || flag.making || flag.cameraOpen
        // The picker's answer still comes after a stop (docs/architecture/security-screens.md, "Pickers and the share sheet").
        saved[CHOOSING] = flag.choosing
        saved[MAKES] = open.makes
    }

    /**
     * What [saved] keeps of [typed]. Android stops an app whose saved
     * state is too large, so a very long pasted text must not go there
     * whole. A text longer than [MealLimits.MOST_KEPT_TYPED] first loses
     * the spaces and line breaks at either end, which **Save** does not
     * store either. If it is still longer, its first so many characters
     * stay, never half of one that takes two. So only a text that **Save**
     * refuses is cut.
     */
    private fun kept(typed: String): String {
        val most = MealLimits.MOST_KEPT_TYPED
        if (typed.length <= most) return typed
        val text = typed.trim()
        if (text.length <= most) return text
        return text.take(if (text[most - 1].isHighSurrogate()) most - 1 else most)
    }

    /** The form that [saved] kept, if Android brought this ViewModel back after it stopped Meals, or null. */
    private fun keptForm(): MealForm? {
        if (saved.get<Boolean>(OPEN) != true) return null
        val kind = saved.get<Int>(KIND)?.let(MealKind::ofCode) ?: return null
        val startKind = saved.get<Int>(START_KIND)?.let(MealKind::ofCode) ?: return null
        val day = saved.get<Long>(DAY)?.let(::dayOf) ?: return null
        val startDay = saved.get<Long>(START_DAY)?.let(::dayOf) ?: return null
        val minute = saved.get<Int>(MINUTE)?.takeIf { it in MealLimits.MINUTES } ?: return null
        val startMinute = saved.get<Int>(START_MINUTE)?.takeIf { it in MealLimits.MINUTES } ?: return null
        return MealForm(
            mealId = saved.get<String>(MEAL_ID),
            kind = kind,
            name = saved.get<String>(NAME).orEmpty(),
            day = day,
            minuteOfDay = minute,
            note = saved.get<String>(NOTE).orEmpty(),
            start = MealFormValues(
                startKind,
                saved.get<String>(START_NAME).orEmpty(),
                DayTime(startDay, startMinute),
                saved.get<String>(START_NOTE).orEmpty(),
            ),
            removed = saved.get<ArrayList<String>>(REMOVED).orEmpty().toSet(),
            photosLost = saved.get<Boolean>(LOST) == true,
        )
    }

    /**
     * True if the form that [saved] kept comes back: its Save, which makes
     * the record [made], was not written. Another form that opens before
     * that is known takes its place: then it does not come back, and
     * [saved] keeps the other form from that moment.
     */
    private suspend fun mayComeBack(made: String): Boolean =
        merge(flow { emit(!wasWritten(made)) }, form.filterNotNull().map { false }).first()

    /**
     * True if the Save that was writing when Android stopped Meals, or took
     * its screen away, was written: the record [made] is stored. A database
     * that cannot be read is asked again every [TRY_AGAIN_MILLIS].
     */
    private suspend fun wasWritten(made: String): Boolean = withContext(work) {
        var written: Boolean? = null
        while (written == null) {
            written = try {
                repository.isStored(made)
            } catch (_: SQLException) {
                delay(TRY_AGAIN_MILLIS)
                null
            }
        }
        written
    }

    /**
     * Opens [kept], the form that [saved] kept, as the first form of this
     * ViewModel. A picker that was open when Meals stopped stays open until
     * its answer comes, and gives that answer to this form.
     */
    private fun restore(kept: MealForm) {
        open(kept, since = 0)
        // The picker was open when Meals stopped: it stays open until its answer comes, and that answer is for the form
        // that came back, also after another stop.
        if (saved.get<Boolean>(CHOOSING) == true) {
            synchronized(lock) {
                addingFor = opened.value
                flags.update { it.copy(choosing = true) }
            }
        }
    }

    private companion object {
        const val OPEN = "meal_form_open"
        const val MEAL_ID = "meal_form_meal_id"
        const val KIND = "meal_form_kind"
        const val NAME = "meal_form_name"
        const val DAY = "meal_form_day"
        const val MINUTE = "meal_form_minute"
        const val NOTE = "meal_form_note"
        const val START_KIND = "meal_form_start_kind"
        const val START_NAME = "meal_form_start_name"
        const val START_DAY = "meal_form_start_day"
        const val START_MINUTE = "meal_form_start_minute"
        const val START_NOTE = "meal_form_start_note"
        const val REMOVED = "meal_form_removed"
        const val LOST = "meal_form_photos_lost"
        const val CHOOSING = "meal_form_choosing"
        const val MAKES = "meal_form_makes"

        /** Every key of an open form, which [keep] removes when the form closes. */
        val FORM_KEYS = listOf(
            MEAL_ID, KIND, NAME, DAY, MINUTE, NOTE, START_KIND, START_NAME, START_DAY, START_MINUTE, START_NOTE, REMOVED, LOST, CHOOSING, MAKES,
        )

        /** The day [epochDay], or null outside the days Meals keeps. */
        fun dayOf(epochDay: Long): LocalDate? =
            epochDay.takeIf { it in MealDays.RANGE.first.toLong()..MealDays.RANGE.last.toLong() }?.let(LocalDate::ofEpochDay)
    }
}

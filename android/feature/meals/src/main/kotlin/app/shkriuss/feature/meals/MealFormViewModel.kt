package app.shkriuss.feature.meals

import android.database.SQLException
import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.shkriuss.core.data.TRY_AGAIN_MILLIS
import app.shkriuss.core.photos.FormPhoto
import app.shkriuss.core.photos.FormPhotos
import app.shkriuss.core.photos.PhotoAdds
import app.shkriuss.core.photos.PhotoCamera
import app.shkriuss.core.photos.PhotoForm
import app.shkriuss.core.photos.PhotoQueue
import app.shkriuss.core.photos.PhotoSource
import app.shkriuss.core.photos.PhotoStep
import app.shkriuss.core.photos.PhotosInForm
import app.shkriuss.core.photos.PhotosOnScreen
import app.shkriuss.core.photos.files.CopyTarget
import app.shkriuss.core.photos.files.FileSize
import app.shkriuss.core.photos.files.StreamReader
import java.time.LocalDate
import java.util.Locale
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.CoroutineScope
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
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.stateIn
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
 * The fields of the meal form, "New meal" ([mealId] null) or "Edit meal"
 * (docs/apps/meals/spec.md, "The meal form"). It keeps what the user
 * typed while the phone is turned, and while Android stops Meals in the
 * background. Its photos are in the [PhotosInForm] of the same [opening].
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
    /**
     * Which opening of a form this is, counted from 1: two forms with the
     * same values are not the same form. The screen starts each form afresh
     * by it, and Android keeps an open picker of the form under it.
     */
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

/** What the form shows. */
data class MealFormScreen(
    /** The form, while it is open. */
    val form: MealForm? = null,
    /** Its photos, and the photo view over it. */
    val itsPhotos: FormPhotos = FormPhotos(),
    /** True while "Discard your changes?" asks. */
    val askDiscard: Boolean = false,
    /** True if the database could not be read: "Could not open your meals." The form keeps what was typed. */
    val failed: Boolean = false,
    /** Today, the last day the date picker offers, also when the day changes while it is open. */
    val today: LocalDate = MealDays.FIRST,
) {
    /** The photos it shows: the stored ones in photo order, without those removed, then its new photos in the order they were made. */
    val photos: List<FormPhoto>
        get() = itsPhotos.photos

    /** True while a photo is being made, or the camera or the picker is open: **Take a photo**, **Choose photos** and Save are off. */
    val adding: Boolean
        get() = itsPhotos.isBusy

    /** True while a photo is being made: a square with a progress circle, and "Adding a photo" under the buttons. */
    val making: Boolean
        get() = itsPhotos.isMaking

    /** How many more photos the meal takes, a photo being made counted. The picker asks for at most that many. */
    val freePlaces: Int
        get() = itsPhotos.freePlaces

    /** The index in [photos] of the photo the photo view shows, or null. "Photo 2 of 3". */
    val viewing: Int?
        get() = itsPhotos.viewed

    /** True while **Save a copy** writes: one copy at a time. */
    val copying: Boolean
        get() = itsPhotos.isCopying

    /** True while **Take a photo** and **Choose photos** may be pressed. */
    val canAddPhotos: Boolean
        get() = form != null && !form.saving && itsPhotos.canAdd
}

/**
 * The ViewModel of the meal form, a bottom sheet at every width, which
 * Today and a day open: a new meal from **Add a meal**, an existing one
 * from a tap on its row (docs/apps/meals/spec.md, "The meal form"). It
 * checks the form as the spec says, writes through [repository], and shows
 * its snackbars in [snackbars].
 *
 * Its photos are in [queue], the shared code of every app with photos:
 * the camera and the picker, the new photos until its Save writes them,
 * and their end when the form closes without one. The saves, and the work
 * of [queue], run in [lasting], the scope of `MealsServices`, so that the
 * end of this ViewModel never cuts them off. [afterClose] runs after each
 * form closed: the move of the file keys goes on then.
 *
 * The form, but not its new photos, is kept in [saved]. A form that
 * Android brings back after it stopped Meals says that its new photos
 * were not kept ([PhotosInForm.areLost]). A form whose Save was writing
 * then comes back only if that Save was not written: saving it again would
 * add its meal or its photos twice ([MealForm.makes]).
 *
 * [fileKeysUsable] is true while Meals is on the screen and its gate is
 * open: the states of the photos are read only then, as in Notes.
 *
 * [camera] makes a capture file for each camera of the form. This run
 * waits for that camera from **Take a photo** until it returns, cannot
 * start, or the form closes. The camera provider opens the capture file
 * only then.
 */
class MealFormViewModel(
    private val repository: MealsRepository,
    adds: PhotoAdds,
    camera: PhotoCamera,
    reader: StreamReader,
    private val snackbars: MealsSnackbars,
    private val today: MealsToday,
    private val saved: SavedStateHandle,
    private val lasting: CoroutineScope,
    private val work: CoroutineContext = EmptyCoroutineContext,
    fileKeysUsable: Flow<Boolean> = flowOf(true),
    private val afterClose: suspend () -> Unit = {},
) : ViewModel(), PhotoForm {
    private val form = MutableStateFlow<MealForm?>(null)

    /**
     * The number of the last form that opened ([MealForm.opening]), also
     * before a stop: the form that comes back keeps its number, and with it
     * its open picker, and no other form gets that number. Written under
     * [lock].
     */
    @Volatile
    private var opened = saved.get<Int>(OPENING) ?: 0
    private val records = MealPhotos(repository)

    /** The photos of the open form. */
    private val queue = PhotoQueue(records, adds, camera, { snackbars.tell(MealsMessage.NotAdded(it)) }, lasting, work, afterClose)

    /** Their states, the photo view and **Save a copy**. */
    private val photos = PhotosOnScreen(queue, records, reader, fileKeysUsable, { snackbars.tell(MealsMessage.Copy(it)) }, lasting, work)

    /**
     * Held by each change of which form is open, so that the form and its
     * photos in [queue] open and close together, whatever thread does it: a
     * refused Save opens its form again in [lasting]. The photos come
     * first and the form goes first, so no form shows without its photos.
     */
    private val lock = Any()

    /** True once the ViewModel is cleared: a refused Save opens no form again. */
    private var cleared = false

    /** True while "Discard your changes?" asks. */
    private val askDiscard = MutableStateFlow(false)

    /** True while the last read of the open meal failed: the form says so until a read works. */
    private val mealUnread = MutableStateFlow(false)

    /** What the form shows. */
    val state: StateFlow<MealFormScreen> = combine(
        form,
        photos.shown,
        combine(mealUnread, askDiscard, ::Pair),
        today.reading,
    ) { open, shown, (unread, asks), clock ->
        val its = shown.of(open?.opening, MealLimits.MOST_PHOTOS_PER_MEAL)
        MealFormScreen(
            form = open,
            itsPhotos = its,
            askDiscard = asks,
            failed = !its.areKnown || its.areUnread || unread,
            today = clock.today,
        )
    }.stateIn(viewModelScope + work, SharingStarted.Eagerly, MealFormScreen())

    init {
        val kept = keptForm()
        val made = saved.get<String>(MAKES)
        val before = opened
        if (kept != null && made == null) restore(kept, before)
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
            if (kept != null && made != null && mayComeBack(made)) restore(kept, before)
            // What is open now, never what the change came with: after a Save, that can still be the form from before it.
            combine(form, queue.state) { _, _ -> }.collect { keep(form.value, queue.state.value.form) }
        }
        // The stored photos of the open meal, read again after each write; null while they cannot be read, until a read works.
        viewModelScope.launch(work) {
            form.map { open -> open?.mealId?.let { it to open.opening } }.distinctUntilChanged().collectLatest { opened ->
                val (id, opening) = opened ?: return@collectLatest
                repository.photosOf(id).collect { read -> queue.storedAre(opening, read.getOrNull()?.map { FileSize(it.id, it.size) }) }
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
        val before = opened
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
            open(MealForm(null, MealKind.at(start.minuteOfDay), "", start.day, start.minuteOfDay, "", MealFormValues(MealKind.at(start.minuteOfDay), "", start, "")), before)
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
        val before = opened
        viewModelScope.launch(work) {
            val stored = try {
                repository.findMeal(meal.id)
            } catch (_: SQLException) {
                meal
            } ?: return@launch
            val values = MealFormValues(stored.kind, stored.name, DayTime(stored.day, stored.minuteOfDay), stored.note)
            // Only if no other form opened meanwhile.
            open(MealForm(stored.id, stored.kind, stored.name, stored.day, stored.minuteOfDay, stored.note, values), before)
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
        if (open.saving || photosOf(open)?.isAdding != false) return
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
        // From here on its photos stay as they are, until the write ended.
        val itsPhotos = queue.freeze(open.opening) ?: return
        val name = MealText.savedName(open.name)
        val note = MealText.savedNote(open.note)
        val changes = MealChanges(
            kind = open.kind.takeIf { it != open.start.kind },
            name = name.takeIf { it != open.start.name },
            dayTime = open.dayTime.takeIf { it != open.start.dayTime },
            note = note.takeIf { it != open.start.note },
            newPhotos = itsPhotos.new,
            removedPhotoIds = itsPhotos.removed,
        )
        if (open.mealId != null && changes.isEmpty) {
            close(open)
            return
        }
        val made = if (open.mealId == null) repository.reserveMealId() else itsPhotos.new.firstOrNull()?.id
        val writing = checked.copy(saving = true, makes = made)
        // Only a form whose meal was deleted in this moment can have closed since.
        if (!form.compareAndSet(open, writing)) return
        // At once, before the write starts: if Android stops Meals after it, the form that comes back can look for it.
        keep(writing, itsPhotos)
        lasting.launch(work) {
            try {
                if (open.mealId == null) {
                    repository.addMeal(NewMeal(open.kind, name, open.dayTime, note, itsPhotos.new, id = made))
                    // Also when its sheet was swiped away while it wrote: the meal is added.
                    end(writing)
                    snackbars.show(MealsMessage.MealAdded)
                } else if (repository.saveMeal(open.mealId, changes, turns = snackbars) == Saved.GONE) {
                    // The meal was deleted in that moment: nothing was written, and its new photos go.
                    repository.dropNewPhotos(itsPhotos.new)
                    end(writing)
                } else {
                    end(writing)
                }
                afterClose()
            } catch (_: SQLException) {
                // Nothing changed. Only the form that was saved stays open, with what was typed and its new photos.
                stayOpen(writing, checked.copy(saveFailed = true), itsPhotos)
            }
        }
    }

    /** The form [writing], whose Save writes or has written, goes, and its photos are left to that Save. False if it went before. */
    private fun end(writing: MealForm): Boolean = synchronized(lock) {
        form.compareAndSet(writing, null).also { if (it) queue.letGo(writing.opening) }
    }

    /**
     * The save of [writing] wrote nothing: its form stays open as
     * [refused], with [itsPhotos]. If [dismissSheet] closed it while it
     * wrote, it opens again, unless another form opened since: then its new
     * photos go.
     */
    private suspend fun stayOpen(writing: MealForm, refused: MealForm, itsPhotos: PhotosInForm) {
        val next = writing.opening + 1
        val keptOpen = synchronized(lock) {
            when {
                // The ViewModel went while the Save wrote: no form opens in it again.
                cleared -> false.also { end(writing) }
                form.compareAndSet(writing, refused) -> true.also { queue.thaw(writing.opening) }
                opened == writing.opening && form.value == null -> true.also {
                    queue.open(itsPhotos.copy(opening = next))
                    form.value = refused.copy(opening = next)
                    opened = next
                }
                else -> false
            }
        }
        if (keptOpen) return
        repository.dropNewPhotos(itsPhotos.new)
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
     * with **Cancel**; with a change it asks "Discard your changes?". A photo
     * on the way counts as one, because it goes with the form. So does a new
     * meal whose Save the database refused, also with nothing typed: it was
     * to be saved. While Save writes, nothing happens: the form closes when
     * the write ends. Returns true if the form closed.
     */
    fun requestClose(): Boolean {
        val open = form.value ?: return true
        if (open.saving) return false
        if (hasChange(open) || (open.saveFailed && !open.isEdit)) {
            askDiscard.value = true
            return false
        }
        close(open)
        return true
    }

    /** **Discard** in "Discard your changes?": the form closes as with **Cancel**. */
    fun discard() {
        askDiscard.value = false
        cancel()
    }

    /** **Keep editing** in "Discard your changes?", or the dialog was dismissed: the form stays as it was. */
    fun keepEditing() {
        askDiscard.value = false
    }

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
            if (end(open)) return
        }
    }

    /** **Remove** on the photo [id]: a stored one is removed when Save writes; a new one goes at once. Once only. */
    fun removePhoto(id: String) = queue.remove(id)

    /**
     * **Choose photos**: the number of photos the picker may give, at most
     * the free places, or null when no picker may open now: a photo is
     * being made, the camera or a picker is open, Save writes, or the meal
     * is full. A second press finds the picker open.
     */
    override fun choosePhotos(): Int? = queue.choosePhotos()

    /** The picker returned [picked], in the picked order, or nothing. Photos for a form that closed since the picker opened are not added. */
    override fun photosPicked(picked: List<PhotoSource>) = queue.photosPicked(picked)

    /**
     * **Take a photo**: makes the empty capture file, and returns true if
     * the camera may start. False while a photo is being made, the camera
     * or a picker is open, Save writes, or the meal is full.
     */
    override fun takePhoto(): Boolean = queue.takePhoto()

    /** The address of the capture file of the form's camera, which [takePhoto] made, or null if it has none. */
    override val captureUri: Uri?
        get() = queue.captureUri

    /** The camera could not start: no camera app takes the photo. The capture file goes. */
    override fun noCameraApp() = queue.noCameraApp()

    /** The camera returned. What the capture file holds is added, whatever the answer [tookPhoto], if the form that started it is still open. */
    override fun cameraReturned(tookPhoto: Boolean) = queue.cameraReturned(tookPhoto)

    /** A tap on the photo [id]: the photo view shows it. */
    fun openPhoto(id: String) = queue.view(id)

    /** Back in the photo view: the form shows again. */
    fun closePhoto() = queue.view(null)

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
        get() = photos.isCopying

    /** **Save a copy** of the photo the view shows into [target], then the snackbar says how it went. One copy at a time. */
    fun saveCopy(target: CopyTarget) {
        val screen = state.value
        val photo = screen.viewing?.let { screen.photos.getOrNull(it) } ?: return
        saveCopyOf(photo.id, target)
    }

    /** **Save a copy** of the photo [photoId] into [target], also when the form has read none of its photos yet, after a stop of Meals. */
    override fun saveCopyOf(photoId: String, target: CopyTarget) = photos.saveCopy(photoId, target)

    /** Reads the state of each photo again, as when Meals comes back from a screen of `core/security`. */
    fun checkPhotosAgain() = photos.check()

    override fun onCleared() {
        // The form goes with its screen: it closes, and what it held is dropped in the scope that outlives it. One that
        // is saving ends by its write.
        synchronized(lock) {
            cleared = true
            form.value?.takeIf { !it.saving }?.let(::close)
        }
    }

    /**
     * Opens [next] with its photos, unless a form is open or another form
     * opened since [since], the last one at the press: then it opens
     * nothing. The look is under the lock, so a refused Save that opens its
     * form again on another thread never comes between the look and the
     * opening, and its form is never replaced.
     */
    private fun open(next: MealForm, since: Int, itsPhotos: PhotosInForm = PhotosInForm(since + 1, next.mealId, stored = emptyList())) {
        synchronized(lock) {
            if (form.value != null || opened != since) return
            askDiscard.value = false
            queue.open(itsPhotos)
            form.value = next.copy(opening = itsPhotos.opening)
            opened = itsPhotos.opening
        }
    }

    /** Closes [open], and with it its photos: the new ones and those that wait go, and the capture file of a camera still open. */
    private fun close(open: MealForm) {
        synchronized(lock) {
            if (!form.compareAndSet(open, null)) return
            queue.close(open.opening)
            askDiscard.value = false
        }
    }

    /** The photos of [open], or null once it closed. */
    private fun photosOf(open: MealForm): PhotosInForm? = queue.state.value.form?.takeIf { it.opening == open.opening }

    /** True if [open] differs from what it opened with: a field, a removed photo, or a new one, also while that one is on the way. */
    private fun hasChange(open: MealForm): Boolean =
        open.kind != open.start.kind ||
            MealText.savedName(open.name) != open.start.name ||
            open.dayTime != open.start.dayTime ||
            MealText.savedNote(open.note) != open.start.note ||
            photosOf(open)?.let { it.isChanged || it.isAdding } == true

    /** The meal [id] is deleted. A form open on it closes and its new photos go. One that is saving ends by its write. */
    private fun closeIfOpenOn(id: String) {
        val open = form.value ?: return
        if (open.mealId == id && !open.saving) close(open)
    }

    /** Changes the open form by [edit]. While Save writes, the form takes no change. */
    private fun change(edit: (MealForm) -> MealForm) {
        form.update { open -> open?.let { if (it.saving) it else edit(it) } }
    }

    /**
     * Keeps [open] and its photos [now] in [saved], with whether it held a
     * new photo, a photo being made or an open camera, which a stop loses,
     * and while Save writes with the `id` of a record that it makes. A
     * closed form keeps only its number there ([opened]): what was typed
     * leaves Android's saved state with it.
     */
    private fun keep(open: MealForm?, now: PhotosInForm?) {
        saved[OPEN] = open != null
        if (open == null) {
            FORM_KEYS.forEach { saved.remove<Any>(it) }
            return
        }
        saved[OPENING] = open.opening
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
        val its = now?.takeIf { it.opening == open.opening }
        saved[REMOVED] = ArrayList(its?.removed.orEmpty())
        saved[LOST] = its != null && (its.areLost || its.new.isNotEmpty() || its.step.isMaking || its.step == PhotoStep.CAMERA)
        // The picker's answer still comes after a stop (docs/architecture/security-screens.md, "Pickers and the share sheet").
        saved[CHOOSING] = its?.step == PhotoStep.PICKER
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
            // An older version kept no number: its form is the first one.
            opening = opened.coerceAtLeast(1),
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
     * Opens [kept], the form that [saved] kept, with its number, unless
     * another form opened since [since]. It comes without its new photos. A
     * photo picker that was open when Meals stopped stays open until its
     * answer comes, and gives that answer to this form, also after another
     * stop.
     */
    private fun restore(kept: MealForm, since: Int) = open(
        kept,
        since,
        PhotosInForm(
            opening = kept.opening,
            ownerId = kept.mealId,
            stored = emptyList(),
            removed = saved.get<ArrayList<String>>(REMOVED).orEmpty().toSet(),
            areLost = saved.get<Boolean>(LOST) == true,
            step = if (saved.get<Boolean>(CHOOSING) == true) PhotoStep.PICKER else PhotoStep.NONE,
        ),
    )

    private companion object {
        const val OPEN = "meal_form_open"
        const val OPENING = "meal_form_opening"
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

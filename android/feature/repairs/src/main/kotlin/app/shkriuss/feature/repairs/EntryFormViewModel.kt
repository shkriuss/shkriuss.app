package app.shkriuss.feature.repairs

import android.database.SQLException
import android.net.Uri
import android.os.Bundle
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.shkriuss.core.data.TRY_AGAIN_MILLIS
import app.shkriuss.core.money.Currencies
import app.shkriuss.core.photos.FormPhotos
import app.shkriuss.core.photos.PhotoAdds
import app.shkriuss.core.photos.PhotoCamera
import app.shkriuss.core.photos.PhotoForm
import app.shkriuss.core.photos.PhotoQueue
import app.shkriuss.core.photos.PhotoSource
import app.shkriuss.core.photos.PhotosInForm
import app.shkriuss.core.photos.PhotosOnScreen
import app.shkriuss.core.photos.files.CopyTarget
import app.shkriuss.core.photos.files.StreamReader
import java.time.LocalDate
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.runningFold
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.withContext

/** What stands around the fields of the open entry form. The fields are in [EntryFormViewModel.form]. */
data class EntryFormScreen(
    /** The shown things by name, for the dialog "Thing". Other comes before them. */
    val things: List<Thing> = emptyList(),
    /** The thing that the form names, or null for Other: also if that thing is deleted or not here. */
    val thing: Thing? = null,
    /** False while no read of the things has worked, so that nobody can say whether the form names a thing or Other. */
    val isThingKnown: Boolean = false,
    /** The photos. */
    val photos: FormPhotos = FormPhotos(),
    /** Today, the last day of the date picker and the first of the next one's. */
    val today: LocalDate = EntryDays.FIRST,
    /** True while **Add a next one** may be pressed. */
    val canAddNext: Boolean = false,
    /** True while **Log it** shows: the form edits an entry with a next one, and has no change. */
    val offersLogIt: Boolean = false,
    /** True for "Could not open your repairs." in the form, which keeps what was typed. */
    val couldNotRead: Boolean = false,
)

/**
 * The ViewModel of the entry form, of **Log it** and of the photo view over
 * the form (docs/apps/repairs/spec.md, "The entry form", "Log it" and "A
 * press twice or late").
 *
 * - **One press at a time.** While Save writes, or **Log it** opens the next
 *   form, no other press and no change counts.
 * - **A Save that the database refuses** changes nothing, and the form stays
 *   with what was typed and its new photos.
 * - **The form closes if its entry is deleted elsewhere.** While Save
 *   writes, the answer of the write decides.
 * - **Android keeps the open form** in [saved], without its new photos. If a
 *   stop came after its Save was written, the form does not come back:
 *   another Save would add the entry, or the photos, twice.
 *
 * Forms open on the main thread only. What must outlive the screen runs in
 * [writes], which lives as long as the app: a Save, a delete, and the end of
 * new photos. [afterClose] runs after each form: the move of the file keys
 * waits for that.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class EntryFormViewModel(
    private val repository: RepairsRepository,
    adds: PhotoAdds,
    camera: PhotoCamera,
    reader: StreamReader,
    private val snackbars: RepairsSnackbars,
    private val now: PhoneNow,
    private val saved: SavedStateHandle,
    private val writes: CoroutineScope,
    private val work: CoroutineContext,
    /** True while Repairs is on the screen and unlocked. */
    fileKeysUsable: Flow<Boolean>,
    /** Runs on the main thread after each Save of an entry with a next one: [RemindersViewModel.ask]. */
    private val savedWithNext: () -> Unit,
    private val afterClose: suspend () -> Unit,
) : ViewModel(), PhotoForm {
    private val open = MutableStateFlow<EntryForm?>(null)
    private val records = EntryPhotos(repository)
    private val queue = PhotoQueue(records, adds, camera, { snackbars.tell(RepairsMessage.PhotoNotAdded(it)) }, writes, work, afterClose)
    private val photos = PhotosOnScreen(queue, records, reader, fileKeysUsable, { snackbars.tell(RepairsMessage.Copied(it)) }, writes, work)

    /**
     * The number of the form that opened last. Android keeps it too, and it only grows: what Android keeps of an open
     * picker hangs on the number of its form, and would open the picker over another entry if a number came twice.
     */
    private var openings: Int = saved[OPENINGS] ?: 0
    private var reading: Job? = null

    /** The open form, or null. What is typed is in it at once. */
    val form: StateFlow<EntryForm?> = open.asStateFlow()

    /** What a read of the entry of the form [opening] gave. */
    private class ReadEntry(val opening: Int, val entry: Result<Entry?>)

    /** The entry of the open form as it is stored, read again after each write. Null for a new one. */
    private val stored: StateFlow<ReadEntry?> = open.map { form -> form?.let { it.opening to it.entryId } }.distinctUntilChanged()
        .flatMapLatest { opened ->
            val (opening, id) = opened ?: return@flatMapLatest flowOf(null)
            if (id == null) flowOf(null) else repository.entry(id).map { ReadEntry(opening, it) }
        }
        .stateIn(viewModelScope + work, SharingStarted.Eagerly, null)

    /** The shown things by name, as the last read that worked gave them, or null before one has. [failed]: the last read did not work. */
    private class ReadThings(val shown: List<Thing>? = null, val failed: Boolean = false)

    /** The things for the form. A read that fails leaves the ones before: the form goes on naming its thing, not Other. */
    private val things: StateFlow<ReadThings> = combine(
        repository.thingNames().runningFold(ReadThings()) { before, read -> ReadThings(read.getOrDefault(before.shown), read.isFailure) },
        now.reading.map { it.language }.distinctUntilChanged(),
    ) { read, language -> ReadThings(read.shown?.byName(language), read.failed) }
        .stateIn(viewModelScope + work, SharingStarted.Eagerly, ReadThings())

    /** What stands around the fields. */
    val screen: StateFlow<EntryFormScreen> = combine(
        combine(open, queue.state, stored, ::Triple),
        things,
        photos.shown,
        now.reading,
    ) { (form, queued, entry), things, photos, phone ->
        if (form == null) return@combine EntryFormScreen()
        EntryFormScreen(
            things = things.shown.orEmpty(),
            thing = things.shown?.firstOrNull { it.id == form.fields.thingId },
            isThingKnown = things.shown != null || form.fields.thingId == OTHER,
            photos = photos.of(form.opening, RepairsLimits.MOST_PHOTOS).let { if (it.areKnown) it else it.copy(freePlaces = 0, canAdd = false) },
            today = phone.today,
            canAddNext = NextOnes.canBeSet(phone.today),
            offersLogIt = canBeLogged(form, queued.form),
            couldNotRead = things.failed || entry?.entry?.isFailure == true || photos.areUnread,
        )
    }.stateIn(viewModelScope + work, SharingStarted.Eagerly, EntryFormScreen())

    init {
        val kept = saved.get<Bundle>(FORM)?.let(KeptForm::of)
        if (kept != null && kept.form.makes == null) showAgain(kept)
        // On the main thread, where Android reads what is kept.
        viewModelScope.launch {
            kept?.form?.makes?.let { id -> if (isToComeBack(id)) showAgain(kept) }
            // What is open now, never what the change came with: after a Save, that can still be the form from before it.
            combine(open, queue.state) { _, _ -> }.collect { keep(open.value, queue.state.value.form) }
        }
        viewModelScope.launch(work) {
            // Again after each change of the form too: one whose Save was refused may have lost its entry meanwhile.
            // And again once the queue has the photos of the form: the read of the entry can come before that.
            val inQueue = queue.state.map { it.form?.opening }.distinctUntilChanged()
            combine(open, stored, inQueue, ::Triple).collect { (form, read) ->
                if (form == null || read?.opening != form.opening) return@collect
                read.entry.onSuccess { entry ->
                    if (entry != null) queue.storedAre(form.opening, entry.photos.map { it.asFile }) else if (!form.isSaving) close(form)
                }
            }
        }
    }

    /**
     * True if the Save that makes the record [id] was not written. False also
     * once another form opens while this is asked: that one stays then.
     */
    private suspend fun isToComeBack(id: String): Boolean =
        merge(flow { emit(!wasWritten(id)) }, open.filter { it != null }.map { false }).first()

    /** True if the Save that makes the record [id] was written. If it still runs, this waits for its end, and it asks until the database answers. */
    private suspend fun wasWritten(id: String): Boolean {
        while (true) {
            try {
                return withContext(work) { repository.isStored(id) }
            } catch (_: SQLException) {
                delay(TRY_AGAIN_MILLIS)
            }
        }
    }

    /** A closed form is kept as null, never taken out: AndroidX passes over an empty [saved], and would bring back the form that it held at the last turn of the phone. */
    private fun keep(form: EntryForm?, photos: PhotosInForm?) {
        saved[FORM] = form?.let { KeptForm.toBundle(it, photos?.takeIf { photos -> photos.opening == form.opening }) }
    }

    /** Opens [next] with [itsPhotos], unless a form is open. */
    private fun show(next: EntryForm, itsPhotos: PhotosInForm): Boolean = replace(null, next, itsPhotos)

    /** Opens the form that Android [kept] over a stop, under the number it had, so that its open picker comes back with it. */
    private fun showAgain(kept: KeptForm) = replace(null, kept.form.copy(makes = null), kept.photos, opening = openings)

    /** Puts the form [next] with [itsPhotos] in the place of [before], on the main thread: no press comes before the photos are there too. */
    private fun replace(before: EntryForm?, next: EntryForm, itsPhotos: PhotosInForm, opening: Int = openings + 1): Boolean {
        if (!open.compareAndSet(before, next.copy(opening = opening))) return false
        openings = opening
        saved[OPENINGS] = opening
        queue.open(itsPhotos.copy(opening = opening))
        return true
    }

    /** **Add an entry** in the thing [thingId], or in [OTHER], dated today. With 20,000 shown entries, only a snackbar shows. */
    fun openNew(thingId: String) = openWith {
        val phone = now.check()
        newForm(EntryContent(thingId, EntryKind.REPAIR, title = "", phone.today, cost = null, note = "", next = null), phone)?.let { it to emptyList() }
    }

    /** A tap on the entry [id], or on its notification. If it was deleted in that moment, nothing opens. */
    fun openEdit(id: String) = openWith {
        val phone = now.check()
        repository.findEntry(id)?.let { EntryForm.opening(id, it.content, startCurrency(phone), phone) to it.photos }
    }

    /** True while a form is open, or on its way. One that was swiped away while Save writes is not. */
    val isTaken: Boolean
        get() = open.value?.isAway == false || reading?.isActive == true

    /** Opens the form that [read] gives, with the stored photos of its entry. A second press, while one opens or is open, opens no other. */
    private fun openWith(read: suspend () -> Pair<EntryForm, List<Photo>>?) {
        if (isTaken) return
        reading = viewModelScope.launch {
            // A form that was swiped away while its Save writes ends first, or shows again.
            if (open.first { it?.isAway != true } != null) return@launch
            val (next, photos) = readForForm(read) ?: return@launch
            show(next, PhotosInForm(opening = 0, next.entryId, photos.map { it.asFile }))
        }
    }

    /** What [read] gives. If the database refuses it, a snackbar says so, and no form opens. */
    private suspend fun <T> readForForm(read: suspend () -> T?): T? = withContext(work) {
        try {
            read()
        } catch (_: SQLException) {
            snackbars.show(RepairsMessage.NotChanged)
            null
        }
    }

    /** The form of a new entry that opens with [content], or null, with a snackbar, if Repairs keeps no more entries. */
    private suspend fun newForm(content: EntryContent, phone: PhoneReading, currency: String? = null, logged: LoggedEntry? = null): EntryForm? {
        if (repository.isFull()) {
            snackbars.show(RepairsMessage.TooManyEntries)
            return null
        }
        return EntryForm.opening(id = null, content, currency ?: startCurrency(phone), phone, logged)
    }

    /** The currency of a form with no cost: that of the entry with a cost made last, or that of the phone's region (docs/apps/repairs/spec.md, "Money", point 3). */
    private suspend fun startCurrency(phone: PhoneReading): String = repository.lastCurrency() ?: Currencies.defaultFor(phone.language)

    /** What stands under **In use** in the currency dialog: the currency of the form, and those of the shown entries with a cost. */
    suspend fun currenciesInUse(): Set<String> = setOfNotNull(open.value?.fields?.currency) + withContext(work) { repository.currenciesInUse() }

    /** The user typed in **What was done**. */
    fun onTitleChange(typed: String) = change { it.copy(title = TextLimits.TITLE.inField(typed)) }

    /** **Repair** or **Service**. */
    fun onKindChange(kind: EntryKind) = change { it.copy(kind = kind) }

    /** The dialog "Thing" chose the thing [id], or [OTHER]. Other, chosen where Other shows already, changes nothing: the entry may still name a thing that comes back. */
    fun onThingChange(id: String) {
        val shown = things.value.shown
        change { if (id == OTHER && shown != null && shown.none { thing -> thing.id == it.thingId }) it else it.copy(thingId = id) }
    }

    /** The date picker chose [day]. */
    fun onDayChange(day: LocalDate) = change { it.copy(day = day.coerceIn(EntryDays.FIRST, EntryDays.LAST)) }

    /** The user typed in **Cost**. */
    fun onCostChange(typed: String) = change { it.copy(cost = typed) }

    /** The currency dialog chose [currency]. What is typed in **Cost** stays, also if the new currency has other decimal places: Save then says so. */
    fun onCurrencyChange(currency: String) = change { if (Currencies.isCode(currency)) it.copy(currency = currency) else it }

    /** The user typed in **Note**. */
    fun onNoteChange(typed: String) = change { it.copy(note = TextLimits.NOTE.inField(typed)) }

    /** **Add a next one**: one year after the date, at 09:00 ([NextOnes.after]). */
    fun addNext() {
        val today = now.check().today
        change { if (it.next == null && NextOnes.canBeSet(today)) it.copy(next = NextOnes.after(it.day, today)) else it }
    }

    /** The date picker of the next one chose [day]. */
    fun onNextDayChange(day: LocalDate) = change { it.copy(next = it.next?.copy(day = day.coerceIn(EntryDays.FIRST, NextOnes.LAST_DAY))) }

    /** The time picker of the next one chose [minute], in minutes after midnight. */
    fun onNextMinuteChange(minute: Int) = change { it.copy(next = it.next?.copy(minute = minute.coerceIn(RepairsRules.MINUTES))) }

    /** True if the time picker of the next one refuses [minute]: "That time has passed." */
    fun refusesNextMinute(minute: Int): Boolean {
        val form = open.value ?: return false
        val next = form.fields.next ?: return false
        return form.hasPassed(next.copy(minute = minute), now.check())
    }

    /** **Remove** at the next one. */
    fun removeNext() = change { it.copy(next = null) }

    /** Changes the fields, while the form takes presses. The words that show under them follow. */
    private fun change(edit: (EntryFields) -> EntryFields) {
        val phone = now.reading.value
        open.update { form ->
            if (form == null || !form.takesPresses) return@update form
            val changed = form.copy(fields = edit(form.fields))
            if (form.problems.any) changed.copy(problems = form.problems.following(changed.problemsAt(phone))) else changed
        }
    }

    /** **Save**. It does nothing while a photo is on the way. */
    fun save() {
        val form = open.value?.takeIf { it.takesPresses } ?: return
        val phone = now.check()
        val problems = form.problemsAt(phone)
        if (problems.any) {
            open.compareAndSet(form, form.copy(problems = problems, refusals = form.refusals + 1, saveProblem = null))
            return
        }
        val itsPhotos = queue.freeze(form.opening)?.let { PhotoChanges(it.new, it.removed) } ?: return
        val content = form.content(phone)
        val changes = EntryChanges.of(form.opened, content, itsPhotos)
        if (form.entryId != null && changes.isEmpty) {
            close(form)
            return
        }
        val saving = form.copy(
            problems = EntryProblems.NONE,
            saveProblem = null,
            busyWith = FormWork.SAVING,
            makes = if (form.entryId == null) repository.newEntryId() else itsPhotos.new.firstOrNull()?.id,
        )
        // Only the end of the form can come first: its entry was deleted in this moment.
        if (!open.compareAndSet(form, saving)) return
        // Kept before the write begins: after a stop, the form that comes back asks whether this Save was written.
        keep(saving, queue.state.value.form)
        writes.launch(work) {
            val problem = try {
                val pressed = phone.millis
                if (saving.entryId == null) add(saving, content, itsPhotos, pressed) else change(saving, saving.entryId, content, changes, pressed)
            } catch (_: SQLException) {
                SaveProblem.REFUSED
            }
            if (problem == null) afterClose() else stayOpen(saving, problem)
        }
    }

    /** Writes the new entry of [saving], and with **Log it** also the old one. Why nothing was written, or null. */
    private suspend fun add(saving: EntryForm, content: EntryContent, itsPhotos: PhotoChanges, pressed: Long): SaveProblem? {
        if (!repository.addEntry(checkNotNull(saving.makes), content, itsPhotos.new, saving.logged, pressed)) return SaveProblem.TOO_MANY_ENTRIES
        queue.letGo(saving.opening)
        end(saving)
        snackbars.show(RepairsMessage.EntryAdded)
        saved(content)
        return null
    }

    /** Writes [changes] of the entry [id], which make it [content]. If it was deleted in this moment, nothing is written, and the new photos go. */
    private suspend fun change(saving: EntryForm, id: String, content: EntryContent, changes: EntryChanges, pressed: Long): SaveProblem? {
        val isGone = repository.changeEntry(id, changes, turns = snackbars, pressed) == Written.GONE
        if (isGone) queue.close(saving.opening) else queue.letGo(saving.opening)
        end(saving)
        if (!isGone) saved(content)
        return null
    }

    private fun saved(content: EntryContent) {
        if (content.next != null) viewModelScope.launch { savedWithNext() }
    }

    private fun end(form: EntryForm) = open.update { now -> now.takeIf { it?.opening != form.opening } }

    /** The Save of [saving] wrote nothing. The form shows again, and says why. If its ViewModel is gone, nobody can see it: it ends. */
    private fun stayOpen(saving: EntryForm, problem: SaveProblem) {
        queue.thaw(saving.opening)
        val now = open.updateAndGet { form ->
            if (form?.opening != saving.opening) form else form.copy(busyWith = null, isAway = false, makes = null, saveProblem = problem)
        }
        if (now?.opening == saving.opening && now.isLeft) close(now)
    }

    /**
     * **Log it**: closes the form and opens a new one for the same work
     * today, with the same thing, kind and words, and with the currency of
     * the old cost. Its Save takes the next one from this entry. **Cancel**
     * there leaves this entry as it is.
     */
    fun logIt() {
        val form = open.value ?: return
        val old = form.first
        val next = old.next ?: return
        if (form.entryId == null || !canBeLogged(form, queue.state.value.form)) return
        val leaving = form.copy(busyWith = FormWork.LOGGING)
        if (!open.compareAndSet(form, leaving)) return
        viewModelScope.launch {
            val following = readForForm {
                val phone = now.check()
                val content = EntryContent(old.thingId, old.kind, old.title, phone.today, cost = null, note = "", next = null)
                newForm(content, phone, currency = form.firstCost?.currency, logged = LoggedEntry(form.entryId, next))
            }
            if (following == null) open.compareAndSet(leaving, form) else replace(leaving, following, PhotosInForm(opening = 0, ownerId = null, emptyList()))
        }
    }

    /** True if **Log it** may be pressed in [form] with [photos]. */
    private fun canBeLogged(form: EntryForm, photos: PhotosInForm?): Boolean =
        form.entryId != null && form.first.next != null && form.takesPresses && !form.isTyped && photos?.opening == form.opening && !photos.losesByClosing

    /** **Delete**. The form closes at once, so that a second press finds none, and its new photos go. The snackbar offers **Undo**. */
    fun delete() {
        val form = open.value?.takeIf { it.takesPresses } ?: return
        val id = form.entryId ?: return
        // Read at the press: if Repairs leaves the screen before the delete is written, its Undo is over.
        val leaves = snackbars.leaveCount()
        if (!close(form)) return
        writes.launch(work) {
            try {
                snackbars.offer(leaves, deleting = id) { repository.deleteEntry(id)?.let(RepairsMessage::Deleted) }
            } catch (_: SQLException) {
                snackbars.show(RepairsMessage.NotChanged)
            }
        }
    }

    /** **Cancel**: the form closes, nothing is written, and its new photos go. */
    fun cancel() {
        open.value?.takeIf { it.takesPresses }?.let(::close)
    }

    /**
     * Back, a swipe down or a tap outside. As [cancel], but a form with a
     * change, or a new entry whose Save was refused, asks "Discard your
     * changes?" first. While Save writes, only the sheet goes.
     */
    fun dismiss() {
        val form = open.value ?: return
        val hasChange = form.isTyped || queue.state.value.form?.losesByClosing == true || (form.entryId == null && form.saveProblem != null)
        when {
            form.isSaving -> if (!open.compareAndSet(form, form.copy(isAway = true))) dismiss()
            form.asksDiscard -> Unit
            hasChange && form.takesPresses -> if (!open.compareAndSet(form, form.copy(asksDiscard = true))) dismiss()
            else -> if (!close(form)) dismiss()
        }
    }

    /** **Discard** in the question. */
    fun discard() {
        open.value?.takeIf { it.asksDiscard }?.let(::close)
    }

    /** **Keep editing** in the question, or Back from it. */
    fun keepEditing() = open.update { it?.copy(asksDiscard = false) }

    /** Closes [form] without a Save: its new photos go. False if it is not the open form any more. */
    private fun close(form: EntryForm): Boolean {
        if (!open.compareAndSet(form, null)) return false
        queue.close(form.opening)
        return true
    }

    override fun onCleared() {
        // A form that is saving ends with its write.
        val form = open.updateAndGet { it?.copy(isLeft = true) }
        if (form?.isSaving == false) close(form)
    }

    /** A tap on the photo [id] opens the photo view. */
    fun openPhoto(id: String) = queue.view(id)

    /** Back in the photo view. */
    fun closePhoto() = queue.view(null)

    /** **Remove** on the photo [id]. */
    fun removePhoto(id: String) {
        if (takesPresses) queue.remove(id)
    }

    /** Reads again whether the photos can be opened, as when Repairs comes back from a screen of `core/security`, or after an image that met damage. */
    fun checkPhotos() = photos.check()

    /** True while a press on a photo or on the buttons of **Photos** counts. The queue does not know of **Log it**, or of the question. */
    private val takesPresses: Boolean
        get() = open.value?.takesPresses == true

    /** True once the stored photos are known. Until then, a full entry would look as if it had places left. */
    private val areKnown: Boolean
        get() = queue.state.value.form?.stored != null

    override fun takePhoto(): Boolean = takesPresses && areKnown && queue.takePhoto()

    override val captureUri: Uri?
        get() = queue.captureUri

    override fun noCameraApp() = queue.noCameraApp()

    override fun cameraReturned(tookPhoto: Boolean) = queue.cameraReturned(tookPhoto)

    override fun choosePhotos(): Int? = if (takesPresses && areKnown) queue.choosePhotos() else null

    override fun photosPicked(picked: List<PhotoSource>) = queue.photosPicked(picked)

    override val isCopying: Boolean
        get() = photos.isCopying

    /** `repair-2026-12-24-2.jpg`: the date of the entry, and the number of the photo that shows (docs/apps/repairs/spec.md, "Photos", point 3). */
    override fun copyName(): String? {
        val now = queue.state.value.form ?: return null
        val number = now.shown.indexOfFirst { it.id == now.viewed } + 1
        val form = open.value?.takeIf { number > 0 } ?: return null
        return "repair-${form.fields.day}-$number.jpg"
    }

    override fun saveCopyOf(photoId: String, target: CopyTarget) = photos.saveCopy(photoId, target)

    private companion object {
        /** Where Android keeps the open form. */
        const val FORM = "entryForm"

        /** Where Android keeps the number of the form that opened last. */
        const val OPENINGS = "entryFormOpenings"
    }
}

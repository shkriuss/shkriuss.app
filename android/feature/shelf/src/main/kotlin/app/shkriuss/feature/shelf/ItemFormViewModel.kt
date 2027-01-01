package app.shkriuss.feature.shelf

import android.database.SQLException
import android.net.Uri
import android.os.Bundle
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.shkriuss.core.data.TRY_AGAIN_MILLIS
import app.shkriuss.core.photos.PhotoAdds
import app.shkriuss.core.photos.PhotoCamera
import app.shkriuss.core.photos.PhotoForm
import app.shkriuss.core.photos.PhotoQueue
import app.shkriuss.core.photos.PhotoSource
import app.shkriuss.core.photos.PhotosInForm
import app.shkriuss.core.photos.PhotosOnScreen
import app.shkriuss.core.photos.files.CopyTarget
import app.shkriuss.core.photos.files.StreamReader
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The ViewModel of the item form and of the photo view over it
 * (docs/apps/shelf/spec.md, "The item form", "The photo view" and "A press
 * twice or late").
 *
 * - **Save** takes one press at a time. A wrong field shows its words and
 *   nothing is written. A Save that the database refuses leaves the form as
 *   it is, with its new photos.
 * - The form closes when its item is deleted elsewhere. While Save writes,
 *   the answer of the write decides.
 * - Android keeps the open form in [saved], without its new photos. If its
 *   Save was written before a stop, the form does not come back: a second
 *   Save would add the item or the photos twice.
 *
 * The writes run in [writes], which lives as long as the app, so that a
 * press counts also when the screen goes at once. What is typed is in
 * [state] at once; what is read follows. [afterClose] runs after each form:
 * the move of the file keys goes on.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ItemFormViewModel(
    private val repository: ShelfRepository,
    adds: PhotoAdds,
    camera: PhotoCamera,
    reader: StreamReader,
    private val snackbars: ShelfSnackbars,
    language: PhoneLanguage,
    private val saved: SavedStateHandle,
    private val writes: CoroutineScope,
    private val work: CoroutineContext,
    /** True while Shelf is on the screen and its gate is open. */
    fileKeysUsable: Flow<Boolean>,
    private val afterClose: suspend () -> Unit,
) : ViewModel(), PhotoForm {
    private val screen = MutableStateFlow(ItemFormScreen())
    private val records = ItemPhotos(repository)
    private val photos = PhotoQueue(records, adds, camera, { snackbars.tell(ShelfMessage.PhotoNotAdded(it)) }, writes, work, afterClose)
    private val views = PhotosOnScreen(photos, records, reader, fileKeysUsable, { snackbars.tell(ShelfMessage.Copied(it)) }, writes, work)

    /** How many forms opened, also before a stop: Android keeps the open chooser of a form under the number of that form. */
    private var openings = saved[OPENINGS] ?: 0
    private var reading: Job? = null

    /** What the form shows. */
    val state: StateFlow<ItemFormScreen> = screen.asStateFlow()

    /** The place dialog that **New place** opens over the form. */
    val placeDialog: PlaceDialog = PlaceDialog(repository, viewModelScope, writes, work)

    /** The open form, or null: again after each change of it. */
    private val form: Flow<ItemForm?> = screen.map { it.form }.distinctUntilChanged()

    init {
        val kept = saved.get<Bundle>(FORM)?.let { KeptForm.of(it, openings) }
        if (kept != null && kept.makes == null) bringBack(kept)
        // On the main thread, where Android reads what is kept.
        viewModelScope.launch {
            if (kept?.makes != null) bringBackUnlessWritten(kept, kept.makes)
            // What is open now, never what the change came with: after a Save, that can still be the form from before it.
            combine(form, photos.state) { _, _ -> }.collect {
                val open = screen.value.form
                keep(open, photos.state.value.form?.takeIf { it.opening == open?.opening })
            }
        }
        viewModelScope.launch(work) { followItem() }
        viewModelScope.launch(work) {
            combine(repository.placesAndCounts(), language.current) { read, locale -> read.map { it.places.inOrder(locale) } }
                .collect { read -> screen.update { it.copy(places = read.getOrDefault(it.places), arePlacesUnread = read.isFailure) } }
        }
        viewModelScope.launch(work) { views.shown.collect { shown -> screen.update { it.copy(itsPhotos = shown) } } }
    }

    /** What a read of the item of the form [opening] gave. */
    private class ReadItem(val opening: Int, val item: Result<Item?>)

    /** Follows the item of the open form: its photos, and that it is still there. A form whose Save was refused meanwhile is looked at again. */
    private suspend fun followItem() {
        val read = form.map { open -> open?.let { it.opening to it.itemId } }.distinctUntilChanged().flatMapLatest { opened ->
            val itemId = opened?.second ?: return@flatMapLatest flowOf(null)
            repository.item(itemId).map { ReadItem(opened.first, it) }
        }
        combine(form, read) { open, item -> open to item }.collect { (open, item) ->
            screen.update { it.copy(isItemUnread = item?.item?.isFailure == true) }
            if (open == null || item?.opening != open.opening) return@collect
            item.item.onSuccess { stored ->
                if (stored != null) photos.storedAre(open.opening, stored.photos.sizes()) else if (!open.isSaving) close(open)
            }
        }
    }

    /** **Add an item** in the place [placeId]. With 10,000 shown items, a snackbar says that Shelf keeps no more. */
    fun openNew(placeId: String = NO_PLACE) = openWith {
        if (repository.itemCount() < ShelfLimits.MOST_ITEMS) {
            ItemForm.new(placeId) to emptyList()
        } else {
            snackbars.show(ShelfMessage.TooManyItems)
            null
        }
    }

    /** A tap on the item [id]. If it was deleted in that moment, nothing opens. */
    fun openEdit(id: String) = openWith {
        repository.findItem(id)?.let { ItemForm(id, first = it.content) to it.photos }
    }

    /** Opens the form that [read] gives, with the stored photos. Not while one is open or being read: a second press opens no other. */
    private fun openWith(read: suspend () -> Pair<ItemForm, List<Photo>>?) {
        if (screen.value.form?.isAway == false || reading?.isActive == true) return
        val opening = ++openings
        reading = viewModelScope.launch(work) {
            // A form whose sheet is gone while Save writes ends first, or shows again.
            if (form.first { it?.isAway != true } != null) return@launch
            try {
                val (next, stored) = read() ?: return@launch
                show(next.copy(opening = opening), PhotosInForm(opening, next.itemId, stored.sizes()))
            } catch (_: SQLException) {
                snackbars.show(ShelfMessage.NotChanged)
            }
        }
    }

    /** Shows [next], unless a form is open. Its photos come first: without them, a **Save** would do nothing. */
    private fun show(next: ItemForm, itsPhotos: PhotosInForm) {
        // One at a time: a form that comes back after a stop, and one that a tap opens, can come together.
        synchronized(photos) {
            if (screen.value.form != null) return
            photos.open(itsPhotos.copy(opening = next.opening))
            screen.update { it.copy(form = next) }
        }
    }

    private fun bringBack(kept: KeptForm) = show(kept.form, kept.photos)

    /** Until it is known whether the Save that made [id] was written, [saved] stays as it is, for another stop. Another form that opens meanwhile takes its place. */
    private suspend fun bringBackUnlessWritten(kept: KeptForm, id: String) {
        val isWritten = merge(flow { emit(isStored(id)) }, form.filterNotNull().map { true }).first()
        if (!isWritten) bringBack(kept)
    }

    private suspend fun isStored(id: String): Boolean {
        while (true) {
            try {
                return withContext(work) { repository.isStored(id) }
            } catch (_: SQLException) {
                delay(TRY_AGAIN_MILLIS)
            }
        }
    }

    /**
     * Gives [open] and [now], its photos, to Android. [now] is null while
     * they are on their way: they come first and go last. With no form it
     * keeps null, and never removes the entry: AndroidX passes over a
     * [SavedStateHandle] with nothing in it, and would keep the form as it
     * was at the last turn of the phone. That form would come back after a
     * stop. The number of the last form stays too, so that no other form
     * gets it.
     */
    private fun keep(open: ItemForm?, now: PhotosInForm?) {
        if (open == null) {
            saved[FORM] = null
        } else if (now != null) {
            saved[FORM] = KeptForm.toBundle(open, now)
            saved[OPENINGS] = open.opening
        }
    }

    /** The user typed in **Name**. */
    fun onNameChange(typed: String) = change { it.copy(name = ShelfText.ITEM_NAME.inField(typed)) }

    /** The dialog "Place" chose the place [id], or [NO_PLACE]. The spot stays as it is typed. */
    fun onPlaceChange(id: String) = change { it.copy(placeId = id) }

    /** The user typed in **Exact spot**. */
    fun onSpotChange(typed: String) = change { it.copy(spot = ShelfText.SPOT.inField(typed)) }

    /** The user typed in **How many**. */
    fun onPiecesChange(typed: String) = change { it.copy(pieces = ShelfText.oneLine(typed)) }

    /** The user typed in **Note**. */
    fun onNoteChange(typed: String) = change { it.copy(note = ShelfText.NOTE.inField(typed)) }

    /** **New place** in the dialog "Place": the new place is chosen in this form once it is stored. */
    fun newPlace() {
        val open = screen.value.form?.takeIf { it.takesPresses } ?: return
        placeDialog.openNew { id -> if (screen.value.form?.opening == open.opening) onPlaceChange(id) }
    }

    /** Changes the fields of the open form. The words that show follow. */
    private fun change(edit: (ItemFields) -> ItemFields) {
        update { open ->
            if (!open.takesPresses) return@update open
            val fields = edit(open.fields)
            open.copy(fields = fields, problems = open.problems.following(ItemProblems.of(fields)))
        }
    }

    /** **Save**. It does nothing while a photo is on the way. */
    fun save() {
        val open = screen.value.form?.takeIf { it.takesPresses } ?: return
        if (photos.state.value.form?.isAdding == true) return
        val content = open.fields.toContent()
        if (content == null) {
            replace(open, open.copy(problems = ItemProblems.of(open.fields), refusals = open.refusals + 1, saveProblem = null))
            return
        }
        val itsPhotos = photos.freeze(open.opening)?.let { PhotoEdit(it.new, it.removed) } ?: return
        if (open.itemId != null && ItemEdit.between(open.first, content, itsPhotos).isEmpty) {
            if (!close(open)) photos.thaw(open.opening)
            return
        }
        val makes = if (open.itemId == null) repository.newItemId() else itsPhotos.new.firstOrNull()?.id
        val saving = open.copy(problems = ItemProblems.NONE, saveProblem = null, isSaving = true, makes = makes)
        // Replaced only by the end of the form, as when its item is deleted now: then there is nothing to save. Or by a place that was made
        // in this moment: then the next press saves with it.
        if (!replace(open, saving)) {
            photos.thaw(open.opening)
            return
        }
        // Before the write starts: after a stop, the form that comes back asks whether this Save was written.
        keep(saving, photos.state.value.form)
        writes.launch(work) {
            val problem = try {
                write(saving, content, itsPhotos)
            } catch (_: SQLException) {
                SaveProblem.NOT_SAVED
            }
            if (problem == null) afterClose() else goOn(saving, problem)
        }
    }

    /** Writes what [saving] holds, and ends the form. Gives why it wrote nothing, or null. */
    private suspend fun write(saving: ItemForm, content: ItemContent, itsPhotos: PhotoEdit): SaveProblem? {
        if (saving.itemId == null) {
            if (!repository.addItem(checkNotNull(saving.makes), content, itsPhotos.new)) return SaveProblem.TOO_MANY_ITEMS
            photos.letGo(saving.opening)
            end(saving.opening)
            snackbars.show(ShelfMessage.ItemAdded)
            return null
        }
        // If the item was deleted in this moment, nothing is written, and the new photos go.
        val written = repository.changeItem(saving.itemId, ItemEdit.between(saving.first, content, itsPhotos), turns = snackbars)
        if (written == Written.IS_GONE) photos.close(saving.opening) else photos.letGo(saving.opening)
        end(saving.opening)
        return null
    }

    private fun end(opening: Int) {
        update { open -> open.takeIf { it.opening != opening } }
    }

    /** The Save of [saving] wrote nothing: the form shows again as it was, and says why. If its screen is gone for good, it ends. */
    private fun goOn(saving: ItemForm, problem: SaveProblem) {
        photos.thaw(saving.opening)
        val open = update { it.copy(isSaving = false, isAway = false, makes = null, saveProblem = problem) }
        if (open?.isAbandoned == true) close(open)
    }

    /** **Delete** in "Edit item". The form closes at once, so a second press finds none. The snackbar offers **Undo**. */
    fun delete() {
        val open = screen.value.form?.takeIf { it.takesPresses } ?: return
        val id = open.itemId ?: return
        // Read at the press: if Shelf leaves the screen before the delete is written, its Undo is over.
        val leaves = snackbars.leaveCount()
        if (!close(open)) return
        writes.launch(work) {
            try {
                snackbars.offer(leaves, deleting = id) { repository.deleteItem(id)?.let(ShelfMessage::Deleted) }
            } catch (_: SQLException) {
                snackbars.show(ShelfMessage.NotChanged)
            }
        }
    }

    /** **Cancel**: the form closes, and its new photos go. */
    fun cancel() = closeIf { it.takesPresses }

    /**
     * Back, a swipe down or a tap outside: as [cancel], but a form with a
     * change asks first. While Save writes, only the sheet goes.
     */
    fun dismiss() {
        while (true) {
            // Also one that is still on the way: it would go with the form.
            val hasOtherPhotos = photos.state.value.form?.let { it.isChanged || it.isAdding } == true
            val open = update { open ->
                when {
                    open.isSaving -> open.copy(isAway = true)
                    open.isChanged || hasOtherPhotos -> open.copy(asksDiscard = true)
                    else -> open
                }
            } ?: return
            // The form as it was looked at here, not as it is now: a Save refused in this moment brings the form back with what was typed. If
            // it changed since, it is looked at again.
            if (!open.takesPresses || close(open)) return
        }
    }

    /** **Discard** in the question. */
    fun discard() = closeIf { it.asksDiscard }

    /** **Keep editing** in the question, or Back from it. */
    fun keepEditing() {
        update { it.copy(asksDiscard = false) }
    }

    private fun closeIf(condition: (ItemForm) -> Boolean) {
        screen.value.form?.takeIf(condition)?.let(::close)
    }

    /** Closes [open] without a Save: its new photos go. False if it changed or closed meanwhile. */
    private fun close(open: ItemForm): Boolean {
        // As in [show]: a form that opens now waits until the photos of this one are on their way out.
        synchronized(photos) {
            if (!replace(open, null)) return false
            photos.close(open.opening)
        }
        placeDialog.cancel()
        return true
    }

    /** Puts [next] in the place of [open]. False if that is not the form any more. */
    private fun replace(open: ItemForm, next: ItemForm?): Boolean = screen.getAndUpdate { if (it.form == open) it.copy(form = next) else it }.form == open

    /** Changes the open form, if there is one, and returns it. */
    private fun update(change: (ItemForm) -> ItemForm?): ItemForm? = screen.updateAndGet { it.copy(form = it.form?.let(change)) }.form

    override fun onCleared() {
        // A form that is saving ends with its write.
        val open = update { it.copy(isAbandoned = true) }
        if (open?.isSaving == false) close(open)
    }

    /** A tap on the photo [id] opens the photo view. */
    fun openPhoto(id: String) = photos.view(id)

    /** Back in the photo view. */
    fun closePhoto() = photos.view(null)

    /** **Remove** on the photo [id]. */
    fun removePhoto(id: String) = photos.remove(id)

    /** Reads again whether the photos can be opened, as when Shelf comes back from a screen of `core/security`. */
    fun checkPhotos() = views.check()

    /** False while the stored photos of the form are not known, as [ItemFormScreen.photos] says. */
    private val takesPhotos: Boolean
        get() = photos.state.value.form?.stored != null

    override fun takePhoto(): Boolean = takesPhotos && photos.takePhoto()

    override val captureUri: Uri?
        get() = photos.captureUri

    override fun noCameraApp() = photos.noCameraApp()

    override fun cameraReturned(tookPhoto: Boolean) = photos.cameraReturned(tookPhoto)

    override fun choosePhotos(): Int? = if (takesPhotos) photos.choosePhotos() else null

    override fun photosPicked(picked: List<PhotoSource>) = photos.photosPicked(picked)

    override val isCopying: Boolean
        get() = views.isCopying

    override fun copyName(): String? {
        val number = photos.state.value.form?.viewedIndex?.plus(1) ?: return null
        return screen.value.form?.let { CopyName.of(it.fields.name, number) }
    }

    override fun saveCopyOf(photoId: String, target: CopyTarget) = views.saveCopy(photoId, target)

    private companion object {
        /** Where Android keeps the open form. */
        const val FORM = "itemForm"

        /** Where Android keeps the number of the last form that opened. */
        const val OPENINGS = "openings"
    }
}

/** The file name that **Save a copy** offers (docs/apps/shelf/spec.md, "Photos"): `shelf-Folding chair-2.jpg`. */
internal object CopyName {
    /** Of a name, so many characters are in the file name. */
    private const val MOST = 40

    /** What a file name cannot hold on some storage, and control characters. */
    private val NOT_IN_A_FILE_NAME = Regex("[\\p{Cc}\"*/:<>?\\\\|]")

    /** The name for the photo [number], counted from 1, of an item whose name is [typed]. With no name, `shelf-2.jpg`. */
    fun of(typed: String, number: Int): String {
        val name = ShelfText.ITEM_NAME.toStore(typed)
        val start = if (name.codePointCount(0, name.length) <= MOST) name else name.substring(0, name.offsetByCodePoints(0, MOST))
        val middle = if (start.isEmpty()) "" else start.replace(NOT_IN_A_FILE_NAME, "_") + "-"
        return "shelf-$middle$number.jpg"
    }
}

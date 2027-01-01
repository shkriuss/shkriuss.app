package app.shkriuss.feature.meals

import android.os.Looper
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.room3.executeSQL
import androidx.room3.useWriterConnection
import app.shkriuss.core.photos.FormPhoto
import app.shkriuss.core.photos.Made
import app.shkriuss.core.photos.PhotoAdds
import app.shkriuss.core.photos.PhotoMaker
import app.shkriuss.core.photos.PhotoProblem
import app.shkriuss.core.photos.PhotoSource
import app.shkriuss.core.photos.files.CopyResult
import app.shkriuss.core.photos.files.CopyTarget
import app.shkriuss.core.photos.files.FileState
import app.shkriuss.core.photos.files.StreamReader
import app.shkriuss.core.testing.TestIdSource
import app.shkriuss.core.testing.TestSource
import app.shkriuss.core.testing.TestTarget
import app.shkriuss.core.testing.capture
import app.shkriuss.core.testing.isWaiting
import app.shkriuss.core.testing.jpeg
import app.shkriuss.feature.meals.data.MealEntity
import app.shkriuss.feature.meals.data.PhotoTotals
import java.io.File
import java.io.OutputStream
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode

/**
 * The ViewModels of Today, a day, History, Settings and the meal form, on
 * a real database in memory and real keys, at 13:05 on Wednesday 16
 * December 2026, in UTC (docs/apps/meals/spec.md, "Screens"). Their work
 * runs at once on the thread that starts it, and each test waits for the
 * state it expects: Room's reads, and the photos, come a moment later.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ViewModelsTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val folder by lazy { temporary.newFolder() }
    private val phone by lazy { Phone(folder) }
    private val repository get() = phone.repository
    private val crypto by lazy { cryptoIn(File(folder, "shk-keys")).crypto }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val work = Dispatchers.Unconfined
    private val waitEnds = Channel<Unit>(Channel.UNLIMITED)

    /** The one clock of the screens, as `MealsServices` builds it, with a wait that the test ends. */
    private val today by lazy { MealsToday(phone.clock, scope, { ZoneOffset.UTC }) { waitEnds.receive() } }

    /** True while Meals is on the screen and its gate is open. */
    private val canStart = MutableStateFlow(true)
    private val closes = AtomicInteger()
    private val snackbars by lazy { MealsSnackbars(repository, {}, scope, work) }
    private val adds by lazy { PhotoAdds(repository, crypto.files, canStart, Mutex(), Dispatchers.IO, MealLimits.MOST_ALL_PHOTO_BYTES) }
    private val reader by lazy { StreamReader(repository, crypto, canStart, Dispatchers.IO) }

    @After
    fun close() {
        scope.cancel()
        phone.close()
    }

    /** The capture file, and whether the forms of the test wait for the camera: the camera provider opens the file only then. */
    private val camera get() = phone.camera

    private fun form(saved: SavedStateHandle = SavedStateHandle(), work: CoroutineContext = this.work) =
        MealFormViewModel(repository, adds, camera, reader, snackbars, today, saved, scope, work, canStart) { closes.incrementAndGet() }

    /**
     * Work that runs one task at a time on another thread, as on the main
     * thread, and that a test can hold, so that a sheet is swiped away
     * before a write has even started. Holding the database's writer does
     * not wait for sure here: Room finds a connection by the thread first,
     * and with `Dispatchers.Unconfined` a thread can keep a connection
     * that another coroutine holds.
     */
    private class Gate : CoroutineDispatcher() {
        private val after = Dispatchers.Default.limitedParallelism(1)
        private val waiting = ArrayList<Pair<CoroutineContext, Runnable>>()
        private var isOpen = true

        override fun dispatch(context: CoroutineContext, block: Runnable) = synchronized(this) {
            if (isOpen) after.dispatch(context, block) else waiting += context to block
        }

        /** Runs the work that waited, in order, and all work from now on. */
        fun open() = synchronized(this) {
            isOpen = true
            waiting.forEach { (context, block) -> after.dispatch(context, block) }
            waiting.clear()
        }

        /** Holds the work from now on until the next [open]. */
        fun close() = synchronized(this) {
            isOpen = false
        }
    }

    /**
     * Waits as [await] does, for a form whose work runs on the main thread,
     * as on a phone: the test runs the main thread's work while it waits.
     */
    private fun <T> StateFlow<T>.awaitOnMain(condition: (T) -> Boolean): T {
        eventuallyOnMain { condition(value) }
        return value
    }

    /** Waits as [eventually] does, and runs the main thread's work meanwhile. */
    private fun eventuallyOnMain(condition: () -> Boolean) = eventually {
        shadowOf(Looper.getMainLooper()).idle()
        condition()
    }

    /** Runs the main thread's work, then checks for a second that [condition] stays true, as [stays] does. */
    private fun staysOnMain(condition: () -> Boolean) = stays {
        shadowOf(Looper.getMainLooper()).idle()
        condition()
    }

    /**
     * A form as on a phone: its own work runs on the main thread, and its
     * saves, its adds and its drops run in [lasting], a thread of their own
     * that the test can hold.
     */
    private fun formOnMain(lasting: Gate) =
        MealFormViewModel(
            repository,
            adds,
            camera,
            reader,
            snackbars,
            today,
            SavedStateHandle(),
            CoroutineScope(SupervisorJob(scope.coroutineContext.job) + lasting),
            EmptyCoroutineContext,
            canStart,
        )

    /** What Android keeps of [saved] if Meals leaves the screen in this moment, for the form that comes back after a stop. */
    private fun keptNow(saved: SavedStateHandle) = SavedStateHandle(saved.keys().associateWith { saved.get<Any?>(it) })

    private fun dayModel(day: LocalDate? = null) = DayViewModel(repository, today, day, work)

    private fun history(saved: SavedStateHandle = SavedStateHandle()) = HistoryViewModel(repository, today, saved, work)

    private fun findMeal(id: String): Meal? = runBlocking { repository.findMeal(id) }

    private fun shownMeals(day: LocalDate = DEC_16): List<Meal> = runBlocking { repository.day(day).first() }.getOrThrow().map { it.meal }

    /** Moves the clock to [time] and lets the clock of the screens read it, as at a whole minute. */
    private fun clockTo(time: LocalDateTime) {
        phone.clock.setTo(time)
        today.check()
    }

    /** A form opened on a new meal of [day], or of today. */
    private fun openNew(day: LocalDate? = null): MealFormViewModel = form().also { model ->
        model.openNew(day)
        model.state.await { it.form != null }
    }

    /** A form opened on the stored meal [id]. */
    private fun openEdit(id: String): MealFormViewModel = form().also { model ->
        model.openEdit(checkNotNull(findMeal(id)))
        model.state.await { it.form != null }
    }

    /** Picks [sources] in the picker of [model] and waits until every photo is made and the form shows [shown] photos. */
    private fun pick(model: MealFormViewModel, vararg sources: PhotoSource, shown: Int = model.state.value.photos.size + sources.size) {
        checkNotNull(model.choosePhotos())
        model.photosPicked(sources.toList())
        model.state.await { !it.making && it.photos.size == shown }
    }

    /** Picks one photo in a form whose work runs on the main thread, into the first place, and returns its `id`. */
    private fun pickOneOnMain(model: MealFormViewModel): String {
        checkNotNull(model.choosePhotos())
        model.photosPicked(listOf(TestSource()))
        return model.state.awaitOnMain { !it.adding && it.photos.size == 1 }.photos.single().id
    }

    // Today and a day.

    @Test
    fun todayShowsTheMealsOfTodayInTheOrderOfTheDayAndMovesAtMidnight() {
        val dinner = phone.meal("Dinner", minute = 19 * 60)
        val breakfast = phone.meal("Breakfast", minute = 8 * 60)
        phone.meal("Yesterday", day = DEC_16.minusDays(1))
        val model = dayModel()

        val screen = model.state.await { it.loaded }

        assertEquals(DEC_16, screen.day)
        assertTrue(screen.isToday)
        assertEquals(listOf(breakfast, dinner), screen.rows.map { it.meal.id })
        assertNull("Add a meal starts at the current minute", model.addDay)

        clockTo(LocalDateTime.of(2026, 12, 17, 0, 0))
        val next = model.state.await { it.day == DEC_16.plusDays(1) && it.loaded }
        assertTrue(next.isToday)
        assertEquals(emptyList<MealRow>(), next.rows)
    }

    @Test
    fun anOpenDayKeepsItsDayAndIsTodayOnlyWhileItIsToday() {
        phone.meal("Soup")
        val model = dayModel(DEC_16)
        assertTrue(model.state.await { it.loaded }.isToday)
        assertEquals(DEC_16, model.addDay)

        clockTo(LocalDateTime.of(2026, 12, 17, 0, 0))

        val screen = model.state.await { !it.isToday }
        assertEquals(DEC_16, screen.day)
        assertEquals(1, screen.rows.size)
    }

    @Test
    fun aDayFollowsEachWriteAndLeavesDeletedMealsOut() {
        val model = dayModel()
        model.state.await { it.loaded }

        val soup = phone.meal("Soup")
        model.state.await { it.rows.size == 1 }
        runBlocking { checkNotNull(repository.deleteMeal(soup)) }

        model.state.await { it.rows.isEmpty() }
    }

    @Test
    fun aDayThatCannotBeReadSaysSoUntilALaterReadWorks() {
        phone.database.refuseReadsOfShown("photo")
        val model = dayModel()
        val earlier = dayModel(DEC_16.minusDays(1))

        val failed = model.state.await { it.loaded }
        assertTrue(failed.failed)
        assertTrue("Its title stays \"Today\"", failed.isToday)
        assertTrue(earlier.state.await { it.loaded }.failed)
        assertFalse(earlier.state.value.isToday)

        phone.database.acceptReadsOfShown("photo")
        phone.meal("Soup")

        assertEquals("Soup", model.state.await { !it.failed }.rows.single().meal.name)
        assertEquals(emptyList<MealRow>(), earlier.state.await { !it.failed }.rows)
    }

    // History.

    @Test
    fun historyShowsEachDayWithAMealNewestFirstAndKeepsTheOpenDay() {
        val photo = phone.newPhoto()
        phone.meal("Soup", day = DEC_16.minusDays(3), photos = listOf(photo))
        phone.meal("Tea")
        val saved = SavedStateHandle()
        val model = history(saved)

        val screen = model.state.await { it.loaded }
        assertEquals(listOf(DaySummary(DEC_16, 1, 0), DaySummary(DEC_16.minusDays(3), 1, 1)), screen.days)
        assertEquals(DEC_16, screen.today)
        assertEquals(photo.id, runBlocking { model.firstPhotoOn(DEC_16.minusDays(3)) }?.id)
        assertNull(runBlocking { model.firstPhotoOn(DEC_16) })

        model.openDay(DEC_16.minusDays(3))
        assertEquals(DEC_16.minusDays(3), model.state.await { it.openDay != null }.openDay)
        assertEquals("It stays open after a stop", DEC_16.minusDays(3), history(saved).state.value.openDay)
        model.closeDay()
        assertNull(model.state.await { it.openDay == null }.openDay)
        assertNull(history(saved).state.value.openDay)
    }

    @Test
    fun historyCountsItsReadsSoThatARowReadsItsPhotoAgainAfterEachWrite() {
        phone.meal("Soup")
        val model = history()
        val first = model.state.await { it.loaded }.reads

        // A write that changes no count, as when a meal's first photo is replaced: the rows read again.
        phone.meal("Tea")

        assertTrue(model.state.await { it.reads > first }.reads > first)
    }

    @Test
    fun historyThatCannotBeReadSaysSoAndShowsNoImageUntilALaterReadWorks() {
        phone.database.refuseReadsOfShown("photo")
        val model = history()

        assertTrue(model.state.await { it.loaded }.failed)
        assertNull(runBlocking { model.firstPhotoOn(DEC_16) })

        phone.database.acceptReadsOfShown("photo")
        phone.meal("Soup")

        assertEquals(listOf(DaySummary(DEC_16, 1, 0)), model.state.await { !it.failed }.days)
    }

    // Settings.

    @Test
    fun settingsCountsTheShownPhotosAndTheirBytes() {
        val photo = phone.newPhoto(2_400)
        val soup = phone.meal("Soup", photos = listOf(photo, phone.newPhoto(600)))
        val model = SettingsViewModel(repository, work)

        assertEquals(PhotosLine.Counted(PhotoTotals(2, 3_000)), model.photos.await { it is PhotosLine.Counted })

        runBlocking { checkNotNull(repository.deleteMeal(soup)) }
        assertEquals("A photo whose Undo is open counts no more", PhotosLine.Counted(PhotoTotals(0, 0)), model.photos.await { it == PhotosLine.Counted(PhotoTotals(0, 0)) })
    }

    @Test
    fun settingsThatCannotReadSaysSoUntilALaterReadWorks() {
        phone.database.refuseReadsOfShown("photo")
        val model = SettingsViewModel(repository, work)

        assertEquals(PhotosLine.Failed, model.photos.await { it != PhotosLine.Loading })

        phone.database.acceptReadsOfShown("photo")
        phone.meal("Soup")

        assertEquals(PhotosLine.Counted(PhotoTotals(0, 0)), model.photos.await { it != PhotosLine.Failed })
    }

    /**
     * Room cannot even watch a table that is away, as when the database
     * does not open. The screens and the form try again by themselves, with
     * no write in between, and then follow the writes again.
     */
    @Test
    fun aDatabaseThatCannotEvenBeWatchedSaysSoEverywhereUntilItCan() {
        val photo = phone.newPhoto()
        val soup = phone.meal("Soup", photos = listOf(photo))
        phone.database.refuseReadsOf("photo")
        val day = dayModel()
        val history = history()
        val settings = SettingsViewModel(repository, work)
        val form = openEdit(soup)

        val failed = day.state.await { it.loaded }
        assertTrue(failed.failed)
        assertTrue(failed.isToday)
        assertTrue(history.state.await { it.loaded }.failed)
        assertEquals(PhotosLine.Failed, settings.photos.await { it != PhotosLine.Loading })
        form.state.await { it.failed }

        phone.database.acceptReadsOf("photo")

        assertEquals(listOf(photo.id), day.state.await { !it.failed }.rows.single().photos.map { it.id })
        assertEquals(listOf(DaySummary(DEC_16, 1, 1)), history.state.await { !it.failed }.days)
        assertEquals(PhotosLine.Counted(PhotoTotals(1, photo.size)), settings.photos.await { it != PhotosLine.Failed })
        assertEquals(listOf(photo.id), form.state.await { !it.failed }.photos.map { it.id })

        phone.meal("Tea", photos = listOf(phone.newPhoto(600)))
        day.state.await { it.rows.size == 2 }
        history.state.await { it.days == listOf(DaySummary(DEC_16, 2, 2)) }
        settings.photos.await { it == PhotosLine.Counted(PhotoTotals(2, photo.size + 600)) }
        runBlocking { repository.deleteMeal(soup) }
        form.state.await { it.form == null }
    }

    /**
     * Room does not start to watch a table a second time, so a screen that
     * read again would show the meals of now and miss each later change.
     * Room fails for one of the screens only: the others must say so too,
     * also one that opens later.
     */
    @Test
    fun aDatabaseThatCanBeReadButNotWatchedKeepsItsWordsEverywhereInsteadOfOldMeals() {
        val soup = phone.meal("Soup")
        phone.database.keepRoomFromWatching()
        val day = dayModel()
        val history = history()
        val settings = SettingsViewModel(repository, work)
        val form = openEdit(soup)
        day.state.await { it.failed }
        history.state.await { it.failed }
        settings.photos.await { it == PhotosLine.Failed }
        form.state.await { it.failed }

        phone.database.letRoomWatch()
        phone.meal("Tea")
        val later = dayModel()
        later.state.await { it.failed }

        // Longer than the pause after which a read that failed is tried again.
        stays(3_000) {
            day.state.value.failed && history.state.value.failed && settings.photos.value == PhotosLine.Failed &&
                form.state.value.failed && later.state.value.failed
        }
    }

    // The meal form.

    @Test
    fun aNewMealOpensAtTheCurrentMinuteOnTodayAndAtNoonOnAnEarlierDay() {
        val onToday = openNew().state.value.form!!
        assertEquals(DayTime(DEC_16, FIVE_PAST_ONE), onToday.dayTime)
        assertEquals(MealKind.LUNCH, onToday.kind)
        assertFalse(onToday.isEdit)

        val earlier = openNew(DEC_16.minusDays(2)).state.value.form!!
        assertEquals(DayTime(DEC_16.minusDays(2), 12 * 60), earlier.dayTime)

        clockTo(LocalDateTime.of(2026, 12, 16, 7, 40))
        assertEquals(MealKind.BREAKFAST, openNew().state.value.form!!.kind)
    }

    @Test
    fun savingANewMealAddsItAsTypedAndSaysSo() {
        val model = openNew()
        model.onKindChange(MealKind.SNACK)
        model.onNameChange("  Khachapuri\nwith egg ")
        model.onNoteChange("\nHot\r\n")

        model.save()

        model.state.await { it.form == null }
        val meal = shownMeals().single()
        assertEquals("Khachapuri with egg", meal.name)
        assertEquals("Hot", meal.note)
        assertEquals(MealKind.SNACK, meal.kind)
        assertEquals(MealsMessage.MealAdded, snackbars.current.await { it != null })
        eventually { closes.get() == 1 }
    }

    @Test
    fun aWrongFieldShowsItsWordsAndNothingIsWritten() {
        val model = openNew()
        model.onNameChange("a".repeat(101))
        model.onNoteChange("b".repeat(501))

        model.save()

        val form = model.state.await { it.form?.nameProblem != null }.form!!
        assertEquals(TextProblem.TOO_LONG, form.nameProblem)
        assertEquals(TextProblem.TOO_LONG, form.noteProblem)
        assertEquals(emptyList<Meal>(), shownMeals())
        model.onNameChange("a".repeat(100))
        val typed = model.state.await { it.form?.nameProblem == null }.form!!
        assertEquals("A shown problem follows what is typed", TextProblem.TOO_LONG, typed.noteProblem)
    }

    @Test
    fun eachSaveRefusedForAWrongFieldAsksTheScreenToShowIt() {
        val model = openNew()
        model.onNameChange("a".repeat(101))
        model.save()
        assertEquals(1, model.state.await { it.form?.nameProblem != null }.form!!.refusals)

        // Also with the same words.
        model.save()
        model.state.await { it.form?.refusals == 2 }

        // Another field is wrong now.
        model.onNameChange("Khachapuri")
        model.onTimeChange(FIVE_PAST_ONE + 1)
        model.save()
        assertEquals(3, model.state.await { it.form?.timeLater == true }.form!!.refusals)
    }

    @Test
    fun aTimeLaterThanTheCurrentMinuteIsRefusedOnlyWhenTheTimeChanged() {
        val model = openNew()
        assertTrue(model.refusesTime(FIVE_PAST_ONE + 1))
        assertFalse(model.refusesTime(FIVE_PAST_ONE))
        model.onTimeChange(FIVE_PAST_ONE + 1)

        model.save()

        model.state.await { it.form?.timeLater == true }
        model.onTimeChange(FIVE_PAST_ONE - 5)
        assertFalse("A shown problem follows what is picked", model.state.await { it.form?.timeLater == false }.form!!.timeLater)

        // The clock was set back after a meal was logged: its own time is kept at Save.
        val later = phone.meal("Later", minute = 20 * 60)
        val edit = openEdit(later)
        assertFalse("The time picker keeps it too", edit.refusesTime(20 * 60))
        assertTrue(edit.refusesTime(20 * 60 + 1))
        edit.onNameChange("Later still")
        edit.save()
        edit.state.await { it.form == null }
        assertEquals("Later still", findMeal(later)?.name)
    }

    /** Both meals were logged before the clock was set back. */
    @Test
    fun theWordsOfATimeThatHasNotComeGoOnceTheMealHasItsOwnDateAndTimeAgain() {
        val tonight = openEdit(phone.meal("Soup", minute = 20 * 60))
        tonight.onTimeChange(21 * 60)
        tonight.save()
        tonight.state.await { it.form?.timeLater == true }
        tonight.onTimeChange(20 * 60)
        tonight.state.await { it.form?.timeLater == false }

        val tomorrow = openEdit(phone.meal("Tea", day = DEC_16.plusDays(1)))
        tomorrow.onDayChange(DEC_16.plusDays(2))
        tomorrow.save()
        tomorrow.state.await { it.form?.timeLater == true }
        tomorrow.onDayChange(DEC_16.plusDays(1))
        tomorrow.state.await { it.form?.timeLater == false }
    }

    /** The clock of the screens reads the phone's only once a minute. */
    @Test
    fun aPressOnDateReadsTheClockSoTheDatePickerEndsAtTheDayItIs() {
        val model = openNew()
        assertEquals(DEC_16, model.state.value.today)
        phone.clock.setTo(LocalDateTime.of(2026, 12, 17, 0, 0))

        model.onDatePress()

        model.state.await { it.today == DEC_16.plusDays(1) }
    }

    @Test
    fun anEditWithNoChangeClosesAndWritesNothing() {
        val id = phone.meal("Soup")
        val before = findMeal(id)
        val model = openEdit(id)
        model.onNameChange(" Soup ")

        model.save()

        model.state.await { it.form == null }
        assertEquals(before, findMeal(id))
        assertNull(snackbars.current.value)
    }

    @Test
    fun anEditSavesWhatChanged() {
        val id = phone.meal("Soup")
        val model = openEdit(id)
        assertTrue(model.state.value.form!!.isEdit)
        model.onDayChange(DEC_16.minusDays(1))
        model.onTimeChange(9 * 60)

        model.save()

        model.state.await { it.form == null }
        val meal = checkNotNull(findMeal(id))
        assertEquals(DayTime(DEC_16.minusDays(1), 9 * 60), DayTime(meal.day, meal.minuteOfDay))
        assertEquals("The kind stays as it was", MealKind.LUNCH, meal.kind)
    }

    @Test
    fun closingAsksOnlyWhenSomethingChanged() {
        val untouched = openNew()
        assertTrue(untouched.requestClose())
        untouched.state.await { it.form == null }

        val typed = openNew()
        typed.onNameChange("Soup")
        assertFalse(typed.requestClose())
        typed.state.await { it.askDiscard }
        typed.keepEditing()
        // Both, as what was typed and the end of the question come to the state each by itself.
        typed.state.await { it.form?.name == "Soup" && !it.askDiscard }
        typed.requestClose()
        typed.discard()
        typed.state.await { it.form == null && !it.askDiscard }
        assertEquals(emptyList<Meal>(), shownMeals())
    }

    /** The photo can be all that the user did in the form: it must not go without a question. */
    @Test
    fun aFormWithOnlyANewOrARemovedPhotoAsksBeforeItCloses() {
        val soup = phone.meal("Soup", photos = listOf(phone.newPhoto()))
        val model = openEdit(soup)
        val stored = model.state.await { it.photos.size == 1 }.photos.single().id

        pick(model, TestSource())
        assertFalse(model.requestClose())
        model.keepEditing()

        model.removePhoto(model.state.value.photos.last().id)
        model.removePhoto(stored)
        assertFalse(model.requestClose())
        model.discard()

        model.state.await { it.form == null }
        assertEquals("Nothing was saved", listOf(stored), runBlocking { repository.shownPhotosOf(soup) }.map { it.id })
    }

    /** It goes with the form, and the user has just taken it. */
    @Test
    fun aFormWithOnlyAPhotoOnTheWayAsksBeforeItCloses() {
        val model = openNew()
        assertTrue(model.takePhoto())
        assertFalse("The camera is open", model.requestClose())
        model.state.await { it.askDiscard }
        model.keepEditing()

        canStart.value = false
        camera.capture.writeBytes(jpeg())
        model.cameraReturned(true)
        assertFalse("The photo is being made", model.requestClose())
        model.state.await { it.askDiscard && it.making }
        canStart.value = true
        model.state.await { it.photos.size == 1 && !it.making }
        model.keepEditing()

        assertFalse("The photo is in the form", model.requestClose())
        model.discard()
        model.state.await { it.form == null }
        eventually { !repository.hasNewFiles() && phone.store.list().isNullOrEmpty() }
    }

    @Test
    fun aFormWithOnlyAChosenPhotoOnTheWayAsksBeforeItCloses() {
        val model = openNew()
        checkNotNull(model.choosePhotos())
        assertFalse("The picker is open", model.requestClose())
        model.keepEditing()

        canStart.value = false
        model.photosPicked(listOf(TestSource()))
        assertFalse("The photo is being made", model.requestClose())
        canStart.value = true
        model.state.await { it.askDiscard && it.photos.size == 1 && !it.making }
    }

    @Test
    fun deleteClosesTheFormAndOffersUndo() {
        val id = phone.meal("Soup")
        val model = openEdit(id)

        model.delete()

        model.state.await { it.form == null }
        assertTrue(snackbars.current.await { it != null } is MealsMessage.MealDeleted)
        assertNull(findMeal(id))
        snackbars.undo()
        eventually { findMeal(id) != null }
    }

    @Test
    fun aMealDeletedElsewhereClosesItsForm() {
        val id = phone.meal("Soup")
        val model = openEdit(id)

        runBlocking { checkNotNull(repository.deleteMeal(id)) }

        model.state.await { it.form == null }
    }

    @Test
    fun at50000MealsNoFormOpensAndTheSnackbarSaysSo() {
        runBlocking {
            phone.database.useWriterConnection {
                it.executeSQL(
                    "WITH RECURSIVE n(x) AS (SELECT 1 UNION ALL SELECT x + 1 FROM n WHERE x < 50000) " +
                        "INSERT INTO meal (changeNumber, kind, name, day, minuteOfDay, note, photoChanges, id, createdAt, updatedAt, deletedAt) " +
                        "SELECT 1000000 + x, 0, '', 20000, 600, '', 0, printf('00000000-0000-4000-8000-%012x', 1000000 + x), 0, 0, NULL FROM n",
                )
            }
        }
        val model = form()

        model.openNew(null)

        assertEquals(MealsMessage.MealsFull, snackbars.current.await { it != null })
        assertNull(model.state.value.form)
    }

    /** Save does not count the meals again: a form that opened now could add one past the 50,000. */
    @Test
    fun whileTheMealsCannotBeCountedNoFormOpensAndTheSnackbarSaysSo() {
        val model = form()
        phone.database.refuseReadsOfShown("meal")

        model.openNew(null)

        assertEquals(MealsMessage.CouldNotChange, snackbars.current.await { it != null })
        assertNull(model.state.value.form)
        phone.database.acceptReadsOfShown("meal")
        model.openNew(null)
        model.state.await { it.form != null }
    }

    @Test
    fun aSaveTheDatabaseRefusesKeepsTheFormOpenWithWhatWasTyped() {
        val model = openNew()
        model.onNameChange("Soup")
        phone.database.refuseWritesTo("meal")

        model.save()

        val form = model.state.await { it.form?.saveFailed == true }.form!!
        assertEquals("Soup", form.name)
        assertFalse(form.saving)
        phone.database.acceptWritesTo("meal")
        model.save()
        model.state.await { it.form == null }
        assertEquals("Soup", shownMeals().single().name)
    }

    @Test
    fun aPhotoFromTheCameraIsMadeIntoANewPhotoAndSavedWithTheMeal() {
        val model = openNew()

        assertTrue(model.takePhoto())
        model.state.await { it.adding && !it.canAddPhotos }
        assertFalse("A second press finds the camera open", model.takePhoto())
        camera.capture.writeBytes(jpeg(800, 600))
        model.cameraReturned(tookPhoto = true)

        val screen = model.state.await { !it.making && it.photos.singleOrNull()?.state == FileState.READY }
        assertTrue(screen.photos.single().isNew)
        assertEquals(3, screen.freePlaces)
        eventually { !camera.capture.exists() }
        model.save()
        model.state.await { it.form == null }
        val meal = shownMeals().single()
        assertEquals(listOf(screen.photos.single().id), runBlocking { repository.shownPhotosOf(meal.id) }.map { it.id })
    }

    @Test
    fun aCameraThatReturnsNoPhotoAddsNothingAndRemovesTheCaptureFile() {
        val model = openNew()
        assertTrue(model.takePhoto())

        model.cameraReturned(tookPhoto = false)

        assertEquals(emptyList<FormPhoto>(), model.state.await { !it.adding }.photos)
        eventually { !camera.capture.exists() }
        stays { !model.state.value.making && model.state.value.photos.isEmpty() }
        assertNull("The user went back: nothing is said", snackbars.current.value)
    }

    /** Android answers "cancelled" for a camera app that crashed, also when it had written the photo. */
    @Test
    fun aPhotoThatTheCameraWroteIsAddedAlsoWhenTheAnswerIsCancelled() {
        val model = openNew()
        assertTrue(model.takePhoto())
        camera.capture.writeBytes(jpeg(800, 600))

        model.cameraReturned(tookPhoto = false)

        val photo = model.state.await { !it.making && it.photos.singleOrNull()?.state == FileState.READY }.photos.single()
        assertTrue(photo.isNew)
        assertNull(snackbars.current.value)
        eventually { !camera.capture.exists() }
        model.save()
        model.state.await { it.form == null }
        assertEquals(listOf(photo.id), runBlocking { repository.shownPhotosOf(shownMeals().single().id) }.map { it.id })
    }

    @Test
    fun aPhotoThatACrashedCameraLeftUnfinishedIsNotAddedAndSaysSo() {
        val model = openNew()
        assertTrue(model.takePhoto())
        camera.capture.writeBytes(jpeg(800, 600).let { it.copyOf(it.size / 2) })

        model.cameraReturned(tookPhoto = false)

        eventually { snackbars.current.value == MealsMessage.NotAdded(PhotoProblem.CannotDecode) }
        eventually { !camera.capture.exists() }
        assertEquals(emptyList<FormPhoto>(), model.state.await { it.canAddPhotos }.photos)
    }

    @Test
    fun aCameraThatSaysItTookAPhotoButGaveAnEmptyFileSaysSoAndAddsNothing() {
        val model = openNew()
        assertTrue(model.takePhoto())

        model.cameraReturned(tookPhoto = true)

        eventually { snackbars.current.value == MealsMessage.NotAdded(PhotoProblem.CameraGaveNoPhoto) }
        eventually { !camera.capture.exists() }
        assertEquals(emptyList<FormPhoto>(), model.state.await { it.canAddPhotos }.photos)
        // It can be taken again at once.
        eventually { model.takePhoto() }
    }

    /** Only a form that started the camera takes what it wrote, whatever the camera answers. */
    @Test
    fun whatTheCameraWroteForAFormThatClosedGoesAndIsNotAddedToTheNextForm() {
        for (tookPhoto in listOf(true, false)) {
            val lasting = Gate()
            val model = formOnMain(lasting)
            model.openNew(null)
            model.state.awaitOnMain { it.canAddPhotos }
            assertTrue(model.takePhoto())
            camera.capture.writeBytes(jpeg())
            lasting.close()
            model.cancel()
            model.openNew(null)
            model.state.awaitOnMain { it.form?.opening == 2 }

            model.cameraReturned(tookPhoto)

            lasting.open()
            model.state.awaitOnMain { it.canAddPhotos }
            assertFalse(camera.capture.exists())
            staysOnMain { model.state.value.photos.isEmpty() }
            assertNull(snackbars.current.value)
        }
    }

    @Test
    fun theFormWaitsForTheCameraOnlyFromTakeAPhotoUntilTheCameraReturnsCannotStartOrTheFormCloses() {
        val model = openNew()
        assertFalse(camera.isWaiting)

        assertTrue(model.takePhoto())
        assertTrue("The camera provider may open the capture file", camera.isWaiting)
        model.cameraReturned(tookPhoto = false)
        assertFalse("A camera app that writes after it returned finds the file closed", camera.isWaiting)

        model.state.await { it.canAddPhotos }
        assertTrue(model.takePhoto())
        model.noCameraApp()
        assertFalse(camera.isWaiting)

        model.state.await { it.canAddPhotos }
        assertTrue(model.takePhoto())
        model.cancel()
        assertFalse("A form that closes waits for the camera no more", camera.isWaiting)
    }

    @Test
    fun noCameraAppSaysSoAndRemovesTheCaptureFile() {
        val model = openNew()
        assertTrue(model.takePhoto())

        model.noCameraApp()

        assertEquals(MealsMessage.NotAdded(PhotoProblem.NoCameraApp), snackbars.current.value)
        eventually { !camera.capture.exists() }
        model.state.await { it.canAddPhotos }
    }

    /** A form has at most one capture file, which is not encrypted. */
    @Test
    fun afterAPhotoNotTakenTheNextWaitsUntilTheCaptureFileIsGone() {
        val lasting = Gate()
        val model = formOnMain(lasting)
        model.openNew(null)
        val withoutAPhoto = listOf<() -> Unit>({ model.cameraReturned(tookPhoto = false) }, { model.noCameraApp() })
        for (end in withoutAPhoto) {
            model.state.awaitOnMain { it.canAddPhotos }
            assertTrue(model.takePhoto())
            lasting.close()

            end()

            assertFalse("The removal has not run yet", model.takePhoto())
            assertTrue(camera.capture.exists())
            // The screen follows a moment later: without this, what it said before the press can count below.
            model.state.awaitOnMain { !it.canAddPhotos }
            lasting.open()
            model.state.awaitOnMain { it.canAddPhotos }
            assertFalse(camera.capture.exists())
        }
        assertTrue(model.takePhoto())
        staysOnMain { camera.capture.exists() }
    }

    @Test
    fun thePickerMayGiveAsManyPhotosAsTheMealHasPlacesAndTheRestAreNotAdded() {
        val model = openNew()

        assertEquals(4, model.choosePhotos())
        assertNull("A second press finds the picker open", model.choosePhotos())
        model.photosPicked(List(3) { TestSource() })
        model.state.await { !it.making && it.photos.size == 3 }
        assertEquals(1, model.choosePhotos())
        model.photosPicked(List(3) { TestSource() })

        val full = model.state.await { !it.making && it.photos.size == 4 }
        assertEquals(MealsMessage.NotAdded(PhotoProblem.NoPlaceLeft(2)), snackbars.current.value)
        assertFalse(full.canAddPhotos)
        assertNull(model.choosePhotos())
    }

    @Test
    fun aPhotoThatCannotBeMadeSaysWhyAndTheNextStillComes() {
        val model = openNew()

        pick(model, TestSource("not a photo".toByteArray()), TestSource(), shown = 1)

        assertEquals(MealsMessage.NotAdded(PhotoProblem.CannotDecode), snackbars.current.value)
    }

    @Test
    fun aNewPhotoRemovedGoesAtOnceAndAStoredOneGoesAtSave() {
        val stored = phone.newPhoto()
        val id = phone.meal("Soup", photos = listOf(stored))
        val model = openEdit(id)
        pick(model, TestSource(), shown = 2)
        val new = model.state.value.photos.single { it.isNew }

        model.removePhoto(new.id)
        model.removePhoto(stored.id)

        model.state.await { it.photos.isEmpty() }
        eventually { !repository.store.has(new.id) }
        assertTrue("A stored photo stays until Save", repository.store.has(stored.id))
        model.save()
        model.state.await { it.form == null }
        assertEquals(emptyList<Photo>(), runBlocking { repository.shownPhotosOf(id) })
        assertFalse(repository.store.has(stored.id))
    }

    /** The move of the file keys, in a turn between the Save and its wipe, would give the photo a new change number: then nothing wipes it. */
    @Test
    fun aSaveThatRemovesAPhotoTakesATurnSoNothingComesBetweenItAndTheWipe() {
        val stored = phone.newPhoto()
        val id = phone.meal("Soup", photos = listOf(stored))
        val row = { checkNotNull(runBlocking { phone.database.photos().find(stored.id) }) }
        val model = openEdit(id)
        model.state.await { it.photos.size == 1 }
        model.removePhoto(stored.id)
        val turn = CompletableDeferred<Unit>()
        scope.launch { snackbars.inTurn { turn.await() } }

        model.save()

        stays { row().record.deletedAt == null }
        turn.complete(Unit)
        model.state.await { it.form == null }
        assertTrue(MealRules.isWiped(row()))
    }

    @Test
    fun removePressedTwiceOnANewPhotoCountsOnceAndLeavesNoChange() {
        val model = openEdit(phone.meal("Soup"))
        pick(model, TestSource())
        val new = model.state.value.photos.single().id

        model.removePhoto(new)
        model.removePhoto(new)

        model.state.await { it.photos.isEmpty() }
        assertTrue("Nothing changed, so nothing asks", model.requestClose())
        model.state.await { it.form == null && !it.askDiscard }
    }

    @Test
    fun addAMealSaveAndDeletePressedTwiceEachActOnce() {
        // One thread for the form's work, as the main thread is on a phone: two presses are then handled one after the other.
        val model = form(work = Gate())
        model.openNew(null)
        model.openNew(null)
        model.state.await { it.form?.opening == 1 }
        stays { model.state.value.form?.opening == 1 }

        model.onNameChange("Soup")
        model.save()
        model.save()
        model.state.await { it.form == null }
        eventually { closes.get() == 1 }
        val soup = shownMeals().single()
        assertEquals("Soup", soup.name)

        model.openEdit(soup)
        model.state.await { it.form != null }
        model.delete()
        model.delete()
        snackbars.current.await { it is MealsMessage.MealDeleted }
        eventually { shownMeals().isEmpty() }
        stays { closes.get() == 2 }
    }

    @Test
    fun cancelDropsTheNewPhotosAndTheirStreams() {
        val model = openNew()
        pick(model, TestSource(), TestSource())
        val ids = model.state.value.photos.map { it.id }

        model.cancel()

        eventually { !repository.hasNewFiles() }
        ids.forEach { assertFalse(repository.store.has(it)) }
        assertEquals(emptyList<Meal>(), shownMeals())
        eventually { closes.get() == 1 }
    }

    @Test
    fun aPhotoMadeAfterItsFormClosedIsDropped() {
        val model = openNew()
        canStart.value = false
        checkNotNull(model.choosePhotos())
        model.photosPicked(listOf(TestSource()))
        model.state.await { it.making }

        model.cancel()
        canStart.value = true

        eventually { closes.get() == 2 }
        assertFalse(repository.hasNewFiles())
        assertEquals(emptyList<File>(), repository.store.list())
    }

    @Test
    fun photosPickedForAFormThatClosedAreNotAddedToTheNextForm() {
        val model = openNew()
        checkNotNull(model.choosePhotos())

        model.cancel()
        model.openNew(null)
        model.state.await { it.form?.opening == 2 && it.canAddPhotos }
        model.photosPicked(listOf(TestSource(), TestSource()))

        // The late pick adds nothing and makes nothing, so the next form's own picker opens and adds its one photo.
        pick(model, TestSource())
        assertEquals(1, model.state.value.photos.size)
        eventually { repository.store.list()?.size == 1 }
    }

    @Test
    fun aPhotoOfAClosedFormStillBeingMadeKeepsTheNextFormFromAddingAndItsCaptureFileGoesAtTheClose() {
        val model = openNew()
        canStart.value = false
        assertTrue(model.takePhoto())
        camera.capture.writeBytes(jpeg())
        model.cameraReturned(tookPhoto = true)
        model.state.await { it.making }

        model.cancel()

        eventually { !camera.capture.exists() }
        model.openNew(null)
        val next = model.state.await { it.form?.opening == 2 }
        assertFalse("The photo before is not made yet", next.canAddPhotos)
        assertFalse(model.takePhoto())
        assertNull(model.choosePhotos())
        canStart.value = true
        assertEquals(emptyList<FormPhoto>(), model.state.await { it.canAddPhotos }.photos)
        eventually { !repository.hasNewFiles() }
        assertTrue(model.takePhoto())
    }

    @Test
    fun whenTheViewModelGoesItsFormClosesAndItsNewPhotosAndThePhotoBeingMadeGo() {
        val store = ViewModelStore()
        val model = ViewModelProvider(store, viewModelFactory { initializer { form() } })[MealFormViewModel::class.java]
        model.openNew(null)
        model.state.await { it.form != null }
        pick(model, TestSource())
        val new = model.state.value.photos.single().id
        canStart.value = false
        assertTrue(model.takePhoto())
        camera.capture.writeBytes(jpeg())
        model.cameraReturned(tookPhoto = true)
        model.state.await { it.making }

        store.clear()

        eventually { !repository.store.has(new) }
        eventually { !camera.capture.exists() }
        canStart.value = true
        eventually { !repository.hasNewFiles() }
        eventually { repository.store.list().orEmpty().isEmpty() }
    }

    @Test
    fun aTapOnAMealDeletedInThatMomentOpensNothingAndAChangedOneOpensAsStored() {
        val soup = phone.meal("Soup")
        val bread = phone.meal("Bread")
        val soupRow = checkNotNull(findMeal(soup))
        val breadRow = checkNotNull(findMeal(bread))
        runBlocking { repository.deleteMeal(soup) }
        runBlocking { repository.saveMeal(bread, MealChanges(name = "Toast")) }
        val model = form()

        model.openEdit(soupRow)
        stays { model.state.value.form == null }

        model.openEdit(breadRow)
        assertEquals("Toast", model.state.await { it.form != null }.form!!.name)
    }

    @Test
    fun saveDoesNothingWhileAPhotoIsBeingMade() {
        val model = openNew()
        canStart.value = false
        checkNotNull(model.choosePhotos())
        model.photosPicked(listOf(TestSource()))
        model.state.await { it.making }

        model.save()

        stays { model.state.value.form?.saving == false }
        assertEquals(emptyList<Meal>(), shownMeals())
        canStart.value = true
        model.state.await { !it.making && it.photos.size == 1 }
        model.save()
        model.state.await { it.form == null }
        assertEquals(1, runBlocking { repository.shownPhotosOf(shownMeals().single().id) }.size)
    }

    /** A photo that Save writes must not go, and none may come that it does not write. */
    @Test
    fun whileSaveWritesItsPhotosStayAndNoneIsAdded() {
        val lasting = Gate()
        val model = formOnMain(lasting)
        model.openNew(null)
        model.state.awaitOnMain { it.form != null }
        val photo = pickOneOnMain(model)
        lasting.close()

        model.save()
        model.removePhoto(photo)

        assertFalse(model.takePhoto())
        assertNull(model.choosePhotos())
        lasting.open()
        model.state.awaitOnMain { it.form == null }
        val stored = runBlocking { repository.shownPhotosOf(shownMeals().single().id) }
        assertEquals(listOf(photo), stored.map { it.id })
        assertTrue(phone.store.has(photo))
        assertFalse(repository.hasNewFiles())
    }

    /** Nothing writes them, and a new photo that stays holds up the move of the file keys until Meals starts again. */
    @Test
    fun theNewPhotosOfASaveThatFindsItsMealDeletedGo() {
        val soup = phone.meal("Soup")
        val lasting = Gate()
        val model = formOnMain(lasting)
        model.openEdit(checkNotNull(findMeal(soup)))
        model.state.awaitOnMain { it.form != null }
        pickOneOnMain(model)
        lasting.close()

        model.save()
        runBlocking { repository.deleteMeal(soup) }
        lasting.open()

        model.state.awaitOnMain { it.form == null }
        eventually { !repository.hasNewFiles() }
        assertEquals(emptyList<File>(), phone.store.list())
    }

    @Test
    fun aSaveRefusedAfterTheSheetWasSwipedAwayOpensTheFormAgainWithWhatWasTypedAndItsPhotos() {
        val gate = Gate()
        val model = form(work = gate)
        model.openNew(null)
        model.state.await { it.form != null }
        model.onNameChange("Soup")
        pick(model, TestSource())
        phone.database.refuseWritesTo("meal")
        // The Save waits for the gate: the sheet goes before its write starts.
        gate.close()

        model.save()
        model.dismissSheet()
        gate.open()

        // The photos follow the form a moment later: wait for both.
        val back = model.state.await { it.form?.saveFailed == true && it.photos.size == 1 }
        assertEquals("Soup", back.form!!.name)
        assertTrue(back.photos.single().isNew)
        assertTrue(repository.hasNewFiles())
    }

    @Test
    fun aPhotoPickedAfterARefusedSaveOpenedItsFormAgainIsAddedToThatForm() {
        val gate = Gate()
        val model = form(work = gate)
        model.openNew(null)
        model.state.await { it.form != null }
        phone.database.refuseWritesTo("meal")
        // The Save waits for the gate: the sheet goes before its write starts.
        gate.close()
        model.save()
        model.dismissSheet()
        gate.open()
        model.state.await { it.form?.saveFailed == true && it.form.opening == 2 }

        pick(model, TestSource())

        assertTrue(model.state.value.photos.single().isNew)
        assertTrue(repository.hasNewFiles())
    }

    /** The swipe began while Save wrote, and the sheet is gone just after the database refused it: what was typed is not dropped in silence. */
    @Test
    fun aSheetThatGoesJustAfterItsSaveWasRefusedAsksFirst() {
        val model = openNew()
        model.onNameChange("Soup")
        phone.database.refuseWritesTo("meal")
        model.save()
        // The photos of the form open again a moment after its words. A Save before that does nothing.
        model.state.await { it.form?.saveFailed == true && it.canAddPhotos }

        model.dismissSheet()

        assertEquals("Soup", model.state.await { it.askDiscard }.form?.name)
        model.keepEditing()
        phone.database.acceptWritesTo("meal")
        model.save()
        model.state.await { it.form == null }
        assertEquals("Soup", shownMeals().single().name)
    }

    @Test
    fun aNewMealWithNothingTypedWhoseSaveWasRefusedAsksBeforeItGoes() {
        val model = openNew()
        phone.database.refuseWritesTo("meal")
        model.save()
        model.state.await { it.form?.saveFailed == true }

        assertFalse("The meal was to be saved", model.requestClose())

        assertNotNull(model.state.await { it.askDiscard }.form)
        model.discard()
        model.state.await { it.form == null }
    }

    @Test
    fun aSaveRefusedAfterTheViewModelWentOpensNoFormAndItsNewPhotosGo() {
        val gate = Gate()
        val store = ViewModelStore()
        val model = ViewModelProvider(store, viewModelFactory { initializer { form(work = gate) } })[MealFormViewModel::class.java]
        model.openNew(null)
        model.state.await { it.form != null }
        model.onNameChange("Soup")
        pick(model, TestSource())
        val new = model.state.value.photos.single().id
        phone.database.refuseWritesTo("meal")
        // The Save waits for the gate: the ViewModel goes before its write starts.
        gate.close()

        model.save()
        store.clear()
        gate.open()

        eventually { !repository.store.has(new) }
        eventually { !repository.hasNewFiles() }
        eventually { closes.get() == 1 }
    }

    /**
     * A Save that the database refuses after its sheet was swiped away opens
     * its form again in Meals' scope, on another thread, while **Add a
     * meal** opens a form on the main thread, as on a phone. Once the form
     * came back the press opens nothing, also when it comes back between the
     * press's look and its opening: that form, what was typed and its photo
     * stay.
     */
    @Test
    fun aRefusedSaveThatOpensItsFormAgainWhileAddAMealOpensOneKeepsItsFormAndPhoto() {
        // The saves run on a thread of their own, which the test holds, and the form's work on the main thread.
        val saves = Gate()
        val lasting = CoroutineScope(SupervisorJob(scope.coroutineContext.job) + saves)
        // Add a meal reads the clock after its look and before its opening: the refused Save ends there.
        val pressing = AtomicBoolean(false)
        val savedInPress = AtomicBoolean(false)
        val clock = MealsToday(phone.clock, scope, {
            if (pressing.getAndSet(false)) {
                saves.open()
                eventually { lasting.coroutineContext.job.children.none() }
                savedInPress.set(true)
            }
            ZoneOffset.UTC
        }) { waitEnds.receive() }
        val model = MealFormViewModel(repository, adds, camera, reader, snackbars, clock, SavedStateHandle(), lasting, EmptyCoroutineContext, canStart)
        model.openNew(null)
        model.state.awaitOnMain { it.form?.opening == 1 }
        model.onNameChange("Soup")
        checkNotNull(model.choosePhotos())
        model.photosPicked(listOf(TestSource()))
        model.state.awaitOnMain { !it.making && it.photos.size == 1 }
        eventually { lasting.coroutineContext.job.children.none() }
        phone.database.refuseWritesTo("meal")
        // The Save waits: the sheet goes, and Add a meal is pressed, before its write starts.
        saves.close()

        model.save()
        model.dismissSheet()
        pressing.set(true)
        model.openNew(null)
        eventually {
            shadowOf(Looper.getMainLooper()).idle()
            savedInPress.get()
        }

        val back = model.state.awaitOnMain { it.form?.saveFailed == true && it.photos.size == 1 }
        assertEquals("Soup", back.form!!.name)
        assertTrue(back.photos.single().isNew)
        assertEquals("The press opened no form", 2, back.form.opening)
        // The photo is still the form's: it goes when the form closes, so a move of the file keys can end.
        model.cancel()
        model.state.awaitOnMain { it.form == null }
        eventually { !repository.hasNewFiles() }
        // The form that came back counted too: a photo made late for it never goes into the next one.
        model.openNew(null)
        assertEquals("The next form has a number of its own", 3, model.state.awaitOnMain { it.form != null }.form?.opening)
    }

    /** Two new meals of one minute with nothing typed hold the same values: the refused Save of the first is not that of the second. */
    @Test
    fun theRefusedSaveOfAFormThatClosedLeavesAloneTheNextFormWithTheSameValues() {
        val lasting = Gate()
        val model = formOnMain(lasting)
        // The database refuses the first new meal alone, by its `id`.
        val first = TestIdSource.idNumber(1)
        runBlocking {
            phone.database.useWriterConnection {
                it.executeSQL("CREATE TRIGGER refuse_first BEFORE INSERT ON meal WHEN NEW.id = '$first' BEGIN SELECT RAISE(ABORT, 'refused'); END")
            }
        }
        lasting.close()
        repeat(2) { before ->
            model.openNew(null)
            model.state.awaitOnMain { it.form?.saving == false && it.form.opening == before + 1 }
            model.save()
            if (before == 0) model.dismissSheet()
        }

        lasting.open()

        eventually { shownMeals().size == 1 }
        assertNull("The second meal is saved, so nothing says that it is not", model.state.awaitOnMain { it.form == null }.form)
        staysOnMain { model.state.value.form == null }
        assertTrue(shownMeals().single().id != first)
    }

    /** An edit without new photos makes no record: only the number of its form tells its Save from that of the same edit made again. */
    @Test
    fun theRefusedSaveOfAnEditThatClosedLeavesAloneTheFormOfTheSameEditMadeAgain() {
        val soup = checkNotNull(findMeal(phone.meal("Soup")))
        val lasting = Gate()
        val model = formOnMain(lasting)
        lasting.close()
        repeat(2) { before ->
            model.openEdit(soup)
            model.state.awaitOnMain { it.form?.saving == false && it.form.opening == before + 1 }
            model.onNameChange("Stew")
            model.save()
            if (before == 0) model.dismissSheet()
        }
        // The clock moves on after each write, so the database can refuse the first alone, by its time.
        phone.clock.advanceBy(1_000)
        phone.clock.stepEachRead = 1
        runBlocking {
            phone.database.useWriterConnection {
                it.executeSQL(
                    "CREATE TRIGGER refuse_first BEFORE UPDATE ON meal WHEN NEW.updatedAt = ${phone.clock.nowMillis} " +
                        "BEGIN SELECT RAISE(ABORT, 'refused'); END",
                )
            }
        }

        lasting.open()

        eventually { findMeal(soup.id)?.name == "Stew" }
        assertNull("The second Save was written, so its form goes", model.state.awaitOnMain { it.form == null }.form)
        staysOnMain { model.state.value.form == null }
    }

    /**
     * The 2 GB counts every shown photo, less those removed in the form,
     * and its new photos (spec, "Choosing photos", point 2). The shown
     * photos are records only: the count reads their sizes. After a photo
     * that would pass 2 GB, the rest of its pick is not tried.
     */
    @Test
    fun theTwoGbCountsTheShownPhotosLessThoseRemovedInTheFormAndItsNewPhotos() {
        val tiny = TestSource(jpeg(8, 8))
        val medium = TestSource(jpeg(640, 480))
        val t = (PhotoMaker.make(tiny) as Made.Photo).jpeg.size.toLong()
        val m = (PhotoMaker.make(medium) as Made.Photo).jpeg.size.toLong()
        assertTrue("The medium photo is more than twice the tiny one", m > 2 * t)
        val half = t / 2
        val other = phone.meal("Other")
        val soup = phone.meal("Soup")
        val stored = "00000000-0000-4000-8000-00000000a000"
        runBlocking {
            phone.database.useWriterConnection {
                // Every shown photo together: 2 GB less half a tiny photo, so not even a tiny one passes.
                it.executeSQL(
                    "WITH RECURSIVE n(x) AS (SELECT 1 UNION ALL SELECT x + 1 FROM n WHERE x < 199) " +
                        "INSERT INTO photo (changeNumber, mealId, position, size, wrappedKey, id, createdAt, updatedAt, deletedAt) " +
                        "SELECT 2000000 + x, '$other', 0, 10000000, zeroblob(65), printf('00000000-0000-4000-8000-%012x', 2000000 + x), 0, 0, NULL FROM n",
                )
                it.executeSQL(
                    "INSERT INTO photo (changeNumber, mealId, position, size, wrappedKey, id, createdAt, updatedAt, deletedAt) " +
                        "VALUES (3000000, '$other', 0, ${10_000_000 - half - t}, zeroblob(65), '00000000-0000-4000-8000-0000000b0000', 0, 0, NULL)",
                )
                it.executeSQL(
                    "INSERT INTO photo (changeNumber, mealId, position, size, wrappedKey, id, createdAt, updatedAt, deletedAt) " +
                        "VALUES (3000001, '$soup', 0, $t, zeroblob(65), '$stored', 0, 0, NULL)",
                )
            }
        }
        assertEquals(MealLimits.MOST_ALL_PHOTO_BYTES - half, runBlocking { repository.shownBytes() })
        val model = openEdit(soup)
        model.state.await { it.photos.size == 1 }

        assertEquals(MealsMessage.NotAdded(PhotoProblem.AllFull), pickRefused(model, tiny))
        assertEquals(1, model.state.value.photos.size)

        // Removed in the form, the stored photo leaves room for a tiny photo and a half, not for the medium one.
        model.removePhoto(stored)
        model.state.await { it.photos.isEmpty() }
        assertEquals(MealsMessage.NotAdded(PhotoProblem.AllFull), pickRefused(model, medium, tiny))
        stays { model.state.value.photos.isEmpty() }

        pick(model, tiny, shown = 1)
        // The new photo counts too: a second tiny one would pass 2 GB.
        assertEquals(MealsMessage.NotAdded(PhotoProblem.AllFull), pickRefused(model, tiny))
        assertEquals(1, model.state.value.photos.size)
        assertNotNull(model.state.value.form)
    }

    /** Picks [sources] in the picker of [model], waits for the message that one of them was not added, and returns it. */
    private fun pickRefused(model: MealFormViewModel, vararg sources: PhotoSource): MealsMessage {
        snackbars.current.value?.let(snackbars::gone)
        checkNotNull(model.choosePhotos())
        model.photosPicked(sources.toList())
        val message = checkNotNull(snackbars.current.await { it != null })
        eventually { !model.state.value.making }
        return message
    }

    @Test
    fun aMealThatCannotBeReadSaysSoAndADeleteOnceItCanStillClosesTheForm() {
        val soup = phone.meal("Soup")
        val model = openEdit(soup)
        phone.database.awaitWatched("meal")
        // The next read of the meal fails: its table is away when a write of it is seen.
        runBlocking {
            phone.database.useWriterConnection {
                it.executeSQL("ALTER TABLE meal RENAME TO meal_away")
                it.executeSQL("UPDATE meal_away SET note = note")
            }
            phone.database.invalidationTracker.refresh(MealEntity.TABLE)
        }

        assertEquals("Soup", model.state.await { it.failed }.form?.name)

        phone.database.acceptReadsOf("meal")
        runBlocking { repository.deleteMeal(soup) }
        model.state.await { it.form == null }
    }

    /** The form of a Save that writes stays open when its meal is deleted. Once the database refused that Save, it closes too. */
    @Test
    fun aMealDeletedWhileItsSaveWaitsClosesTheFormAlsoIfTheSaveIsRefused() {
        val soup = phone.meal("Soup")
        val lasting = Gate()
        val model = formOnMain(lasting)
        model.openEdit(checkNotNull(findMeal(soup)))
        model.state.awaitOnMain { it.form != null }
        eventuallyOnMain { phone.database.watches("meal") }
        model.onNameChange("Broth")
        lasting.close()
        model.save()

        runBlocking { checkNotNull(repository.deleteMeal(soup)) }

        staysOnMain { model.state.value.form != null }
        // The Save cannot even read its meal.
        phone.database.refuseReadsOf("meal")
        lasting.open()
        model.state.awaitOnMain { it.form == null }
    }

    /** Two reads of the same photos could differ: one fails, the other works, and a photo waits for its state with no word of why. */
    @Test
    fun anOpenFormReadsItsPhotosOnceAfterEachWrite() {
        val reads = CountedReads("FROM photo WHERE deletedAt IS NULL AND mealId = ")
        Phone(temporary.newFolder(), memoryDatabase(reads)).use { counted ->
            val id = counted.meal("Soup", photos = listOf(counted.newPhoto()))
            val model = MealFormViewModel(counted.repository, adds, camera, reader, snackbars, today, SavedStateHandle(), scope, work, canStart) {}
            model.openEdit(checkNotNull(runBlocking { counted.repository.findMeal(id) }))
            model.state.await { it.photos.size == 1 }
            // One read before Room starts to watch the photos, and one after.
            stays { reads.count == 2 }

            runBlocking { counted.database.useWriterConnection { it.executeSQL("UPDATE photo SET size = size + 1") } }
            counted.database.invalidationTracker.refreshAsync()

            eventually { reads.count > 2 }
            stays { reads.count == 3 }
        }
    }

    @Test
    fun aPhotoStateThatCannotBeReadSaysSoUntilItCanAndIsReadAgainWhenAsked() {
        val photo = phone.newPhoto()
        val id = phone.meal("Soup", photos = listOf(photo))
        canStart.value = false
        val model = openEdit(id)
        model.state.await { it.photos.size == 1 }
        // Only the read of the photo's key fails: the list of photos was read before.
        phone.database.refuseReadsOf("photo")

        canStart.value = true

        assertNull(model.state.await { it.failed }.photos.single().state)
        phone.database.acceptReadsOf("photo")
        val read = model.state.await { !it.failed && it.photos.single().state != null }.photos.single().state
        assertTrue("A stand-in key opens nothing", read != FileState.READY)

        assertTrue(repository.store.stream(photo.id).delete())
        model.checkPhotosAgain()
        model.state.await { it.photos.single().state == FileState.NOT_ON_PHONE }
    }

    @Test
    fun anOpenFormReadsTheStatesOfItsPhotosAgainAfterAStreamMovedIn() {
        val photo = phone.newPhoto()
        val id = phone.meal("Soup", photos = listOf(photo))
        val stream = repository.store.stream(photo.id)
        val bytes = stream.readBytes()
        assertTrue(stream.delete())
        val model = openEdit(id)
        assertEquals(FileState.NOT_ON_PHONE, model.state.await { it.photos.singleOrNull()?.state != null }.photos.single().state)

        // Sync, or a restore, moves the photo's stream in while the form is open.
        stream.writeBytes(bytes)
        reader.streamMovedIn(photo.id)

        val read = model.state.await { it.photos.single().state != FileState.NOT_ON_PHONE }.photos.single().state
        assertTrue("A stand-in key opens nothing", read != FileState.READY)
    }

    @Test
    fun theStatesOfThePhotosAreReadOnlyWhileMealsMayUseTheKeys() {
        val id = phone.meal("Soup", photos = listOf(phone.newPhoto()))
        canStart.value = false
        val model = openEdit(id)

        assertNull(model.state.await { it.photos.size == 1 }.photos.single().state)
        stays { model.state.value.photos.single().state == null }

        canStart.value = true
        val read = model.state.await { it.photos.single().state != null }.photos.single().state
        assertTrue("A stand-in key opens nothing", read != FileState.READY)
    }

    @Test
    fun aFormKeptAfterAStopComesBackWithoutItsNewPhotosAndSaysSo() {
        val saved = SavedStateHandle()
        val first = form(saved)
        first.openNew(null)
        first.state.await { it.form != null }
        first.onNameChange("Khachapuri")
        first.onTimeChange(12 * 60)
        pick(first, TestSource())
        // The saved state is written on the main thread.
        shadowOf(Looper.getMainLooper()).idle()

        val screen = form(saved).state.await { it.form != null }
        val back = screen.form!!

        assertEquals("Khachapuri", back.name)
        assertEquals(12 * 60, back.minuteOfDay)
        assertEquals(DayTime(DEC_16, FIVE_PAST_ONE), back.start.dayTime)
        assertEquals(emptyList<FormPhoto>(), screen.photos)
        assertTrue(screen.itsPhotos.areLost)
        assertNull(form(SavedStateHandle()).state.value.form)
    }

    /** The user can add or remove photos and type nothing after that, and Android can stop Meals at any moment. */
    @Test
    fun whatIsKeptForAStopFollowsThePhotosOfTheForm() {
        val saved = SavedStateHandle()
        val soup = phone.meal("Soup", photos = listOf(phone.newPhoto(), phone.newPhoto()))
        val model = form(saved)
        model.openEdit(checkNotNull(findMeal(soup)))
        val stored = model.state.await { it.photos.size == 2 }.photos.first().id
        fun awaitKept(lost: Boolean, choosing: Boolean = false) = eventuallyOnMain {
            saved.get<Boolean>("meal_form_photos_lost") == lost && saved.get<Boolean>("meal_form_choosing") == choosing
        }
        awaitKept(lost = false)

        // A stop takes the photo that the camera would give, and the photo that is being made. The answer of the picker still comes.
        assertTrue(model.takePhoto())
        awaitKept(lost = true)
        model.noCameraApp()
        model.state.await { it.canAddPhotos }
        awaitKept(lost = false)
        assertNotNull(model.choosePhotos())
        awaitKept(lost = false, choosing = true)
        canStart.value = false
        model.photosPicked(listOf(TestSource()))
        awaitKept(lost = true)
        canStart.value = true
        val new = model.state.await { !it.adding && it.photos.size == 3 }.photos.last().id
        awaitKept(lost = true)
        model.removePhoto(new)
        awaitKept(lost = false)
        model.removePhoto(stored)
        eventuallyOnMain { saved.get<ArrayList<String>>("meal_form_removed") == arrayListOf(stored) }
        model.state.await { it.photos.size == 1 }
        pick(model, TestSource())
        awaitKept(lost = true)

        // Twice stopped, with no press between: the form still says that the new photo was not kept.
        repeat(2) {
            val back = form(saved).state.await { it.photos.size == 1 }
            assertFalse("The removed photo", back.photos.single().id == stored)
            assertTrue(back.itsPhotos.areLost)
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    /** Meals leaves the screen while Save writes, the write ends, and Android stops Meals: saving the form that comes back would add the meal twice. */
    @Test
    fun aMealWrittenJustBeforeAStopDoesNotComeBackAsANewMeal() {
        val gate = Gate()
        val saved = SavedStateHandle()
        val model = form(saved, work = gate)
        model.openNew(null)
        model.state.await { it.form != null }
        model.onNameChange("Soup")
        shadowOf(Looper.getMainLooper()).idle()
        gate.close()
        model.save()
        val kept = keptNow(saved)
        gate.open()
        eventually { shownMeals().size == 1 }

        val back = form(kept)

        staysOnMain { back.state.value.form == null }
        assertEquals("Nothing of it is kept for another stop", setOf("meal_form_open", "meal_form_opening"), kept.keys())
    }

    @Test
    fun aNewPhotoWrittenJustBeforeAStopIsNotSaidToBeLost() {
        val soup = phone.meal("Soup")
        val gate = Gate()
        val saved = SavedStateHandle()
        val model = form(saved, work = gate)
        model.openEdit(checkNotNull(findMeal(soup)))
        model.state.await { it.form != null }
        pick(model, TestSource())
        shadowOf(Looper.getMainLooper()).idle()
        gate.close()
        model.save()
        val kept = keptNow(saved)
        gate.open()
        eventually { runBlocking { repository.shownPhotosOf(soup) }.size == 1 }

        val back = form(kept)

        staysOnMain { back.state.value.form == null }
    }

    /**
     * The photo is done on another thread, and the main thread has not
     * heard of that when the user types and saves. Android can stop Meals
     * after any of its next steps. If it kept the form of before the Save,
     * the form would come back, and another Save would add the meal twice.
     */
    @Test
    fun aSaveRightAfterAPhotoIsKeptAsASaveAtEachMoment() {
        val gate = Gate()
        val saved = SavedStateHandle()
        val model = form(saved, work = gate)
        model.openNew(null)
        model.state.await { it.form != null }
        shadowOf(Looper.getMainLooper()).idle()
        pick(model, TestSource())
        model.onNameChange("Soup")
        gate.close()
        model.save()
        val made = checkNotNull(saved.get<String>("meal_form_makes"))
        val main = shadowOf(Looper.getMainLooper())
        var steps = 0
        while (!main.isIdle) {
            main.runOneTask()
            assertEquals("After step ${++steps}", made, saved.get<String>("meal_form_makes"))
        }
        assertTrue(steps > 0)
        gate.open()
        model.state.awaitOnMain { it.form == null }
        assertEquals(made, shownMeals().single().id)
    }

    @Test
    fun aMealThatAStopKeptFromBeingWrittenComesBackAsItWasTyped() {
        val gate = Gate()
        val saved = SavedStateHandle()
        val model = form(saved, work = gate)
        model.openNew(null)
        model.state.await { it.form != null }
        model.onNameChange("Soup")
        shadowOf(Looper.getMainLooper()).idle()
        gate.close()
        model.save()
        val kept = keptNow(saved)
        // The next run of Meals: it knows nothing of the Save that never ran. Its first read of the database fails.
        val later = MealsRepository(phone.database, phone.clock, phone.ids, phone.store, checkpoint = { true })
        phone.database.refuseReadsOf("meal")
        val back = MealFormViewModel(later, adds, camera, reader, snackbars, today, kept, scope, work, canStart)
        stays(millis = 200) { back.state.value.form == null }
        assertEquals("Another stop now would lose nothing", "Soup", kept.get<String>("meal_form_name"))
        phone.database.acceptReadsOf("meal")

        val form = back.state.awaitOnMain { it.form != null }.form!!

        assertEquals("Soup", form.name)
        assertFalse(form.saving)
        back.save()
        back.state.awaitOnMain { it.form == null }
        assertEquals("Soup", shownMeals().single().name)
    }

    /** Android can take the screen alone away while Save writes, and make it again in the same run of Meals. */
    @Test
    fun aFormMadeAgainWhileItsSaveStillWritesComesBackOnlyIfTheSaveIsRefused() {
        for (refused in listOf(false, true)) {
            val gate = Gate()
            val saved = SavedStateHandle()
            val store = ViewModelStore()
            val model = ViewModelProvider(store, viewModelFactory { initializer { form(saved, work = gate) } })[MealFormViewModel::class.java]
            model.openNew(null)
            model.state.await { it.form != null }
            model.onNameChange(if (refused) "Bread" else "Soup")
            shadowOf(Looper.getMainLooper()).idle()
            gate.close()
            model.save()
            val kept = keptNow(saved)
            store.clear()

            val back = form(kept)

            staysOnMain { back.state.value.form == null }
            if (refused) phone.database.refuseWritesTo("meal")
            gate.open()
            if (refused) {
                assertEquals("Bread", back.state.awaitOnMain { it.form != null }.form?.name)
            } else {
                eventually { shownMeals().size == 1 }
                staysOnMain { back.state.value.form == null }
            }
        }
        assertEquals(listOf("Soup"), shownMeals().map { it.name })
    }

    /** The look can take long, as while the Save still writes or the database cannot be read. */
    @Test
    fun aFormThatOpensWhileMealsLooksForTheSaveOfTheOneBeforeIsKeptForAnotherStop() {
        val gate = Gate()
        val saved = SavedStateHandle()
        val model = form(saved, work = gate)
        model.openNew(null)
        model.state.await { it.form != null }
        model.onNameChange("Soup")
        shadowOf(Looper.getMainLooper()).idle()
        gate.close()
        model.save()
        val kept = keptNow(saved)
        val back = form(kept)
        shadowOf(Looper.getMainLooper()).idle()
        assertNull("The Save has not ended", back.state.value.form)

        back.openNew(null)
        back.state.awaitOnMain { it.form != null }
        back.onNameChange("Bread")

        eventuallyOnMain { kept.get<String>("meal_form_name") == "Bread" }
        val again = form(keptNow(kept)).state.awaitOnMain { it.form != null }.form!!
        assertEquals("Bread", again.name)
        assertEquals("The number of the form before stays its own", 2, again.opening)
        // What the form shows follows what it keeps a moment later.
        back.state.awaitOnMain { it.form?.name == "Bread" }
        gate.open()
        eventually { shownMeals().size == 1 }
        staysOnMain { back.state.value.form?.name == "Bread" }
    }

    /** The screen keeps an open date or time picker under the number of its form. */
    @Test
    fun aFormThatComesBackKeepsItsNumberAndTheNextOnesGetOthersAlsoAfterAnotherStop() {
        val saved = SavedStateHandle()
        val model = form(saved)
        model.openNew(null)
        model.state.await { it.form?.opening == 1 }
        model.cancel()
        model.openNew(null)
        model.state.await { it.form?.opening == 2 }
        shadowOf(Looper.getMainLooper()).idle()

        val kept = keptNow(saved)
        val back = form(kept)
        assertEquals(2, back.state.await { it.form != null }.form!!.opening)
        back.cancel()
        back.state.await { it.form == null }
        shadowOf(Looper.getMainLooper()).idle()

        // Stopped again, with no form open.
        val later = form(keptNow(kept))
        later.openNew(null)
        assertEquals(3, later.state.await { it.form != null }.form!!.opening)
    }

    /** As after an update of Meals that Android made while a form was open. */
    @Test
    fun aFormThatAnOlderVersionKeptWithoutItsNumberComesBack() {
        val saved = SavedStateHandle()
        val model = form(saved)
        model.openNew(null)
        model.state.await { it.form != null }
        model.onNameChange("Soup")
        shadowOf(Looper.getMainLooper()).idle()
        val kept = keptNow(saved).also { it.remove<Int>("meal_form_opening") }

        val back = form(kept)
        assertEquals("Soup", back.state.await { it.form != null }.form!!.name)
        back.cancel()
        back.openNew(null)
        back.state.await { it.form?.opening == 2 }
    }

    @Test
    fun aPickThatComesBackAfterTwoStopsGoesToTheFormThatCameBackAndThePickerCountsAsOpenUntilThen() {
        val saved = SavedStateHandle()
        val first = form(saved)
        first.openNew(null)
        first.state.await { it.form != null }
        checkNotNull(first.choosePhotos())
        shadowOf(Looper.getMainLooper()).idle()

        // Android stopped Meals twice while the picker was open, and its answer comes to the form that came back.
        val again = form(saved)
        again.state.await { it.form != null }
        assertNull("The picker is still open", again.choosePhotos())
        shadowOf(Looper.getMainLooper()).idle()
        val back = form(saved)
        back.state.await { it.form != null }
        assertNull("The picker is still open", back.choosePhotos())
        back.photosPicked(listOf(TestSource(), TestSource()))

        val shown = back.state.await { !it.making && it.photos.size == 2 }
        assertTrue(shown.photos.all { it.isNew })
        assertFalse(shown.itsPhotos.areLost)
        assertNotNull("Once the answer came, a press opens the picker", back.choosePhotos())
    }

    @Test
    fun aClosedFormLeavesNothingOfWhatWasTypedInTheSavedState() {
        val saved = SavedStateHandle()
        val model = form(saved)
        model.openNew(null)
        model.state.await { it.form != null }
        model.onNameChange("Khachapuri")
        model.onNoteChange("With an egg")
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals("Khachapuri", saved.get<String>("meal_form_name"))

        model.cancel()
        model.state.await { it.form == null }
        shadowOf(Looper.getMainLooper()).idle()

        // Android keeps the saved state while Meals waits in the background, and the wipe of a deleted meal cannot reach it.
        assertEquals("No form is open, and its number", setOf("meal_form_open", "meal_form_opening"), saved.keys())
        assertNull(form(saved).state.value.form)
    }

    @Test
    fun aVeryLongPastedTextGoesOnlyInPartIntoTheSavedStateAndTheFormKeepsItWhole() {
        // Android stops an app whose saved state is too large. The last character that would fit takes two Chars.
        val pasted = "a".repeat(MealLimits.MOST_KEPT_TYPED - 1) + "\uD83E\uDD5A".repeat(200_000)
        val saved = SavedStateHandle()
        val model = form(saved)
        model.openNew(null)
        model.state.await { it.form != null }

        model.onNameChange(pasted)
        model.onNoteChange("b".repeat(300_000))
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals("Never half a character", "a".repeat(MealLimits.MOST_KEPT_TYPED - 1), saved.get<String>("meal_form_name"))
        assertEquals("b".repeat(MealLimits.MOST_KEPT_TYPED), saved.get<String>("meal_form_note"))
        // The state can follow what was typed a moment later, while another thread still brings a read. The note was typed last.
        assertEquals(pasted, model.state.await { it.form?.note?.length == 300_000 }.form!!.name)
    }

    @Test
    fun aTextThatSaveAcceptsComesBackWholeAlsoAfterAVeryLongStartOfLineBreaks() {
        val saved = SavedStateHandle()
        val model = form(saved)
        model.openNew(null)
        model.state.await { it.form != null }

        model.onNameChange(" ".repeat(MealLimits.MOST_KEPT_TYPED) + "Soup")
        model.onNoteChange("\n".repeat(MealLimits.MOST_KEPT_TYPED) + "Hot\n")
        shadowOf(Looper.getMainLooper()).idle()

        val back = form(saved).state.await { it.form != null }.form!!
        assertEquals("Soup", back.name)
        assertEquals("Hot", back.note)
    }

    @Test
    fun theSavedStateIsWrittenOnTheMainThreadAlsoWhileTheWorkWaits() {
        val gate = Gate()
        val saved = SavedStateHandle()
        val model = form(saved, work = gate)
        model.openNew(null)
        model.state.await { it.form != null }
        // Android reads the saved state on the main thread, so it is written there, not on the work dispatcher.
        gate.close()

        model.onNameChange("Khachapuri")
        shadowOf(Looper.getMainLooper()).idle()

        val back = form(saved).state.await { it.form != null }.form!!
        gate.open()
        assertEquals("Khachapuri", back.name)
    }

    @Test
    fun theCopyOfAPhotoIsNamedByTheMealsDayTimeAndNumberAndTheSnackbarSaysHowItWent() {
        val model = openNew()
        model.onTimeChange(9 * 60 + 7)
        pick(model, TestSource(), TestSource())
        val second = model.state.value.photos[1]

        model.openPhoto(second.id)

        model.state.await { it.viewing == 1 }
        assertEquals("meal-2026-12-16-0907-2.jpg", model.copyName())
        val target = TestTarget()
        model.saveCopy(target)
        assertEquals(MealsMessage.Copy(CopyResult.SAVED), snackbars.current.await { it != null })
        assertFalse(model.state.await { !it.copying }.copying)
        assertEquals(second.size, target.written.size().toLong())
    }

    @Test
    fun aCopyIsSavedByThePhotosIdAlsoWhenThePhotoViewIsGone() {
        val model = openNew()
        pick(model, TestSource())
        model.save()
        model.state.await { it.form == null }
        val meal = shownMeals().single()
        val photo = runBlocking { repository.shownPhotosOf(meal.id) }.single()
        val saved = SavedStateHandle()
        form(saved).also { it.openEdit(meal) }.state.await { it.form != null }
        shadowOf(Looper.getMainLooper()).idle()
        // As after a stop: the form comes back on the meal before its photos are read, its photo view is gone, and the
        // answer of "create document" comes. The copy finds the photo in the database.
        val gate = Gate()
        gate.close()
        val back = form(saved, work = gate)
        assertEquals(emptyList<FormPhoto>(), back.state.value.photos)
        val target = TestTarget()

        back.saveCopyOf(photo.id, target)
        gate.open()

        assertEquals(MealsMessage.Copy(CopyResult.SAVED), snackbars.current.await { it is MealsMessage.Copy })
        assertFalse(back.state.await { !it.copying }.copying)
        assertEquals(photo.size, target.written.size().toLong())
    }

    @Test
    fun aCopyOfAPhotoThatIsGoneSavesNothingAndSaysWhatStaysInThePlaceChosen() {
        val model = openNew()

        // A new photo, which a stop does not keep: the form does not have it any more.
        model.saveCopyOf("00000000-0000-4000-8000-00000000abcd", TestTarget())
        assertEquals(
            "The empty document the picker made stays",
            MealsMessage.Copy(CopyResult.FAILED_PART_LEFT),
            snackbars.current.await { it is MealsMessage.Copy },
        )
        model.state.await { !it.copying }
        snackbars.gone(checkNotNull(snackbars.current.value))

        model.saveCopyOf("00000000-0000-4000-8000-00000000abcd", TestTarget(startsEmpty = false))
        assertEquals(MealsMessage.Copy(CopyResult.FAILED), snackbars.current.await { it == MealsMessage.Copy(CopyResult.FAILED) })
    }

    /** A document whose write waits until the test lets it go on. */
    private class SlowTarget : CopyTarget {
        private val opened = CountDownLatch(1)
        private val goOn = CountDownLatch(1)

        /** Waits until the copy opened the document. */
        fun awaitOpened() = assertTrue(opened.await(10, TimeUnit.SECONDS))

        /** Lets the copy write. */
        fun goOn() = goOn.countDown()

        override fun open(): OutputStream {
            opened.countDown()
            goOn.await(10, TimeUnit.SECONDS)
            return TestTarget().open()
        }

        override fun isEmpty(): Boolean = true
    }

    /** A saved meal with one photo that opens, made as the form makes it. Returns the meal and the photo's `id`. */
    private fun savedWithAPhoto(): Pair<Meal, String> {
        val model = openNew()
        pick(model, TestSource())
        model.save()
        model.state.await { it.form == null }
        val meal = shownMeals().single()
        return meal to runBlocking { repository.shownPhotosOf(meal.id) }.single().id
    }

    @Test
    fun aCopyStillBeingWrittenCountsAlsoAfterItsMealWasDeletedElsewhereAndInTheNextForm() {
        val (meal, photo) = savedWithAPhoto()
        val model = openEdit(meal.id)
        val slow = SlowTarget()
        model.saveCopyOf(photo, slow)
        slow.awaitOpened()

        runBlocking { repository.deleteMeal(meal.id) }

        assertTrue(model.state.await { it.form == null }.copying)
        model.openNew(null)
        model.state.await { it.form?.opening == 2 }
        stays(millis = 200) { model.state.value.copying }
        slow.goOn()
        model.state.await { !it.copying }
        assertEquals(MealsMessage.Copy(CopyResult.SAVED), snackbars.current.value)
    }

    @Test
    fun aCopyRefusedBecauseAnotherIsStillBeingWrittenSaysSo() {
        val (meal, photo) = savedWithAPhoto()
        val slow = SlowTarget()
        openEdit(meal.id).saveCopyOf(photo, slow)
        slow.awaitOpened()

        // Android made the screen again meanwhile: its form knows nothing of the copy.
        openEdit(meal.id).saveCopyOf(photo, TestTarget())

        assertEquals(
            "The empty document the picker made stays",
            MealsMessage.Copy(CopyResult.FAILED_PART_LEFT),
            snackbars.current.await { it is MealsMessage.Copy },
        )
        slow.goOn()
        snackbars.current.await { it == MealsMessage.Copy(CopyResult.SAVED) }
    }

    @Test
    fun aCopyThatMeetsDamageMarksThePhotoInItsForm() {
        val (meal, photo) = savedWithAPhoto()
        val model = openEdit(meal.id)
        model.state.await { it.photos.singleOrNull()?.state == FileState.READY }
        val stream = repository.store.stream(photo)
        stream.writeBytes(stream.readBytes().also { it[it.size - 20] = (it[it.size - 20] + 1).toByte() })

        model.saveCopyOf(photo, TestTarget())

        snackbars.current.await { it == MealsMessage.Copy(CopyResult.DAMAGED_PART_LEFT) }
        model.state.await { it.photos.single().state == FileState.DAMAGED }
    }

    @Test
    fun thePhotoViewClosesWhenItsPhotoGoes() {
        val model = openNew()
        pick(model, TestSource())
        val photo = model.state.value.photos.single()
        model.openPhoto(photo.id)

        model.removePhoto(photo.id)

        assertNull(model.state.await { it.viewing == null }.viewing)
        assertNull(model.copyName())
    }
}

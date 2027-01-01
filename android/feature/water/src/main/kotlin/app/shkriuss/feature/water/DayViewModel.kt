package app.shkriuss.feature.water

import android.database.SQLException
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import java.time.LocalDate
import java.util.UUID
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * What the screens Today and Day show (docs/apps/water/spec.md, "Today"
 * and "Day"). Amounts are millilitres; the screen shows them in [unit].
 */
data class DayScreen(
    /**
     * False until the drinks of [day] are read: at the start, and again
     * from the moment the day changes until the new day's drinks are in.
     * So a screen never shows one day with another day's numbers. False
     * too while the database cannot be read ([failed]).
     */
    val loaded: Boolean,
    /**
     * True while the database cannot be read: "Could not open your drinks."
     * It is read again until that works. An open sheet and a snackbar stay.
     */
    val failed: Boolean = false,
    /** The day shown. */
    val day: LocalDate,
    /** True if [day] is today. It follows the date, also while [day] stays the same. */
    val isToday: Boolean,
    /** The unit amounts are shown in. */
    val unit: WaterUnit = WaterUnit.MILLILITRES,
    /** The total of [day]. */
    val totalMl: Int = 0,
    /** The goal of [day], as that day had it. */
    val goalMl: Int = GoalRules.DEFAULT_GOAL_ML,
    /** The drinks of [day], newest first. */
    val drinks: List<Drink> = emptyList(),
    /** The three quick amounts of Today. */
    val quickAmountsMl: List<Int> = WaterUnit.MILLILITRES.defaultQuickAmountsMl,
    /** The sheet "Add a drink" or "Edit drink", while it is open. */
    val sheet: DrinkSheet? = null,
    /** The snackbar after a new drink, a delete, or a change that the database refused, while it shows. */
    val snackbar: DaySnackbar? = null,
) {
    /** The total as a share of the goal, in percent, rounded down. It can pass 100. */
    val percent: Int
        get() = Amounts.percent(totalMl, goalMl)

    /** True once the total reaches the goal: the screen shows "Goal reached". */
    val goalReached: Boolean
        get() = totalMl >= goalMl
}

/**
 * The sheet "Add a drink" ([drinkId] null) or "Edit drink"
 * (docs/apps/water/spec.md, "Add a drink and edit a drink"). It keeps what
 * the user typed while the phone is turned.
 */
data class DrinkSheet(
    /** The drink being edited, or null when a drink is added. */
    val drinkId: String?,
    /** The day of the drink. It cannot be changed. */
    val day: LocalDate,
    /**
     * The unit of the amount field: the one that was shown when the sheet
     * opened. A restore or sync can change the unit of the settings while
     * the sheet is open, or before a refused Save opens it again: "8" that
     * was typed as fluid ounces must not be saved as 8 ml.
     */
    val unit: WaterUnit,
    /** The amount field, in [unit]. Empty at the start of "Add a drink". */
    val amountText: String,
    /** The time row, in minutes after midnight. */
    val minuteOfDay: Int,
    /** True after a Save with an amount outside 1 to 3,000 ml (1 to 101 fl oz): the field says so under it. */
    val amountError: Boolean = false,
    /** True while the time is later than now on today: the time row says "That time has not come yet." */
    val timeError: Boolean = false,
    /**
     * True after a Save that the database refused, as on a full disk: the
     * sheet opened again, and says "Could not save the drink. Try again."
     * until the next Save.
     */
    val saveFailed: Boolean = false,
    /** What the amount field showed when the sheet opened. */
    val openedText: String = amountText,
    /** The time when the sheet opened. */
    val openedMinute: Int = minuteOfDay,
    /** The stored amount of the drink being edited, in millilitres. */
    val storedAmountMl: Int? = null,
) {
    /** True for "Edit drink", which also offers Delete. */
    val isEdit: Boolean
        get() = drinkId != null
}

/** A snackbar of Today or of a Day. */
sealed interface DaySnackbar {
    /**
     * "Could not change your drinks. Try again.": a quick amount, a Delete
     * or an Undo that the database refused, as on a full disk. Nothing
     * changed. Each refusal is a snackbar of its own, equal only to
     * itself, so a second one shows again.
     */
    class CouldNotChange : DaySnackbar
}

/** The snackbar after a change of one drink, with Undo. */
data class DrinkSnackbar(
    /** Which change it tells of. */
    val kind: Kind,
    /** The drink that Undo changes back. */
    val drinkId: String,
    /** The amount of that drink, in millilitres, for "Added 250 ml". */
    val amountMl: Int,
) : DaySnackbar {
    /** The two changes that a snackbar can undo. */
    enum class Kind {
        /** "Added 250 ml". Undo marks the drink as deleted. */
        ADDED,

        /** "Drink deleted". Undo brings the drink back. */
        DELETED,
    }
}

/**
 * The ViewModel of Today ([fixedDay] null) and of the open Day of History.
 * Today shows the date of [today], the one source of today's date: it
 * moves to the new day when that date changes. The open Day starts at
 * [fixedDay], and [show] moves it to the day that History opens, so one
 * ViewModel serves every day opened. Its day stays the one opened, and
 * only whether it is today follows [today].
 *
 * Every change runs in [work] on top of the ViewModel's scope. Tests pass
 * `Dispatchers.Unconfined`. A change that the database refuses, as on a
 * full disk, writes nothing, and the screen says so.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DayViewModel(
    private val repository: WaterRepository,
    private val time: WaterTime,
    private val today: WaterToday,
    private val fixedDay: LocalDate? = null,
    private val work: CoroutineContext = EmptyCoroutineContext,
) : ViewModel() {
    /**
     * Drawn at random. What Android keeps of the time picker of the sheet belongs to
     * this ID, and after Android stopped the app a new ViewModel has another
     * one. The ViewModel itself can't take its place: on some phones its hash
     * can be the same number again.
     */
    val id: UUID = UUID.randomUUID()

    /** The day the open Day shows. [show] moves it. */
    private val openedDay = MutableStateFlow(fixedDay ?: today.date.value)

    /** The day shown: the date itself for Today, so it moves in the same step as the date, and the opened day for a Day. */
    private val day: StateFlow<LocalDate> = if (fixedDay == null) today.date else openedDay
    private val sheet = MutableStateFlow<DrinkSheet?>(null)
    private val snackbar = MutableStateFlow<DaySnackbar?>(null)
    private val screen = MutableStateFlow(notLoaded(day.value))

    /** Guards [day] and [screen] together, so a late result of another day never replaces the one shown. */
    private val dayLock = Any()

    /**
     * What the screen shows. It is always of the day asked for last: from
     * the moment that day changes until its drinks are read, it is that day,
     * not loaded.
     */
    val state: StateFlow<DayScreen> = screen.asStateFlow()

    /**
     * Every state of the database for the day asked for, in the order Room
     * gives them. While one of the reads fails, the day is not loaded, and
     * the state says so.
     */
    private val fromTheDatabase = combine(
        // A new day starts with no drinks read, so the day before is never shown in its place.
        day.flatMapLatest { shown ->
            repository.drinksOf(shown)
                .map<Result<List<Drink>>, DrinksOfDay> { DrinksOfDay(shown, it) }
                .onStart { emit(DrinksOfDay(shown, read = null)) }
        },
        repository.settings(),
        repository.goals(),
        combine(sheet, snackbar, ::Pair),
        today.date,
    ) { ofDay, readSettings, readGoals, (openSheet, shownSnackbar), dateToday ->
        val shown = ofDay.day
        val settings = readSettings.getOrNull()
        val goals = readGoals.getOrNull()
        if (settings == null || goals == null || ofDay.read?.isFailure == true) {
            // An open sheet stays, and an Undo still counts.
            return@combine notLoaded(shown, screen.value).copy(failed = true, sheet = openSheet, snackbar = shownSnackbar)
        }
        val drinks = ofDay.read?.getOrNull()
        DayScreen(
            loaded = drinks != null,
            day = shown,
            isToday = isToday(shown, dateToday),
            unit = settings.unit,
            totalMl = drinks.orEmpty().sumOf { it.amountMl },
            goalMl = goals.goalOf(shown.asWaterDay()),
            drinks = drinks.orEmpty(),
            quickAmountsMl = settings.quickAmountsMl,
            sheet = openSheet,
            snackbar = shownSnackbar,
        )
    }

    init {
        viewModelScope.launch(work) {
            fromTheDatabase.collect { next ->
                // A result for a day asked for before is late: it is dropped.
                synchronized(dayLock) { if (next.day == day.value) screen.value = next }
            }
        }
    }

    /** Today's screen is today by what it is. An open Day is today while the date is its day. */
    private fun isToday(shown: LocalDate, dateToday: LocalDate): Boolean = fixedDay == null || shown == dateToday

    /**
     * The open Day of History shows [shown] from now on. Until its drinks
     * are read, the state is not loaded: nothing of the day before shows
     * in its place. The sheet and the snackbar of the day before close.
     * Only a refusal goes along: the user may have left that day before it
     * came, and its words are not about one day. Today follows the phone's
     * clock, so it refuses this.
     */
    fun show(shown: LocalDate) {
        check(fixedDay != null) { "Today follows the phone's clock" }
        synchronized(dayLock) {
            if (day.value == shown) return
            val refused = sheet.getAndUpdate { null }?.saveFailed == true
            snackbar.update { last -> last as? DaySnackbar.CouldNotChange ?: if (refused) DaySnackbar.CouldNotChange() else null }
            openedDay.value = shown
            // Unless the new day already shows, it shows as not loaded from now on.
            if (screen.value.day != shown) screen.value = notLoaded(shown, screen.value)
        }
    }

    /** [shown] with none of its drinks read yet, in the unit and with the quick amounts of [before]. */
    private fun notLoaded(shown: LocalDate, before: DayScreen? = null) = DayScreen(
        loaded = false,
        day = shown,
        isToday = isToday(shown, today.date.value),
        unit = before?.unit ?: WaterUnit.MILLILITRES,
        quickAmountsMl = before?.quickAmountsMl ?: WaterUnit.MILLILITRES.defaultQuickAmountsMl,
    )

    /** A tap on quick amount number [index] (0 to 2): a drink of that amount, now. */
    fun addQuick(index: Int) {
        val screen = state.value
        if (!screen.loaded) return
        val amount = screen.quickAmountsMl[index]
        val now = time.now()
        viewModelScope.launch(work) { changing { add(time.dayOf(now), now.hour * 60 + now.minute, amount) } }
    }

    /** "Other amount" on Today, or "Add a drink" on a Day: the sheet, empty, at now on today and at 12:00 on another day. */
    fun openAdd() {
        val shown = day.value
        val minute = if (shown == time.today()) time.minuteNow() else NOON
        sheet.value = DrinkSheet(drinkId = null, day = shown, unit = state.value.unit, amountText = "", minuteOfDay = minute)
    }

    /** A tap on a drink's row: the sheet, filled in with the drink. */
    fun openEdit(drink: Drink) {
        val unit = state.value.unit
        sheet.value = DrinkSheet(
            drinkId = drink.id,
            day = drink.day,
            unit = unit,
            amountText = AmountInput.textOf(drink.amountMl, unit),
            minuteOfDay = drink.minuteOfDay,
            storedAmountMl = drink.amountMl,
        )
    }

    /** The user typed in the amount field. A shown error follows what is typed. */
    fun onAmountChange(text: String) {
        sheet.value = sheet.value?.let { open ->
            open.copy(amountText = text, amountError = open.amountError && amountOf(open.copy(amountText = text)) == null)
        }
    }

    /** The user picked a time. On today, a time later than now is named at once. */
    fun onTimeChange(minuteOfDay: Int) {
        sheet.value = sheet.value?.let { open ->
            open.copy(minuteOfDay = minuteOfDay, timeError = isInTheFuture(open.day, minuteOfDay))
        }
    }

    /**
     * Save in the sheet. It closes the sheet and writes the drink, unless
     * the amount or the time is refused: then it does nothing but name
     * them. With no change it closes the sheet and writes nothing. If the
     * database refuses the drink, the sheet opens again ([openAgain]).
     */
    fun save() {
        val open = sheet.value ?: return
        if (open.isEdit && open.amountText == open.openedText && open.minuteOfDay == open.openedMinute) {
            sheet.value = null
            return
        }
        val amount = amountOf(open)
        val future = isInTheFuture(open.day, open.minuteOfDay)
        if (amount == null || future) {
            sheet.value = open.copy(amountError = amount == null, timeError = future, saveFailed = false)
            return
        }
        sheet.value = null
        val id = open.drinkId
        viewModelScope.launch(work) {
            try {
                if (id == null) add(open.day, open.minuteOfDay, amount) else repository.changeDrink(id, open.minuteOfDay, amount)
            } catch (_: SQLException) {
                openAgain(open)
            }
        }
    }

    /**
     * The database refused the Save of the sheet [refused], and nothing is
     * written. The sheet opens again with what was typed, and says so. If
     * another sheet or another day opened meanwhile, that one stays, and
     * the snackbar says that nothing changed.
     */
    private fun openAgain(refused: DrinkSheet) {
        val opened = synchronized(dayLock) {
            val sameDay = fixedDay == null || refused.day == day.value
            sameDay && sheet.compareAndSet(null, refused.copy(amountError = false, timeError = false, saveFailed = true))
        }
        if (!opened) snackbar.value = DaySnackbar.CouldNotChange()
    }

    /** Cancel in the sheet: it closes and nothing is written. */
    fun cancel() {
        sheet.value = null
    }

    /** Delete in "Edit drink": the sheet closes, the drink is marked as deleted, and the snackbar offers Undo. */
    fun delete() {
        val id = sheet.value?.drinkId ?: return
        sheet.value = null
        viewModelScope.launch(work) {
            changing { repository.deleteDrink(id) }?.let { snackbar.value = DrinkSnackbar(DrinkSnackbar.Kind.DELETED, it.id, it.amountMl) }
        }
    }

    /**
     * Undo in the snackbar [shown]: its new drink is marked as deleted, or
     * its deleted drink comes back. It acts on the drink that snackbar
     * named, also when a newer snackbar has come meanwhile, and clears the
     * snackbar only if it is still that one. A sheet that is open on the new
     * drink closes with it: a Save there would write nothing.
     */
    fun undo(shown: DrinkSnackbar) {
        snackbar.compareAndSet(shown, null)
        viewModelScope.launch(work) {
            changing {
                when (shown.kind) {
                    DrinkSnackbar.Kind.ADDED -> {
                        repository.deleteDrink(shown.drinkId)
                        sheet.update { open -> open?.takeUnless { it.drinkId == shown.drinkId } }
                    }
                    DrinkSnackbar.Kind.DELETED -> repository.bringBackDrink(shown.drinkId)
                }
            }
        }
    }

    /** The snackbar [shown] went away without Undo. A newer one stays. */
    fun snackbarDismissed(shown: DaySnackbar) {
        snackbar.compareAndSet(shown, null)
    }

    /** Logs a drink, and says so in the snackbar. */
    private suspend fun add(on: LocalDate, minuteOfDay: Int, amountMl: Int) {
        val drink = repository.addDrink(on, minuteOfDay, amountMl)
        snackbar.value = DrinkSnackbar(DrinkSnackbar.Kind.ADDED, drink.id, drink.amountMl)
    }

    /** Runs [write]. If the database refuses it, nothing changed, and the snackbar says so. */
    private suspend fun <T> changing(write: suspend () -> T): T? = try {
        write()
    } catch (_: SQLException) {
        snackbar.value = DaySnackbar.CouldNotChange()
        null
    }

    /** The amount the sheet holds in millilitres, or null if it is refused. An edit that kept the text keeps the stored amount. */
    private fun amountOf(open: DrinkSheet): Int? {
        if (open.storedAmountMl != null && open.amountText == open.openedText) return open.storedAmountMl
        return AmountInput.millilitres(open.amountText, open.unit, open.unit.drinkLimits)
    }

    private fun isInTheFuture(on: LocalDate, minuteOfDay: Int): Boolean = on == time.today() && minuteOfDay > time.minuteNow()

    /** The [read] of the drinks of [day], or null while there was none yet. */
    private data class DrinksOfDay(val day: LocalDate, val read: Result<List<Drink>>?)

    private companion object {
        /** Where the time of a drink starts on a day that is not today: 12:00. */
        const val NOON = 12 * 60
    }
}

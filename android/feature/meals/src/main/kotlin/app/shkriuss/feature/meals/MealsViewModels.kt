package app.shkriuss.feature.meals

import android.database.SQLException
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.shkriuss.feature.meals.data.PhotoTotals
import java.time.LocalDate
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.withIndex
import kotlinx.coroutines.plus

/** What Today or a day shows (docs/apps/meals/spec.md, "Today" and "A day"). */
data class DayScreen(
    /** The day it shows. */
    val day: LocalDate,
    /** True when [day] is today: the title says "Today". */
    val isToday: Boolean,
    /** False until the first read of the database is in. */
    val loaded: Boolean = false,
    /** True if the database could not be read: "Could not open your meals." */
    val failed: Boolean = false,
    /** Its shown meals in the order of the day, each with its shown photos in photo order. Empty: "No meals yet today." or "No meals on this day." */
    val rows: List<MealRow> = emptyList(),
)

/**
 * The ViewModel of Today ([day] null) and of an open day. Today follows
 * the date of [today], so at midnight it moves to the new day; an open day
 * keeps its day, and its title says "Today" only while it is today
 * (spec, "A day", point 3). **Add a meal** opens the
 * [MealFormViewModel] with [addDay].
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DayViewModel(
    repository: MealsRepository,
    today: MealsToday,
    /** The open day, or null for Today. */
    private val day: LocalDate?,
    work: CoroutineContext = EmptyCoroutineContext,
) : ViewModel() {
    private val shownDay = if (day != null) flowOf(day) else today.reading.map { it.today }.distinctUntilChanged()

    /** What the screen shows. */
    val state: StateFlow<DayScreen> = shownDay.flatMapLatest { shown ->
        combine(repository.day(shown).failedIfItCannotStart(), today.reading) { read, clock ->
            DayScreen(shown, isToday = shown == clock.today, loaded = true, failed = read.isFailure, rows = read.getOrNull().orEmpty())
        }
    }.stateIn(viewModelScope + work, SharingStarted.Eagerly, (day ?: today.reading.value.today).let { DayScreen(it, isToday = day == null) })

    /** The day that **Add a meal** gives the form: null on Today, which starts at the current minute when it opens. */
    val addDay: LocalDate?
        get() = day
}

/** What History shows (docs/apps/meals/spec.md, "History"). */
data class HistoryScreen(
    /** Today, by which the rows say "Today", "Yesterday" or a date, with its year when it is not this year. */
    val today: LocalDate,
    /** False until the first read of the database is in. */
    val loaded: Boolean = false,
    /** True if the database could not be read: "Could not open your meals." */
    val failed: Boolean = false,
    /** One row per day with a shown meal, newest first. Empty: "No meals yet. The meals you log show here." */
    val days: List<DaySummary> = emptyList(),
    /** The day that is open, or null: from 840dp, "Choose a day." beside the list. */
    val openDay: LocalDate? = null,
    /**
     * Counts the reads of the rows, one after each write of a meal or a
     * photo. A row reads its photo again after each, as the first photo of
     * a day can change while its counts stay.
     */
    val reads: Int = 0,
)

/**
 * The ViewModel of History. A tap on a row opens its day ([openDay]),
 * which stays open while the phone is turned and while Android stops
 * Meals in the background ([saved]). The image of a row is the first
 * photo of that day ([firstPhotoOn]).
 */
class HistoryViewModel(
    private val repository: MealsRepository,
    today: MealsToday,
    private val saved: SavedStateHandle,
    work: CoroutineContext = EmptyCoroutineContext,
) : ViewModel() {
    private val open = MutableStateFlow(saved.get<Long>(OPEN_DAY)?.let(::dayOf))

    /** What the screen shows. */
    val state: StateFlow<HistoryScreen> = combine(
        repository.history().failedIfItCannotStart().withIndex(),
        today.reading,
        open,
    ) { read, clock, day ->
        HistoryScreen(clock.today, loaded = true, failed = read.value.isFailure, days = read.value.getOrNull().orEmpty(), openDay = day, reads = read.index)
    }.stateIn(viewModelScope + work, SharingStarted.Eagerly, HistoryScreen(today.reading.value.today, openDay = open.value))

    /** A tap on the row of [day]: its day opens. */
    fun openDay(day: LocalDate) {
        open.value = day
        saved[OPEN_DAY] = day.toEpochDay()
    }

    /** Back from the open day: History shows its list. */
    fun closeDay() {
        open.value = null
        saved.remove<Long>(OPEN_DAY)
    }

    /** The photo a row of [day] shows: the first of the day's first meal that has one, or null. A read that fails shows none. */
    suspend fun firstPhotoOn(day: LocalDate): Photo? = try {
        repository.firstPhotoOn(day)
    } catch (_: SQLException) {
        null
    }

    private companion object {
        const val OPEN_DAY = "history_open_day"

        fun dayOf(epochDay: Long): LocalDate? =
            epochDay.takeIf { it in MealDays.RANGE.first.toLong()..MealDays.RANGE.last.toLong() }?.let(LocalDate::ofEpochDay)
    }
}

/** The line of the section Photos in Settings (docs/apps/meals/spec.md, "Settings"). */
sealed interface PhotosLine {
    /** The photos are being counted. */
    data object Loading : PhotosLine

    /** The database cannot be read: "Could not open your meals." */
    data object Failed : PhotosLine

    /** "310 photos, 160 MB of 2 GB", or "No photos" when [totals] counts none. */
    data class Counted(val totals: PhotoTotals) : PhotosLine
}

/**
 * Settings of Meals: the section Photos, which counts the shown photos,
 * as the limit of 2 GB does (docs/apps/meals/spec.md, "Settings"). A
 * photo of a meal whose **Undo** is still open counts no more.
 */
class SettingsViewModel(repository: MealsRepository, work: CoroutineContext = EmptyCoroutineContext) : ViewModel() {
    /** The line under Photos. */
    val photos: StateFlow<PhotosLine> = repository.totals()
        .failedIfItCannotStart()
        .map { read -> read.getOrNull()?.let(PhotosLine::Counted) ?: PhotosLine.Failed }
        .stateIn(viewModelScope + work, SharingStarted.Eagerly, PhotosLine.Loading)
}

/**
 * These reads, with a failure as the only one if they cannot start, as
 * when the database does not open. A single read that fails does not end
 * them: the repository gives its failure and reads again at the next
 * write, so "Could not open your meals." goes once a read works.
 */
private fun <T> Flow<Result<T>>.failedIfItCannotStart(): Flow<Result<T>> =
    catch { error -> if (error is SQLException) emit(Result.failure(error)) else throw error }

package app.shkriuss.feature.photos

import app.shkriuss.core.data.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update

/** What the phone says of the time, and its language. */
data class PhoneTime(
    /** The moment, in milliseconds since 1970 UTC: the days left in the trash are counted from it. */
    val now: Long,
    /** The date, for "Today" and "Yesterday". */
    val today: LocalDate,
    /** True for "14:05", false for "2:05 PM". */
    val is24Hour: Boolean,
    /** The language, whose order the names of the albums follow. */
    val language: Locale,
)

/**
 * The time of the phone, for the screens. While one of them shows, it is
 * read again each hour, so "Today" becomes "Yesterday" within the hour
 * after midnight (docs/apps/photos/spec.md, "When things go wrong"), and
 * each time Photos comes to the screen ([lookAgain]): the user can have
 * changed the date, the zone, the clock or the language meanwhile.
 */
class PhoneClock(
    private val clock: Clock,
    private val zone: () -> ZoneId,
    private val is24Hour: () -> Boolean,
    /** Where the hours are counted. */
    scope: CoroutineScope,
    private val language: () -> Locale = Locale::getDefault,
    private val wait: suspend (Long) -> Unit = { delay(it) },
) {
    private val looks = MutableStateFlow(0L)

    /** The time, as it was read last. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val time: StateFlow<PhoneTime> = looks.flatMapLatest {
        flow {
            while (true) {
                emit(read())
                wait(HOUR)
            }
        }
    }.stateIn(scope, SharingStarted.WhileSubscribed(), read())

    /** Reads the time again. */
    fun lookAgain() = looks.update { it + 1 }

    private fun read(): PhoneTime {
        val now = clock.nowMillis()
        return PhoneTime(now, LocalDate.ofInstant(Instant.ofEpochMilli(now), zone()), is24Hour(), language())
    }

    private companion object {
        const val HOUR = 60L * 60 * 1_000
    }
}

package app.shkriuss.feature.photos

import app.shkriuss.core.testing.TestClock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The time that the screens follow (docs/apps/photos/spec.md, "When things go wrong": midnight, and a wrong clock). */
@RunWith(RobolectricTestRunner::class)
class PhoneClockTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val waits = CopyOnWriteArrayList<Pair<Long, CompletableDeferred<Unit>>>()

    /** How many hours are being counted now. */
    private val counted = AtomicInteger()

    /** One minute to midnight in Tbilisi, on 24 December 2026. */
    private val clock = TestClock(Instant.parse("2026-12-24T19:59:00Z").toEpochMilli())
    private val zone = AtomicReference(ZoneId.of("Asia/Tbilisi"))
    private val language = AtomicReference(Locale.UK)
    private val phone = PhoneClock(clock, zone::get, is24Hour = { zone.get().id == "Asia/Tbilisi" }, scope, language::get) { millis ->
        counted.incrementAndGet()
        try {
            CompletableDeferred<Unit>().also { waits += millis to it }.await()
        } finally {
            counted.decrementAndGet()
        }
    }

    @After
    fun end() = scope.end()

    private fun december(day: Int): LocalDate = LocalDate.of(2026, 12, day)

    @Test
    fun whileAScreenShowsTheDateFollowsWithinTheHour() {
        assertEquals(PhoneTime(clock.nowMillis, december(24), is24Hour = true, Locale.UK), phone.time.value)
        val screen = scope.launch { phone.time.collect {} }
        eventually { waits.size == 1 }
        assertEquals(60L * 60 * 1_000, waits.single().first)
        clock.advanceBy(60L * 60 * 1_000)
        waits.single().second.complete(Unit)
        assertEquals(december(25), phone.time.await { it.now == clock.nowMillis }.today)
        eventually { waits.size == 2 }
        screen.cancel()
        // With no screen, nothing counts the hours.
        eventually { counted.get() == 0 }
    }

    /** The user took the phone to another place, or put its date right. */
    @Test
    fun whenPhotosComesBackItReadsTheTimeAgain() {
        scope.launch { phone.time.collect {} }
        eventually { waits.size == 1 }
        zone.set(ZoneId.of("Asia/Tokyo"))
        language.set(Locale.JAPAN)
        phone.lookAgain()
        assertEquals(PhoneTime(clock.nowMillis, december(25), is24Hour = false, Locale.JAPAN), phone.time.await { !it.is24Hour })
        assertTrue("The hour begins again", waits.size in 1..2)
    }
}

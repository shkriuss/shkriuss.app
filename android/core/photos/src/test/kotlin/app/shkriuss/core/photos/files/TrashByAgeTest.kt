package app.shkriuss.core.photos.files

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import android.database.SQLException
import androidx.test.core.app.ApplicationProvider
import app.shkriuss.core.data.RecordTimes
import app.shkriuss.core.testing.TestClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** What empties a trash by age, and that a wrong clock does not ("The trash", points 3 and 4, in docs/apps/drive/spec.md), with what an app keeps about it on this phone only. */
@RunWith(RobolectricTestRunner::class)
class TrashByAgeTest {
    private val preferences = ApplicationProvider.getApplicationContext<Application>().getSharedPreferences("test", Context.MODE_PRIVATE)
    private val phone = FilesOnPhone(preferences)
    private val clock = TestClock()
    private var isBusy = false
    private var isRefusing = false

    /** When each item in the trash came there. */
    private val items = mutableListOf<Long>()
    private val trash = trashWith(phone)

    private fun trashWith(phone: FilesOnPhone) = TrashByAge(phone, clock, isBusy = { isBusy }) { now ->
        if (isRefusing) throw SQLException("refused")
        items.removeAll { now - it >= TrashAge.MILLIS }
    }

    private fun lookAfter(millis: Long) {
        clock.advanceBy(millis)
        runBlocking { trash.look() }
    }

    private fun trashAnItem() {
        items += clock.nowMillis
    }

    private val isErased: Boolean get() = items.isEmpty()

    /** Looks each day, as an app that is used does, and returns after how many days the item was erased. */
    private fun daysUntilErased(): Int = (1..100).first {
        lookAfter(DAY)
        isErased
    }

    @Test
    fun anItemGoesAfterThirtyDays() {
        lookAfter(0)
        lookAfter(DAY)
        trashAnItem()
        assertEquals(30, daysUntilErased())
    }

    @Test
    fun theFirstLookErasesNothingForADay() {
        trashAnItem()
        clock.advanceBy(40 * DAY)
        lookAfter(0)
        lookAfter(DAY - 1)
        assertEquals(false, isErased)
        lookAfter(1)
        assertTrue(isErased)
    }

    @Test
    fun aClockThatJumpsAheadAndIsPutRightErasesNothing() {
        lookAfter(0)
        lookAfter(DAY)
        trashAnItem()
        lookAfter(365 * DAY)
        lookAfter(DAY - 1)
        assertEquals(false, isErased)
        lookAfter(1 - 366 * DAY)
        assertEquals("Once it is right again, the thirty days count", 30, daysUntilErased())
    }

    @Test
    fun aWeekWithoutALookIsNotTooLongAndMoreIs() {
        lookAfter(0)
        lookAfter(DAY)
        trashAnItem()
        repeat(3) { lookAfter(7 * DAY) }
        lookAfter(2 * DAY)
        lookAfter(7 * DAY)
        assertTrue("After exactly 30 days", isErased)

        trashAnItem()
        repeat(4) { lookAfter(7 * DAY) }
        lookAfter(7 * DAY + 1)
        assertEquals(false, isErased)
        lookAfter(DAY)
        assertTrue(isErased)
    }

    @Test
    fun aClockThatGoesBackWaitsADay() {
        lookAfter(0)
        lookAfter(2 * DAY)
        items += 0
        lookAfter(-1)
        lookAfter(DAY - 1)
        assertEquals(false, isErased)
        lookAfter(1)
        assertTrue(isErased)
    }

    /** Else a clock that jumped would have no day to be put right. */
    @Test
    fun nothingIsErasedWhileThePhoneCannotKeepTheTimeOfALook() {
        lookAfter(0)
        lookAfter(DAY)
        trashAnItem()
        repeat(4) { lookAfter(7 * DAY) }
        clock.advanceBy(3 * DAY)
        val refusing = FilesOnPhone(object : SharedPreferences by preferences {
            override fun edit(): SharedPreferences.Editor {
                val editor = preferences.edit()
                return object : SharedPreferences.Editor by editor {
                    override fun putLong(key: String?, value: Long) = also { editor.putLong(key, value) }

                    override fun commit(): Boolean = false
                }
            }
        })
        runBlocking { trashWith(refusing).look() }
        assertEquals(false, isErased)
        lookAfter(0)
        assertTrue(isErased)
    }

    /** As after a restore: what it brought can be older than thirty days. */
    @Test
    fun aRestoreWaitsADay() {
        lookAfter(0)
        lookAfter(2 * DAY)
        assertTrue(runBlocking { trash.waitADay() })
        items += 0
        lookAfter(DAY - 1)
        assertEquals(false, isErased)
        lookAfter(1)
        assertTrue(isErased)
    }

    /** A time that a damaged file or an older clock left must not stop the trash for good. */
    @Test
    fun noWaitIsLongerThanADay() {
        phone.keepTrash(TrashTimes(seen = TestClock.START_MILLIS, from = RecordTimes.LAST_MILLIS))
        items += 0
        lookAfter(0)
        assertEquals(TrashTimes(TestClock.START_MILLIS, TestClock.START_MILLIS + DAY), phone.trash())
        lookAfter(DAY)
        assertTrue(isErased)
    }

    @Test
    fun whileTheAppIsBusyNothingIsErased() {
        lookAfter(0)
        items += 0
        isBusy = true
        lookAfter(2 * DAY)
        assertEquals(false, isErased)
        isBusy = false
        lookAfter(0)
        assertTrue(isErased)
    }

    @Test
    fun whatTheDatabaseRefusesIsTriedAtTheNextLook() {
        lookAfter(0)
        items += 0
        isRefusing = true
        lookAfter(DAY)
        assertEquals(false, isErased)
        isRefusing = false
        lookAfter(0)
        assertTrue(isErased)
    }

    @Test
    fun aClockAtTheEndOfTimeIsNoProblem() {
        clock.nowMillis = Long.MAX_VALUE
        lookAfter(0)
        assertEquals(RecordTimes.LAST_MILLIS, phone.trash()?.from)
        clock.nowMillis = -5
        lookAfter(0)
        assertEquals(TrashTimes(0, DAY), phone.trash())
    }

    @Test
    fun itLooksEachHour() {
        val waits = mutableListOf<Long>()
        try {
            runBlocking {
                trash.lookEachHour { millis ->
                    waits += millis
                    assertEquals(clock.nowMillis, phone.trash()?.seen)
                    clock.advanceBy(millis)
                    if (waits.size == 3) throw CancellationException("The app left the screen")
                }
            }
        } catch (_: CancellationException) {
            // It looks until then.
        }
        assertEquals(List(3) { 3_600_000L }, waits)
    }

    @Test
    fun theDaysLeftCountDownToLessThanADay() {
        val trashedAt = 1_000_000L
        fun left(millis: Long) = TrashAge.daysLeft(trashedAt, trashedAt + millis)
        assertEquals(30, left(0))
        assertEquals(30, left(DAY - 1))
        assertEquals(29, left(DAY))
        assertEquals(1, left(29 * DAY))
        assertEquals(0, left(29 * DAY + 1))
        assertEquals("Until the next look", 0, left(40 * DAY))
        assertEquals("It came from a clock far ahead", 30, left(-400 * DAY))
    }

    // What stays on this phone only

    /** An update that looked for another name would not hear of a stop, or would ask about the originals again. */
    @Test
    fun theNamesInTheFileStay() {
        phone.keepTrash(TrashTimes(1, 2))
        phone.keepAdding(5)
        phone.keepOriginalsShown()
        assertEquals(mapOf<String, Any>("trashSeen" to 1L, "trashFrom" to 2L, "adding" to 5, "originals" to 1), preferences.all)
        FilesOnPhone(preferences).let { assertEquals(listOf(TrashTimes(1, 2), 5, true), listOf(it.trash(), it.adding(), it.originalsWereShown())) }
    }

    @Test
    fun aValueThatCannotBeReadCountsAsMissing() {
        assertEquals(listOf(null, 0, false), listOf(phone.trash(), phone.adding(), phone.originalsWereShown()))
        preferences.edit().putLong("trashSeen", -1).putLong("trashFrom", 2).putLong("adding", 5).putInt("originals", 2).commit()
        assertEquals(listOf(null, 0, false), listOf(phone.trash(), phone.adding(), phone.originalsWereShown()))
        preferences.edit().remove("adding").putInt("adding", -1).putLong("trashSeen", 1).putInt("trashFrom", 1).putString("originals", "1").commit()
        assertNull(phone.trash())
        assertEquals(listOf(0, false), listOf(phone.adding(), phone.originalsWereShown()))
        phone.keepAdding(Int.MAX_VALUE)
        assertEquals(1_000_000, phone.adding())
    }

    private companion object {
        const val DAY = 24L * 60 * 60 * 1_000
    }
}

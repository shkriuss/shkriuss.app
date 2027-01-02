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
        listOf(DAY + 1, 6 * DAY, 365 * DAY).forEach { jump ->
            lookAfter(0)
            trashAnItem()
            repeat(28) { lookAfter(DAY) }
            lookAfter(jump)
            lookAfter(DAY - 1)
            assertEquals(false, isErased)
            lookAfter(1 - DAY - jump)
            assertEquals("Once it is right again, the thirty days count", 2, daysUntilErased())
        }
    }

    @Test
    fun aDayWithoutALookIsNotTooLongAndMoreIs() {
        lookAfter(0)
        trashAnItem()
        repeat(29) { lookAfter(DAY) }
        assertEquals(false, isErased)
        lookAfter(DAY)
        assertTrue("After exactly 30 days", isErased)

        trashAnItem()
        repeat(29) { lookAfter(DAY) }
        lookAfter(DAY + 1)
        assertEquals(false, isErased)
        lookAfter(DAY)
        assertTrue(isErased)
    }

    /** Each pause is longer than a day, and each time the app is open for an hour only: so no day of waiting ever ends while it is open. */
    @Test
    fun theTrashOfAnAppThatIsOpenedRarelyEmptiesItself() {
        fun dayItGoes(pause: Int): Int {
            lookAfter(0)
            trashAnItem()
            lookAfter(HOUR)
            return pause * (1..20).first {
                lookAfter(pause * DAY - HOUR)
                lookAfter(HOUR)
                isErased
            }
        }
        assertEquals("Old enough on day 30, and the next look erases it", 32, dayItGoes(pause = 2))
        assertEquals(35, dayItGoes(pause = 5))
        assertEquals(42, dayItGoes(pause = 7))
        assertEquals(56, dayItGoes(pause = 14))
        assertEquals(60, dayItGoes(pause = 30))
        assertEquals(120, dayItGoes(pause = 60))
    }

    @Test
    fun afterALongPauseOnlyWhatWasOldAtTheLastLookGoesAndTheRestWaitsADay() {
        lookAfter(0)
        items += clock.nowMillis - 30 * DAY
        items += clock.nowMillis - 30 * DAY + 1
        lookAfter(300 * DAY)
        assertEquals(listOf(clock.nowMillis - 330 * DAY + 1), items)
        lookAfter(DAY - 1)
        assertEquals(1, items.size)
        lookAfter(1)
        assertTrue(isErased)
    }

    /** What the long pause lets go is not forgotten: the next look tries it again, also within the day of waiting. */
    @Test
    fun afterALongPauseWhatCannotBeErasedNowIsTriedAtTheNextLook() {
        listOf<(Boolean) -> Unit>({ isBusy = it }, { isRefusing = it }).forEach { hinder ->
            lookAfter(0)
            items += 0
            hinder(true)
            lookAfter(8 * DAY)
            lookAfter(HOUR)
            assertEquals(false, isErased)
            hinder(false)
            lookAfter(0)
            assertTrue(isErased)
        }
    }

    /** What a restore brought can be older than thirty days, and the user has a day to take it out of the trash. */
    @Test
    fun aLongPauseAfterARestoreErasesWhatItBrought() {
        lookAfter(0)
        assertTrue(runBlocking { trash.waitADay() })
        items += 0
        lookAfter(DAY + 1)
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
        trashAnItem()
        repeat(29) { lookAfter(DAY) }
        clock.advanceBy(DAY)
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
        lookAfter(DAY)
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
        assertEquals(List(3) { HOUR }, waits)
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
        phone.keepPlacesRefused()
        val stored = mapOf<String, Any>("trashSeen" to 1L, "trashFrom" to 2L, "adding" to 5, "originals" to 1, "placesRefused" to 1)
        assertEquals(stored, preferences.all)
        val again = FilesOnPhone(preferences)
        assertEquals(listOf(TrashTimes(1, 2), 5, true, true), listOf(again.trash(), again.adding(), again.originalsWereShown(), again.placesWereRefused()))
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
        const val HOUR = 60L * 60 * 1_000
        const val DAY = 24 * HOUR
    }
}

package app.shkriuss.feature.drive

import android.content.Context
import android.content.SharedPreferences
import app.shkriuss.core.data.RecordTimes
import app.shkriuss.core.testing.TestClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** What empties the trash by age, and that a wrong clock does not (docs/apps/drive/spec.md, "The trash", points 3 and 4). */
@RunWith(RobolectricTestRunner::class)
class TrashTest {
    private val drive = TestDrive()
    private val preferences = context.getSharedPreferences(DriveOnPhone.FILE, Context.MODE_PRIVATE)
    private val phone = DriveOnPhone(preferences)
    private var isBusy = false
    private val trash = TrashByAge(drive.repository, phone, drive.clock) { isBusy }

    @After
    fun close() = drive.close()

    private fun lookAfter(millis: Long) {
        drive.clock.advanceBy(millis)
        runBlocking { trash.look() }
    }

    private fun trashAFile() {
        val id = drive.file("old.pdf")
        runBlocking { drive.repository.moveToTrash(listOf(id)) }
    }

    private val isErased: Boolean get() = drive.trash().isEmpty()

    /** Looks each day, as a Drive that is used does, and returns after how many days the file was erased. */
    private fun daysUntilErased(): Int = (1..100).first {
        lookAfter(DAY)
        isErased
    }

    @Test
    fun anItemGoesAfterThirtyDays() {
        lookAfter(0)
        lookAfter(DAY)
        trashAFile()
        assertEquals(30, daysUntilErased())
    }

    @Test
    fun theFirstLookErasesNothingForADay() {
        trashAFile()
        drive.clock.advanceBy(40 * DAY)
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
        trashAFile()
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
        trashAFile()
        repeat(3) { lookAfter(7 * DAY) }
        lookAfter(2 * DAY)
        lookAfter(7 * DAY)
        assertTrue("After exactly 30 days", isErased)

        trashAFile()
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
        drive.takeFile(idOf(1), "old.pdf", trashedAt = 0)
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
        trashAFile()
        repeat(4) { lookAfter(7 * DAY) }
        drive.clock.advanceBy(3 * DAY)
        val refusing = DriveOnPhone(object : SharedPreferences by preferences {
            override fun edit(): SharedPreferences.Editor {
                val editor = preferences.edit()
                return object : SharedPreferences.Editor by editor {
                    override fun putLong(key: String?, value: Long) = also { editor.putLong(key, value) }

                    override fun commit(): Boolean = false
                }
            }
        })
        runBlocking { TrashByAge(drive.repository, refusing, drive.clock).look() }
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
        drive.takeFile(idOf(1), "old.pdf", trashedAt = 0)
        lookAfter(DAY - 1)
        assertEquals(false, isErased)
        lookAfter(1)
        assertTrue(isErased)
    }

    /** A time that a damaged file or an older clock left must not stop the trash for good. */
    @Test
    fun noWaitIsLongerThanADay() {
        phone.keepTrash(TrashTimes(seen = TestClock.START_MILLIS, from = RecordTimes.LAST_MILLIS))
        drive.takeFile(idOf(1), "old.pdf", trashedAt = 0)
        lookAfter(0)
        assertEquals(TrashTimes(TestClock.START_MILLIS, TestClock.START_MILLIS + DAY), phone.trash())
        lookAfter(DAY)
        assertTrue(isErased)
    }

    @Test
    fun whileDriveIsBusyNothingIsErased() {
        lookAfter(0)
        drive.takeFile(idOf(1), "old.pdf", trashedAt = 0)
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
        drive.takeFile(idOf(1), "old.pdf", trashedAt = 0)
        drive.database.refuseWrites("file")
        lookAfter(DAY)
        assertEquals(false, isErased)
        drive.database.acceptWrites("file")
        lookAfter(0)
        assertTrue(isErased)
    }

    @Test
    fun aClockAtTheEndOfTimeIsNoProblem() {
        drive.clock.nowMillis = Long.MAX_VALUE
        lookAfter(0)
        assertEquals(RecordTimes.LAST_MILLIS, phone.trash()?.from)
        drive.clock.nowMillis = -5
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
                    assertEquals(drive.clock.nowMillis, phone.trash()?.seen)
                    drive.clock.advanceBy(millis)
                    if (waits.size == 3) throw CancellationException("Drive left the screen")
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

    @Test
    fun aValueThatCannotBeReadCountsAsMissing() {
        phone.keepTrash(TrashTimes(1, 2))
        phone.keepAdding(5)
        phone.keepOrder(ListOrder.NEWEST)
        phone.keepOriginalsShown()
        DriveOnPhone(preferences).let {
            assertEquals(listOf(TrashTimes(1, 2), 5, ListOrder.NEWEST, true), listOf(it.trash(), it.adding(), it.order.value, it.originalsWereShown()))
        }
        preferences.edit().putString("order", "1").putLong("trashSeen", -1).putLong("adding", 5).putInt("originals", 2).commit()
        DriveOnPhone(preferences).let {
            assertNull(it.trash())
            assertEquals(listOf(0, ListOrder.NAME, false), listOf(it.adding(), it.order.value, it.originalsWereShown()))
        }
        preferences.edit().remove("adding").putInt("adding", -1).putInt("order", 2).putLong("trashSeen", 1).putInt("trashFrom", 1).commit()
        DriveOnPhone(preferences).let {
            assertNull(it.trash())
            assertEquals(listOf(0, ListOrder.NAME), listOf(it.adding(), it.order.value))
        }
    }

    @Test
    fun theOrderHoldsAtOnce() {
        assertEquals(ListOrder.NAME, phone.order.value)
        phone.keepOrder(ListOrder.NEWEST)
        assertEquals(ListOrder.NEWEST, phone.order.value)
        assertEquals("app.shkriuss.drive", DriveOnPhone.FILE)
    }
}

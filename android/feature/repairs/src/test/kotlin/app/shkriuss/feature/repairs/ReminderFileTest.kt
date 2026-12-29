package app.shkriuss.feature.repairs

import android.content.Context
import android.content.SharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The phone-only file of the reminders (docs/apps/repairs/spec.md, "On this phone only"). */
@RunWith(RobolectricTestRunner::class)
class ReminderFileTest {
    private val preferences: SharedPreferences = context.getSharedPreferences("app.shkriuss.repairs", Context.MODE_PRIVATE)
    private val disk = ReminderDisk(preferences)
    private val file = ReminderFile(disk)

    /** The file as a new start of Repairs finds it. */
    private fun startedAgain(): ReminderFile {
        disk.restart()
        return ReminderFile(disk)
    }

    private fun lines(vararg values: Pair<String, Any>): ReminderFile {
        disk.restart(mapOf(*values))
        return ReminderFile(disk)
    }

    @Test
    fun itHoldsFourLinesForAnEntryAndNoMore() {
        val all = ReminderState(number = 30_493_980, mark = 30_493_000, snoozeEnd = 1_829_725_200_000, showing = 1_829_638_800_000)
        file.write(mapOf("a" to all, "b" to ReminderState(7, mark = 3)))
        val expected = mapOf<String, Any>(
            "for.a" to 30_493_980L, "mark.a" to 30_493_000L, "snooze.a" to 1_829_725_200_000, "showing.a" to 1_829_638_800_000, "for.b" to 7L, "mark.b" to 3L,
        )
        assertEquals(expected, disk.lines)
        assertEquals(all to ReminderState(7, mark = 3), startedAgain().let { it.stored("a") to it.stored("b") })
        file.write(mapOf("a" to all.copy(snoozeEnd = null, showing = null), "b" to null))
        assertEquals(mapOf("for.a" to 30_493_980L, "mark.a" to 30_493_000L), disk.lines)
    }

    @Test
    fun itsRealFileIsInPrivateStorageUnderItsName() {
        ReminderFile.of(context).write(mapOf("a" to ReminderState(7)))
        assertEquals(mapOf("for.a" to 7L), preferences.all)
    }

    @Test
    fun whatWasWrittenForAnotherReminderNumberDoesNotCount() {
        val state = ReminderState(number = 7, mark = 3, snoozeEnd = 5, showing = 4)
        file.write(mapOf("a" to state))
        assertEquals(state, file.stateOf("a", 7))
        assertEquals(ReminderState(8), file.stateOf("a", 8))
        assertEquals(ReminderState(7), file.stateOf("b", 7))
        assertEquals("As it is stored", state to null, file.stored("a") to file.stored("b"))
    }

    @Test
    fun theLimitsOfEachValue() {
        fun read(name: String, value: Any): ReminderState? = lines(*(mapOf<String, Any>("for.a" to 7L) + ("$name.a" to value)).toList().toTypedArray()).stored("a")
        listOf(0L, 4_223_371_679).forEach { assertEquals(it to it, read("for", it)?.number to read("mark", it)?.mark) }
        listOf(-1L, 4_223_371_680).forEach { assertEquals(null to ReminderState(7), read("for", it) to read("mark", it)) }
        listOf(0L, 253_402_300_799_999).forEach { assertEquals(it to it, read("snooze", it)?.snoozeEnd to read("showing", it)?.showing) }
        listOf(-1L, 253_402_300_800_000, "1").forEach { assertEquals(ReminderState(7) to ReminderState(7), read("snooze", it) to read("showing", it)) }
        assertNull("Not a number", read("for", "7"))
        assertNull("Without the reminder number nothing counts", lines("mark.a" to 1L, "snooze.a" to 1L, "showing.a" to 1L).stored("a"))
    }

    @Test
    fun whatTheDiskRefusesCountsUntilAStopAndComesWithTheNextWrite() {
        file.write(mapOf("a" to ReminderState(7)))
        disk.isFull = true
        file.write(mapOf("a" to null, "b" to ReminderState(8)))
        assertEquals(null to ReminderState(8), file.stored("a") to file.stored("b"))
        assertEquals("Only what it held", ReminderState(7) to null, ReminderFile(ReminderDisk(preferences).also { it.restart(disk.lines) }).let { it.stored("a") to it.stored("b") })
        disk.isFull = false
        file.write(emptyMap())
        assertEquals("Also if that one changes nothing", mapOf("for.b" to 8L), disk.lines)
    }

    /** Android keeps in memory what the disk refused, and the next write would bring it. */
    @Test
    fun aRefusedPressChangesNothingAlsoNotWithTheNextWrite() {
        val before = ReminderState(7, mark = 3, showing = 4)
        file.write(mapOf("a" to before))
        disk.isFull = true
        assertFalse(file.writeOrRefuse("a", before.copy(snoozeEnd = 9, showing = null)))
        assertEquals(before, file.stored("a"))
        disk.isFull = false
        file.write(emptyMap())
        assertEquals(before, startedAgain().stored("a"))
        assertTrue(file.writeOrRefuse("a", before.copy(snoozeEnd = 9, showing = null)))
        assertEquals(ReminderState(7, mark = 3, snoozeEnd = 9), startedAgain().stored("a"))
    }

    /** Android reports a failure also when only the last step of a write failed. */
    @Test
    fun aRefusedPressThatTheDiskHasAllTheSameGoesWithTheNextWrite() {
        val before = ReminderState(7, mark = 3, showing = 4)
        file.write(mapOf("a" to before))
        disk.reportsFailure = true
        assertFalse(file.writeOrRefuse("a", before.copy(snoozeEnd = 9, showing = null)))
        disk.reportsFailure = false
        file.write(emptyMap())
        assertEquals(before, startedAgain().stored("a"))
    }

    @Test
    fun writingEverythingLeavesNothingElse() {
        val file = lines("for.a" to 7L, "mark.b" to 1L, "other" to "words")
        file.writeAll(mapOf("c" to ReminderState(9)))
        assertEquals(mapOf("for.c" to 9L), disk.lines)
    }
}

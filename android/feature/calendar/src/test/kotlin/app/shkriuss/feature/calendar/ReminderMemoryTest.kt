package app.shkriuss.feature.calendar

import android.content.Context
import android.content.SharedPreferences
import app.shkriuss.core.data.RecordTimes
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The phone-only file of Calendar (docs/apps/calendar/spec.md, "On this phone only" and "A write fails"). */
@RunWith(RobolectricTestRunner::class)
class ReminderMemoryTest {
    private val file: SharedPreferences = context.getSharedPreferences(ReminderMemory.FILE, Context.MODE_PRIVATE)
    private val memory = ReminderMemory.of(context)
    private val whole = Remembered("key", mark = 1, snoozedUntil = 2, showing = 3, about = NOV_16)

    @Test
    fun anItemHasUpToFiveLinesByItsId() {
        memory.keep(mapOf("a" to whole, "b" to Remembered("other", mark = 5)))
        assertEquals(
            mapOf("mark.a" to 1L, "snooze.a" to 2L, "showing.a" to 3L, "day.a" to NOV_16.toEpochDay(), "for.a" to "key", "mark.b" to 5L, "for.b" to "other"),
            file.all,
        )
        assertEquals(mapOf("a" to whole, "b" to Remembered("other", mark = 5)), memory.all())
        assertEquals(whole, memory.of("a"))
        assertNull(memory.of("c"))
    }

    @Test
    fun aWriteLeavesOutWhatIsGoneAndForgetsAnItem() {
        memory.keep(mapOf("a" to whole, "b" to whole))
        memory.keep(mapOf("a" to Remembered("key", mark = 9), "b" to null))
        assertEquals(mapOf("mark.a" to 9L, "for.a" to "key"), file.all)
    }

    @Test
    fun aLineOutsideItsLimitsOrOfAnotherKindCountsAsMissing() {
        val last = RecordTimes.LAST_MILLIS
        file.edit()
            .putLong("mark.a", -1).putLong("snooze.a", last + 1).putString("showing.a", "3").putLong("day.a", 2_932_897).putString("for.a", "x".repeat(200))
            .putLong("mark.b", 0).putLong("snooze.b", last).putInt("showing.b", 3).putLong("day.b", 2_932_896).putString("for.b", "x".repeat(201))
            .putLong("mark.c", 7)
            .putString("something.d", "of a later version")
            .commit()
        assertEquals(
            mapOf(
                "a" to Remembered("x".repeat(200)),
                "b" to Remembered("", mark = 0, snoozedUntil = last, about = StoredDays.LAST),
                "c" to Remembered("", mark = 7),
            ),
            memory.all(),
        )
        assertEquals("Without the key it was written for, it counts for no item", Remembered("", mark = 7), memory.of("c"))
    }

    @Test
    fun whatTheDiskRefusesCountsInThisRunAndIsWrittenWithTheNextChange() {
        memory.keep(mapOf("a" to whole))
        val disk = FullDisk()
        val newer = Remembered("key", mark = 9)
        disk.isFull = true
        memory.keep(mapOf("a" to newer))
        assertEquals(newer, memory.of("a"))
        assertEquals("The disk has the old one", whole, onDisk().of("a"))

        disk.isFull = false
        memory.keep(emptyMap())
        assertEquals("Also with no other change", newer, onDisk().of("a"))
    }

    @Test
    fun aSnoozeThatTheDiskRefusesChangesNothing() {
        memory.keep(mapOf("a" to whole))
        val disk = FullDisk()
        val snoozed = whole.copy(snoozedUntil = 600, showing = null)
        disk.isFull = true
        assertFalse(memory.keepIfWritten("a", snoozed))
        assertFalse(memory.keepIfWritten("b", snoozed))
        assertEquals(mapOf("a" to whole), memory.all())

        disk.isFull = false
        assertTrue(memory.keepIfWritten("a", snoozed))
        assertEquals(mapOf("a" to snoozed), onDisk().all())
    }
}

/**
 * The disk of the phone, which can be full for the phone-only file: a plain
 * file stands where Android wants its folder of preferences files, so every
 * write to one fails, as `commit` says then. The files come back unchanged.
 */
internal class FullDisk {
    private val folder = File(context.dataDir, "shared_prefs")
    private val away = File(context.dataDir, "shared_prefs.away")

    var isFull: Boolean = false
        set(full) {
            if (full == field) return
            if (full) {
                check((!folder.exists() || folder.renameTo(away)) && folder.createNewFile())
            } else {
                check(folder.delete() && (!away.exists() || away.renameTo(folder)))
            }
            field = full
        }
}

/** The phone-only file as the next run of Calendar reads it: from the disk, not from what this run holds in memory. */
internal fun onDisk(): ReminderMemory {
    val stored = File(context.dataDir, "shared_prefs/${ReminderMemory.FILE}.xml").takeIf { it.exists() } ?: File(context.dataDir, "shared_prefs.away/${ReminderMemory.FILE}.xml")
    val copy = "copy-${System.nanoTime()}"
    val folder = File(context.dataDir, "shared_prefs")
    // While the disk is full, there is no folder to copy into.
    return if (folder.isDirectory) {
        stored.takeIf { it.exists() }?.copyTo(File(folder, "$copy.xml"))
        ReminderMemory(context.getSharedPreferences(copy, Context.MODE_PRIVATE))
    } else {
        val other = File(context.dataDir, "$copy.xml").also { if (stored.exists()) stored.copyTo(it) }
        val constructor = Class.forName("android.app.SharedPreferencesImpl").getDeclaredConstructor(File::class.java, Int::class.javaPrimitiveType)
        ReminderMemory(constructor.apply { isAccessible = true }.newInstance(other, 0) as SharedPreferences)
    }
}

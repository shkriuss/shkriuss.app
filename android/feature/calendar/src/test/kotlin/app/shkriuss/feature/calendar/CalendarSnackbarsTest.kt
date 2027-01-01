package app.shkriuss.feature.calendar

import app.shkriuss.core.data.isDeleted
import app.shkriuss.feature.calendar.data.OccurrenceEntity
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The one snackbar of Calendar and the end of its Undo
 * (docs/apps/calendar/spec.md, "Deleting and the wipe" and "A press twice
 * or late"). When the turns of an Undo come is tested in `core/data`; here
 * is what they do with Calendar's records.
 */
@RunWith(RobolectricTestRunner::class)
class CalendarSnackbarsTest {
    private val parts = CalendarParts()
    private val snackbars = parts.snackbars
    private val nov19 = day("2026-11-19")

    @After
    fun close() = parts.close()

    private fun delete(eventId: String, delete: suspend CalendarRepository.() -> Undo?): CalendarMessage = runBlocking {
        checkNotNull(snackbars.offer(snackbars.leaveCount(), deleting = eventId) { parts.repository.delete()?.let(CalendarMessage::Deleted) })
    }

    private fun deleteDate(eventId: String): CalendarMessage = delete(eventId) { (deleteDate(eventId, nov19) as DateDelete.Deleted).undo }

    private fun titleOf(id: String): String? = runBlocking { parts.database.events().find(id)?.title }

    private fun records(): List<OccurrenceEntity> = runBlocking { parts.database.occurrences().every() }

    @Test
    fun theWordsStayWhileUndoShowsAndAreWipedWhenItGoes() {
        val id = parts.addStandup()
        val message = delete(id) { deleteEvent(id) }
        assertEquals(message, snackbars.current.value)
        assertEquals(setOf(id), snackbars.openUndoIds)
        stays { titleOf(id) == "Standup" }
        snackbars.gone(message)
        assertNull(snackbars.current.value)
        eventually { titleOf(id) == "" }
    }

    @Test
    fun undoBringsTheEventBackAlsoAfterCalendarLeftTheScreen() {
        val id = parts.addStandup()
        val message = delete(id) { deleteEvent(id) }
        snackbars.undo(message)
        snackbars.endUndo()
        eventually { parts.event(id) != null }
        stays { titleOf(id) == "Standup" }
    }

    @Test
    fun undoOfADateWritesItsWordsBackAndNothingIsWiped() {
        val id = parts.addStandup()
        runBlocking { parts.repository.changeDate(id, nov19, EventEdit(wasAllDay = false, title = "Changed")) }
        val message = deleteDate(id)
        assertEquals("", records().single().title)
        snackbars.undo(message)
        eventually { parts.opened(id, "2026-11-19")?.item?.title == "Changed" }
        stays { records().single().let { it.title == "Changed" && !it.record.isDeleted } }
    }

    @Test
    fun aRefusedUndoKeepsItsUndoAndWipesNothing() {
        val id = parts.addStandup()
        val message = delete(id) { deleteEvent(id) }
        parts.database.refuseWritesTo("event")
        snackbars.undo(message)
        val failed = checkNotNull(snackbars.current.await { it is CalendarMessage.UndoFailed })
        assertEquals(message.offeredUndo, failed.offeredUndo)
        assertEquals("Standup", titleOf(id))
        parts.database.acceptWritesTo("event")
        snackbars.undo(failed)
        eventually { parts.event(id) != null }
    }

    @Test
    fun aRefusedWipeIsTriedAgainAtTheNextEndOfAnUndo() {
        val first = parts.addStandup()
        val second = parts.addStandup()
        val message = delete(first) { deleteEvent(first) }
        parts.database.refuseWritesTo("event")
        snackbars.gone(message)
        // Over once the refusal is noted. The wipe takes no turn, so a turn does not wait for it.
        eventually { snackbars.openUndoIds.isEmpty() }
        assertEquals("Standup", titleOf(first))
        parts.database.acceptWritesTo("event")
        snackbars.gone(delete(second) { deleteEvent(second) })
        eventually { titleOf(second) == "" && titleOf(first) == "" }
    }

    @Test
    fun aRecordThatLostWaitsForTheUndoOfItsDateAndGoesAfterIt() {
        val id = parts.addStandup()
        runBlocking { parts.repository.changeDate(id, nov19, EventEdit(wasAllDay = false, title = "Here")) }
        val message = deleteDate(id)
        val own = records().single()
        // A page of sync brings an older record that another phone made for the same date.
        val lost = parts.database.put(own.copy(record = own.record.copy(id = "00000000-0000-4000-8000-0000000000ff", updatedAt = 5), cancelled = 0, title = "Elsewhere"))
        runBlocking { snackbars.inTurn { openUndo -> parts.repository.deleteLost(openUndo) } }
        assertEquals(setOf("", "Elsewhere"), records().map { it.title }.toSet())
        snackbars.undo(message)
        eventually { records().single { it.record.id == lost.record.id }.let { it.record.isDeleted && it.title == "" } }
        assertEquals("Here", parts.opened(id, "2026-11-19")?.item?.title)
    }

    @Test
    fun theEndOfOneUndoLeavesARecordThatLostToTheUndoThatIsOpenNow() {
        val id = parts.addStandup()
        val other = parts.addStandup()
        delete(other) { deleteEvent(other) }
        // The next delete ends that Undo. Its date has no record here, and another phone changed it before.
        val message = delete(id) {
            (deleteDate(id, nov19) as DateDelete.Deleted).undo.also {
                val own = records().single()
                val event = checkNotNull(parts.database.events().find(id))
                val lost = own.record.copy(id = "00000000-0000-4000-8000-0000000000ff", updatedAt = 5)
                parts.database.put(own.copy(record = lost).asOccurrenceOf(event).copy(title = "Elsewhere"))
            }
        }
        eventually { titleOf(other) == "" }
        stays { records().any { it.title == "Elsewhere" && !it.record.isDeleted } }
        snackbars.undo(message)
        eventually { parts.opened(id, "2026-11-19")?.item?.title == "Elsewhere" }
    }

    @Test
    fun aMessageWithoutUndoOffersNone() {
        listOf(CalendarMessage.EventAdded(), CalendarMessage.CouldNotChange, CalendarMessage.SettingNotSaved, CalendarMessage.TooManyEvents, CalendarMessage.TooManyDates)
            .forEach { assertNull(it.offeredUndo) }
        val undo = Undo(Undo.Action.DATE_DELETED, listOf(UndoStep.Made("a", 1), UndoStep.Made("b", 2)))
        assertTrue(CalendarMessage.Deleted(undo).offeredUndo === undo && CalendarMessage.UndoFailed(undo).offeredUndo === undo)
        assertEquals(setOf("a", "b"), undo.ids)
    }
}

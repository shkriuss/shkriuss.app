package app.shkriuss.feature.notes.ui

import android.content.ComponentName
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import androidx.activity.ComponentActivity
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInputSelection
import androidx.compose.ui.text.TextRange
import app.shkriuss.core.data.RecordWriter
import app.shkriuss.core.design.ShkTheme
import app.shkriuss.core.testing.StartedModels
import app.shkriuss.feature.notes.FileAdds
import app.shkriuss.feature.notes.FieldProblem
import app.shkriuss.feature.notes.FileReader
import app.shkriuss.feature.notes.NoteLimits
import app.shkriuss.feature.notes.NoteViewModel
import app.shkriuss.feature.notes.NotesSnackbars
import app.shkriuss.feature.notes.Phone
import app.shkriuss.feature.notes.TextEdit
import app.shkriuss.feature.notes.await
import app.shkriuss.feature.notes.cryptoIn
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

/**
 * The text field of an open note, drawn by Compose, with a real
 * [NoteViewModel] on a database in memory (docs/apps/notes/spec.md,
 * "An open note"). A cursor move that the field sends before it draws a
 * version from sync carries the text it still shows. [BodyEditor] passes
 * the text that each change was made on, so the move is not taken for
 * typing over the version from sync, and typing that brings an older text
 * back within the same frame is not taken for a move.
 */
@RunWith(RobolectricTestRunner::class)
class BodyEditorTest {
    private val temporary = TemporaryFolder()
    private val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(temporary).around(PlainActivity).around(compose)

    private val folder by lazy { temporary.newFolder() }
    private val phone by lazy { Phone(folder) }
    private val crypto by lazy { cryptoIn(File(folder, "shk-keys")).crypto }
    private val repository get() = phone.repository
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val snackbars: NotesSnackbars by lazy {
        NotesSnackbars(repository, {}, scope, Dispatchers.IO, isAdding = { adds.isAddingTo(it) })
    }
    private val adds: FileAdds by lazy {
        FileAdds(repository, crypto.files, MutableStateFlow(true), Mutex(), {}, { "File" }, scope, Dispatchers.IO, afterLastAdd = { snackbars.lookAgain(it) })
    }
    private val reader by lazy { FileReader(repository, crypto.files, { false }, flowOf(true), Dispatchers.IO) }

    /** The pauses before a save that were asked for. None ends: a save that waits shows here. */
    private val pauses = CopyOnWriteArrayList<Long>()

    private val editor get() = compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.EditableText))

    private val models = StartedModels()

    @After
    fun close() {
        models.end()
        scope.cancel()
        phone.close()
    }

    @Test
    fun aCursorMoveTheFieldSendsBeforeItDrawsAVersionFromSyncKeepsThatVersion() {
        val id = phone.note("Trip", "Passport and tickets")
        val note = models.started(NoteViewModel(repository, adds, reader, snackbars, id, scope, Dispatchers.IO, { pauses += it; awaitCancellation() }) { 0L })
        note.state.await { !it.loading }
        compose.setContent {
            ShkTheme {
                val state by note.state.collectAsState()
                BodyEditor(state.body, note, errorText = null, modifier = Modifier)
            }
        }
        compose.waitForIdle()
        assertEquals("Passport and tickets", editor.fetchSemanticsNode().config[SemanticsProperties.EditableText].text)

        // From here, the screen draws again only when the test moves the clock.
        compose.mainClock.autoAdvance = false
        fromSync(id, "Trip", "Passport")
        note.state.await { it.body.text == "Passport" }
        editor.performTextInputSelection(TextRange(3))

        assertEquals("the move came from the text the field still shows", "Passport and tickets", editor.fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
        assertEquals("Passport", note.state.value.body.text)
        assertEquals("the cursor moves on the text the note holds", 3, note.state.value.body.start)
        assertTrue("no save waits", pauses.isEmpty())
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        assertEquals("Passport", editor.fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
        assertTrue("nothing to save: the version from sync is what is stored", runBlocking { note.saveNow() })
        assertEquals("Passport", runBlocking { phone.database.notes().find(id) }?.body)
    }

    /** A cursor move sent by the keyboard, after a change that Notes refused and a frame that showed the old text again. */
    @Test
    fun aCursorMoveAfterARefusedChangeKeepsAVersionFromSyncToo() {
        val full = "x".repeat(NoteLimits.MOST_BODY)
        val id = phone.note("Trip", full)
        val note = opened(id)
        sendInOneFrame({ commitText("y", 1) })
        assertEquals(FieldProblem.TEXT_TOO_LONG, note.state.value.problem)

        compose.mainClock.autoAdvance = false
        fromSync(id, "Trip", "Passport")
        note.state.await { it.body.text == "Passport" }
        compose.runOnUiThread { keyboard.setSelection(3, 3) }

        assertEquals(TextEdit("Passport", 3), note.state.value.body)
        assertTrue("no save waits", pauses.isEmpty())
    }

    /** What a full note refuses was never in it. Deleted again, it does not bring the old text back over a version from sync. */
    @Test
    fun lettersRefusedAndDeletedWithinTheFrameOfAVersionFromSyncKeepThatVersion() {
        val id = phone.note("Trip", "x".repeat(NoteLimits.MOST_BODY))
        val note = opened(id)

        compose.mainClock.autoAdvance = false
        compose.runOnUiThread {
            keyboard.commitText("y", 1)
            keyboard.commitText("z", 1)
        }
        fromSync(id, "Trip", "Passport")
        note.state.await { it.body.text == "Passport" }
        compose.runOnUiThread {
            keyboard.deleteSurroundingText(1, 0)
            keyboard.deleteSurroundingText(1, 0)
        }

        assertEquals(TextEdit("Passport", 8), note.state.value.body)
        assertTrue("no save waits", pauses.isEmpty())
    }

    /** A full note refuses the letter. The cursor moves all the same, and the letter is no less refused for it. */
    @Test
    fun theCursorMovesAfterARefusedLetterWithinOneFrame() {
        val id = phone.note("Trip", "x".repeat(NoteLimits.MOST_BODY))
        val note = opened(id)

        compose.mainClock.autoAdvance = false
        compose.runOnUiThread {
            keyboard.commitText("y", 1)
            keyboard.setSelection(3, 3)
        }
        assertEquals(TextEdit("x".repeat(NoteLimits.MOST_BODY), 3), note.state.value.body)

        fromSync(id, "Trip", "Passport")
        note.state.await { it.body.text == "Passport" }
        compose.runOnUiThread {
            keyboard.setSelection(NoteLimits.MOST_BODY + 1, NoteLimits.MOST_BODY + 1)
            keyboard.deleteSurroundingText(1, 0)
        }
        assertEquals(TextEdit("Passport", 8), note.state.value.body)
        assertTrue("no save waits", pauses.isEmpty())
    }

    /** Enter is refused for the mark it would add. Without the mark the text fits, so the note can hold it later, and then it is a text like any other. */
    @Test
    fun aLineBreakRefusedAfterAnItemCanBeDeletedOnceAVersionFromSyncBringsIt() {
        val full = fullList(NoteLimits.MOST_BODY - 1)
        val id = phone.note("Trip", full)
        val note = opened(id)
        sendInOneFrame({ commitText("\n", 1) })
        assertEquals(FieldProblem.TEXT_TOO_LONG, note.state.value.problem)
        assertEquals(full, note.state.value.body.text)

        fromSync(id, "Trip", full + "\n")
        note.state.await { it.body.text == full + "\n" }
        compose.waitForIdle()
        sendInOneFrame({ setSelection(NoteLimits.MOST_BODY, NoteLimits.MOST_BODY) }, { deleteSurroundingText(1, 0) })

        assertEquals(TextEdit(full, full.length), note.state.value.body)
        assertEquals(full, saved(note))
    }

    /** The same text, this time from the keyboard: a letter after the refused line break makes a text that fits. */
    @Test
    fun aLineBreakRefusedAfterAnItemCanBeDeletedOnceALetterCameAfterIt() {
        val full = fullList(NoteLimits.MOST_BODY - 2)
        val note = opened(phone.note("Trip", full))

        sendInOneFrame({ commitText("\n", 1) }, { commitText("b", 1) }, { deleteSurroundingText(1, 0) }, { deleteSurroundingText(1, 0) })

        assertEquals(TextEdit(full, full.length), note.state.value.body)
    }

    /** Typing on the old text wins over the version from sync, and what is typed next within the frame is no cursor move either. */
    @Test
    fun whatIsTypedAndDeletedOnTheOldTextBeforeTheFrameOfAVersionFromSyncIsTyped() {
        val id = phone.note("Trip", "Passport")
        val note = opened(id)

        compose.mainClock.autoAdvance = false
        fromSync(id, "Trip", "Tickets")
        note.state.await { it.body.text == "Tickets" }
        compose.runOnUiThread {
            keyboard.commitText("s", 1)
            keyboard.deleteSurroundingText(1, 0)
        }

        assertEquals(TextEdit("Passport", 8), note.state.value.body)
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        assertEquals("Passport", shownText())
        assertEquals("Passport", saved(note))
    }

    @Test
    fun aLetterTypedAndDeletedWithinOneFrameIsNotKeptAndOneDeletedAndTypedIs() {
        val note = opened(phone.note("Trip", "Passport"))

        repeat(2) {
            sendInOneFrame({ commitText("s", 1) }, { deleteSurroundingText(1, 0) })
            assertEquals(TextEdit("Passport", 8), note.state.value.body)
            assertEquals("Passport", shownText())
            assertEquals("Passport", saved(note))
        }
        sendInOneFrame({ deleteSurroundingText(1, 0) }, { commitText("t", 1) })
        assertEquals(TextEdit("Passport", 8), note.state.value.body)
        assertEquals("Passport", saved(note))
        sendInOneFrame({ setSelection(0, 0) }, { setSelection(8, 8) })
        assertEquals("The cursor went and came back", TextEdit("Passport", 8), note.state.value.body)
    }

    /** What Notes writes for Enter stays, although the keyboard goes on with the text as it typed it. */
    @Test
    fun enterContinuesAListAlsoWhenMoreComesWithinTheFrame() {
        val note = opened(phone.note("Trip", "- Pass"))

        sendInOneFrame({ setComposingText("port", 1) }, { commitText("port", 1) }, { commitText("\n", 1) }, { finishComposingText() })
        assertEquals(TextEdit("- Passport\n- ", 13), note.state.value.body)
        assertEquals("- Passport\n- ", shownText())
        // On an item with no text, Enter ends the list. A cursor that moves brings the mark back no more than a word that ends.
        sendInOneFrame({ commitText("\n", 1) }, { finishComposingText() }, { setSelection(1, 1) })
        assertEquals(TextEdit("- Passport\n", 1), note.state.value.body)
        assertEquals("- Passport\n", shownText())
    }

    @Test
    fun aTextThatIsTooLongIsRefusedAndWhatFollowsWithinTheFrameIsNot() {
        val most = "x".repeat(NoteLimits.MOST_BODY - 1)
        val note = opened(phone.note("Trip", most))

        sendInOneFrame({ commitText("yz", 1) }, { deleteSurroundingText(2, 0) })
        assertEquals(TextEdit(most, most.length), note.state.value.body)
        assertEquals(most, shownText())
        sendInOneFrame({ commitText("yz", 1) }, { deleteSurroundingText(1, 0) })
        assertEquals(TextEdit(most + "y", most.length + 1), note.state.value.body)
        assertEquals(null, note.state.value.problem)
        assertEquals(most + "y", saved(note))
    }

    /** The note [id], drawn, with the keyboard at the end of its text. */
    private fun opened(id: String): NoteViewModel {
        val note = models.started(NoteViewModel(repository, adds, reader, snackbars, id, scope, Dispatchers.IO, { pauses += it; awaitCancellation() }) { 0L })
        note.state.await { !it.loading }
        compose.setContent {
            ShkTheme {
                val state by note.state.collectAsState()
                BodyEditor(state.body, note, errorText = null, modifier = Modifier)
            }
        }
        editor.performClick()
        compose.waitForIdle()
        compose.runOnUiThread { keyboard = checkNotNull(checkNotNull(textEditor(compose.activity.window.decorView)).onCreateInputConnection(EditorInfo())) }
        val end = note.state.value.body.text.length
        sendInOneFrame({ setSelection(end, end) })
        return note
    }

    /** What the keyboard types through, since [opened]. */
    private lateinit var keyboard: InputConnection

    /** The keyboard sends all of [changes] before the next frame. */
    private fun sendInOneFrame(vararg changes: InputConnection.() -> Unit) {
        compose.runOnUiThread { changes.forEach { it(keyboard) } }
        compose.waitForIdle()
    }

    /** The view that takes the keyboard's input: the Compose view, once the editor has the focus. */
    private fun textEditor(view: View): View? {
        if (view.onCheckIsTextEditor()) return view
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) textEditor(view.getChildAt(index))?.let { return it }
        }
        return null
    }

    /** A text of [length] characters that ends with an item of a list. */
    private fun fullList(length: Int): String = "\n- abcdef".let { "x".repeat(length - it.length) + it }

    private fun shownText(): String = editor.fetchSemanticsNode().config[SemanticsProperties.EditableText].text

    /** Saves [note], and gives the text that is stored then. */
    private fun saved(note: NoteViewModel): String? = runBlocking {
        assertTrue(note.saveNow())
        phone.database.notes().find(note.noteId)?.body
    }

    private fun fromSync(id: String, title: String, body: String) = runBlocking {
        val stored = checkNotNull(phone.database.notes().find(id))
        val came = stored.copy(record = stored.record.copy(updatedAt = stored.record.updatedAt + 1), title = title, body = body)
        RecordWriter(phone.database, phone.database.notes(), phone.clock, phone.ids).takeFromSync(came) { _, _ -> 1 }
    }

    /** Lets Robolectric start a plain [ComponentActivity], which no manifest of this module declares. */
    private object PlainActivity : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }
}

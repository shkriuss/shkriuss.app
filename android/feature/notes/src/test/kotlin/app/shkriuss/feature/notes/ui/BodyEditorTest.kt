package app.shkriuss.feature.notes.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.performTextInputSelection
import androidx.compose.ui.text.TextRange
import app.shkriuss.core.data.RecordWriter
import app.shkriuss.core.design.ShkTheme
import app.shkriuss.core.testing.StartedModels
import app.shkriuss.feature.notes.FileAdds
import app.shkriuss.feature.notes.FileReader
import app.shkriuss.feature.notes.NoteViewModel
import app.shkriuss.feature.notes.NotesSnackbars
import app.shkriuss.feature.notes.Phone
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
 * that text as the one it drew, so the move is not taken for typing over
 * the version from sync.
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

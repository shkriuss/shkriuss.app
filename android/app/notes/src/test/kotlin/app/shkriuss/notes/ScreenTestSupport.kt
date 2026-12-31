package app.shkriuss.notes

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.room3.executeSQL
import androidx.room3.useWriterConnection
import androidx.test.core.app.ApplicationProvider
import app.shkriuss.core.backup.BackupContent
import app.shkriuss.core.backup.BackupStep
import app.shkriuss.core.backup.R as BackupR
import app.shkriuss.core.crypto.AppName
import app.shkriuss.core.crypto.ShkCrypto
import app.shkriuss.core.data.BEFORE_FIRST_CHANGE
import app.shkriuss.core.security.SecurityHost
import app.shkriuss.core.testing.IS_EDITABLE
import app.shkriuss.core.testing.TestDocuments
import app.shkriuss.core.testing.keysOfOtherWords
import app.shkriuss.core.testing.waitFor
import app.shkriuss.core.testing.waitForText
import app.shkriuss.core.testing.words
import app.shkriuss.core.testing.writeBackup
import app.shkriuss.feature.notes.Note
import app.shkriuss.feature.notes.NotesServices
import app.shkriuss.feature.notes.NoteFile
import app.shkriuss.feature.notes.NotesRepository
import app.shkriuss.feature.notes.PickedFile
import app.shkriuss.feature.notes.Saved
import app.shkriuss.feature.notes.data.NoteEntity
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

/** The app class of the test. */
val testApp: NotesTestApp
    get() = ApplicationProvider.getApplicationContext<Application>() as NotesTestApp

/** Writes what a test starts with, before the screen starts, as the user would have. */
fun <T> seed(write: suspend NotesRepository.() -> T): T = runBlocking { testApp.test.services.repository.write() }

/** Writes a note as typing would have, at the test's clock, and gives its `id`. */
suspend fun NotesRepository.addNote(title: String, body: String = ""): String {
    val id = reserveNoteId()
    check(save(id, title, body) == Saved.WRITTEN)
    return id
}

/** Moves the test's clock to [millis] since 1970 UTC, so the next write is made then. */
fun clockAt(millis: Long) {
    testApp.test.clock.nowMillis = millis
}

/** The notes that are not deleted, as the database holds them now. */
fun storedNotes(): List<Note> = runBlocking {
    val repository = testApp.test.services.repository
    repository.shownNotes(repository.noteMarks().first().getOrThrow().map { it.id })
}

/** Every note as the database holds it now, deleted ones too. */
fun everyNote(): List<NoteEntity> = runBlocking { testApp.test.database.notes().changedSince(BEFORE_FIRST_CHANGE, Int.MAX_VALUE) }

/** The files that are not deleted, as the database holds them now. */
fun storedFiles(): List<NoteFile> = runBlocking { storedNotes().flatMap { note -> testApp.test.services.repository.filesOf(note.id).first().getOrThrow() } }

/** Every write to the table of notes fails from now on, as on a disk that refuses. */
fun refuseWrites() = runBlocking {
    testApp.test.database.useWriterConnection {
        it.executeSQL("CREATE TRIGGER refuse BEFORE UPDATE ON ${NoteEntity.TABLE} BEGIN SELECT RAISE(ABORT, 'refused'); END")
    }
}

/** The phone's "Use 24-hour format", as in the spec's examples: "14:05". */
fun use24HourClock() {
    Settings.System.putString(ApplicationProvider.getApplicationContext<Application>().contentResolver, Settings.System.TIME_12_24, "24")
}

/** Every value of [state] and of the bundles in it, side by side: what Android keeps of Notes, as another app can send it along. */
fun everyValueOf(state: Bundle): Bundle = Bundle(state).apply {
    state.keySet().forEach { name -> state.getBundle(name)?.let { putAll(everyValueOf(it)) } }
}

/** A file the picker gives: [bytes] under [name] and [type]. With [hold], a read waits until the test lets it go on. */
class BytesPick(
    private val name: String,
    private val type: String,
    private val bytes: ByteArray,
    private val hold: java.util.concurrent.CountDownLatch? = null,
) : PickedFile {
    override fun name(): String = name

    override fun type(): String = type

    override fun reportedSize(): Long = bytes.size.toLong()

    override fun open(): InputStream = object : InputStream() {
        private var at = 0

        override fun read(): Int {
            val one = ByteArray(1)
            return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and BYTE
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (at >= bytes.size) return -1
            // Half the file comes at once, then the read waits: a row being added shows its bar part of the way.
            val half = bytes.size / 2
            if (hold != null && at >= half) hold.await()
            val end = if (hold != null && at < half) half else bytes.size
            val count = minOf(length, end - at)
            System.arraycopy(bytes, at, buffer, offset, count)
            at += count
            return count
        }
    }
}

/** A small picture, as a PNG file: a blue sky over a green hill, [width] by [height] pixels. */
fun pngBytes(width: Int = 120, height: Int = 80): ByteArray {
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    Canvas(bitmap).apply {
        drawColor(Color.rgb(0x7E, 0xC8, 0xE3))
        drawCircle(width * 0.3f, height * 1.3f, height * 0.8f, Paint().apply { color = Color.rgb(0x4C, 0xAF, 0x50) })
    }
    return ByteArrayOutputStream().use { out ->
        bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        out.toByteArray()
    }
}

/**
 * Adds [picks] to the note [noteId] as **Add a file** does, through the
 * adds of the app's services, and waits until every one is stored. The
 * screen must be on: adds start only then.
 */
fun ComposeTestRule.addFiles(noteId: String, vararg picks: PickedFile) {
    val before = storedFiles().size
    testApp.test.services.adds.add(noteId, picks.toList())
    waitUntil(WAIT_MILLIS) { storedFiles().size == before + picks.size }
    waitForIdle()
}

/** Runs the TalkBack action [label] of the one item that [matcher] finds. */
fun ComposeTestRule.runAction(matcher: SemanticsMatcher, label: String) {
    waitFor(matcher)
    val actions = onNode(matcher).fetchSemanticsNode().config[SemanticsActions.CustomActions]
    check(actions.any { it.label == label }) { "It offers ${actions.map { it.label }}, not $label" }
    runOnUiThread { actions.single { it.label == label }.action() }
    waitForIdle()
}

/** The text editor whose text is [text], or whose hint is [text] while it is empty. */
fun ComposeTestRule.editor(text: String): SemanticsNodeInteraction =
    onNode(IS_EDITABLE and (hasText(text) or SemanticsMatcher.expectValue(SemanticsProperties.EditableText, androidx.compose.ui.text.AnnotatedString(text))))

/**
 * Waits until Settings shows all of its sections. Backup and Security come
 * once the keys were read, and the line of Files once the files were
 * counted, on threads Compose does not wait for, so a screenshot waits for
 * them: otherwise it could be taken without them.
 */
fun ComposeTestRule.waitForSettings() {
    waitForText(words(app.shkriuss.feature.notes.R.string.notes_version))
    waitForText(words(BackupR.string.backup_make_backup))
    // The section Sync shows once it was read, which asks the Sync app.
    waitForText(words(app.shkriuss.core.sync.R.string.appsync_switch))
    waitFor(isTheFilesLine())
}

/**
 * The line of the section Files once the files were counted: how many and
 * how large, No files, or the error state. Until then the section has no line.
 * It does not tell a count from before the test's files came: a test that adds
 * files after the start waits for their count too.
 */
private fun isTheFilesLine(): SemanticsMatcher {
    val gap = "\u0000"
    val resources = ApplicationProvider.getApplicationContext<Application>().resources
    // The count's own words, as in "1 file" and "2 files", so that no other line of Settings matches.
    // 1 and 2 give English's two forms, "one" and "other".
    val count = listOf(1, 2).joinToString("|", prefix = "(?:", postfix = ")") { quantity ->
        resources.getQuantityString(app.shkriuss.feature.notes.R.plurals.notes_file_count, quantity, gap)
            .split(gap).joinToString(".+") { Regex.escape(it) }
    }
    val line = words(app.shkriuss.feature.notes.R.string.notes_files_line, gap, gap, gap).split(gap)
    val counted = Regex(Regex.escape(line.first()) + count + line.drop(1).joinToString(".+") { Regex.escape(it) })
    val isCounted = SemanticsMatcher("the count of the files") { node ->
        node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { counted.matches(it.text) }
    }
    return isCounted or
        hasText(words(app.shkriuss.feature.notes.R.string.notes_no_files)) or
        hasText(words(app.shkriuss.feature.notes.R.string.notes_could_not_open))
}

/** Android cannot read the key file [name] of the test's app from now on: a folder stands in its place. */
fun keyFileCannotBeRead(name: String) {
    val file = File(ApplicationProvider.getApplicationContext<Application>().filesDir, "shk-keys/$name")
    check(file.delete() && file.mkdir()) { "The key file of the test was not there" }
}

/** The backup file of the tests, as Notes suggests its name on the day of [THE_TIME]. */
const val BACKUP_NAME = "notes-2026-11-24.shkbackup"

/** Writes a backup of what the test's app holds now into the document [name], past the screens, and checks it. */
fun writeABackup(name: String = BACKUP_NAME): Uri {
    val document = TestDocuments.uri(name)
    val ended = runBlocking { testApp.test.services.backups.write(document) {} }
    check(ended is BackupStep.Written) { "The backup of the test was not written: $ended" }
    return document
}

/**
 * Writes a backup of [content] into the document [name], with the backup
 * keys of [crypto] and the app name [appName], past the screens: as
 * another app, other recovery words or a newer version of Notes would
 * write it.
 */
fun writeABackupOf(
    content: BackupContent,
    crypto: ShkCrypto = (ApplicationProvider.getApplicationContext<Application>() as SecurityHost).crypto,
    appName: AppName = NotesServices.APP_NAME,
    name: String = BACKUP_NAME,
): Uri {
    val document = TestDocuments.uri(name)
    writeBackup(crypto, appName, content, testApp.test.clock, document)
    return document
}

/**
 * Changes the last byte of the wrapped key of the file [id], past the
 * app, as damage on the disk would: the key can no longer be opened, so
 * it can no longer move to the recovery key.
 */
fun damageTheKeyOf(id: String) = runBlocking {
    val database = testApp.test.database
    val key = checkNotNull(database.attachments().find(id)).wrappedKey
    key[key.size - 1] = (key[key.size - 1] + 1).toByte()
    val hex = key.joinToString("") { "%02x".format(it) }
    database.useWriterConnection { it.executeSQL("UPDATE attachment SET wrappedKey = x'$hex' WHERE id = '$id'") }
}

/**
 * The database refuses to bring a deleted note back from now on, as a disk
 * that refuses a write, and takes every other write: an Undo fails, and a
 * wipe would not.
 */
fun refuseBringingNotesBack() = runBlocking {
    testApp.test.database.useWriterConnection {
        it.executeSQL(
            "CREATE TRIGGER refuse_back BEFORE UPDATE ON ${NoteEntity.TABLE} WHEN OLD.deletedAt IS NOT NULL AND NEW.deletedAt IS NULL " +
                "BEGIN SELECT RAISE(ABORT, 'refused'); END",
        )
    }
}

/**
 * Seals the key of the file [id] with the keys of other recovery words,
 * past the app, as the key of a file whose own keys were given up: the
 * file can no longer be opened.
 */
fun sealTheKeyOfWithOtherWords(id: String) = runBlocking {
    val other = keysOfOtherWords(NotesServices.APP_NAME)
    val hex = other.files.wrap(id, other.files.newFileKey()).joinToString("") { "%02x".format(it) }
    testApp.test.database.useWriterConnection { it.executeSQL("UPDATE attachment SET wrappedKey = x'$hex' WHERE id = '$id'") }
}

/**
 * Changes the last byte of the keyset file that seals the keys of the
 * files, on the disk, and drops the keys Notes holds in memory, as a lock
 * does: no file opens until the recovery key repairs the keyset.
 */
fun damageTheFileKeyset() {
    val app = ApplicationProvider.getApplicationContext<Application>()
    val keyset = File(app.filesDir, "shk-keys/file-key")
    keyset.writeBytes(keyset.readBytes().also { it[it.size - 1] = (it[it.size - 1] + 1).toByte() })
    (app as SecurityHost).crypto.appLock.lock()
}

private const val WAIT_MILLIS = 5_000L
private const val BYTE = 0xFF

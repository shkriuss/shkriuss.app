package app.shkriuss.feature.notes

import android.database.sqlite.SQLiteDatabase
import app.shkriuss.core.data.RecordSql
import app.shkriuss.core.data.RecordWriter
import app.shkriuss.core.testing.TestClock
import app.shkriuss.core.testing.TestDevice
import app.shkriuss.core.testing.TestIdSource
import app.shkriuss.core.testing.forgetDatabase
import app.shkriuss.feature.notes.data.NoteEntity
import app.shkriuss.feature.notes.data.NotesDatabase
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

/**
 * The SQLite of a real Android stores a text as the app gave it, and the
 * repair of older texts looks for every space that this Android trims (ADR
 * 0061). `StoredTextTest` of `core/data` covers the rules on the JVM.
 */
class StoredTextOnAndroidTest {
    private val context = TestDevice.context
    private lateinit var database: NotesDatabase

    @Before
    fun anEmptyDatabase() {
        forgetDatabase(context, NotesDatabase.FILE_NAME)
        database = NotesDatabase.open(NotesDatabase.file(context))
    }

    @After
    fun deleteTheDatabase() {
        database.close()
        forgetDatabase(context, NotesDatabase.FILE_NAME)
    }

    @Test
    fun aTextThatSqliteChangesOnItsOwnIsStoredAsTheAppGaveIt() = runBlocking {
        val writer = RecordWriter(database, database.notes(), TestClock(), TestIdSource())
        val texts = listOf("\uFEFF Trip", "\uFEFF", "\uFFFE Trip", "\uFEFF\uFEFF Trip", "Trip\uFEFF", "😀 Trip")
        TestDevice.note("Stored text: this Android's SQLite alone changes ${texts.count { storedByAndroidAlone(it) != it }} of ${texts.size} texts")

        val stored = (texts + "\uD83DTrip").map { text ->
            val note = writer.create { fields, change -> NoteEntity(fields, change, text, text, false, 0) }
            checkNotNull(database.notes().find(note.record.id))
        }

        assertEquals("A half of an emoji is stored as a backup holds it", texts + "?Trip", stored.map { it.title })
        assertEquals(texts + "?Trip", stored.map { it.body })
    }

    @Test
    fun theRepairFindsEverySpaceThatThisAndroidTrims() {
        val trimmed = (1..0xFFFF).filter { !it.toChar().isSurrogate() && it.toChar().toString().trim().isEmpty() }
        TestDevice.note("Stored text: this Android trims ${trimmed.size} characters, U+180E ${if (0x180E in trimmed) "too" else "not"}")

        val missed = SQLiteDatabase.create(null).use { alone ->
            trimmed.filter { space ->
                alone.rawQuery("SELECT trim(char($space), " + RecordSql.SPACES + ") = ''", null).use { row ->
                    row.moveToFirst()
                    row.getInt(0) != 1
                }
            }
        }

        assertEquals(emptyList<Int>(), missed)
    }

    private fun storedByAndroidAlone(text: String): String = SQLiteDatabase.create(null).use { alone ->
        alone.rawQuery("SELECT ?", arrayOf(text)).use { row ->
            row.moveToFirst()
            row.getString(0)
        }
    }
}

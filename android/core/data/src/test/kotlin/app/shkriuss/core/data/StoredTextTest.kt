package app.shkriuss.core.data

import androidx.room3.useReaderConnection
import androidx.room3.withWriteTransaction
import androidx.test.platform.app.InstrumentationRegistry
import app.shkriuss.core.data.sample.SampleDatabase
import app.shkriuss.core.data.sample.SampleNote
import app.shkriuss.core.testing.TestClock
import app.shkriuss.core.testing.TestIdSource
import app.shkriuss.core.testing.forgetDatabase
import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * A text is stored as the app gave it (docs/architecture/data.md, "The
 * database"). An app checks a text before it stores it, and again when it
 * reads a backup: SQLite on its own changes some texts in between, and then
 * the app refuses its own backup.
 */
@RunWith(RobolectricTestRunner::class)
class StoredTextTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val database: SampleDatabase =
        systemSqliteDatabaseBuilder<SampleDatabase>(DatabaseFile(context, NAME, folders = emptyList())).build()
    private val writer = RecordWriter(database, database.notes(), TestClock(), TestIdSource())

    @After
    fun removeAll() {
        database.close()
        forgetDatabase(context, NAME)
    }

    @Test
    fun aTextThatStartsWithAByteOrderMarkIsStoredWithIt() {
        val texts = listOf("\uFEFF chair", "\uFEFFchair", "\uFEFF", "\uFEFF\uFEFF chair", "chair\uFEFF", "a\uFEFF b", "\uFEFF\nchair")

        assertEquals(texts, texts.map(::storedAndRead))
    }

    @Test
    fun aTextThatStartsWithASwappedMarkKeepsItsLetters() {
        val texts = listOf("\uFFFE chair", "\uFFFE", "\uFFFE\uFEFF chair", "\uFEFF\uFFFE chair", "\uFFFE\u0100\u0A00", "\uFFFE😀", "chair\uFFFE")

        assertEquals(texts, texts.map(::storedAndRead))
    }

    @Test
    fun halfAnEmojiIsStoredAsABackupHoldsItAndTakesNoOtherCharacterWithIt() {
        val first = "\uD83D"
        val second = "\uDE00"

        assertEquals("?", storedAndRead(first))
        assertEquals("?chair", storedAndRead(first + "chair"))
        assertEquals("chair?", storedAndRead("chair$second"))
        assertEquals("? ?😀?", storedAndRead("$second $first$first$second$second"))
        assertEquals("\uFEFF?", storedAndRead("\uFEFF$first"))
        assertEquals("a whole one stays", "😀 chair 👩‍🔧", storedAndRead("😀 chair 👩‍🔧"))
    }

    @Test
    fun anyTextIsStoredAsItsUtf8WouldReadIt() {
        val random = Random(61)
        val odd = ODD_CHARACTERS
        val texts = List(MANY) {
            String(CharArray(random.nextInt(1, 8)) { if (random.nextInt(3) == 0) random.nextInt(1, 0x10000).toChar() else odd.random(random) })
        }

        val stored = runBlocking {
            val ids = database.withWriteTransaction<List<String>> {
                texts.map { title -> writer.create { record, change -> SampleNote(record, change, title, false) }.record.id }
            }
            ids.map { checkNotNull(database.notes().find(it)).title }
        }

        texts.zip(stored).forEach { (text, read) -> assertEquals(codes(text), codes(text.toByteArray().toString(Charsets.UTF_8)), codes(read)) }
    }

    @Test
    fun aQueryFindsATextThatStartsWithAByteOrderMark() {
        storedAndRead("\uFEFF chair")
        storedAndRead(" chair")

        fun found(title: String): Long = runBlocking {
            database.useReaderConnection { connection ->
                connection.usePrepared("SELECT COUNT(*) FROM sample_note WHERE title = ?") { statement ->
                    statement.bindText(1, title)
                    statement.step()
                    statement.getLong(0)
                }
            }
        }
        assertEquals(1, found("\uFEFF chair"))
        assertEquals(1, found(" chair"))
        assertEquals(0, found("chair"))
    }

    @Test
    fun sqlFindsTheSpacesThatKotlinTrimsHereAndOnAndroid15And16() {
        val trimmedHere = CHARACTERS.filter { it.toChar().toString().trim().isEmpty() }

        assertEquals((trimmedHere + SPACE_ON_ANDROID_15_AND_16).distinct().sorted(), charactersWhere("trim(char(x), ${RecordSql.SPACES}) = ''"))
    }

    @Test
    fun sqlFindsTheControlCharactersAndTheSeparators() {
        val refused = CHARACTERS.filter { it.toChar().isISOControl() || it == 0x2028 || it == 0x2029 }

        assertEquals(refused, charactersWhere("('a' || char(x) || 'b') GLOB ${RecordSql.CONTROL_CHARACTER}"))
        assertEquals(refused - 9 - 10, charactersWhere("('a' || char(x) || 'b') GLOB ${RecordSql.CONTROL_CHARACTER_IN_LINES}"))
        assertTrue("one of two characters is enough", charactersWhere("(char(x) || char(1)) GLOB ${RecordSql.CONTROL_CHARACTER}") == CHARACTERS.toList())
    }

    /** The code of each character from 1 to the last of two bytes for which [condition] holds, but the surrogates. */
    private fun charactersWhere(condition: String): List<Int> = runBlocking {
        database.useReaderConnection { connection ->
            connection.usePrepared(
                "WITH RECURSIVE c(x) AS (SELECT 1 UNION ALL SELECT x + 1 FROM c WHERE x < 65535) " +
                    "SELECT x FROM c WHERE x NOT BETWEEN 55296 AND 57343 AND $condition",
            ) { statement -> buildList { while (statement.step()) add(statement.getLong(0).toInt()) } }
        }
    }

    private fun storedAndRead(title: String): String = runBlocking {
        val written = writer.create { record, change -> SampleNote(record, change, title, false) }
        checkNotNull(database.notes().find(written.record.id)).title
    }

    private fun codes(text: String): String = text.map { "%04x".format(it.code) }.joinToString(" ")

    private companion object {
        const val NAME = "stored-text-test.db"
        const val MANY = 1_000

        /** U+180E. `StoredTextOnAndroidTest` of `feature/notes` asks each Android itself. */
        const val SPACE_ON_ANDROID_15_AND_16 = 0x180E
        val CHARACTERS = (1..0xFFFF).filter { it !in 0xD800..0xDFFF }
        val ODD_CHARACTERS = listOf('\uFEFF', '\uFFFE', '\uFFFF', '\uFFFD', '\uD83D', '\uDE00', '\uD800', '\uDFFF', ' ', '\n', 'a', '\u0A00')
    }
}

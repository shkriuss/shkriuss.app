package app.shkriuss.feature.repairs

import androidx.room3.useWriterConnection
import androidx.sqlite.SQLiteConnection
import androidx.test.platform.app.InstrumentationRegistry
import app.shkriuss.core.photos.files.NewFile
import app.shkriuss.core.photos.files.StreamStore
import app.shkriuss.core.sync.SyncTables
import app.shkriuss.core.testing.MigrationTestRule
import app.shkriuss.core.testing.TestClock
import app.shkriuss.core.testing.TestIdSource
import app.shkriuss.core.testing.forgetDatabase
import app.shkriuss.feature.repairs.data.RepairsDatabase
import app.shkriuss.feature.repairs.data.RepairsMigrations
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The schema of `repairs.db`, its names on the phone, and what a wipe leaves in the bytes of its files (docs/apps/repairs/spec.md, "Data"). */
@RunWith(RobolectricTestRunner::class)
class RepairsDatabaseTest {
    @get:Rule
    val migrations = MigrationTestRule(InstrumentationRegistry.getInstrumentation(), RepairsDatabase::class, RepairsDatabase.FILE_NAME)

    @After
    fun forget() = forgetDatabase(context, RepairsDatabase.FILE_NAME)

    @Test
    fun theSchemaFollowsTheRecordConventionsAndEveryVersionMigrates() {
        // The state of sync on this phone is no record (ADR 0044).
        migrations.checkNewestFollowsRecordConventions(exceptTables = SyncTables.NAMES)
        migrations.checkEveryVersionMigratesToNewest(RepairsMigrations.All)
    }

    @Test
    fun theTablesHaveTheColumnsAndIndexesOfTheSpecification() = migrations.createDatabase(1).use { database ->
        val tables = database.column("SELECT name FROM sqlite_master WHERE type = 'table'")
        val own = setOf("thing", "entry", "photo", "change_counter") + SyncTables.NAMES
        assertEquals(own, tables.filterNot { it.startsWith("room_") || it.startsWith("sqlite_") || it.startsWith("android_") }.toSet())

        val record = listOf("id TEXT 1", "createdAt INTEGER 1", "updatedAt INTEGER 1", "deletedAt INTEGER 0", "changeNumber INTEGER 1")
        fun columnsOf(table: String) = database.column("SELECT name || ' ' || type || ' ' || \"notnull\" FROM pragma_table_info('$table')").toSet()
        assertEquals((record + "name TEXT 1").toSet(), columnsOf("thing"))
        val ofAnEntry = listOf(
            "thingId TEXT 1", "kind INTEGER 1", "title TEXT 1", "day INTEGER 1", "costMinor INTEGER 0", "currency TEXT 1",
            "note TEXT 1", "photoChanges INTEGER 1", "nextDay INTEGER 0", "nextMinute INTEGER 0",
        )
        assertEquals((record + ofAnEntry).toSet(), columnsOf("entry"))
        assertEquals((record + listOf("entryId TEXT 1", "position INTEGER 1", "size INTEGER 1", "wrappedKey BLOB 1")).toSet(), columnsOf("photo"))

        fun indexesOf(table: String) = database.column("SELECT i.name FROM pragma_index_list('$table') l JOIN pragma_index_info(l.name) i WHERE l.origin = 'c'").toSet()
        assertEquals(setOf("changeNumber"), indexesOf("thing"))
        assertEquals(setOf("changeNumber", "thingId", "nextDay"), indexesOf("entry"))
        assertEquals(setOf("changeNumber", "entryId"), indexesOf("photo"))
    }

    private fun SQLiteConnection.column(sql: String): List<String> = prepare(sql).use { rows -> buildList { while (rows.step()) add(rows.getText(0)) } }

    /** Under another name, an update would find no record, or no photo, and delete every photo as one that nothing needs. */
    @Test
    fun theNamesOnThePhoneNeverChange() {
        val file = RepairsDatabase.file(context)
        assertEquals("repairs.db", file.name)
        assertEquals(File(context.noBackupFilesDir, "photos"), file.filesFolder)
    }

    @Test
    fun aWipeLeavesNoWordInTheFilesOfTheDatabase() = onItsFile { repository, _ ->
        val thing = checkNotNull(repository.addThing("Thingzebra"))
        val content = content(thing, "Titlezebra", note = "Notezebra")
        repository.addEntry(repository.newEntryId(), content)
        val words = listOf("Thingzebra", "Titlezebra", "Notezebra")
        assertEquals("The test finds them while they are there", words, words.filter(::isInAFile))

        val counted = repository.idsOf(thing)
        val undo = checkNotNull(repository.deleteThing(thing, counted))
        assertEquals("They stay while the Undo is open", words, words.filter(::isInAFile))
        repository.wipe(undo)
        assertEquals(emptyList<String>(), words.filter(::isInAFile))
    }

    @Test
    fun aChangedWordGoesWithTheWipeOfItsEntry() = onItsFile { repository, _ ->
        val id = repository.newEntryId()
        repository.addEntry(id, content(note = "Firstzebra"))
        repository.changeEntry(id, EntryChanges(note = To("Secondzebra")), FreeTurns)
        repository.wipe(checkNotNull(repository.deleteEntry(id)))
        assertEquals(emptyList<String>(), listOf("Firstzebra", "Secondzebra").filter(::isInAFile))
    }

    @Test
    fun theKeyOfARemovedPhotoLeavesTheFilesWithItsSave() = onItsFile { repository, _ ->
        val key = SOME_KEY.copyOf().also { "Keyzebra".toByteArray().copyInto(it, destinationOffset = 100) }
        val photo = NewFile(repository.files.reserveFileId(), 10, key).also(repository.files::keepNewFile)
        val id = repository.newEntryId()
        repository.addEntry(id, content(), listOf(photo))
        assertEquals(true, isInAFile("Keyzebra"))
        repository.changeEntry(id, EntryChanges(photos = PhotoChanges(removed = setOf(photo.id))), FreeTurns)
        assertEquals(false, isInAFile("Keyzebra"))
    }

    @Test
    fun theConnectionThatWritesOverwritesWhatItDeletes() = onItsFile { _, database ->
        val isOn = database.useWriterConnection { connection ->
            connection.usePrepared("PRAGMA secure_delete") { row ->
                row.step()
                row.getLong(0)
            }
        }
        assertEquals(1L, isOn)
    }

    private suspend fun RepairsRepository.idsOf(thing: String): Set<String> =
        currentThing(thing).entries.map { it.id }.toSet()

    private fun onItsFile(test: suspend (RepairsRepository, RepairsDatabase) -> Unit) = runBlocking {
        val file = RepairsDatabase.file(context)
        val database = RepairsDatabase.open(file)
        try {
            test(RepairsRepository(database, TestClock(NOON), TestIdSource(), StreamStore(file), NotedMoves()), database)
        } finally {
            database.close()
        }
    }

    /** True if the database file, or one that SQLite keeps beside it, holds [word]. */
    private fun isInAFile(word: String): Boolean {
        val database = context.getDatabasePath(RepairsDatabase.FILE_NAME)
        return checkNotNull(database.parentFile).listFiles { file -> file.name.startsWith(database.name) }.orEmpty().any { word in it.readText(Charsets.ISO_8859_1) }
    }
}

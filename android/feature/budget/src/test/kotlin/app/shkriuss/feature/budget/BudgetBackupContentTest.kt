package app.shkriuss.feature.budget

import android.net.Uri
import androidx.room3.executeSQL
import androidx.room3.useWriterConnection
import androidx.sqlite.execSQL
import app.shkriuss.core.backup.BackupRecord
import app.shkriuss.core.backup.Backups
import app.shkriuss.core.backup.CheckResult
import app.shkriuss.core.backup.CheckedBackup
import app.shkriuss.core.backup.ExportResult
import app.shkriuss.core.backup.NotWipedException
import app.shkriuss.core.backup.RestoreResult
import app.shkriuss.core.backup.UnreadableBackupException
import app.shkriuss.core.crypto.fixtures.SoftwareKeysApp
import app.shkriuss.core.data.Record
import app.shkriuss.core.data.RecordFields
import app.shkriuss.core.data.RecordTimes
import app.shkriuss.core.data.RecordWriter
import app.shkriuss.core.testing.BeforeATransaction
import app.shkriuss.core.testing.OlderTexts
import app.shkriuss.core.testing.TestDocuments
import app.shkriuss.core.testing.TestIdSource
import app.shkriuss.core.testing.pickerDocumentsIn
import app.shkriuss.feature.budget.data.BudgetDatabase
import app.shkriuss.feature.budget.data.CategoryEntity
import app.shkriuss.feature.budget.data.EntryEntity
import app.shkriuss.feature.budget.data.MonthLimitEntity
import app.shkriuss.feature.budget.data.SettingsEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Budget's records in a backup (docs/apps/budget/spec.md, "Backup
 * contents"): the byte layout of the spec's example, the wiped forms, the
 * list of every record a page at a time, the restore by the rule "the
 * newest edit wins", what a restore refuses, and a whole backup written
 * and restored through `Backups` of core/backup.
 */
@RunWith(RobolectricTestRunner::class)
class BudgetBackupContentTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val database: BudgetDatabase = memoryDatabase()
    private val clock = clockAt()
    private val ids = TestIdSource()
    private val repository = BudgetRepository(database, clock, ids, checkpoint = { true }, defaultCurrency = { "GEL" })
    private val content = BudgetBackupContent(database, clock, ids)
    private val others = mutableListOf<BudgetDatabase>()

    @After
    fun closeTheDatabases() {
        database.close()
        others.forEach { it.close() }
    }

    private fun otherDatabase(): BudgetDatabase = memoryDatabase().also { others += it }

    /** Record fields of a backup. Their IDs are not those the repository of the test hands out. */
    private fun fields(number: Long, updatedAt: Long = 1_000 + number, deletedAt: Long? = null) =
        RecordFields(TestIdSource.idNumber(100 + number), 1_000, updatedAt, deletedAt)

    /** By default "Food", spending, with the ID of the spec's example. */
    private fun categoryRow(name: String = "Food", kind: Int = Kind.SPENDING.code, fields: RecordFields = RecordFields(FOOD, 1_000, 1_001, null)) =
        CategoryEntity(fields, 0, name, kind)

    /** By default "Lunch", 12.50 GEL of spending on 2026-12-16, in Food. */
    private fun entryRow(
        note: String = "Lunch",
        kind: Int = Kind.SPENDING.code,
        amountMinor: Long = 1_250,
        currency: String = "GEL",
        categoryId: String = FOOD,
        day: Int = DEC_16_DAY,
        fields: RecordFields = fields(1),
    ) = EntryEntity(fields, 0, kind, amountMinor, currency, categoryId, day, note)

    /** By default the limit 500.00 GEL of Food from December 2026. */
    private fun limitRow(
        categoryId: String = FOOD,
        fromMonth: Int = DECEMBER_2026,
        amountMinor: Long? = 50_000,
        currency: String = "GEL",
        fields: RecordFields = fields(60),
    ) = MonthLimitEntity(fields, 0, categoryId, fromMonth, amountMinor, currency)

    /** By default the settings with GEL. */
    private fun settingsRow(currency: String = "GEL", fields: RecordFields = fields(70)) = SettingsEntity(fields, 0, currency)

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

    private fun String.fromHex(): ByteArray = replace(" ", "").chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    /** What a database holds, deleted records included, without the change numbers. */
    private fun everything(of: BudgetDatabase): List<String> = runBlocking {
        of.categories().every().map { it.copy(changeNumber = 0).toString() } +
            of.entries().every().map { it.copy(changeNumber = 0).toString() } +
            of.limits().every().map { it.copy(changeNumber = 0).toString() } +
            of.settings().every().map { it.copy(changeNumber = 0).toString() }
    }.sorted()

    private fun listed(): List<BackupRecord> {
        val sink = ListingSink()
        runBlocking { content.list(sink) }
        assertEquals("Budget leaves no file out", listOf(0L), sink.leftOut)
        return sink.records
    }

    /**
     * Runs Budget's checks of a backup ([BudgetBackupContent.checker]) over
     * [records] and [files] files, as the check of a backup does before the
     * question.
     */
    private fun check(of: BudgetBackupContent, records: List<BackupRecord>, files: Int = 0) {
        val checks = of.checker(BudgetBackupContent.DATA_VERSION)
        records.forEach { checks.record(it) }
        repeat(files) { checks.file(TestIdSource.idNumber(900L + it), 0) }
        checks.end()
    }

    /** Restores [records], once the check of a backup took them: what a restore takes, the check takes too. */
    private fun restore(into: BudgetBackupContent, records: List<BackupRecord>, files: Int = 0) {
        check(into, records, files)
        runBlocking { into.restore(ListedBackup(records, files)) }
    }

    /** Adds "Food", "Lunch" in it, a limit of Food, the settings with USD, and a deleted and wiped entry, as the screens would. */
    private fun aBudgetWithADeletedEntry() = runBlocking {
        val food = checkNotNull(repository.addCategory("Food", Kind.SPENDING))
        repository.addCategory("Salary", Kind.INCOME)
        repository.addEntry(NewEntry(Kind.SPENDING, gel(1_250), food.id, DEC_16, "Lunch"))
        repository.addEntry(NewEntry(Kind.INCOME, usd(300_000), NO_CATEGORY, DEC_16, ""))
        val old = checkNotNull(repository.addEntry(NewEntry(Kind.SPENDING, gel(500), NO_CATEGORY, DEC_16, "Old")))
        repository.setLimit(food.id, DECEMBER_2026, gel(50_000))
        repository.setCurrency("USD")
        repository.deleteEntry(old.id)
        repository.sweep()
    }

    // The content.

    @Test
    fun theExampleOfTheSpecIsItsBytes() {
        val food = categoryRow()
        val lunch = entryRow()
        val limit = limitRow()
        val settings = settingsRow()
        val lunchHex = "6f1c2b3a4d5e4f608a7b9c0d1e2f3a4b 00 00000000000004e2 47454c 00005143 0005 4c756e6368"
        val limitHex = "6f1c2b3a4d5e4f608a7b9c0d1e2f3a4b 000002ab 000000000000c350 47454c"

        assertEquals("000004466f6f64", BudgetBackupCodec.encode(food).content.toHex())
        assertEquals(lunchHex.replace(" ", ""), BudgetBackupCodec.encode(lunch).content.toHex())
        assertEquals(limitHex.replace(" ", ""), BudgetBackupCodec.encode(limit).content.toHex())
        assertEquals("47454c", BudgetBackupCodec.encode(settings).content.toHex())
        assertEquals(listOf("category", "entry", "month_limit", "settings"), listOf(food, lunch, limit, settings).map { BudgetBackupCodec.encode(it).type })
        assertEquals(food, BudgetBackupCodec.decode(BackupRecord("category", food.record, "00 0004 466f6f64".fromHex())))
        assertEquals(lunch, BudgetBackupCodec.decode(BackupRecord("entry", lunch.record, lunchHex.fromHex())))
        assertEquals(limit, BudgetBackupCodec.decode(BackupRecord("month_limit", limit.record, limitHex.fromHex())))
        assertEquals(settings, BudgetBackupCodec.decode(BackupRecord("settings", settings.record, "47454c".fromHex())))
    }

    @Test
    fun noCategoryIsSixteenZeroBytesAndIncomeIsOne() {
        val salary = entryRow(note = "", kind = Kind.INCOME.code, amountMinor = 300_000, currency = "USD", categoryId = NO_CATEGORY)
        val record = BudgetBackupCodec.encode(salary)

        assertEquals("00".repeat(16) + "01 00000000000493e0 555344 00005143 0000".replace(" ", ""), record.content.toHex())
        assertEquals(salary, BudgetBackupCodec.decode(record))
        val income = categoryRow("Salary", Kind.INCOME.code)
        assertEquals("010006", BudgetBackupCodec.encode(income).content.toHex().take(6))
        assertEquals(income, BudgetBackupCodec.decode(BudgetBackupCodec.encode(income)))
    }

    @Test
    fun noLimitIsMinusOneWithThreeZeroBytes() {
        val none = limitRow(amountMinor = null, currency = "")
        val record = BudgetBackupCodec.encode(none)

        assertEquals("ffffffffffffffff000000", record.content.toHex().takeLast(22))
        assertEquals(none, BudgetBackupCodec.decode(record))
    }

    @Test
    fun aNameAndANoteAreTheirUtf8BytesUpToTheirLimits() {
        // One bell: four bytes. 40 of them in a name, 160 bytes, and 100 in a note, 400 bytes: the most each can take.
        val bell = "🔔"
        val name = categoryRow(bell.repeat(40))
        val note = entryRow(note = bell.repeat(100))

        assertEquals(3 + 160, BudgetBackupCodec.encode(name).content.size)
        assertEquals("00 00a0 f09f9494".replace(" ", ""), BudgetBackupCodec.encode(name).content.copyOf(7).toHex())
        assertEquals(34 + 400, BudgetBackupCodec.encode(note).content.size)
        assertEquals(name, BudgetBackupCodec.decode(BudgetBackupCodec.encode(name)))
        assertEquals(note, BudgetBackupCodec.decode(BudgetBackupCodec.encode(note)))
    }

    @Test
    fun theWipedFormsAreZerosAndGoBothWays() {
        val deleted = fields(9, updatedAt = 5_000, deletedAt = 5_000)
        val category = BudgetRules.wiped(categoryRow(fields = deleted))
        val entry = BudgetRules.wiped(entryRow(fields = deleted))
        val limit = BudgetRules.wiped(limitRow(fields = deleted))

        assertEquals("000000", BudgetBackupCodec.encode(category).content.toHex())
        assertEquals("00".repeat(34), BudgetBackupCodec.encode(entry).content.toHex())
        assertEquals("00".repeat(31), BudgetBackupCodec.encode(limit).content.toHex())
        assertEquals(category, BudgetBackupCodec.decode(BudgetBackupCodec.encode(category)))
        assertEquals(entry, BudgetBackupCodec.decode(BudgetBackupCodec.encode(entry)))
        assertEquals(limit, BudgetBackupCodec.decode(BudgetBackupCodec.encode(limit)))
    }

    // Writing.

    @Test
    fun theBackupListsEveryRecordDeletedOnesTooEachOnceInTheOrderOfTheTypes() = runBlocking {
        aBudgetWithADeletedEntry()

        val records = listed()

        assertEquals(
            listOf("category", "category", "entry", "entry", "entry", "month_limit", "settings"),
            records.map { it.type },
        )
        val deleted = records.single { it.fields.deletedAt != null }
        assertEquals("a deleted entry is there only in its wiped form", "00".repeat(34), deleted.content.toHex())
        val lunch = database.entries().every().single { it.note == "Lunch" }
        assertEquals(lunch.record, records.single { it.fields.id == lunch.record.id }.fields)
        assertEquals(1, content.dataVersion)
    }

    @Test
    fun aDeletedRecordThatIsNotWipedYetStopsTheListing() = runBlocking {
        val food = checkNotNull(repository.addCategory("Food", Kind.SPENDING))
        val lunch = checkNotNull(repository.addEntry(NewEntry(Kind.SPENDING, gel(1_250), food.id, DEC_16, "Lunch")))
        repository.setLimit(food.id, DECEMBER_2026, gel(50_000))

        // An entry, a limit and a category, each alone: each stops the listing until the sweep wipes it.
        repository.deleteEntry(lunch.id)
        assertNothingIsListed(content)
        repository.sweep()
        RecordWriter(database, database.limits(), clock, ids).markDeleted(database.limits().live().single().record.id)
        assertNothingIsListed(content)
        repository.sweep()
        repository.deleteCategory(food.id)
        assertNothingIsListed(content)
        repository.sweep()

        assertEquals(listOf("category", "entry", "month_limit"), listed().map { it.type })
    }

    @Test
    fun aRecordDeletedRightBeforeTheRecordsAreReadStopsTheListing() = runBlocking {
        // The look for what is not wiped is in the read that gives the records. An earlier look would miss this deletion.
        val driver = BeforeATransaction()
        val other = memoryDatabase(driver).also { others += it }
        BudgetRepository(other, clock, ids, checkpoint = { true }, defaultCurrency = { "GEL" }).addCategory("Food", Kind.SPENDING)

        driver.next = { it.execSQL("UPDATE category SET deletedAt = updatedAt") }
        assertNothingIsListed(BudgetBackupContent(other, clock, ids))

        assertEquals("the deletion came", null, driver.next)
    }

    /** A backup of [content] stops because of a deleted record that is not wiped, before it was given anything. */
    private fun assertNothingIsListed(content: BudgetBackupContent) {
        val sink = ListingSink()
        assertThrows(NotWipedException::class.java) { runBlocking { content.list(sink) } }
        assertEquals(emptyList<BackupRecord>(), sink.records)
    }

    @Test
    fun manyEntriesAreListedAPageAtATimeEachOnceInTheOrderOfTheirChanges() {
        // Two full pages and part of a third, then exactly one full page: the end of a full page is no end.
        listOf(2 * BudgetBackupContent.RECORDS_AT_A_TIME + 1, BudgetBackupContent.RECORDS_AT_A_TIME).forEach { count ->
            val other = otherDatabase()
            other.keepEntries(count)

            val sink = ListingSink()
            runBlocking { BudgetBackupContent(other, clock, ids).list(sink) }

            assertEquals((1..count).map { TestIdSource.idNumber(1_000L + it) }, sink.records.map { it.fields.id })
        }
    }

    // Reading.

    @Test
    fun aRestoreIntoAnEmptyAppGivesExactlyWhatTheBackupHolds() {
        aBudgetWithADeletedEntry()
        val other = otherDatabase()

        restore(BudgetBackupContent(other, clock, TestIdSource()), listed())

        assertEquals(everything(database), everything(other))
    }

    @Test
    fun theNewestEditWinsAndTheSameBackupTwiceChangesNothing() = runBlocking {
        val food = checkNotNull(repository.addCategory("Food", Kind.SPENDING))
        val lunch = checkNotNull(repository.addEntry(NewEntry(Kind.SPENDING, gel(1_250), food.id, DEC_16, "Lunch")))
        val backup = listed()
        clock.advanceBy(60_000)
        repository.changeEntry(lunch.id, EntryEdit(note = "Dinner"))
        repository.renameCategory(food.id, "Meals")
        val newer = everything(database)

        restore(content, backup)
        assertEquals("the edits after the backup are newer, so they stay", newer, everything(database))

        val other = otherDatabase()
        val otherContent = BudgetBackupContent(other, clock, TestIdSource())
        restore(otherContent, backup)
        val once = everything(other)
        val numbers = other.entries().every().map { it.changeNumber } + other.categories().every().map { it.changeNumber }
        restore(otherContent, backup)
        assertEquals("nothing is written the second time", once, everything(other))
        assertEquals(numbers, other.entries().every().map { it.changeNumber } + other.categories().every().map { it.changeNumber })
    }

    @Test
    fun aDeletedRecordWithItsContentIsTakenAndTheSweepAfterTheRestoreWipesIt() = runBlocking {
        // A backup made outside Budget. The content is within its limits, so the restore takes it, and wipes it after.
        val gone = entryRow(fields = fields(1, updatedAt = 5_000, deletedAt = 5_000))
        val sweeping = BudgetBackupContent(database, clock, ids) { repository.sweep() }

        restore(sweeping, listOf(BudgetBackupCodec.encode(gone)))

        val stored = database.entries().every().single()
        assertTrue("still deleted", stored.record.deletedAt != null)
        assertEquals("and wiped", BudgetRules.wiped(stored), stored)
    }

    @Test
    fun textsThatAnOlderVersionStoredOutsideTheLimitsAreRepairedByTheSweepSoTheBackupCanBeUsed() = runBlocking {
        val (food, unnamed) = listOf(fields(1), fields(2))
        val (spaced, empty, kept) = listOf(fields(11), fields(12), fields(13))
        restore(content, (listOf(food, unnamed).map { categoryRow(fields = it) } + entriesOf(spaced, empty, kept)).map(::encoded))
        // What SQLite made of "U+FEFF Food" and of a lone U+FEFF.
        olderText("category", "name", food.id, " Food")
        olderText("category", "name", unnamed.id, "")
        olderText("entry", "note", spaced.id, "\u3000Bread")
        olderText("entry", "note", empty.id, "")
        val (emptyBefore, keptBefore) = listOf(empty, kept).map { database.entries().find(it.id) }
        var pokes = 0
        val poking = BudgetRepository(database, clock, ids, checkpoint = { true }, defaultCurrency = { "GEL" }, changed = { pokes++ })

        poking.sweep()

        assertEquals("the Sync app is poked once, so the repaired texts go out", 1, pokes)
        assertEquals(listOf("Food", "?"), listOf(food, unnamed).map { database.categories().find(it.id)?.name })
        val bread = checkNotNull(database.entries().find(spaced.id))
        assertEquals("the edit time stays, so a later edit elsewhere wins", entryRow(note = "Bread", fields = spaced), bread.copy(changeNumber = 0))
        assertTrue("a new change number, so sync sends it", bread.changeNumber > 5)
        assertEquals("a note may be empty", emptyBefore, database.entries().find(empty.id))
        assertEquals("a note within the limits is left alone", keptBefore, database.entries().find(kept.id))
        val other = otherDatabase()
        restore(BudgetBackupContent(other, clock, ids), listed())
        assertEquals(everything(database), everything(other))
    }

    @Test
    fun everyTextThatAnOlderVersionCouldStoreIsWithinTheLimitsAfterTheSweep() = runBlocking {
        val typed = OlderTexts.typed(300)
        val names = typed.map { TextRules.NAME.clean(it) }.filter { TextRules.NAME.isStored(it) }
        val notes = typed.map { TextRules.NOTE.clean(it) }.filter { TextRules.NOTE.isStored(it) }
        restore(content, names.indices.map { encoded(categoryRow(fields = fields(10_000L + it))) })
        restore(content, notes.indices.map { encoded(entryRow(fields = fields(20_000L + it))) })
        OlderTexts.stored(names).forEachIndexed { index, name -> olderText("category", "name", fields(10_000L + index).id, name) }
        OlderTexts.stored(notes).forEachIndexed { index, note -> olderText("entry", "note", fields(20_000L + index).id, note) }
        val broken = database.categories().live().count { !BudgetRules.isStored(it) } to database.entries().every().count { !BudgetRules.isStored(it) }
        assertTrue("$broken are outside the limits", broken.first > names.size / 4 && broken.second > notes.size / 8)

        repository.sweep()

        assertEquals(emptyList<String>(), database.categories().live().filterNot { BudgetRules.isStored(it) }.map { it.name })
        assertEquals(emptyList<String>(), database.entries().every().filterNot { BudgetRules.isStored(it) }.map { it.note })
    }

    @Test
    fun textsThatStartWithAnInvisibleCharacterAreStoredAsTypedAndTheirBackupCanBeUsed() = runBlocking {
        val texts = listOf("\uFEFF Food", "\uFEFF", "\uFFFE Food")
        texts.forEach { text ->
            val category = checkNotNull(repository.addCategory(text, Kind.SPENDING))
            repository.addEntry(NewEntry(Kind.SPENDING, gel(1_250), category.id, DEC_16, text))
        }

        assertEquals(texts.toSet(), database.categories().live().map { it.name }.toSet())
        assertEquals(texts.toSet(), database.entries().every().map { it.note }.toSet())
        check(content, listed())
    }

    @Test
    fun aBackupThatAnOlderVersionMadeWithSuchTextsIsRestoredWithTheTextsCleaned() = runBlocking {
        val categories = listOf(" Food", "").mapIndexed { index, name -> encoded(categoryRow(name = name, fields = fields(50L + index))) }
        val entries = listOf(" Bread", "", "\u3000Milk\u00A0").mapIndexed { index, note -> encoded(entryRow(note = note, fields = fields(1L + index))) }
        val wiped = encoded(BudgetRules.wiped(categoryRow(fields = fields(60, deletedAt = 1_060))))
        check(content, categories + entries + wiped)

        restore(content, categories + entries + wiped)

        assertEquals(listOf("Food", "?", ""), database.categories().every().sortedBy { it.record.updatedAt }.map { it.name })
        val stillWiped = checkNotNull(database.categories().find(fields(60).id))
        assertEquals("a wiped one stays wiped", BudgetRules.wiped(stillWiped), stillWiped)
        assertEquals(listOf("Bread", "", "Milk"), database.entries().every().sortedBy { it.record.updatedAt }.map { it.note })
        (categories + entries[0] + entries[2]).forEach { record ->
            assertThrows("sync refuses it", UnreadableBackupException::class.java) { BudgetBackupCodec.decode(record) }
        }
    }

    private fun entriesOf(vararg fields: RecordFields) = fields.map { entryRow(categoryId = FOOD, fields = it) }

    private fun encoded(row: Record<*>): BackupRecord =
        if (row is CategoryEntity) BudgetBackupCodec.encode(row) else BudgetBackupCodec.encode(row as EntryEntity)

    private suspend fun olderText(table: String, column: String, id: String, text: String) =
        database.useWriterConnection { it.executeSQL("UPDATE $table SET $column = ${OlderTexts.sql(text)} WHERE id = '$id'") }

    @Test
    fun aLimitOfABackupThatIsOlderThanTheDeletionOfItsCategoryHereGoesAfterTheRestore() = runBlocking {
        // The backup of another phone, which set a limit before the category was deleted here.
        restore(content, listOf(BudgetBackupCodec.encode(categoryRow(name = "", kind = 0, fields = RecordFields(FOOD, 1_000, 5_000, 5_000)))))
        val older = limitRow(fields = fields(1, updatedAt = 4_999))
        val newer = limitRow(fields = fields(2, updatedAt = 5_001))
        val sweeping = BudgetBackupContent(database, clock, ids) { repository.sweep() }

        restore(sweeping, listOf(BudgetBackupCodec.encode(categoryRow()), BudgetBackupCodec.encode(older), BudgetBackupCodec.encode(newer)))

        assertEquals("only the one that is newer than the deletion stays", listOf(newer.record), database.limits().live().map { it.record })
        val gone = checkNotNull(database.limits().find(older.record.id))
        assertEquals(BudgetRules.wiped(gone), gone)
        assertEquals("deleted with the category's time", 5_000L, gone.record.deletedAt)
    }

    @Test
    fun afterTheTransactionTheSweepRunsOnceAndAfterARefusedRestoreNever() {
        var sweeps = 0
        val sweeping = BudgetBackupContent(database, clock, ids) { sweeps++ }
        val good = BudgetBackupCodec.encode(entryRow())

        restore(sweeping, listOf(good))
        assertEquals(1, sweeps)

        assertThrows(UnreadableBackupException::class.java) {
            runBlocking { sweeping.restore(ListedBackup(listOf(good, BackupRecord("reminder", fields(2), good.content)), 0)) }
        }
        assertEquals(1, sweeps)
    }

    @Test
    fun anEntryWhoseCategoryIsNotInTheBackupIsTaken() = runBlocking {
        // It shows under No category (spec, "Data").
        restore(content, listOf(BudgetBackupCodec.encode(entryRow())))

        assertEquals(FOOD, database.entries().every().single().categoryId)
    }

    @Test
    fun aRecordOfAnotherTypeStopsTheRestore() {
        val good = BudgetBackupCodec.encode(entryRow())
        assertRefused(listOf(good, BackupRecord("reminder", fields(2), good.content)))
        assertRefused(listOf(BackupRecord("Entry", good.fields, good.content)))
    }

    @Test
    fun aContentOfAnotherLengthStopsTheRestore() {
        listOf(categoryRow(), entryRow(), limitRow(), settingsRow()).map { BudgetBackupCodec.encode(it) }.forEach { record ->
            listOf(
                record.content + 0,
                record.content.copyOf(record.content.size - 1),
                record.content.copyOf(2),
                ByteArray(0),
            ).forEach { assertRefused(listOf(BackupRecord(record.type, record.fields, it))) }
        }
        // A note's length that says one byte more than there is.
        val entry = BudgetBackupCodec.encode(entryRow()).content
        entry[33] = 6
        assertRefused(listOf(BackupRecord("entry", fields(1), entry)))
    }

    @Test
    fun aValueOutsideItsLimitsStopsTheRestore() {
        val notV4 = "0f8fad5b-d9cb-169f-a165-70867728950e"
        listOf(
            categoryRow(kind = 2),
            categoryRow(name = "", fields = RecordFields(FOOD, 1_000, 1_001, 1_001), kind = Kind.INCOME.code),
            categoryRow(name = "x".repeat(41)),
            categoryRow(name = "Two\nlines"),
            entryRow(kind = 2),
            entryRow(kind = 255),
            entryRow(amountMinor = 0),
            entryRow(amountMinor = -1_250),
            entryRow(amountMinor = BudgetLimits.MOST_AMOUNT_MINOR + 1),
            // A code that is not in Budget's table, and one in lower case.
            entryRow(currency = "XXX"),
            entryRow(currency = "gel"),
            entryRow(day = -1),
            entryRow(day = Days.RANGE.last + 1),
            entryRow(note = "x".repeat(101)),
            entryRow(note = " Two\nlines"),
            entryRow(categoryId = notV4),
            limitRow(fromMonth = -1),
            limitRow(fromMonth = Months.RANGE.last + 1),
            limitRow(amountMinor = 0),
            limitRow(amountMinor = -2),
            limitRow(amountMinor = BudgetLimits.MOST_AMOUNT_MINOR + 1),
            limitRow(currency = "XXX"),
            // An amount and no currency, or a currency and no amount.
            limitRow(currency = ""),
            limitRow(amountMinor = null),
            // A limit names a category: zeros are only for a wiped one.
            limitRow(categoryId = NO_CATEGORY),
            limitRow(categoryId = notV4),
            settingsRow(currency = "XXX"),
        ).forEach { assertRefused(listOf(BudgetBackupCodec.encode(it))) }
    }

    @Test
    fun aCodeOfOtherBytesThanLettersStopsTheRestore() {
        val entry = BudgetBackupCodec.encode(entryRow()).content
        // "GE" and a zero byte, and three bytes that are not ASCII.
        listOf("47 45 00", "c3 a9 4c").forEach { code ->
            assertRefused(listOf(BackupRecord("entry", fields(1), entry.copyOf(25) + code.fromHex() + entry.copyOfRange(28, entry.size))))
            assertRefused(listOf(BackupRecord("settings", fields(70), code.fromHex())))
        }
    }

    @Test
    fun aRecordThatIsNotDeletedInTheWipedFormStopsTheRestore() {
        // A category in that form may be one of spending that an older version stored with an empty name: it gets one.
        listOf(BudgetRules.wiped(entryRow()), BudgetRules.wiped(limitRow())).forEach { assertRefused(listOf(BudgetBackupCodec.encode(it))) }
    }

    @Test
    fun aDeletedRecordThatIsPartlyWipedStopsTheRestore() {
        val deleted = fields(9, updatedAt = 5_000, deletedAt = 5_000)
        listOf(
            // A name of no bytes, and income.
            categoryRow(name = "", kind = Kind.INCOME.code, fields = deleted),
            // An entry with all wiped but the amount, the note, or the day.
            BudgetRules.wiped(entryRow(fields = deleted)).copy(amountMinor = 1_250),
            BudgetRules.wiped(entryRow(fields = deleted)).copy(note = "Lunch"),
            BudgetRules.wiped(entryRow(fields = deleted)).copy(day = DEC_16_DAY),
            BudgetRules.wiped(entryRow(fields = deleted)).copy(categoryId = FOOD),
            // A limit with all wiped but its month, or its category.
            BudgetRules.wiped(limitRow(fields = deleted)).copy(fromMonth = DECEMBER_2026),
            BudgetRules.wiped(limitRow(fields = deleted)).copy(categoryId = FOOD),
        ).forEach { assertRefused(listOf(BudgetBackupCodec.encode(it))) }
    }

    @Test
    fun aDeletedSettingsRecordStopsTheRestore() {
        // Budget never deletes it, so it would wait for a wipe that cannot come.
        assertRefused(listOf(BudgetBackupCodec.encode(settingsRow(fields = fields(70, updatedAt = 5_000, deletedAt = 5_000)))))
    }

    @Test
    fun aRecordWhoseOwnIdIsNotAVersion4UuidStopsTheRestore() {
        // A version 1 UUID, one with the variant bits of another variant, and one in upper case.
        listOf("0f8fad5b-d9cb-169f-a165-70867728950e", "0f8fad5b-d9cb-469f-7165-70867728950e", "0F8FAD5B-D9CB-469F-A165-70867728950E")
            .map { RecordFields(it, 1_000, 1_001, null) }
            .forEach { notV4 ->
                assertRefused(listOf(BudgetBackupCodec.encode(categoryRow(fields = notV4))))
                assertRefused(listOf(BudgetBackupCodec.encode(entryRow(fields = notV4))))
                assertRefused(listOf(BudgetBackupCodec.encode(limitRow(fields = notV4))))
                assertRefused(listOf(BudgetBackupCodec.encode(settingsRow(fields = notV4))))
            }
    }

    @Test
    fun aNameOrANoteThatIsNotUtf8StopsTheRestore() {
        val fixed = BudgetBackupCodec.encode(entryRow()).content.copyOf(32).toHex()
        // n = 2, then a lone continuation byte and a byte that never occurs in UTF-8; n = 3, then half of a pair.
        listOf("0002 80ff", "0003 eda080").forEach { text ->
            assertRefused(listOf(BackupRecord("entry", fields(1), (fixed + text).fromHex())))
            assertRefused(listOf(BackupRecord("category", RecordFields(FOOD, 1_000, 1_001, null), ("00$text").fromHex())))
        }
    }

    @Test
    fun theFirstAndTheLastDayAndMonthAreRestored() = runBlocking {
        val first = entryRow(day = 0)
        val last = entryRow(day = Days.RANGE.last, fields = fields(2))
        val january1970 = limitRow(fromMonth = 0)
        val december2100 = limitRow(fromMonth = Months.RANGE.last, fields = fields(61))

        restore(content, listOf(first, last, january1970, december2100).map { BudgetBackupCodec.encode(it) })

        assertEquals(listOf(0, Days.RANGE.last), database.entries().every().map { it.day }.sorted())
        assertEquals(listOf(0, Months.RANGE.last), database.limits().every().map { it.fromMonth }.sorted())
    }

    @Test
    fun aRecordTimeThatNoRecordCanHoldStopsTheRestore() {
        listOf(
            RecordFields(FOOD, createdAt = -1, updatedAt = 1_000, deletedAt = null),
            RecordFields(FOOD, createdAt = 1_000, updatedAt = RecordTimes.LAST_MILLIS + 1, deletedAt = null),
            RecordFields(FOOD, createdAt = 1_000, updatedAt = 2_000, deletedAt = Long.MAX_VALUE),
        ).forEach {
            assertRefused(listOf(BudgetBackupCodec.encode(categoryRow(fields = it))))
            assertRefused(listOf(BudgetBackupCodec.encode(entryRow(fields = it))))
            assertRefused(listOf(BudgetBackupCodec.encode(limitRow(fields = it))))
            assertRefused(listOf(BudgetBackupCodec.encode(settingsRow(fields = it))))
        }
    }

    @Test
    fun aRecordThatIsThereTwiceInOneTypeStopsTheRestore() {
        // The same ID again, with a newer deletion: the question counted one entry, and the restore would end with none.
        val live = BudgetBackupCodec.encode(entryRow())
        val deleted = BudgetBackupCodec.encode(BudgetRules.wiped(entryRow(fields = fields(1, updatedAt = 5_000, deletedAt = 5_000))))
        assertRefused(listOf(live, deleted))
        assertRefused(listOf(BudgetBackupCodec.encode(categoryRow()), BudgetBackupCodec.encode(categoryRow("Rent"))))
        assertRefused(listOf(BudgetBackupCodec.encode(settingsRow()), BudgetBackupCodec.encode(settingsRow("USD"))))
    }

    @Test
    fun recordsOfTwoTypesMayHaveTheSameId() = runBlocking {
        // The spec refuses an ID twice in one type only.
        val same = fields(1)
        restore(
            content,
            listOf(categoryRow(fields = same), entryRow(fields = same), limitRow(fields = same), settingsRow(fields = same))
                .map { BudgetBackupCodec.encode(it) },
        )

        assertEquals(4, everything(database).size)
    }

    @Test
    fun aFileStopsTheRestore() {
        assertRefused(listOf(BudgetBackupCodec.encode(entryRow())), files = 1)
    }

    @Test
    fun anotherDataVersionStopsTheRestore() {
        val backup = object : CheckedBackup by ListedBackup(listOf(BudgetBackupCodec.encode(entryRow())), 0) {
            override val dataVersion = 2
        }
        assertThrows(UnreadableBackupException::class.java) { runBlocking { content.restore(backup) } }
        assertThrows("the check refuses it too", UnreadableBackupException::class.java) { content.checker(2) }
    }

    /** The check of a backup and the restore both fail with [UnreadableBackupException], and the database is as it was. */
    private fun assertRefused(records: List<BackupRecord>, files: Int = 0) {
        runBlocking { repository.addEntry(NewEntry(Kind.SPENDING, gel(100), NO_CATEGORY, DEC_16, "Already here")) }
        val before = everything(database)
        assertThrows("the check refuses it", UnreadableBackupException::class.java) { check(content, records, files) }
        assertThrows("the restore refuses it", UnreadableBackupException::class.java) {
            runBlocking { content.restore(ListedBackup(records, files)) }
        }
        assertEquals("nothing changed", before, everything(database))
    }

    // A whole backup through core/backup.

    @Test
    fun aBackupWrittenByOneAppIsRestoredOnAnotherWithTheSameRecoveryKey() = runBlocking {
        aBudgetWithADeletedEntry()
        pickerDocumentsIn(temporary.newFolder())
        val document: Uri = TestDocuments.uri("budget-2026-12-16.shkbackup")
        val keys = SoftwareKeysApp(temporary.newFolder(), BudgetServices.APP_NAME)
        val recoveryKey = keys.crypto.setup.createRecoveryKey().also { keys.crypto.setup.storeDerivedKeys(it) }

        val written = backupsOf(keys, content).export(document)
        assertEquals(
            ExportResult.Written(
                records = 7,
                files = 0,
                filesLeftOut = 0,
                notDeleted = mapOf("category" to 2L, "entry" to 2L, "month_limit" to 1L, "settings" to 1L),
                madeAt = clock.nowMillis(),
            ),
            written,
        )

        val newPhone = SoftwareKeysApp(temporary.newFolder(), BudgetServices.APP_NAME).also { it.crypto.setup.storeDerivedKeys(recoveryKey) }
        val other = otherDatabase()
        val onTheNewPhone = backupsOf(newPhone, BudgetBackupContent(other, clock, TestIdSource()))
        val shown = (onTheNewPhone.check(document) as CheckResult.Good).backup
        val restored = onTheNewPhone.restore(document, shown)
        assertTrue(restored is RestoreResult.Restored)
        assertEquals(everything(database), everything(other))
    }

    private fun backupsOf(keys: SoftwareKeysApp, content: BudgetBackupContent) =
        Backups(context.contentResolver, keys.crypto.backups, BudgetServices.APP_NAME, content, temporary.newFolder(), clock, Dispatchers.IO)

    /** Stores [count] entries that are not deleted, with change numbers 1 to [count], in one statement. */
    private fun BudgetDatabase.keepEntries(count: Int) = runBlocking {
        useWriterConnection { connection ->
            connection.executeSQL(
                "WITH RECURSIVE n(x) AS (SELECT 1 UNION ALL SELECT x + 1 FROM n WHERE x < $count) " +
                    "INSERT INTO entry (changeNumber, kind, amountMinor, currency, categoryId, day, note, id, createdAt, updatedAt, deletedAt) " +
                    "SELECT x, 0, 100, 'GEL', '', 20803, '', printf('00000000-0000-4000-8000-%012x', x + 1000), 1, 1, NULL FROM n",
            )
        }
    }

    private companion object {
        /** The ID of "Food" in the spec's example. */
        const val FOOD = "6f1c2b3a-4d5e-4f60-8a7b-9c0d1e2f3a4b"

        /** Wednesday 16 December 2026, in days since 1970-01-01. */
        val DEC_16_DAY: Int = Days.of(DEC_16)

        /** December 2026, in months since January 1970. */
        val DECEMBER_2026: Int = Months.of(DEC_16)
    }
}

package app.shkriuss.feature.water

import androidx.room3.executeSQL
import androidx.room3.useWriterConnection
import app.shkriuss.core.backup.BackupRecord
import app.shkriuss.core.backup.BackupSink
import app.shkriuss.core.backup.Backups
import app.shkriuss.core.backup.CheckedBackup
import app.shkriuss.core.backup.CheckedFile
import app.shkriuss.core.backup.CheckResult
import app.shkriuss.core.backup.ExportResult
import app.shkriuss.core.backup.RestoreResult
import app.shkriuss.core.backup.UnreadableBackupException
import app.shkriuss.core.crypto.AppName
import app.shkriuss.core.crypto.fixtures.SoftwareKeysApp
import app.shkriuss.core.data.RecordFields
import app.shkriuss.core.data.RecordTimes
import app.shkriuss.core.testing.TestDocuments
import app.shkriuss.core.testing.TestIdSource
import app.shkriuss.core.testing.pickerDocumentsIn
import app.shkriuss.feature.water.data.GoalEntity
import app.shkriuss.feature.water.data.IntakeEntity
import app.shkriuss.feature.water.data.SettingsEntity
import app.shkriuss.feature.water.data.WaterDatabase
import java.io.InputStream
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
 * Water's records in a backup (docs/apps/water/spec.md, "Backup
 * contents"): the byte layout of each type, the list of every record, the
 * restore by the rule "the newest edit wins", what a restore refuses, and a
 * whole backup written and restored through `Backups` of core/backup.
 */
@RunWith(RobolectricTestRunner::class)
class WaterBackupContentTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val database: WaterDatabase = memoryDatabase()
    private val clock = clockAt(at(14, 5))
    private val ids = TestIdSource()
    private val repository = WaterRepository(database, clock, ids)
    private val content = WaterBackupContent(database, clock, ids)
    private val others = mutableListOf<WaterDatabase>()

    @After
    fun closeTheDatabases() {
        database.close()
        others.forEach { it.close() }
    }

    private fun otherDatabase(): WaterDatabase = memoryDatabase().also { others += it }

    /** Record fields of a backup. Their IDs are not those the repository of the test hands out. */
    private fun fields(number: Long, updatedAt: Long = 1_000 + number, deletedAt: Long? = null) =
        RecordFields(TestIdSource.idNumber(100 + number), 1_000, updatedAt, deletedAt)

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

    /** What a database holds, deleted records included, without the change numbers. */
    private fun everything(of: WaterDatabase): List<String> = runBlocking {
        (of.intake().all().map { it.copy(changeNumber = 0).toString() } +
            of.goals().all().map { it.copy(changeNumber = 0).toString() } +
            of.settings().all().map { it.copy(changeNumber = 0).toString() }).sorted()
    }

    private fun listed(): List<BackupRecord> {
        val sink = ListingSink()
        runBlocking { content.list(sink) }
        assertEquals("Water leaves no file out", listOf(0L), sink.leftOut)
        return sink.records
    }

    /**
     * Runs Water's checks of a backup ([WaterBackupContent.checker]) over [records]
     * and [files] files, as the check of a backup does before the question.
     */
    private fun check(of: WaterBackupContent, records: List<BackupRecord>, files: Int = 0) {
        val checks = of.checker(WaterBackupContent.DATA_VERSION)
        records.forEach { checks.record(it) }
        repeat(files) { checks.file(TestIdSource.idNumber(900L + it), 0) }
        checks.end()
    }

    /** Restores [records], once the check of a backup took them: what a restore takes, the check takes too. */
    private fun restore(into: WaterBackupContent, records: List<BackupRecord>, files: Int = 0) {
        check(into, records, files)
        runBlocking { into.restore(ListedBackup(records, files)) }
    }

    // The content of each type.

    @Test
    fun aDrinkIsTwelveBytesAsInTheSpec() {
        // 250 ml on 2026-11-13 at 14:05.
        val drink = IntakeEntity(fields(1), 7, amountMl = 250, day = THE_DAY.asWaterDay(), minuteOfDay = 14 * 60 + 5)
        val record = WaterBackupCodec.encode(drink)
        assertEquals("intake", record.type)
        assertEquals("000000fa000051220000034d", record.content.toHex())
        assertEquals(drink.copy(changeNumber = 0), WaterBackupCodec.decode(record))
    }

    @Test
    fun aGoalIsEightBytesAsInTheSpec() {
        // 2,500 ml from 2026-11-13.
        val goal = GoalEntity(fields(1), 7, amountMl = 2_500, fromDay = THE_DAY.asWaterDay())
        val record = WaterBackupCodec.encode(goal)
        assertEquals("goal", record.type)
        assertEquals("000009c400005122", record.content.toHex())
        assertEquals(goal.copy(changeNumber = 0), WaterBackupCodec.decode(record))
    }

    @Test
    fun aSettingsRecordIsTwentySixBytesAsInTheSpec() {
        // Fluid ounces, quick amounts 148, 237 and 473 ml, reminders on, every 90 minutes, from 07:30 until 21:00.
        val settings = SettingsEntity(fields(1), 7, 1, 148, 237, 473, true, 90, 7 * 60 + 30, 21 * 60)
        val record = WaterBackupCodec.encode(settings)
        assertEquals("settings", record.type)
        assertEquals("0100000094000000ed000001d9010000005a000001c2000004ec", record.content.toHex())
        assertEquals(settings.copy(changeNumber = 0), WaterBackupCodec.decode(record))
    }

    // Writing.

    @Test
    fun theBackupListsEveryRecordOfTheThreeTablesDeletedOnesTooEachOnce() = runBlocking {
        val kept = repository.addDrink(THE_DAY, 600, 250)
        val deleted = repository.addDrink(THE_DAY, 700, 500)
        repository.deleteDrink(deleted.id)
        repository.setGoal(THE_DAY, 2_500)
        repository.changeSettings { it.copy(remindersOn = true) }

        val records = listed()

        assertEquals(listOf("goal", "intake", "intake", "settings"), records.map { it.type }.sorted())
        assertEquals(records.size, records.map { it.fields.id }.toSet().size)
        val deletedRecord = records.single { it.fields.id == deleted.id }
        assertTrue("a deleted drink keeps its marker", deletedRecord.fields.deletedAt != null)
        assertEquals("and its full content", 12, deletedRecord.content.size)
        assertEquals(database.intake().find(kept.id)!!.record, records.single { it.fields.id == kept.id }.fields)
        assertEquals(1, content.dataVersion)
    }

    // Reading.

    @Test
    fun aRestoreIntoAnEmptyAppGivesExactlyWhatTheBackupHolds() = runBlocking {
        repository.addDrink(THE_DAY, 600, 250)
        repository.deleteDrink(repository.addDrink(THE_DAY, 700, 500).id)
        repository.setGoal(THE_DAY, 2_500)
        repository.changeSettings { it.copy(unit = WaterUnit.US_FLUID_OUNCES) }
        val other = otherDatabase()

        restore(WaterBackupContent(other, clock, TestIdSource()), listed())

        assertEquals(everything(database), everything(other))
    }

    @Test
    fun theNewestEditWinsAndTheSameBackupTwiceChangesNothing() = runBlocking {
        val drink = repository.addDrink(THE_DAY, 600, 250)
        val backup = listed()
        clock.advanceBy(60_000)
        repository.changeDrink(drink.id, 600, 300)
        val newer = everything(database)

        restore(content, backup)
        assertEquals("the edit after the backup is newer, so it stays", newer, everything(database))

        val other = otherDatabase()
        val otherContent = WaterBackupContent(other, clock, TestIdSource())
        restore(otherContent, backup)
        val once = runBlocking { other.intake().all() }
        restore(otherContent, backup)
        assertEquals("nothing is written the second time", once, runBlocking { other.intake().all() })
    }

    @Test
    fun aRecordOfAnotherTypeStopsTheRestoreAndNothingChanges() {
        val good = WaterBackupCodec.encode(IntakeEntity(fields(1), 0, 250, THE_DAY.asWaterDay(), 600))
        val other = BackupRecord("coffee", fields(2), ByteArray(12))

        assertRefused(listOf(good, other))
    }

    @Test
    fun aContentOfAnotherLengthStopsTheRestore() {
        val drink = WaterBackupCodec.encode(IntakeEntity(fields(1), 0, 250, THE_DAY.asWaterDay(), 600))
        assertRefused(listOf(BackupRecord("intake", drink.fields, drink.content + 0)))
        assertRefused(listOf(BackupRecord("goal", fields(2), ByteArray(12))))
        assertRefused(listOf(BackupRecord("settings", fields(3), ByteArray(25))))
    }

    @Test
    fun aValueOutsideItsLimitsStopsTheRestore() {
        val day = THE_DAY.asWaterDay()
        val wrong = listOf(
            IntakeEntity(fields(1), 0, 0, day, 600),
            IntakeEntity(fields(1), 0, 3_001, day, 600),
            IntakeEntity(fields(1), 0, 250, day, 1_440),
            IntakeEntity(fields(1), 0, 250, day, -1),
        ).map(WaterBackupCodec::encode) + listOf(
            GoalEntity(fields(1), 0, 499, day),
            GoalEntity(fields(1), 0, 10_001, day),
        ).map(WaterBackupCodec::encode) + listOf(
            SettingsEntity(fields(1), 0, 2, 150, 250, 500, false, 60, 480, 1_320),
            SettingsEntity(fields(1), 0, 0, 0, 250, 500, false, 60, 480, 1_320),
            SettingsEntity(fields(1), 0, 0, 150, 3_001, 500, false, 60, 480, 1_320),
            SettingsEntity(fields(1), 0, 0, 150, 250, 5_000, false, 60, 480, 1_320),
            SettingsEntity(fields(1), 0, 0, 150, 250, 500, false, 50, 480, 1_320),
            SettingsEntity(fields(1), 0, 0, 150, 250, 500, false, 60, 1_410, 1_439),
            SettingsEntity(fields(1), 0, 0, 150, 250, 500, false, 60, 480, 509),
            SettingsEntity(fields(1), 0, 0, 150, 250, 500, false, 60, 480, 1_440),
        ).map(WaterBackupCodec::encode)
        wrong.forEach { assertRefused(listOf(it)) }
        // A flag that is neither 0 nor 1.
        val settings = WaterBackupCodec.encode(SettingsEntity(fields(1), 0, 0, 150, 250, 500, true, 60, 480, 1_320))
        assertRefused(listOf(BackupRecord("settings", settings.fields, settings.content.copyOf().also { it[13] = 2 })))
    }

    @Test
    fun aDayOutsideItsLimitsStopsTheRestore() {
        val wrong = listOf(-1, WATER_DAYS.last + 1, Int.MIN_VALUE, Int.MAX_VALUE).flatMap { day ->
            listOf(
                WaterBackupCodec.encode(IntakeEntity(fields(1), 0, 250, day, 600)),
                WaterBackupCodec.encode(GoalEntity(fields(1), 0, 2_000, day)),
            )
        }
        wrong.forEach { assertRefused(listOf(it)) }
    }

    @Test
    fun theFirstAndTheLastDayAreRestored() = runBlocking {
        val records = listOf(
            WaterBackupCodec.encode(IntakeEntity(fields(1), 0, 250, 0, 600)),
            WaterBackupCodec.encode(IntakeEntity(fields(2), 0, 250, WATER_DAYS.last, 600)),
            WaterBackupCodec.encode(GoalEntity(fields(3), 0, 2_000, 0)),
            WaterBackupCodec.encode(GoalEntity(fields(4), 0, 2_000, WATER_DAYS.last)),
        )

        restore(content, records)

        assertEquals(listOf(0, WATER_DAYS.last), database.intake().all().map { it.day }.sorted())
        assertEquals("9999-12-31", waterDayDate(WATER_DAYS.last).toString())
    }

    @Test
    fun aRecordTimeThatNoRecordCanHoldStopsTheRestore() {
        val id = TestIdSource.idNumber(101)
        val wrong = listOf(
            RecordFields(id, createdAt = -1, updatedAt = 1_000, deletedAt = null),
            RecordFields(id, createdAt = RecordTimes.LAST_MILLIS + 1, updatedAt = 1_000, deletedAt = null),
            RecordFields(id, createdAt = 1_000, updatedAt = -1, deletedAt = null),
            RecordFields(id, createdAt = 1_000, updatedAt = RecordTimes.LAST_MILLIS + 1, deletedAt = null),
            RecordFields(id, createdAt = 1_000, updatedAt = Long.MAX_VALUE, deletedAt = null),
            RecordFields(id, createdAt = 1_000, updatedAt = 2_000, deletedAt = -1),
            RecordFields(id, createdAt = 1_000, updatedAt = 2_000, deletedAt = Long.MAX_VALUE),
        )
        wrong.forEach { fields ->
            assertRefused(listOf(WaterBackupCodec.encode(IntakeEntity(fields, 0, 250, THE_DAY.asWaterDay(), 600))))
            assertRefused(listOf(WaterBackupCodec.encode(GoalEntity(fields, 0, 2_000, THE_DAY.asWaterDay()))))
            assertRefused(listOf(WaterBackupCodec.encode(SettingsEntity(fields, 0, 0, 150, 250, 500, false, 60, 480, 1_320))))
        }
    }

    @Test
    fun aRecordWhoseOwnIdIsNotAVersion4UuidStopsTheRestore() {
        // A version 1 UUID, one with the variant bits of another variant, and one in upper case.
        listOf("0f8fad5b-d9cb-169f-a165-70867728950e", "0f8fad5b-d9cb-469f-7165-70867728950e", "0F8FAD5B-D9CB-469F-A165-70867728950E")
            .map { RecordFields(it, 1_000, 1_001, null) }
            .forEach { notV4 ->
                assertRefused(listOf(WaterBackupCodec.encode(IntakeEntity(notV4, 0, 250, THE_DAY.asWaterDay(), 600))))
                assertRefused(listOf(WaterBackupCodec.encode(GoalEntity(notV4, 0, 2_000, THE_DAY.asWaterDay()))))
                assertRefused(listOf(WaterBackupCodec.encode(SettingsEntity(notV4, 0, 0, 150, 250, 500, false, 60, 480, 1_320))))
            }
    }

    @Test
    fun aDrinkWithTheLastTimeARecordCanHoldStaysDeletedWhenTheSameBackupIsRestoredAgain() = runBlocking {
        val last = RecordFields(TestIdSource.idNumber(101), createdAt = 1_000, updatedAt = RecordTimes.LAST_MILLIS, deletedAt = null)
        val backup = listOf(WaterBackupCodec.encode(IntakeEntity(last, 0, 250, THE_DAY.asWaterDay(), 600)))
        restore(content, backup)
        assertEquals(250, repository.factsOf(THE_DAY).totalMl)

        repository.deleteDrink(last.id)
        restore(content, backup)

        assertEquals("the deleted drink does not come back", 0, repository.factsOf(THE_DAY).totalMl)
    }

    @Test
    fun recordsThatAnOlderVersionStoredOutsideTheLimitsAreRepairedSoTheBackupCanBeUsed() = runBlocking {
        val changes = mutableListOf<WaterChange>()
        val repairing = WaterRepository(database, clock, ids) { changes += it }
        val early = repairing.addDrink(THE_DAY, 600, 250)
        val late = repairing.addDrink(THE_DAY, 610, 300)
        val kept = repairing.addDrink(THE_DAY, 620, 150)
        val dayOnly = repairing.addDrink(THE_DAY, 630, 200)
        repairing.setGoal(THE_DAY, 2_500)
        val goal = database.goals().all().single().record.id
        repairing.setGoal(THE_DAY.plusDays(1), 3_000)
        val dayOnlyGoal = database.goals().all().single { it.record.id != goal }.record.id
        repairing.changeSettings { it.copy(remindersOn = true) }
        val settings = database.settings().all().single().record.id
        val last = RecordTimes.LAST_MILLIS
        // What Water could store while the clock was before 1970 or past the year 9999: times, days, or only a day.
        database.useWriterConnection {
            it.executeSQL("UPDATE intake SET createdAt = -86400000, updatedAt = -86400000, day = -1 WHERE id = '${early.id}'")
            it.executeSQL(
                "UPDATE intake SET createdAt = ${last + 1}, updatedAt = ${last + 1}, deletedAt = ${Long.MAX_VALUE}," +
                    " day = ${WATER_DAYS.last + 1} WHERE id = '${late.id}'",
            )
            it.executeSQL("UPDATE intake SET day = ${WATER_DAYS.last + 1} WHERE id = '${dayOnly.id}'")
            it.executeSQL("UPDATE goal SET updatedAt = ${Long.MAX_VALUE}, fromDay = ${Int.MAX_VALUE} WHERE id = '$goal'")
            it.executeSQL("UPDATE goal SET fromDay = -1 WHERE id = '$dayOnlyGoal'")
            it.executeSQL("UPDATE settings SET createdAt = -1 WHERE id = '$settings'")
        }
        assertThrows("the backup cannot be used", UnreadableBackupException::class.java) { check(content, listed()) }
        val keptBefore = database.intake().find(kept.id)
        val dayOnlyBefore = database.intake().find(dayOnly.id)!!
        val dayOnlyGoalBefore = database.goals().find(dayOnlyGoal)!!
        val numberBefore = listOf(
            database.intake().all().maxOf { it.changeNumber },
            database.goals().all().maxOf { it.changeNumber },
            database.settings().all().maxOf { it.changeNumber },
        ).max()
        val now = clock.nowMillis
        changes.clear()

        assertEquals(6, repairing.repairRecordsOutsideLimits())

        val drinks = database.intake().all().associateBy { it.record.id }
        assertEquals(RecordFields(early.id, 0, 0, null), drinks.getValue(early.id).record)
        assertEquals(0, drinks.getValue(early.id).day)
        assertEquals("a time past the year 9999 becomes now", RecordFields(late.id, now, now, now), drinks.getValue(late.id).record)
        assertEquals(WATER_DAYS.last, drinks.getValue(late.id).day)
        assertEquals("a drink within the limits is left alone", keptBefore, drinks.getValue(kept.id))
        assertEquals("only the day is held, and the times stay", dayOnlyBefore.copy(day = WATER_DAYS.last), drinks.getValue(dayOnly.id).copy(changeNumber = dayOnlyBefore.changeNumber))
        val repairedGoal = database.goals().find(goal)!!
        assertEquals(now, repairedGoal.record.updatedAt)
        assertEquals(WATER_DAYS.last, repairedGoal.fromDay)
        val repairedDayOnlyGoal = database.goals().find(dayOnlyGoal)!!
        assertEquals(dayOnlyGoalBefore.copy(fromDay = WATER_DAYS.first), repairedDayOnlyGoal.copy(changeNumber = dayOnlyGoalBefore.changeNumber))
        assertEquals(0L, database.settings().find(settings)!!.record.createdAt)
        assertEquals("new change numbers, so sync sends them", (numberBefore + 1..numberBefore + 6).toList(), listOf(
            drinks.getValue(early.id).changeNumber, drinks.getValue(late.id).changeNumber, drinks.getValue(dayOnly.id).changeNumber,
            repairedGoal.changeNumber, repairedDayOnlyGoal.changeNumber, database.settings().find(settings)!!.changeNumber,
        ).sorted())
        assertEquals("the reminders follow", listOf(WaterChange.REPAIRED), changes)

        val other = otherDatabase()
        restore(WaterBackupContent(other, clock, ids), listed())
        assertEquals(everything(database), everything(other))

        assertEquals("nothing is left to repair", 0, repairing.repairRecordsOutsideLimits())
        assertEquals(listOf(WaterChange.REPAIRED), changes)
    }

    @Test
    fun aDrinkThatIsThereTwiceStopsTheRestore() {
        val live = WaterBackupCodec.encode(IntakeEntity(fields(1), 0, 250, THE_DAY.asWaterDay(), 600))
        // The same ID again, with a newer deletion: the question counted one drink, and the restore would end with none.
        val deleted = WaterBackupCodec.encode(IntakeEntity(fields(1, updatedAt = 5_000, deletedAt = 5_000), 0, 250, THE_DAY.asWaterDay(), 600))
        assertRefused(listOf(live, deleted))
    }

    @Test
    fun oneIdInTwoTypesIsNoRepeat() {
        val drink = WaterBackupCodec.encode(IntakeEntity(fields(1), 0, 250, THE_DAY.asWaterDay(), 600))
        val goal = WaterBackupCodec.encode(GoalEntity(fields(1), 0, amountMl = 2_500, fromDay = THE_DAY.asWaterDay()))
        restore(content, listOf(drink, goal))
        assertEquals(250, runBlocking { repository.factsOf(THE_DAY).totalMl })
    }

    @Test
    fun aFileStopsTheRestore() {
        val drink = WaterBackupCodec.encode(IntakeEntity(fields(1), 0, 250, THE_DAY.asWaterDay(), 600))
        assertRefused(listOf(drink), files = 1)
    }

    /** The check of a backup and the restore both fail with [UnreadableBackupException], and the database is as it was. */
    private fun assertRefused(records: List<BackupRecord>, files: Int = 0) {
        runBlocking { repository.addDrink(THE_DAY, 300, 150) }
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
        repository.addDrink(THE_DAY, 600, 250)
        repository.setGoal(THE_DAY, 2_500)
        repository.changeSettings { it.copy(remindersOn = true, intervalMinutes = 90) }
        pickerDocumentsIn(temporary.newFolder())
        val document = TestDocuments.uri("water-2026-11-13.shkbackup")
        val keys = SoftwareKeysApp(temporary.newFolder(), WATER)
        val recoveryKey = keys.crypto.setup.createRecoveryKey().also { keys.crypto.setup.storeDerivedKeys(it) }

        val written = backupsOf(keys, content).export(document)
        assertEquals(ExportResult.Written(records = 3, files = 0, filesLeftOut = 0, notDeleted = mapOf("intake" to 1L, "goal" to 1L, "settings" to 1L), madeAt = clock.nowMillis()), written)

        val newPhone = SoftwareKeysApp(temporary.newFolder(), WATER).also { it.crypto.setup.storeDerivedKeys(recoveryKey) }
        val other = otherDatabase()
        val onTheNewPhone = backupsOf(newPhone, WaterBackupContent(other, clock, TestIdSource()))
        val shown = (onTheNewPhone.check(document) as CheckResult.Good).backup
        val restored = onTheNewPhone.restore(document, shown)
        assertTrue(restored is RestoreResult.Restored)
        assertEquals(everything(database), everything(other))
    }

    private fun backupsOf(keys: SoftwareKeysApp, content: WaterBackupContent) =
        Backups(context.contentResolver, keys.crypto.backups, WATER, content, temporary.newFolder(), clock, Dispatchers.IO)

    /** Collects what Water lists into a backup. */
    private class ListingSink : BackupSink {
        val records = mutableListOf<BackupRecord>()
        val leftOut = mutableListOf<Long>()

        override suspend fun record(record: BackupRecord) {
            records += record
        }

        override suspend fun file(id: String, length: Long, content: InputStream) = error("Water lists no files")

        override fun filesLeftOut(count: Long) {
            leftOut += count
        }
    }

    /** A checked backup that holds [records] and, as far as its counts say, [files] files. */
    private class ListedBackup(private val records: List<BackupRecord>, private val files: Int) : CheckedBackup {
        override val dataVersion = 1
        override val madeAt = 0L
        override val recordCount = records.size.toLong()
        override val fileCount = files.toLong()

        override suspend fun forEachRecord(action: suspend (BackupRecord) -> Unit) = records.forEach { action(it) }

        override suspend fun forEachFile(action: suspend (CheckedFile) -> Unit) = Unit
    }

    private companion object {
        val WATER: AppName = AppName.of("water")
    }
}

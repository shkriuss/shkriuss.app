package app.shkriuss.feature.water

import app.shkriuss.core.backup.BackupRecord
import app.shkriuss.core.crypto.ShkCrypto
import app.shkriuss.core.crypto.fixtures.SoftwareKeysApp
import app.shkriuss.core.data.RecordFields
import app.shkriuss.core.sync.CourierCall
import app.shkriuss.core.sync.ExportRequest
import app.shkriuss.core.sync.ExportResult
import app.shkriuss.core.sync.ImportResult
import app.shkriuss.core.sync.SyncClient
import app.shkriuss.core.sync.SyncId
import app.shkriuss.core.sync.SyncKeys
import app.shkriuss.core.testing.TestClock
import app.shkriuss.core.testing.TestIdSource
import app.shkriuss.feature.water.data.WaterDatabase
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Water's records through sync (docs/apps/water/spec.md, "What syncs"):
 * what goes out of one phone comes into another as it was, through
 * `core/sync-client`, and a record that breaks a limit of a backup is not
 * taken. The Sync app and the server are left out: a batch of one phone
 * becomes the page of the other, byte for byte as the server would hand
 * it over.
 */
@RunWith(RobolectricTestRunner::class)
class WaterSyncContentTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val clock = TestClock(1_700_000_000_000)
    private val random = Random(7)
    private val server = SyncId(random.nextBytes(16))
    private val epoch = SyncId(random.nextBytes(16))
    private val databases = mutableListOf<WaterDatabase>()

    @After
    fun closeDatabases() = databases.forEach { it.close() }

    /** One phone with Water: its database, its keys from the recovery key, its sync, and how often a fetch ended. */
    private inner class Phone(crypto: ShkCrypto) {
        val database = memoryDatabase().also { databases += it }

        /** How many writes of Water's own reached the hook that pokes the Sync app. */
        var ownWrites = 0
        val repository = WaterRepository(database, clock, TestIdSource()) { ownWrites++ }
        var fetchesEnded = 0
        val content = WaterSyncContent(database, clock, TestIdSource()) { fetchesEnded++ }
        val client = SyncClient(database, content, SyncKeys.ofSealer(crypto.records), clock, temporary.newFolder())
        val call = CourierCall(1, server, epoch, SyncId(random.nextBytes(16)), crypto.records.keyIds().current)

        suspend fun records(): List<String> =
            database.intake().all().map { "intake ${it.record} ${it.amountMl} ${it.day} ${it.minuteOfDay}" } +
                database.goals().all().map { "goal ${it.record} ${it.amountMl} ${it.fromDay}" } +
                database.settings().all().map { "settings ${it.record} ${WaterBackupCodec.encode(it).content.toList()}" }
    }

    private val recoveryKey by lazy { SoftwareKeysApp(temporary.newFolder(), WaterServices.APP_NAME).crypto.setup.createRecoveryKey() }

    private fun phone(): Phone {
        val crypto = SoftwareKeysApp(temporary.newFolder(), WaterServices.APP_NAME).crypto
        crypto.setup.storeDerivedKeys(recoveryKey)
        return Phone(crypto)
    }

    /** The page the server gives for [batch], the first a phone fetches: the batch's records numbered from 1. */
    private fun pageOf(batch: ByteArray): ByteArray {
        val records = ByteBuffer.wrap(batch, 50, 4).int
        val out = ByteArrayOutputStream()
        val head = ByteBuffer.allocate(1 + 16 + 8 + 8 + 1 + 4)
        head.put(0).put(epoch.toBytes()).putLong(0).putLong(records.toLong()).put(0).putInt(records)
        out.write(head.array())
        var at = 54
        for (number in 1..records) {
            val length = ByteBuffer.wrap(batch, at + 16, 4).int
            out.write(batch, at, 16)
            out.write(ByteBuffer.allocate(8).putLong(number.toLong()).array())
            out.write(batch, at + 16, 4 + length)
            at += 20 + length
        }
        return out.toByteArray()
    }

    @Test
    fun drinksAGoalAndTheSettingsComeToAnotherPhoneAsTheyWere() = runBlocking<Unit> {
        val phone = phone()
        phone.client.setOn(true)
        // The first call starts a comparison of everything, while there is nothing yet: what comes after is ordinary.
        phone.client.status(phone.call)
        phone.repository.addDrink(THE_DAY, 600, 250)
        val deleted = phone.repository.addDrink(THE_DAY, 610, 500)
        phone.repository.deleteDrink(deleted.id)
        phone.repository.setGoal(THE_DAY, 2_500)
        phone.repository.changeSettings { it.copy(remindersOn = true, unit = WaterUnit.US_FLUID_OUNCES) }

        val batch = phone.client.export(phone.call, ExportRequest(comparison = false, mostRecords = 100, mostBytes = 524_288))
        assertTrue(batch is ExportResult.Batch)

        val tablet = phone()
        tablet.client.setOn(true)
        val taken = tablet.client.import(tablet.call, pageOf((batch as ExportResult.Batch).bytes))

        assertEquals(4, (taken as ImportResult.Taken).records)
        assertEquals(phone.records(), tablet.records())
        assertEquals("what sync writes is not poked: it comes in past the repository", 0, tablet.ownWrites)
        assertEquals("the reminders follow the data", 1, tablet.fetchesEnded)
        assertEquals(2_500, tablet.repository.factsOf(THE_DAY).goalMl)
        assertTrue(tablet.repository.settingsNow().remindersOn)
    }

    @Test
    fun theChangesOfTheThreeTablesComeLowestChangeNumberFirst() = runBlocking {
        val phone = phone()
        val first = phone.repository.addDrink(THE_DAY, 600, 250)
        phone.repository.setGoal(THE_DAY, 2_500)
        phone.repository.changeSettings { it.copy(remindersOn = true) }
        val last = phone.repository.addDrink(THE_DAY, 700, 300)

        val all = phone.content.changesSince(0, 100)
        assertEquals(listOf(1L, 2L, 3L, 4L), all.map { it.changeNumber })
        assertEquals(first.id, all.first().id)
        assertEquals(last.id, all.last().id)
        assertEquals(listOf(2L, 3L), phone.content.changesSince(1, 2).map { it.changeNumber })
        assertEquals(first.id, phone.content.find(first.id)?.id)
        assertEquals(1L, phone.content.find(first.id)?.changeNumber)
        assertNull(phone.content.find("33333333-3333-4333-8333-000000000001"))
        assertFalse("Water wipes nothing", phone.content.wipes)
    }

    @Test
    fun aRecordThatARestoreWouldRefuseIsNotValid() {
        val phone = phone()
        val fields = RecordFields("33333333-3333-4333-8333-000000000002", 100, 100, null)
        val drink = { amount: Int -> BackupRecord("intake", fields, ByteBuffer.allocate(12).putInt(amount).putInt(20_400).putInt(600).array()) }
        assertEquals(fields.id, phone.content.read(1, drink(250))?.id)
        assertNull("an amount over its limit", phone.content.read(1, drink(3_001)))
        assertNull("another data version", phone.content.read(2, drink(250)))
        assertNull("another type", phone.content.read(1, BackupRecord("cup", fields, ByteArray(12))))
        assertNull("another length", phone.content.read(1, BackupRecord("intake", fields, ByteArray(11))))
        assertNull("a time no record holds", phone.content.read(1, BackupRecord("intake", fields.copy(updatedAt = -1), drink(250).content)))
        val version1 = fields.copy(id = "0f8fad5b-d9cb-169f-a165-70867728950e")
        assertNull("an ID that is not a version 4 UUID", phone.content.read(1, BackupRecord("intake", version1, drink(250).content)))
    }
}

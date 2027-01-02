package app.shkriuss.feature.trades

import androidx.activity.ComponentActivity
import app.shkriuss.core.backup.BackupAnswer
import app.shkriuss.core.backup.BackupOpen
import app.shkriuss.core.backup.BackupRunner
import app.shkriuss.core.backup.BackupStep
import app.shkriuss.core.backup.BackupViewModel
import app.shkriuss.core.crypto.fixtures.SoftwareKeysApp
import app.shkriuss.core.data.IdSource
import app.shkriuss.core.security.RecoveryKeyLine
import app.shkriuss.core.security.RecoveryKeyNeed
import app.shkriuss.core.testing.OtherContent
import app.shkriuss.core.testing.TestClock
import app.shkriuss.core.testing.TestDocuments
import app.shkriuss.core.testing.TestIdSource
import app.shkriuss.core.testing.otherRecord
import app.shkriuss.core.testing.pickerDocumentsIn
import app.shkriuss.core.testing.writeBackup
import app.shkriuss.feature.trades.data.TradeEntity
import app.shkriuss.feature.trades.data.TradesDatabase
import app.shkriuss.feature.trades.ui.TradesModels
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner

/**
 * What Trades gives the shared backup and restore of `core/backup`: its
 * count, its wipe, its records and its sweep, through [TradesServices] and
 * the ViewModels of its screens, with real keys on a stand-in for the
 * Keystore and with documents of a test's file picker. What the shared
 * steps do for every app is tested in `core/backup`.
 */
@RunWith(RobolectricTestRunner::class)
class TradesBackupTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val database = memoryDatabase()
    private val clock = TestClock(millis(NOW))
    private val keystore = SoftwareKeysApp(File(context.filesDir, "shk-keys"), TradesServices.APP_NAME)
    private val crypto get() = keystore.crypto

    /** Where Trades does its work. */
    private val work = HeldWork()
    private val services = TradesServices(context, TradesDatabase.file(context), database, clock, TestIdSource(), crypto, work, zone = { TBILISI })
    private val repository get() = services.repository
    private val snackbars get() = services.snackbars

    private val activity = Robolectric.buildActivity(ComponentActivity::class.java).create()
    private val models = TradesModels(activity.get(), services)
    private val backup: BackupViewModel get() = models.backup
    private val step get() = backup.state.value.step

    private val document = TestDocuments.uri(NAME)

    /** Another phone of the user. Its records have other IDs. */
    private val other = TradesParts(IdSource.RandomUuid)

    @Before
    fun aFilePicker() = pickerDocumentsIn(temporary.newFolder())

    @After
    fun close() {
        TestDocuments.onOpen = {}
        activity.destroy()
        other.close()
        services.scope.end()
        database.close()
    }

    /** The recovery key is set up. */
    private fun giveKeys() {
        crypto.setup.storeDerivedKeys(crypto.setup.createRecoveryKey())
    }

    private fun add(asset: String, vararg fills: FillContent): String = runBlocking {
        repository.newTradeId().also { id ->
            repository.addTrade(id, NewTrade(asset, "USD", "", fills.first()))
            fills.drop(1).forEach { repository.addFill(repository.newFillId(), id, it) }
        }
    }

    /** Waits until no dialog of a running step shows any more. */
    private fun ended(): BackupStep? = backup.state.await { it.step !is BackupStep.Working }.step

    /** The user closed the last dialog, and picked the place for a new backup. */
    private fun write(): BackupStep? {
        backup.close()
        backup.write(document)
        return ended()
    }

    /** The user closed the last dialog, and picked the file to restore. */
    private fun look(): BackupStep? {
        backup.close()
        backup.look(document)
        return ended()
    }

    /** **Restore** at the question. */
    private fun restore(): BackupStep? {
        backup.restore()
        return ended()
    }

    // A backup.

    @Test
    fun aBackupCountsTheTradesAndHoldsWhatIsDeletedOnlyWiped() {
        giveKeys()
        add("AAPL", BOUGHT, SOLD)
        add("BTC", BOUGHT)
        val gone = add("MSFT", BOUGHT)
        runBlocking { repository.deleteTrade(gone) }

        assertEquals("trades-2026-12-27.shkbackup", services.backups.suggestedName())
        assertEquals("two trades with three buys and sells, and not the deleted one", BackupStep.Written(count = 2), write())

        assertEquals("the wipe came first", TradesRules.wiped(database.trade(gone)), database.trade(gone))
    }

    @Test
    fun aWipeThatTheStorageRefusesStopsTheBackupBeforeTheFileIsOpened() {
        giveKeys()
        val gone = add("MSFT", BOUGHT)
        runBlocking { repository.deleteTrade(gone) }
        database.refuseWrites("fill")
        val opened = CopyOnWriteArrayList<String>()
        TestDocuments.onOpen = { opened += it }

        assertEquals(BackupStep.NotWiped, write())
        assertEquals(emptyList<String>(), opened.toList())

        database.acceptWrites("fill")
        assertEquals("the next one goes through", BackupStep.Written(count = 0), write())
    }

    /** What a backup holds is read from the records, not from the files of the database. */
    @Test
    fun aWriteAheadFileThatCannotBeCutDoesNotStopTheBackup() {
        giveKeys()
        val gone = add("MSFT", BOUGHT)
        runBlocking { repository.deleteTrade(gone) }
        var cuts = 0
        val ids = TestIdSource()
        val held = TradesRepository(database, clock, ids, checkpoint = { cuts++; false }, defaultCurrency = { "USD" })
        val runner = BackupRunner(
            context,
            crypto,
            TradesServices.APP_NAME,
            TradesBackup(held, TradesSnackbars(held, services.scope, work)),
            services.databaseFile,
            TradesBackupContent(database, clock, ids) {},
            clock,
            { TBILISI },
            work,
        )

        assertEquals(BackupStep.Written(count = 0), runBlocking { runner.write(document) {} })
        assertTrue("the sweep tried", cuts > 0)
    }

    /** Else the wipe would take what **Undo** offers back, or the backup would hold it. */
    @Test
    fun aDeletedTradeWithItsUndoStillOpenStopsTheBackupAndKeepsItsContent() {
        giveKeys()
        val id = add("MSFT", BOUGHT)
        val deleted = CompletableDeferred<Unit>()
        val shows = CompletableDeferred<Unit>()
        services.scope.launch {
            snackbars.offer(snackbars.leaveCount(), deleting = id) {
                repository.deleteTrade(id)?.let(TradesMessage::Deleted).also {
                    deleted.complete(Unit)
                    shows.await()
                }
            }
        }
        runBlocking { deleted.await() }

        backup.write(document)
        stays { step is BackupStep.Working }
        shows.complete(Unit)

        assertEquals(BackupStep.NotWiped, ended())
        assertEquals("MSFT", database.trade(id).asset)
        snackbars.undo()
        eventually { database.trade(id).record.deletedAt == null }
    }

    // A restore.

    @Test
    fun aBackupOfAnotherPhoneIsAskedAboutAndThenEverythingOfItIsThere() {
        giveKeys()
        val aapl = other.add("AAPL", BOUGHT, SOLD, reason = "Strong quarter")
        other.add("BTC", BOUGHT, currency = "EUR")
        runBlocking { other.repository.setCurrency("GEL") }
        other.writeBackup(crypto, document)
        val mine = add("MSFT", BOUGHT)
        val before = database.everything()

        val question = look() as BackupStep.Question
        assertEquals("made at 10:00:30 in Tbilisi, with two trades", NOW to 2L, question.madeAt to question.count)
        assertEquals("nothing is taken before the answer", before, database.everything())

        assertEquals(BackupStep.Restored, restore())
        assertEquals("nothing lost, nothing twice", before + other.database.everything(), database.everything())
        val restored = runBlocking { checkNotNull(repository.findTrade(aapl)) }
        assertEquals(other.find(aapl), restored)
        assertEquals("+120.50 USD, as on the other phone", 12_050L, restored.sums.resultMinor?.toLong())
        assertEquals("GEL", runBlocking { repository.findCurrency() })
        assertEquals("MSFT", database.trade(mine).asset)
    }

    @Test
    fun aRestoreWipesAtOnceWhatTheBackupHoldsDeletedWithItsContent() {
        giveKeys()
        val gone = aBackupOfADeletedTradeWithItsContent()
        look()

        assertEquals(BackupStep.Restored, restore())

        // Without another start: the sweep is part of the restore.
        assertEquals("", database.trade(gone).asset)
    }

    @Test
    fun aSweepAfterARestoreThatTheStorageRefusesIsMendedAtTheNextStart() {
        giveKeys()
        val gone = aBackupOfADeletedTradeWithItsContent()
        // Only a change of a stored trade is refused, so the restore goes through and its sweep does not.
        database.sql("CREATE TRIGGER no_update BEFORE UPDATE ON trade BEGIN SELECT RAISE(ABORT, 'full'); END")
        look()

        assertEquals("the records are written by then", BackupStep.Restored, restore())
        assertEquals("MSFT", database.trade(gone).asset)

        database.sql("DROP TRIGGER no_update")
        services.start()
        eventually { database.trade(gone).asset == "" }
    }

    /** The document to restore holds one deleted trade, "MSFT", with its content, as only a backup made outside Trades does. Gives its ID. */
    private fun aBackupOfADeletedTradeWithItsContent(): String {
        val gone = TradeEntity(fieldsOf(TestIdSource.idNumber(501)).changed(deleted = true), 0, "MSFT", "USD", "", "", 1)
        writeBackup(crypto, TradesServices.APP_NAME, OtherContent(TradesBackupContent.DATA_VERSION, listOf(TradesBackupCodec.encode(gone))), clock, document)
        return gone.record.id
    }

    /** As with a full storage. The trades come first, so what is written of them must go again. */
    @Test
    fun aRestoreThatTheStorageRefusesChangesNothing() {
        giveKeys()
        other.add("AAPL", BOUGHT, SOLD)
        other.writeBackup(crypto, document)
        add("MSFT", BOUGHT)
        val before = database.everything()
        look()
        database.refuseWrites("fill")

        assertEquals(BackupStep.NoRoom, restore())
        assertEquals(before, database.everything())

        database.acceptWrites("fill")
        look()
        assertEquals(BackupStep.Restored, restore())
        assertEquals(before + other.database.everything(), database.everything())
    }

    @Test
    fun aFileThatTradesCannotReadIsRefusedBeforeTheQuestionAndChangesNothing() {
        giveKeys()
        add("MSFT", BOUGHT)
        val before = database.everything()
        val trade = TradesBackupCodec.encode(TradeEntity(fieldsOf(TestIdSource.idNumber(501)), 0, "AAPL", "USD", "", "", 1))
        val withAFile = OtherContent(1, listOf(trade), files = listOf(TestIdSource.idNumber(502) to ByteArray(3)))

        listOf(
            OtherContent(dataVersion = 2, listOf(trade)) to BackupStep.Refused(BackupAnswer.NewerVersion),
            OtherContent(dataVersion = 1, listOf(trade, otherRecord("note"))) to BackupStep.Unreadable,
            withAFile to BackupStep.Unreadable,
        ).forEach { (content, answer) ->
            writeBackup(crypto, TradesServices.APP_NAME, content, clock, document)
            assertEquals(answer, look())
            assertEquals(before, database.everything())
        }
    }

    @Test
    fun aStartEmptiesWhatAStoppedRestoreLeftAside() {
        val left = File(context.noBackupFilesDir, "shk-restore/half-a-backup")
        checkNotNull(left.parentFile).mkdirs()
        left.writeText("left when Trades was stopped")

        services.start()

        eventually { !left.exists() }
    }

    // The way on once the recovery key is there.

    @Test
    fun theFilePickerOpensOnlyOnceAPendingMoveOfTheFileKeysHasEnded() {
        crypto.files.wrap(TestIdSource.idNumber(1), crypto.files.newFileKey())
        giveKeys()
        assertTrue("the move is pending", crypto.setup.fileKeyMoveIsPending())

        work.hold()
        backup.goOn(RecoveryKeyNeed.BACKUP)
        assertNull("the file picker waits", backup.state.value.open)
        work.release()

        assertEquals(BackupOpen.NewDocument(NAME), backup.state.await { it.open != null }.open)
        assertFalse(crypto.setup.fileKeyMoveIsPending())
        assertEquals("the rows follow", RecoveryKeyLine.SET_UP, models.keys.state.value?.recoveryKey)
        backup.opened()
        assertEquals("and a backup can be made", BackupStep.Written(count = 0), write())
    }

    private companion object {
        /** The name that Trades suggests on the day of the tests. */
        const val NAME = "trades-2026-12-27.shkbackup"
    }
}

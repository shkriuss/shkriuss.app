package app.shkriuss.core.sync

import app.shkriuss.core.crypto.AppName
import app.shkriuss.core.crypto.RecoveryKey
import app.shkriuss.core.crypto.fixtures.SoftwareKeysApp
import app.shkriuss.core.testing.TestClock
import java.io.File
import java.nio.file.Files
import kotlin.random.Random
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.rules.TemporaryFolder

/**
 * What the tests of sync share: a server, a clock, one recovery key, and
 * devices that are closed at the end.
 */
abstract class SyncTest {
    @get:Rule
    val temporary = TemporaryFolder()

    val clock = TestClock()
    private val devices = mutableListOf<TestDevice>()

    /** The recovery key of the account. */
    val recoveryKey: RecoveryKey by lazy { SoftwareKeysApp(temporary.newFolder(), AppName.of("lists")).crypto.setup.createRecoveryKey() }

    private val accountKeyId by lazy {
        SoftwareKeysApp(temporary.newFolder(), LISTS).also { it.crypto.setup.storeDerivedKeys(recoveryKey) }.crypto.records.keyIds().current
    }

    private var currentServer: TestServer? = null

    /** The server that new devices join. */
    val server: TestServer get() = currentServer ?: newServer()

    private var servers = 0

    /** A new, empty server for the devices made from now on, with an ID and an epoch of its own. */
    fun newServer(): TestServer = TestServer(accountKeyId, Random(++servers)).also { currentServer = it }

    /**
     * A new device with Lists, sync on. Unless [join] is false, it has run
     * once, so its first comparison of everything is over and what it
     * writes from now on is "ordinary". With [appKeys] it syncs through
     * its app's own keyset ([TestDevice.appKeys]).
     */
    suspend fun device(
        name: String,
        dataVersion: Int = 1,
        wipes: Boolean = true,
        key: RecoveryKey = recoveryKey,
        on: Boolean = true,
        join: Boolean = true,
        seed: Int = devices.size + 1,
        databaseName: String? = null,
        appKeys: Boolean = false,
    ): TestDevice {
        val device = TestDevice(
            name,
            temporary.newFolder(name),
            key,
            server,
            clock,
            seed,
            dataVersion,
            wipes,
            databaseName = databaseName,
            appKeys = appKeys,
        )
        devices += device
        if (on) device.client.setOn(true)
        if (on && join) device.run()
        return device
    }

    /** While [block] runs, every look at the stored stream of [id] fails, and never says that it is not there, as when a read of the storage fails. */
    suspend fun TestDevice.whileItsStorageFails(id: String, block: suspend () -> Unit) {
        val stream = content.streamFile(id)
        val away = File(temporary.newFolder(), id)
        assertTrue(stream.renameTo(away))
        Files.createSymbolicLink(stream.toPath(), stream.toPath())
        block()
        assertTrue(stream.delete() && away.renameTo(stream))
    }

    /** The same phone after an update of Lists to [dataVersion]: its database, keys and files stay. */
    fun updated(device: TestDevice, dataVersion: Int): TestDevice {
        val next = TestDevice(device.name, temporary.root.resolve(device.name), recoveryKey, server, clock, 99, dataVersion, from = device)
        next.epoch = device.epoch
        return next
    }

    /**
     * The same phone after Android stopped the app and it started again:
     * its database is opened again from its file, with a new client, and
     * its keys and files stay. [device] must keep its database in a file.
     */
    fun reopened(device: TestDevice): TestDevice {
        checkNotNull(device.databaseName) { "Only a database in a file can be opened again" }
        device.close()
        val next = TestDevice(
            device.name,
            temporary.root.resolve(device.name),
            recoveryKey,
            device.server,
            clock,
            98,
            device.content.dataVersion,
            device.content.wipes,
            from = device,
            reopened = true,
        )
        next.epoch = device.epoch
        devices += next
        return next
    }

    @After
    fun closeDevices() {
        devices.forEach { it.close() }
    }
}

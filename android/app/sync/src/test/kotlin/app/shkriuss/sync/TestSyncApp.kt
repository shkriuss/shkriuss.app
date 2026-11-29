package app.shkriuss.sync

import app.shkriuss.core.crypto.AppName
import app.shkriuss.core.crypto.ShkCrypto
import app.shkriuss.core.crypto.fixtures.SoftwareKeysApp
import app.shkriuss.feature.sync.SyncScreenParts
import app.shkriuss.feature.sync.SyncServices
import java.io.File

/**
 * Sync's app class for the tests: the keys on the stand-in for the
 * Keystore (ADR 0029), since Robolectric has no Android Keystore, and a
 * server, data apps and a scheduler in memory ([TestSync]).
 */
class TestSyncApp : SyncApp() {
    override val crypto: ShkCrypto by lazy { SoftwareKeysApp(File(noBackupFilesDir, "shk-keys"), AppName.of("sync")).crypto }

    /** What the screens get, which a test sets up. */
    val test: TestSync by lazy { TestSync(this) }

    override val sync: SyncServices get() = test.services

    override val screenParts: SyncScreenParts get() = test.parts
}

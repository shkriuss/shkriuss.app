package app.shkriuss.feature.water

import android.net.Uri
import app.shkriuss.core.crypto.ShkCrypto
import app.shkriuss.core.data.IdSource
import app.shkriuss.core.testing.TestClock
import app.shkriuss.core.testing.writeBackup
import kotlinx.coroutines.runBlocking

/**
 * Writes a backup into the document [to], as another phone would that has
 * the keys of [crypto] and a database of its own, which [fill] writes. Its
 * records have other IDs than those of the test's phone.
 */
internal fun backupOfAnotherPhone(crypto: ShkCrypto, clock: TestClock, to: Uri, fill: suspend WaterRepository.() -> Unit) {
    val database = memoryDatabase()
    try {
        runBlocking { WaterRepository(database, clock, IdSource.RandomUuid).fill() }
        writeBackup(crypto, WaterServices.APP_NAME, WaterBackupContent(database, clock, IdSource.RandomUuid), clock, to)
    } finally {
        database.close()
    }
}

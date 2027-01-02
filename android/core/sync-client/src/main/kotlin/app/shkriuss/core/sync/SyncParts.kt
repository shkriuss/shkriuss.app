package app.shkriuss.core.sync

import android.content.Context
import android.database.SQLException
import androidx.room3.RoomDatabase
import app.shkriuss.core.crypto.RecordSealer
import app.shkriuss.core.data.Clock
import java.io.File
import java.time.ZoneId
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest

/**
 * Sync in one data app, built the same way in every app that syncs: the
 * [client], the answers to the Sync app on it ([courier]), and the section
 * "Sync" of Settings with the pokes on it ([section]). An app has one, as
 * it has one database.
 *
 * The state of sync is in the `sync_` tables of [database]. [content] is
 * what the app gives to sync and takes from it. [records] seals what syncs:
 * the record keys of the app's one `ShkCrypto`. [syncApp] is the Sync app
 * on this phone. [scope], [work], [clock] and [zone] are the app's own, as
 * [DataAppSync] takes them.
 */
class SyncParts(
    context: Context,
    database: RoomDatabase,
    content: SyncContent,
    records: RecordSealer,
    syncApp: SyncApp,
    scope: CoroutineScope,
    work: CoroutineContext,
    clock: Clock,
    zone: () -> ZoneId,
) {
    /** Sync's side in the app, which [courier] answers through. */
    val client: SyncClient = SyncClient(database, content, SyncKeys.ofSealer(records), clock, fetchFolder(context))

    /** The answers of the app's courier provider to the Sync app. */
    val courier: CourierAnswers = CourierAnswers(client)

    /** The section "Sync" of Settings, and the pokes. Only in an app that stores files its line can say that they wait for Wi-Fi. */
    val section: DataAppSync = DataAppSync(client, syncApp, scope, work, clock, zone, hasFiles = content.files !== NoSyncFiles)

    /**
     * Runs as long as the app lives, in an app that stores files: while
     * [fileKeysUsable] is true, it reads each stream here that is another
     * one than sync knows for its file, and [isWhole] says whether it is
     * whole ([SyncClient.lookAtStreams]), so that sync replaces only a
     * damaged one. It starts when the keys may be used again, and each time
     * sync asks, and stops when that ends. After a look that gave sync
     * something to do, a poke. What the database refuses is tried again
     * the next time.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    suspend fun keepLookingAtStreams(fileKeysUsable: Flow<Boolean>, isWhole: suspend (fileId: String) -> Boolean?) =
        fileKeysUsable.collectLatest { usable ->
            if (!usable) return@collectLatest
            client.streamsToLookAt.collect {
                try {
                    if (client.lookAtStreams(isWhole)) section.poke()
                } catch (_: SQLException) {
                    // Tried again the next time.
                }
            }
        }

    /**
     * Call in an app that stores files at the end of a restore, once its
     * streams have moved in and the app has swept: sync looks again at the
     * streams that did not fit, also at those that the restore brought,
     * which the app named in the restore's transaction
     * ([SyncClient.restoreBrings]). Then a poke, so the restored records
     * and files go. An app without files only pokes.
     */
    suspend fun afterRestore() {
        try {
            client.lookAgainAfterRestore()
        } catch (_: SQLException) {
            // The restore is done. Each stream still counts as one that does not fit, so the next look settles it.
        }
        section.poke()
    }

    companion object {
        /**
         * Where sync writes the bytes of a stream while it is fetched, until
         * it moves in: in the no-backup files folder, as sync's state, and
         * beside the app's own streams, so it moves in by a rename. An app
         * that stores no files fetches none, so it is never made there.
         */
        fun fetchFolder(context: Context): File = File(context.noBackupFilesDir, FETCH_FOLDER)

        private const val FETCH_FOLDER = "shk-sync-fetch"
    }
}

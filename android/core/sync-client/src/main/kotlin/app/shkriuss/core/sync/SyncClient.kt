package app.shkriuss.core.sync

import androidx.room3.RoomDatabase
import androidx.room3.withReadTransaction
import androidx.room3.withWriteTransaction
import app.shkriuss.core.crypto.BlobAnswer
import app.shkriuss.core.crypto.BlobException
import app.shkriuss.core.crypto.KeyId
import app.shkriuss.core.crypto.RecordKeyIds
import app.shkriuss.core.crypto.StreamHash
import app.shkriuss.core.data.Clock
import app.shkriuss.core.data.SyncTake
import app.shkriuss.core.data.timesAreWithinLimits
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.util.Collections
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * What the Sync app passes with every call of the courier interface: the
 * version it speaks, the server ID, the epoch, the device ID and the
 * server's current key ID (C), as it last learned them.
 */
class CourierCall(
    val version: Int,
    val serverId: SyncId,
    val epoch: SyncId,
    val deviceId: SyncId,
    val serverKeyId: KeyId,
) {
    override fun toString(): String = "CourierCall(version $version)"
}

/** Why a call was refused as a whole. Nothing was written. */
enum class Refusal {
    /** The call speaks a version of the courier interface this app does not know: "Update both apps". */
    UPDATE,

    /** Sync is off in this app on this phone. */
    OFF,

    /** The app's `record` keyset cannot be used now. The Sync app tries again later. */
    NOT_NOW,
}

/** Thrown by [SyncClient] when it refuses a call as a whole. */
class CourierRefused(val refusal: Refusal) : Exception("Refused: $refusal")

/**
 * What a data app knows of its sync on this phone, for its own **Sync**
 * row ([SyncClient.look]): whether sync is on, whether its keys can be used
 * now, why it stopped sending if it did (a newer record came, or the server
 * refused its key), whether the server syncs with another recovery key,
 * whether a comparison of everything runs, and whether it has records to
 * send. It holds no ID and no content.
 */
class SyncLook(
    val isOn: Boolean,
    val canSyncNow: Boolean,
    val stop: SendBlock?,
    val comparing: Boolean,
    val hasChanges: Boolean,
    /** True when the server syncs with another recovery key than this app's: no call of the Sync app named the app's current key. */
    val otherKey: Boolean = false,
    /**
     * Whether the app's last answer to the Sync app, `status` or `streams`,
     * had a stream to send or fetch. Null before the first such call since
     * the app started: it is kept in memory only.
     */
    val streamsToMove: Boolean? = null,
) {
    override fun toString(): String = "SyncLook(on $isOn, stop $stop)"
}

/** What `export` is asked for: ordinary changes or the records of a comparison, and the most it may give. */
class ExportRequest(val comparison: Boolean, val mostRecords: Int, val mostBytes: Int)

/** What `export` gives. */
sealed interface ExportResult {
    /** One batch, with the token that names it. */
    class Batch(val bytes: ByteArray, val token: Long) : ExportResult

    /** Nothing to send now. */
    data object NothingToSend : ExportResult
}

/** What `exported` did with the server's answer. */
enum class ExportedResult {
    /** The answer was taken. */
    TAKEN,

    /** The token is not the one of the last batch, or the answer is not the server's answer to it. Nothing changed. */
    IGNORED,
}

/** What `import` did with a page. */
sealed interface ImportResult {
    /** The page was taken: how many records were written, and the app's cursor now. */
    class Taken(val records: Int, val cursor: Long) : ImportResult

    /** The page did not check, and nothing was written. */
    data object Dropped : ImportResult
}

/** What `finishStream` found. */
enum class StreamFinish {
    /** The stream fits its length and hash, and is moved in. */
    STORED,

    /** It does not fit. Its bytes are deleted, and it is fetched again at most once a day. */
    WRONG,

    /** The app does not want this stream. Its bytes are deleted. */
    NOT_WANTED,
}

/**
 * Sync in one data app: everything the app does for the courier interface
 * (docs/architecture/sync-protocol.md, "The courier interface", "Sending
 * and fetching", "Conflict rules", "Files" and "A new recovery key"). The
 * app's content provider passes each call to the function of the same
 * name.
 *
 * Its state is in the `sync_` tables of [database], written in the same
 * transactions as the records. Every step is one transaction or can be
 * done twice, so a stop between any two steps loses nothing. It runs one
 * call at a time. It trusts nothing it is given: a page is checked as if
 * a hostile server had handed it over.
 *
 * [fetchFolder] is a folder of the app's own storage, never backed up,
 * where the streams that are being fetched wait until they are checked.
 */
class SyncClient(
    private val database: RoomDatabase,
    private val content: SyncContent,
    private val keys: SyncKeys,
    private val clock: Clock,
    private val fetchFolder: File,
    /** Opens the file that a fetched stream is written into, to add to it. Tests pass one that fails, as a full phone does. */
    private val openPart: (File) -> OutputStream = { FileOutputStream(it, true) },
) {
    private val oneAtATime = Mutex()

    /**
     * The files whose fetched bytes could not all be written since their
     * last `writeStream`, as when the phone is full. Kept in memory only:
     * if the app stops, the Sync app's own write fails too.
     */
    private val failedWrites: MutableSet<String> = Collections.synchronizedSet(mutableSetOf())

    /**
     * What the app last told the Sync app, in `status` or `streams`:
     * whether it has a stream to send or fetch. Kept in memory only, for the
     * line of the app's Sync section ([SyncLook.streamsToMove]).
     */
    @Volatile
    private var streamsToMove: Boolean? = null

    private val looksAskedFor = MutableStateFlow(0L)

    /**
     * Goes up each time sync finds a stream here that is not the one its
     * file's record names, or cannot tell, and each time sync is turned on.
     * An app with files calls [lookAtStreams] then, once it may use its
     * file keys. Kept in memory only: the app also looks each time it may
     * use them again.
     */
    val streamsToLookAt: StateFlow<Long> = looksAskedFor.asStateFlow()

    /** Whether sync is on in this app on this phone. */
    suspend fun isOn(): Boolean = oneAtATime.withLock {
        database.withReadTransaction { SyncStore(this).stored()?.isOn == true }
    }

    /**
     * Turns sync on or off in this app on this phone. On and off are state
     * of this phone, not a record. When it is first turned on, the first
     * call of the Sync app starts a comparison of everything.
     */
    suspend fun setOn(on: Boolean) = oneAtATime.withLock {
        database.withWriteTransaction {
            val store = SyncStore(this)
            store.save(store.state(content.dataVersion).copy(isOn = on))
        }
        if (on) looksAskedFor.update { it + 1 }
    }

    /**
     * Deletes the bytes of each fetch that stopped part way whose file is
     * deleted on this phone, or not here at all. The calls of the Sync app
     * do this too, but only while sync is on. So an app with files calls
     * this at its start: then the bytes of a file deleted while sync was
     * off, or with no Sync app, do not stay. The bytes of a file that is
     * not deleted stay, so that its fetch goes on where they end.
     */
    suspend fun dropFetchesOfDeleted() = oneAtATime.withLock {
        val parts = fetchFolder.listFiles() ?: return@withLock
        parts.forEach { part ->
            // Each part is named by its file's ID (partFile). Nothing else writes here, so a name that is no ID goes too.
            val id = runCatching { UUID.fromString(part.name).toString() }.getOrNull()?.takeIf { it == part.name }
            val record = id?.let { database.withReadTransaction { content.find(it) } }
            if (record == null || record.isDeleted || record.streamLength == null) part.delete()
        }
    }

    /**
     * Call in the transaction in which a restore takes its records, with the
     * live [fileIds] whose stream it moves in next: with files, an app must.
     * A stream that comes can be another one than sync knows, which may know
     * only the hash of the damaged one that was here before. So from now on
     * each counts as one that does not fit its hash, until sync or the app
     * has looked at it ([lookAgainAfterRestore], [lookAtStreams]). It is
     * written here, not after the streams moved, so that a stop of the app
     * in between loses nothing. It takes no lock of this class: a call that
     * holds it may be waiting for the transaction.
     */
    suspend fun restoreBrings(fileIds: Set<String>) = database.withWriteTransaction {
        val store = SyncStore(this)
        fileIds.forEach { id ->
            // One that sync never hashed is hashed when it is first sent.
            val stream = store.stream(id)?.takeIf { it.hash != null } ?: return@forEach
            store.putStream(stream.copy(here = false, doesNotFit = true, damaged = null, recordDeleted = false))
        }
    }

    /**
     * Call after a restore, once its streams have moved in ([restoreBrings]):
     * each stream that counts as one that does not fit its hash is hashed
     * again. One that fits is on this phone again. Its file would else wait
     * for a fetch, and if the server never got the stream, the file would
     * never be sent. One that does not fit waits until the app reads it
     * ([lookAtStreams]).
     */
    suspend fun lookAgainAfterRestore() = oneAtATime.withLock {
        var afterId = ""
        while (true) {
            val page = database.withReadTransaction { SyncStore(this).streamPage(afterId, STREAM_PAGE) }
            if (page.isEmpty()) break
            afterId = page.last().fileId
            page.filter { it.doesNotFit }.forEach { hashAgain(it.fileId) }
        }
    }

    /** Keeps what the stream of the live file [fileId] here shows now against the hash that sync knows of it ([compared]). */
    private suspend fun hashAgain(fileId: String) = database.withWriteTransaction {
        val store = SyncStore(this)
        val stream = store.stream(fileId)?.takeIf { it.hash != null } ?: return@withWriteTransaction
        if (content.find(fileId)?.takeUnless { it.isDeleted }?.streamLength != stream.length) return@withWriteTransaction
        store.keepLook(stream, compared(stream))
    }

    /**
     * Call while the app may use its file keys, when that begins and each
     * time [streamsToLookAt] goes up: with files, an app must, or a damaged
     * file here is never replaced, and one that sync cannot place is never
     * sent.
     *
     * A stream here can be another one than its file's record names. Then
     * one of the two is damaged, and a hash does not say which. Only the
     * file's key does. So sync keeps the stream here, and asks [isWhole],
     * which reads all of it with its key: true if it is whole, false if it
     * is damaged, and null if that cannot be told now. The answer counts
     * only if the stream is the same before and after it.
     *
     * - A whole one stays for good. Its own hash counts from now on, and it
     *   goes to the server. If the file's record with that hash wins over
     *   the same record with the other one, it goes too. If not, the other
     *   phones get it with the next change of the record: one that lost
     *   and went all the same would go back and forth for ever.
     * - A damaged one, found twice, may be replaced: the stream that the
     *   record names is fetched.
     *
     * Returns true if sync has something to do now.
     */
    suspend fun lookAtStreams(isWhole: suspend (fileId: String) -> Boolean?): Boolean {
        var found = false
        var afterId = ""
        while (true) {
            val page = oneAtATime.withLock {
                database.withReadTransaction {
                    val store = SyncStore(this)
                    if (store.stored()?.isOn == true) store.streamPage(afterId, STREAM_PAGE) else emptyList()
                }
            }
            if (page.isEmpty()) return found
            for (stream in page) {
                afterId = stream.fileId
                if (stream.waitsForALook && lookAt(stream.fileId, isWhole)) found = true
            }
        }
    }

    /** Looks at the one stream of the file [fileId], for [lookAtStreams]. The app reads it while no lock is held: that can take long. */
    private suspend fun lookAt(fileId: String, isWhole: suspend (fileId: String) -> Boolean?): Boolean {
        val before = oneAtATime.withLock { database.withWriteTransaction<String?> { SyncStore(this).hashOfOneToLookAt(fileId) } } ?: return false
        // A fault of the storage can pass: only what two reads find damaged is.
        val first = isWhole(fileId)
        val whole = (if (first == false) isWhole(fileId) else first) ?: return false
        return oneAtATime.withLock {
            database.withWriteTransaction {
                val store = SyncStore(this)
                if (store.hashOfOneToLookAt(fileId) != before) return@withWriteTransaction false
                val stream = checkNotNull(store.stream(fileId))
                if (whole) store.keepOwnStream(stream, before) else store.putStream(stream.copy(damaged = StreamState.markOf(before)))
                true
            }
        }
    }

    /**
     * What the app itself shows of sync in its **Sync** row: what it knows
     * on this phone, without a call of the Sync app. It reads only: unlike
     * [status], it takes no server ID, epoch or key ID, and starts nothing.
     * It writes nothing either, so a full disk cannot stop it. Where the
     * server's key ID leaves the app is known only in a call, so the Sync
     * app shows that.
     */
    suspend fun look(): SyncLook = oneAtATime.withLock {
        database.withReadTransaction {
            val store = SyncStore(this)
            val keys = keyIdsNow()
            // Before sync was first used there is no row: it is off.
            val state = store.stored() ?: return@withReadTransaction SyncLook(
                isOn = false,
                canSyncNow = keys != null,
                stop = null,
                comparing = false,
                hasChanges = false,
            )
            val on = state.isOn
            SyncLook(
                isOn = on,
                canSyncNow = keys != null,
                // A call of the Sync app came, and the app can use its keys, but no call named its current key: S is
                // set at the first call that does. So the server syncs with another recovery key than this app's.
                otherKey = on && keys != null && state.serverId != null && state.syncKeyId == null,
                stop = when (state.stopped) {
                    Stop.NONE -> null
                    Stop.NEWER -> SendBlock.UPDATE_THE_APP
                    Stop.NEEDS_NEW_KEY -> SendBlock.ENTER_THE_NEW_RECOVERY_KEY
                },
                comparing = on && state.comparison != Comparison.NONE,
                hasChanges = on && (
                    store.countSend(SendKind.ORDINARY) > 0 || store.countSend(SendKind.COMPARISON) > 0 ||
                        store.lastChangeNumber() > state.sendMark
                    ),
                streamsToMove = if (on) streamsToMove else false,
            )
        }
    }

    /** `status`: where the app stands. */
    suspend fun status(call: CourierCall): SyncStatus = oneAtATime.withLock {
        finishPending()
        database.withWriteTransaction {
            val store = SyncStore(this)
            val begun = store.begin(call)
            val state = begun.state
            val on = state.isOn
            val streamWork = if (on) store.streamWork(sends = begun.canSend) else StreamWorkFound.NONE
            // The line of the app's Sync section counts only files to send or fetch: deletions go on any network.
            streamsToMove = streamWork.moves
            SyncStatus(
                courierVersion = SyncFormat.COURIER_VERSION,
                dataVersion = content.dataVersion,
                isOn = on,
                canSyncNow = begun.keyIds != null,
                epoch = state.epoch?.let(SyncId::ofHex),
                cursor = state.cursor,
                known = state.known,
                keyId = begun.keyIds?.current,
                comparison = when (state.comparison) {
                    Comparison.NONE -> ComparisonState.NONE
                    Comparison.FETCHING -> ComparisonState.FETCHING
                    Comparison.SENDING -> ComparisonState.SENDING
                },
                hasOrdinaryChanges = on && (store.countSend(SendKind.ORDINARY) > 0 || store.lastChangeNumber() > state.sendMark),
                hasComparisonRecords = on && store.countSend(SendKind.COMPARISON) > 0,
                hasStreamsToMove = streamWork.any,
                wantsFetch = on && begun.keyState == KeyState.FOLLOW,
                sendBlock = sendBlock(state, begun.keyState),
                counts = SyncCounts(
                    anotherRecoveryKey = state.skippedAnotherKey,
                    damaged = state.skippedDamaged,
                    newer = state.skippedNewer,
                    notValid = state.skippedNotValid,
                    tooLarge = state.tooLarge,
                    refusedByTheServer = state.refused,
                    wrongStreams = state.wrongStreams,
                ),
            )
        }
    }

    /** `compare`: starts a comparison of everything. */
    suspend fun compare(call: CourierCall) = oneAtATime.withLock {
        database.withWriteTransaction {
            val store = SyncStore(this)
            val state = store.begin(call).state
            if (!state.isOn) throw CourierRefused(Refusal.OFF)
            // The user asks to try everything again: a stop after the server refused the app's key is lifted too.
            val again = if (state.stopped == Stop.NEEDS_NEW_KEY) state.copy(stopped = Stop.NONE, stoppedKeyId = null) else state
            store.save(store.startComparison(again, numbersMoved = false))
        }
    }

    /**
     * `export`: one batch of ordinary changes or of the records of a
     * comparison, at most [ExportRequest.mostRecords] records and, but for
     * one record alone, [ExportRequest.mostBytes] bytes of blobs. A new
     * export voids the token of the batch before.
     */
    suspend fun export(call: CourierCall, request: ExportRequest): ExportResult = oneAtATime.withLock {
        finishPending()
        database.withWriteTransaction {
            val store = SyncStore(this)
            val begun = store.begin(call)
            store.clearBatch()
            if (!begun.canSend) return@withWriteTransaction ExportResult.NothingToSend
            val kind = if (request.comparison) SendKind.COMPARISON else SendKind.ORDINARY
            val most = request.mostRecords.coerceIn(1, SyncFormat.MOST_RECORDS)
            var state = store.queueChanges(begun.state, kind, most)
            val built = store.buildBatch(state, kind, most, request.mostBytes.toLong(), KeyId(state.syncKeyId!!))
            state = built.state
            if (built.records.isEmpty()) {
                store.save(state)
                return@withWriteTransaction ExportResult.NothingToSend
            }
            val token = state.lastToken + 1
            built.records.forEachIndexed { index, record -> store.addBatch(index, record.id, record.deletedFile) }
            store.save(state.copy(lastToken = token))
            val bytes = BatchLayout.write(
                token = token,
                epoch = SyncId.ofHex(state.epoch!!)!!,
                cursor = state.cursor,
                known = state.known,
                comparison = request.comparison,
                records = built.records.map { BatchRecord(it.id, it.blob) },
            )
            ExportResult.Batch(bytes, token)
        }
    }

    /** `exported`: the server's answer to the batch that [token] names. */
    suspend fun exported(call: CourierCall, token: Long, answer: ByteArray): ExportedResult = oneAtATime.withLock {
        database.withWriteTransaction {
            val store = SyncStore(this)
            var state = store.begin(call).state
            if (!state.isOn || token != state.lastToken) return@withWriteTransaction ExportedResult.IGNORED
            val batch = store.batch()
            val sent = SendAnswer.read(answer, batch.size)
            // An answer that is not the server's answer to this batch changes nothing: the token stays good for the right one.
            if (batch.isEmpty() || sent == null || sent.epoch.hex != state.epoch) return@withWriteTransaction ExportedResult.IGNORED
            store.clearBatch()
            batch.zip(sent.outcomes).forEach { (entry, outcome) -> state = store.applyOutcome(state, entry, outcome, call.serverKeyId) }
            state = state.copy(
                known = maxOf(state.known, sent.headAfter),
                cursor = if (sent.headBefore == state.cursor) sent.headAfter else state.cursor,
            )
            store.save(store.endComparisonIfDone(state))
            ExportedResult.TAKEN
        }
    }

    /**
     * `import`: one page from the server. The page is checked first, then
     * every record goes through the reader's checks and the conflict rules,
     * and the cursor moves to its Through, all in one transaction.
     */
    suspend fun import(call: CourierCall, page: ByteArray): ImportResult = oneAtATime.withLock {
        finishPending()
        val result = database.withWriteTransaction {
            val store = SyncStore(this)
            val begun = store.begin(call)
            if (!begun.state.isOn) throw CourierRefused(Refusal.OFF)
            if (begun.keyIds == null) throw CourierRefused(Refusal.NOT_NOW)
            val read = Page.read(page)
            if (read == null || read.epoch.hex != begun.state.epoch || read.since != begun.state.cursor) {
                return@withWriteTransaction ImportResult.Dropped
            }
            var state = begun.state
            var taken = 0
            read.records.forEach { record ->
                val step = store.takeOne(state, begun, record)
                state = step.state
                if (step.taken) taken++
            }
            state = state.copy(cursor = read.through, known = maxOf(state.known, read.through))
            if (!read.more) {
                state = state.copy(afterImportDue = true)
                if (begun.keyState == KeyState.FOLLOW) {
                    // The last fetch before the new key ended: from now on the app syncs with it, seals its file keys
                    // again under it, and compares everything.
                    val switched = state.copy(syncKeyId = begun.keyIds.current.value, stopped = Stop.NONE, stoppedKeyId = null, sealFileKeys = true)
                    state = store.startComparison(switched, numbersMoved = false)
                } else if (state.comparison == Comparison.FETCHING) {
                    state = store.finishFetching(state)
                }
            }
            store.save(state)
            ImportResult.Taken(taken, state.cursor)
        }
        // The page is written: the app's state of this phone follows it now, not only after the last page.
        if (result is ImportResult.Taken) content.afterPage()
        finishPending()
        result
    }

    /**
     * What an import leaves to do once its transaction has ended, each
     * marked in the state of sync until it is done: the copies of streams
     * whose records came deleted, the new seal of the file keys after a
     * new recovery key, and the alarms after the last page. It runs at
     * the start of the next calls too, so that a stop after a commit only
     * makes a later call do it.
     */
    private suspend fun finishPending() {
        val (state, toRemove) = database.withWriteTransaction {
            val store = SyncStore(this)
            store.state(content.dataVersion) to store.streamsToRemove()
        }
        toRemove.forEach { stream ->
            // The app's own writes go on beside sync: a restore may have brought the record back since the commit.
            val stillDeleted = database.withWriteTransaction { content.find(stream.fileId)?.isDeleted != false }
            if (stillDeleted) {
                content.files.removeStream(stream.fileId)
                // A fetch that stopped part way leaves its bytes in the folder of fetches: they go too.
                partFile(stream.fileId).delete()
            }
            database.withWriteTransaction {
                val store = SyncStore(this)
                store.stream(stream.fileId)?.let { store.putStream(it.copy(toRemove = false, here = !stillDeleted && it.here, recordDeleted = stillDeleted)) }
            }
        }
        if (state.sealFileKeys) {
            content.files.sealFileKeysAgain()
            database.withWriteTransaction {
                val store = SyncStore(this)
                store.save(store.state(content.dataVersion).copy(sealFileKeys = false))
            }
        }
        if (state.afterImportDue) {
            content.afterImport()
            database.withWriteTransaction {
                val store = SyncStore(this)
                store.save(store.state(content.dataVersion).copy(afterImportDue = false))
            }
        }
    }

    /**
     * `streams`: writes the streams the app wants sent, fetched and
     * deleted into [into], in the layout of "What `streams` gives". The
     * hash of a stream to send is computed when it is first needed, and
     * kept. A stream goes up only while the app sends records: not while
     * the server names a key the app does not hold, for example.
     */
    suspend fun streams(call: CourierCall, into: OutputStream) = oneAtATime.withLock {
        finishPending()
        val begun = database.withWriteTransaction { SyncStore(this).begin(call) }
        val writer = StreamListWriter(into)
        if (!begun.state.isOn) return@withLock
        var afterId = ""
        var moves = false
        var count = 0
        listing@ while (true) {
            val page = database.withWriteTransaction {
                val store = SyncStore(this)
                store.streamPage(afterId, STREAM_PAGE).map { stream ->
                    val work = store.workFor(stream)
                    // workFor may have fitted the row to its record's length: a stream to move is listed as it is stored now.
                    val moves = work == StreamWork.SEND || work == StreamWork.FETCH
                    (if (moves) store.stream(stream.fileId) ?: stream else stream) to work
                }
            }
            if (page.isEmpty()) break
            for ((stream, work) in page) {
                afterId = stream.fileId
                // While the app sends no record, it sends no stream either. Fetches and deletions go on.
                val listedWork = if (work == StreamWork.SEND && !begun.canSend) null else work
                val entry = listed(stream, listedWork) ?: continue
                writer.write(entry)
                if (listedWork != StreamWork.DELETE) moves = true
                // The Sync app refuses a longer list as a whole. The rest are listed once these are done.
                if (++count == StreamListLayout.MOST_STREAMS) break@listing
            }
        }
        streamsToMove = moves
    }

    /** `readStream`: the stored stream of [fileId], or null if the app does not want it sent now, or cannot open it now. */
    suspend fun readStream(call: CourierCall, fileId: String): InputStream? = oneAtATime.withLock {
        val wanted = database.withWriteTransaction {
            val store = SyncStore(this)
            if (!store.begin(call).canSend) return@withWriteTransaction false
            store.stream(fileId)?.let { store.workFor(it) } == StreamWork.SEND
        }
        if (!wanted) return@withLock null
        try {
            content.files.openStream(fileId)
        } catch (_: IOException) {
            // Only this file waits. An error here would be no answer, and the Sync app would leave the whole app. It
            // now says that the stream does not fit, and [streamSent] looks for itself.
            null
        }
    }

    /**
     * `streamSent`: every chunk of the stream [fileId] with [hash] is on
     * the server, or, when [fits] is false, the stream on this phone did
     * not fit its hash, and nothing of it was sent. If the app finds the
     * same ([doesNotFitHere]), the stream waits until the app has read it
     * with its key ([lookAtStreams]).
     */
    suspend fun streamSent(call: CourierCall, fileId: String, hash: ByteArray, fits: Boolean) = oneAtATime.withLock {
        val named = Hex.of(hash)
        val file = database.withWriteTransaction<SyncRecord?> {
            val store = SyncStore(this)
            if (!store.begin(call).state.isOn) return@withWriteTransaction null
            val stream = store.stream(fileId)?.takeIf { it.hash == named } ?: return@withWriteTransaction null
            if (fits) store.putStream(stream.copy(onServer = true, here = true))
            content.find(fileId)
        }
        if (fits || file == null || !doesNotFitHere(file, named)) return@withLock
        database.withWriteTransaction {
            val store = SyncStore(this)
            store.stream(fileId)?.takeIf { it.hash == named }?.let { store.putStream(it.copy(onServer = false, here = false, doesNotFit = true, damaged = null)) }
        }
        looksAskedFor.update { it + 1 }
    }

    /**
     * True if the bytes of [file]'s stream on this phone, read again, do
     * not have the hash [hash]. The Sync app may say so of good bytes: it
     * got none while the file was removed, and **Undo** brought the file
     * back since, or one read of the storage failed. A row marked so would
     * wait for a fetch, and the file would never be sent. A file that is
     * deleted, or whose stream is not here or cannot be read now, proves
     * nothing: each look finds by itself what is here.
     */
    private fun doesNotFitHere(file: SyncRecord, hash: String): Boolean {
        val length = file.streamLength?.takeUnless { file.isDeleted } ?: return false
        if (!content.files.hasStream(file.id, length)) return false
        val found = hashHere(file.id)
        return found != null && found != hash
    }

    /**
     * `writeStream`: where the Sync app writes the rest of the stream
     * [fileId], from byte [bytesHere] on. Null if the app does not want it,
     * or if fewer bytes are here. The stream refuses any byte past the
     * length the file's record names.
     */
    suspend fun writeStream(call: CourierCall, fileId: String, bytesHere: Long): OutputStream? = oneAtATime.withLock {
        val stream = database.withWriteTransaction<StreamState?> {
            val store = SyncStore(this)
            if (!store.begin(call).state.isOn) return@withWriteTransaction null
            store.stream(fileId)?.takeIf { store.workFor(it) == StreamWork.FETCH }
        } ?: return@withLock null
        val part = partFile(fileId)
        if (bytesHere < 0 || bytesHere > stream.length || bytesHere > (if (part.exists()) part.length() else 0L)) return@withLock null
        fetchFolder.mkdirs()
        RandomAccessFile(part, "rw").use { it.setLength(bytesHere) }
        failedWrites -= fileId
        // A write into the file that fails is noted; one past the record's length is refused before it, and is not.
        BoundedOutputStream(FailureNoting(openPart(part)) { failedWrites += fileId }, stream.length - bytesHere)
    }

    /**
     * `finishStream`: checks the fetched stream [fileId] and moves it in if
     * it fits. Null, for no answer, if this app could not write every
     * byte it was given, as when the phone is full: the bytes that are
     * here stay, and the Sync app goes on where they end at a later run.
     * With sync off it is refused, and the bytes stay too.
     */
    suspend fun finishStream(call: CourierCall, fileId: String): StreamFinish? = oneAtATime.withLock {
        val stream = database.withWriteTransaction<StreamState?> {
            val store = SyncStore(this)
            if (!store.begin(call).state.isOn) throw CourierRefused(Refusal.OFF)
            store.stream(fileId)?.takeIf { store.workFor(it) == StreamWork.FETCH }
        }
        val part = partFile(fileId)
        if (stream == null) {
            failedWrites -= fileId
            part.delete()
            return@withLock StreamFinish.NOT_WANTED
        }
        if (failedWrites.remove(fileId)) return@withLock null
        // Its bytes went meanwhile, because the app stopped wanting it: nothing is checked, and nothing counts as wrong.
        if (!part.isFile) return@withLock StreamFinish.NOT_WANTED
        val fits = part.length() == stream.length && FileInputStream(part).use(::sha256) == stream.hash
        if (fits) {
            // The app's own writes go on beside sync: the record may have been deleted since the check above.
            val stillWanted = database.withWriteTransaction { content.find(fileId)?.let { !it.isDeleted && it.streamLength != null } == true }
            if (!stillWanted) {
                part.delete()
                return@withLock StreamFinish.NOT_WANTED
            }
            // The app moves it in only if the record is still live under its own lock. Else the bytes are gone, and the
            // stream is not here: it is fetched again if the record comes back. It replaces no bytes of the right length
            // but those it found damaged itself: others may have come since, as from a restore.
            val movedIn = if (stream.damaged == null) {
                content.files.moveStreamIn(fileId, part)
            } else {
                content.files.replaceStream(fileId, part) { hashHere(fileId)?.let(StreamState::markOf) == stream.damaged }
            }
            if (!movedIn) {
                hashAgain(fileId)
                return@withLock StreamFinish.NOT_WANTED
            }
        } else {
            part.delete()
        }
        database.withWriteTransaction {
            val store = SyncStore(this)
            val now = store.stream(fileId) ?: return@withWriteTransaction
            if (fits) {
                store.putStream(now.copy(onServer = true, here = true, doesNotFit = false, damaged = null, wrongAt = null))
            } else {
                store.putStream(now.copy(wrongAt = clock.nowMillis()))
                val state = store.state(content.dataVersion)
                store.save(state.copy(wrongStreams = state.wrongStreams + 1))
            }
        }
        if (fits) StreamFinish.STORED else StreamFinish.WRONG
    }

    /** `streamDeleted`: the server answered the deletion of the chunks of [fileId]. */
    suspend fun streamDeleted(call: CourierCall, fileId: String) = oneAtATime.withLock {
        database.withWriteTransaction {
            val store = SyncStore(this)
            if (!store.begin(call).state.isOn) return@withWriteTransaction
            val stream = store.stream(fileId) ?: return@withWriteTransaction
            // The row stays, with the stream's hash, for a record that is brought back later.
            val record = content.find(fileId)
            if (record == null) {
                store.removeStream(fileId)
            } else {
                store.putStream(stream.copy(onServer = false, toDelete = false, deletedNumber = null))
            }
        }
    }

    // The steps of the calls. Each runs inside the transaction of its call.

    /** Where the key IDs P, S and C leave the app (docs/architecture/sync-protocol.md, "In every data app, on every device"). */
    private enum class KeyState {
        /** The app has no `record` keyset it can use now. */
        NO_KEYS,

        /** P, S and C are the same. The app sends. */
        SAME,

        /** P is a new key and C is P: one last fetch, then the app syncs with P. */
        FOLLOW,

        /** P is a new key and C is still S: the server has not taken it yet. */
        WAIT,

        /** C is a key the app does not hold. */
        NOT_HELD,

        /** C is an older key that the app holds. */
        OLDER,
    }

    /** What a call starts from: the state of sync, the key IDs of the app, where they leave it, and C. */
    private class Begun(val state: SyncState, val keyIds: RecordKeyIds?, val keyState: KeyState, val serverKeyId: KeyId) {
        /** An app sends only while sync is on, P, S and C are the same, and nothing stopped it. */
        val canSend: Boolean get() = state.isOn && keyState == KeyState.SAME && state.stopped == Stop.NONE
    }

    /**
     * Reads the state of sync, and brings it up to date with the call: a
     * version of the courier interface this app does not know is refused;
     * an update of the app looks again at what was skipped as newer;
     * another server ID, epoch or device ID starts a comparison of
     * everything; S is set the first time the app can sync.
     */
    private suspend fun SyncStore.begin(call: CourierCall): Begun {
        if (call.version != SyncFormat.COURIER_VERSION) throw CourierRefused(Refusal.UPDATE)
        var state = state(content.dataVersion)
        val keyIds = keyIdsNow()
        if (!state.isOn) return Begun(state, keyIds, keyStateOf(state, keyIds, call), call.serverKeyId)
        if (content.dataVersion > state.dataVersion || SyncFormat.PLAINTEXT_VERSION > state.plaintextVersion) {
            // The app was updated: what was skipped as newer may open now.
            val back = state.skippedFrom?.let { minOf(state.cursor, it - 1) } ?: state.cursor
            state = state.copy(
                countedThrough = maxOf(state.countedThrough, state.cursor),
                dataVersion = maxOf(state.dataVersion, content.dataVersion),
                plaintextVersion = maxOf(state.plaintextVersion, SyncFormat.PLAINTEXT_VERSION),
                stopped = if (state.stopped == Stop.NEWER) Stop.NONE else state.stopped,
                cursor = back,
                skippedFrom = null,
                skippedNewer = 0,
            )
        }
        if (state.serverId != call.serverId.hex || state.epoch != call.epoch.hex || state.deviceId != call.deviceId.hex) {
            // Another server, another life of its database, or another device: a refusal of the app's key belonged to
            // the one before.
            val stopped = if (state.stopped == Stop.NEEDS_NEW_KEY) Stop.NONE else state.stopped
            val moved = state.copy(
                serverId = call.serverId.hex,
                epoch = call.epoch.hex,
                deviceId = call.deviceId.hex,
                stopped = stopped,
                stoppedKeyId = if (stopped == Stop.NONE) null else state.stoppedKeyId,
            )
            // The numbers of deleted files' records mean nothing on another server or epoch. On the same server and
            // epoch, with only another device ID, they are still the server's numbers.
            val numbersMoved = state.serverId != call.serverId.hex || state.epoch != call.epoch.hex
            state = startComparison(moved, numbersMoved = numbersMoved)
        }
        if (keyIds != null && state.syncKeyId == null && call.serverKeyId == keyIds.current) {
            // The first time the app can sync: it syncs with its current key. What it skipped before is fetched again.
            state = state.copy(syncKeyId = keyIds.current.value)
            if (state.skippedFrom != null) state = startComparison(state, numbersMoved = false)
        }
        if (state.stopped == Stop.NEEDS_NEW_KEY && state.stoppedKeyId != call.serverKeyId.value) {
            // The server refused the app's key while the Sync app named another key of the server's. It names
            // another now: the key state below decides again.
            state = state.copy(stopped = Stop.NONE, stoppedKeyId = null)
        }
        state = endComparisonIfDone(state)
        save(state)
        return Begun(state, keyIds, keyStateOf(state, keyIds, call), call.serverKeyId)
    }

    private fun keyIdsNow(): RecordKeyIds? = try {
        keys.keyIds()
    } catch (_: BlobException) {
        null
    }

    private fun keyStateOf(state: SyncState, keyIds: RecordKeyIds?, call: CourierCall): KeyState {
        if (keyIds == null) return KeyState.NO_KEYS
        val p = keyIds.current
        val s = state.syncKeyId?.let(::KeyId)
        val c = call.serverKeyId
        return when {
            c !in keyIds.all -> KeyState.NOT_HELD
            p == s && s == c -> KeyState.SAME
            s != null && p != s && c == p -> KeyState.FOLLOW
            s != null && p != s && c == s -> KeyState.WAIT
            else -> KeyState.OLDER
        }
    }

    private fun sendBlock(state: SyncState, keyState: KeyState): SendBlock = when {
        state.stopped == Stop.NEWER -> SendBlock.UPDATE_THE_APP
        keyState == KeyState.NOT_HELD || state.stopped == Stop.NEEDS_NEW_KEY -> SendBlock.ENTER_THE_NEW_RECOVERY_KEY
        keyState == KeyState.WAIT -> SendBlock.WAITS_FOR_THE_SERVER
        keyState == KeyState.OLDER -> SendBlock.SERVER_NAMES_AN_OLDER_KEY
        else -> SendBlock.NONE
    }

    /**
     * Starts a comparison of everything: the cursor and Known are 0, no ID
     * is seen yet, and no stream is known to be on the server. Every
     * record stored now is looked at by the comparison, so the send mark
     * moves past them. Local changes made from now on are "ordinary".
     * After another server or epoch, [numbersMoved], the numbers of
     * deleted files mean nothing there, and are forgotten too. A deletion
     * of chunks that was due stays due: it waits for the number that the
     * comparison finds or gets for the deleted record.
     */
    private suspend fun SyncStore.startComparison(state: SyncState, numbersMoved: Boolean): SyncState {
        val mark = maxOf(state.sendMark, lastChangeNumber())
        clearSeen()
        unsendAll(SendKind.COMPARISON)
        clearBatch()
        forgetStreamsOnServer()
        dropTakenUpTo(mark)
        if (numbersMoved) forgetDeletedNumbers()
        return state.copy(
            cursor = 0,
            known = 0,
            countedThrough = 0,
            sendMark = mark,
            comparison = Comparison.FETCHING,
            skippedFrom = null,
            skippedAnotherKey = 0,
            skippedDamaged = 0,
            skippedNewer = 0,
            skippedNotValid = 0,
        )
    }

    /** The page that says that no more wait ends the fetching: every stored record that was not seen goes out. */
    private suspend fun SyncStore.finishFetching(state: SyncState): SyncState {
        var after = 0L
        do {
            val changes = content.changesSince(after, CHANGE_PAGE)
            changes.forEach { change ->
                if (!isSeen(change.id)) sendComparison(change.id, change.changeNumber)
                after = change.changeNumber
            }
        } while (changes.size == CHANGE_PAGE)
        clearSeen()
        return endComparisonIfDone(state.copy(comparison = Comparison.SENDING))
    }

    private suspend fun SyncStore.endComparisonIfDone(state: SyncState): SyncState =
        if (state.comparison == Comparison.SENDING && countSend(SendKind.COMPARISON) == 0L) state.copy(comparison = Comparison.NONE) else state

    /**
     * Step 1 of `export`: every change above the send mark that did not
     * come from sync goes into **To send** as "ordinary", until there are
     * enough for a batch or no change is left.
     */
    private suspend fun SyncStore.queueChanges(state: SyncState, kind: SendKind, most: Int): SyncState {
        var mark = state.sendMark
        do {
            val changes = content.changesSince(mark, CHANGE_PAGE)
            changes.forEach { change ->
                if (takenNumber(change.id) != change.changeNumber) sendOrdinary(change.id, change.changeNumber)
                mark = change.changeNumber
            }
            val enough = kind == SendKind.ORDINARY && countSend(SendKind.ORDINARY) >= most
        } while (changes.size == CHANGE_PAGE && !enough)
        dropTakenUpTo(mark)
        return state.copy(sendMark = mark)
    }

    /** One record that goes into a batch. */
    private class Built(val id: String, val blob: ByteArray, val deletedFile: Boolean)

    private class BuiltBatch(val records: List<Built>, val state: SyncState)

    /** Steps 3 to 5 of `export`: the batch from **To send**, without the records that are held back or too large. */
    private suspend fun SyncStore.buildBatch(start: SyncState, kind: SendKind, most: Int, mostBytes: Long, syncKeyId: KeyId): BuiltBatch {
        var state = start
        val records = mutableListOf<Built>()
        var bytes = 0L
        var afterPosition = Long.MIN_VALUE
        var afterId = ""
        while (records.size < most) {
            val page = sendPage(kind, afterPosition, afterId, SEND_PAGE)
            if (page.isEmpty()) break
            for ((id, position) in page) {
                afterPosition = position
                afterId = id
                val record = content.find(id)
                if (record == null) {
                    unsend(id)
                    continue
                }
                val length = record.streamLength
                if (record.isDeleted && length != null && storedStreamHash(record) == null) {
                    // Its stream may be here, and cannot be read now: the record waits.
                    if (content.files.mayHaveStream(id, length)) continue
                    // A deleted file's record whose stream is on no phone and whose hash nobody told this one cannot be
                    // sealed. No device needs it until one sends a version of it, and then the hash comes with that
                    // version and the record goes into To send again.
                    unsend(id)
                    continue
                }
                val stream = sendableStream(record, syncKeyId) ?: continue
                val plaintext = SealedPlaintext.encode(content.dataVersion, record.entry, stream.part)
                val size = plaintext.size.toLong() + SyncFormat.SEALED_OVERHEAD
                if (size > SyncFormat.LARGEST_SEALED) {
                    unsend(id)
                    state = state.copy(tooLarge = state.tooLarge + 1)
                    continue
                }
                if (records.isNotEmpty() && bytes + size > mostBytes) return BuiltBatch(records, state)
                records += Built(id, seal(id, plaintext), record.isFile && record.isDeleted)
                bytes += size
                if (records.size >= most) break
            }
        }
        return BuiltBatch(records, state)
    }

    /** A record that may go, with its stream part. */
    private class Sendable(val part: StreamPart?)

    /**
     * Step 4 of `export`: null if [record] is held back, else what its
     * plaintext needs. Held back are a deleted record that is not wiped
     * yet in an app that wipes, every file's record while a file key is
     * sealed by a key that exists only on this phone, a file's record
     * whose wrapped key does not name [syncKeyId], and the record of a
     * file that is not deleted whose stream the server is not known to
     * have. The stream of a file's record is
     * listed from the first look on, so that it can go up while the
     * record waits for another reason.
     */
    private suspend fun SyncStore.sendableStream(record: SyncRecord, syncKeyId: KeyId): Sendable? {
        if (content.wipes && record.isDeleted && !record.wiped) return null
        val part = record.streamLength?.let { length ->
            // A deleted file needs no stream on the server, only the hash that its plaintext names.
            if (record.isDeleted) return@let StreamPart(length, storedStreamHash(record) ?: return null)
            val row = rowOfLive(record)
            if (row == null) {
                putStream(StreamState.of(record.id, length, here = content.files.hasStream(record.id, length)))
                return null
            }
            val hash = row.hash?.let(Hex::parse)
            if (!row.onServer || hash == null) return null
            StreamPart(length, hash)
        }
        if (record.isFile && content.files.fileKeysOnlyOnThisPhone()) return null
        if (record.wrappedKeyId != null && record.wrappedKeyId != syncKeyId) return null
        return Sendable(part)
    }

    private fun seal(id: String, plaintext: ByteArray): ByteArray = try {
        keys.seal(id, plaintext)
    } catch (_: BlobException) {
        throw CourierRefused(Refusal.NOT_NOW)
    }

    /** One result of the server's answer to a batch ("`exported`", points 1 to 5). */
    private suspend fun SyncStore.applyOutcome(state: SyncState, entry: BatchEntry, outcome: SendOutcome, serverKeyId: KeyId): SyncState {
        val id = entry.recordId
        when (outcome.result) {
            SendResult.STORED, SendResult.STORED_SEND_STREAM_AGAIN -> {
                unsend(id)
                val stream = stream(id)
                if (entry.deletedFile) {
                    putChunksToDelete(id, outcome.number)
                } else if (outcome.result == SendResult.STORED_SEND_STREAM_AGAIN && stream != null) {
                    putStream(stream.copy(onServer = false))
                }
            }
            SendResult.CHANGED_AFTER_CURSOR -> stream(id)?.let { putStream(it.copy(onServer = false)) }
            SendResult.ANOTHER_KEY_ID -> return state.copy(stopped = Stop.NEEDS_NEW_KEY, stoppedKeyId = serverKeyId.value)
            SendResult.NOT_A_SEALED_RECORD -> {
                unsend(id)
                return state.copy(refused = state.refused + 1)
            }
            SendResult.CHUNKS_BEING_DELETED -> Unit
        }
        return state
    }

    private class Step(val state: SyncState, val taken: Boolean)

    /** One record of a page: "What a reader checks", then the conflict rules. */
    private suspend fun SyncStore.takeOne(state: SyncState, begun: Begun, came: PageRecord): Step {
        val keyIds = begun.keyIds!!
        val syncKeyId = state.syncKeyId?.let(::KeyId)
        val named = keyIdOf(came.blob)
        val allowed = named == syncKeyId || (begun.keyState == KeyState.FOLLOW && named == keyIds.current)
        val syncsWithServersKey = syncKeyId != null && syncKeyId == begun.serverKeyId
        if (named != null && !allowed) return Step(anotherKey(state, came, syncsWithServersKey), false)
        val plaintext = try {
            keys.open(came.id, came.blob)
        } catch (refused: BlobException) {
            return when (refused.answer) {
                BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW -> throw CourierRefused(Refusal.NOT_NOW)
                BlobAnswer.NEEDS_ANOTHER_RECOVERY_KEY -> Step(anotherKey(state, came, syncsWithServersKey), false)
                // Every other blob that does not open is damaged (point 3). That holds also for a blob whose own
                // header names a newer version: the header is read before Tink checks anything, so a server can
                // change it. Only the version inside the plaintext says "newer" (point 4).
                else -> Step(damaged(state, came), false)
            }
        }
        // A version of the record opened: a later damaged one is answered again, whatever the checks below find.
        removeDamaged(came.id)
        val whole = when (val decoded = SealedPlaintext.decode(plaintext, content.dataVersion)) {
            SealedPlaintext.Decoded.Newer -> return Step(newer(state, came), false)
            SealedPlaintext.Decoded.NotValid -> return Step(notValid(state, came), false)
            is SealedPlaintext.Decoded.Whole -> decoded
        }
        val fields = whole.entry.fields
        if (fields.id != came.id || !fields.timesAreWithinLimits) return Step(notValid(state, came), false)
        val record = content.read(whole.dataVersion, whole.entry) ?: return Step(notValid(state, came), false)
        val stream = whole.stream
        val streamFits = if (stream == null) record.streamLength == null else record.streamLength == stream.length
        if (record.entry.fields != fields || !streamFits) return Step(notValid(state, came), false)

        val stored = content.find(came.id)
        val storedHash = stored?.let { storedStreamHash(it, stream) }
        // Conflict rules, point 14: this phone's live version of a file whose stream it does not have can never go, as
        // the deletion may have deleted the stream from the server and from every phone. That version gives way.
        val unsendable = stored?.takeIf { record.isFile && record.isDeleted && it.isFile && !it.isDeleted && !holdsStream(it) }
        val taken = content.take(record, { kept -> kept.changeNumber == unsendable?.changeNumber }) { kept, arrived ->
            SyncOrder.tie(
                stored = kept,
                came = arrived,
                syncKeyId = syncKeyId,
                storedPlaintext = plaintextOf(kept, storedHash),
                camePlaintext = plaintextOf(arrived, stream?.hash),
            )
        }
        val fetching = state.comparison == Comparison.FETCHING
        // Conflict rules, point 8: after a tie with a record sealed in a lower data version, the winner goes out
        // sealed in this app's own version.
        val tieWithOlder = whole.dataVersion < content.dataVersion && stored?.entry?.fields?.updatedAt == fields.updatedAt
        // The stored version stays. Its stream's row may be one of the time when the file was deleted.
        if (taken.answer != SyncTake.TAKEN && stored?.isDeleted == false) rowOfLive(stored)
        when (taken.answer) {
            SyncTake.TAKEN -> {
                if (tieWithOlder) {
                    sendOrdinary(came.id, taken.changeNumber)
                } else {
                    putTaken(came.id, taken.changeNumber)
                    unsend(came.id)
                }
                if (fetching) addSeen(came.id)
                tookFile(record, stream, fetching)
            }
            SyncTake.SAME -> {
                // This phone's own version of a file, stored by the server, whose answer did not come back (`exported`).
                val ownFile = record.isFile && isQueued(came.id)
                unsend(came.id)
                if (ownFile && record.isDeleted) {
                    // A deletion: the page names the number it was stored under, so the chunks are deleted as after
                    // the answer.
                    putChunksToDelete(came.id, came.number)
                } else if (ownFile) {
                    // A live file: the answer may have been `04`, so its stream counts as not known to be on the
                    // server, as after that answer. The Sync app sends the chunks that the server lacks. A stream that
                    // is not here, this phone cannot send: it still counts as on the server ("Sending a file", point 7).
                    stream(came.id)?.takeIf { isHere(it) }?.let { putStream(it.copy(onServer = false)) }
                } else if (record.isFile && record.isDeleted) {
                    // This phone's own deletion, whose number a new epoch or server made the app forget: the server's
                    // copy is that deletion, so the page names its number, and the chunks go.
                    stream(came.id)?.takeIf { it.toDelete && it.deletedNumber == null }?.let { putStream(it.copy(deletedNumber = came.number)) }
                }
                if (fetching) addSeen(came.id)
                // A file this phone had before sync was on, for example from a backup, gets its stream listed: it may
                // be missing here, or on the server.
                if (record.isFile && stream != null) keepHash(came.id, stream)
                if (record.isFile && !record.isDeleted) countOnServerIfNotHere(came.id)
            }
            SyncTake.STORED_WINS -> {
                sendOrdinary(came.id, taken.changeNumber)
                // A deleted version came and lost: it may have deleted the stream. The stored version, whose stream is on
                // this phone, or one that Undo brings back after a deleted stored one, goes only once the stream is known
                // to be on the server again.
                if (record.isDeleted && stored != null && stored.isFile) {
                    stream(came.id)?.let { putStream(it.copy(onServer = false)) }
                }
                // The stored version goes out, and its plaintext names its stream's hash.
                if (stream != null && stored?.streamLength != null) keepHash(came.id, stream)
                // Only over a live version: one that won over a deleted one waits for its stream, which the deletion
                // may have deleted from the server and from every phone ("Sending a file", point 7).
                if (!record.isDeleted && stored != null && stored.isFile && !stored.isDeleted) countOnServerIfNotHere(came.id)
            }
        }
        return Step(state, taken.answer == SyncTake.TAKEN)
    }

    /**
     * This phone's deletion of the file [fileId] is on the server, stored
     * under [number]: its chunks are to be deleted there. From now on they
     * may be gone, so a version of the file that a restore brings back
     * goes only once its stream is known to be there again ("Sending a
     * file", point 6).
     */
    private suspend fun SyncStore.putChunksToDelete(fileId: String, number: Long) {
        val known = stream(fileId) ?: StreamState.of(fileId, 0, here = false)
        putStream(known.copy(onServer = false, toDelete = true, deletedNumber = number))
    }

    /**
     * The row of the stream of [file], a record that is not deleted, as a
     * look at it finds it now ([lookedAt]), or null if there is none.
     */
    private suspend fun SyncStore.rowOfLive(file: SyncRecord): StreamState? {
        val length = file.streamLength ?: return null
        return stream(file.id)?.let { lookedAt(it, length) }
    }

    /**
     * [stream], the row of a live record whose stream has [length] bytes,
     * as this phone finds it now, and stored. A restore may have brought
     * the file back since the row was written, perhaps without its bytes.
     * So the row first gets the length that the record names ([fitted]),
     * which starts it again, and then says that the record is live, and
     * whether the stream is here. A row that still says "deleted", or
     * "here, and on the server", is left out of every later look.
     */
    private suspend fun SyncStore.lookedAt(stream: StreamState, length: Long): StreamState {
        val row = fitted(stream, length)
        val now = row.copy(here = isHere(row), recordDeleted = false)
        if (now != row) putStream(now)
        return now
    }

    /**
     * Keeps the hash that came with [part] if this phone does not know the
     * hash of the stream of [fileId]: a file's stream is the same in every
     * version of its record. The stream here may still be another one, as
     * when either of the two is damaged.
     */
    private suspend fun SyncStore.keepHash(fileId: String, part: StreamPart) {
        val known = stream(fileId) ?: StreamState.of(fileId, part.length, here = false)
        if (known.hash == null) putStream(compared(known.copy(hash = Hex.of(part.hash))))
    }

    /**
     * [stream], whose hash is known, as the bytes here show it: they are the
     * ones that the hash names, or others. Others, and bytes that cannot be
     * read now, count as ones that do not fit, and wait until the app has
     * read them with the file's key ([lookAtStreams]), unless it found just
     * these damaged before. Bytes that cannot be read now may be others
     * than those, as after a restore. A stream that is certainly not here
     * is only missing: it is fetched. While a restore moves a stream in,
     * the bytes here tell nothing: others are about to take their place
     * ([restoreBrings]).
     */
    private fun compared(stream: StreamState): StreamState {
        if (content.files.isMovingIn(stream.fileId)) return stream.copy(here = false, doesNotFit = true, damaged = null)
        if (!content.files.mayHaveStream(stream.fileId, stream.length)) return stream.copy(here = false, doesNotFit = false, damaged = null)
        val found = if (content.files.hasStream(stream.fileId, stream.length)) hashHere(stream.fileId) else null
        if (found != null && found == stream.hash) return stream.copy(here = true, doesNotFit = false, damaged = null, wrongAt = null)
        val damaged = stream.damaged?.takeIf { found != null && it == StreamState.markOf(found) }
        if (damaged == null) looksAskedFor.update { it + 1 }
        return stream.copy(here = false, doesNotFit = true, damaged = damaged)
    }

    /** Stores [now] in the place of [before], the row of the same stream, if a look changed it. */
    private suspend fun SyncStore.keepLook(before: StreamState, now: StreamState) {
        if (now != before) putStream(now)
    }

    /** The hash of the bytes stored for the file [fileId], or null if they cannot be read now. */
    private fun hashHere(fileId: String): String? = try {
        content.files.openStream(fileId).use(::sha256)
    } catch (_: IOException) {
        null
    }

    /**
     * The hash of the stream here of the live file [fileId], if only the
     * app can tell whether it is whole ([lookAtStreams]). Null if nothing
     * is to be told, or not now: also while a restore moves a stream in.
     * If the bytes fit by now, the row says so.
     */
    private suspend fun SyncStore.hashOfOneToLookAt(fileId: String): String? {
        val stream = stream(fileId)?.takeIf { it.waitsForALook } ?: return null
        if (content.find(fileId)?.takeUnless { it.isDeleted }?.streamLength != stream.length) return null
        if (content.files.isMovingIn(fileId) || !content.files.hasStream(fileId, stream.length)) return null
        val found = hashHere(fileId) ?: return null
        if (found != stream.hash) return found
        putStream(stream.copy(here = true, doesNotFit = false, wrongAt = null))
        return null
    }

    /**
     * The app found the stream of [stream]'s file here whole, and its hash
     * is [hash]: it stays, under its own hash, and goes to the server. The
     * file's record goes too if it wins with that hash over the same record
     * with the one that sync knew. Each phone follows the same order
     * ([SyncOrder]), so of two whole streams the same one wins everywhere,
     * and a phone answers another one's record at most once.
     */
    private suspend fun SyncStore.keepOwnStream(stream: StreamState, hash: String) {
        // The bytes of a fetch of the other stream that stopped part way.
        partFile(stream.fileId).delete()
        putStream(stream.copy(hash = hash, onServer = false, here = true, doesNotFit = false, damaged = null, wrongAt = null))
        val record = content.find(stream.fileId) ?: return
        val withOther = plaintextOf(record, stream.hash?.let(Hex::parse))
        val withOwn = plaintextOf(record, Hex.parse(hash))
        if (SyncOrder.tie(record, record, state(content.dataVersion).syncKeyId?.let(::KeyId), withOther, withOwn) > 0) sendOrdinary(record.id, record.changeNumber)
    }

    /** True if the stream of [stream]'s file is on this phone and fits its record: only such a stream can this phone send. */
    private fun isHere(stream: StreamState): Boolean = !stream.doesNotFit && content.files.hasStream(stream.fileId, stream.length)

    /**
     * True unless it is certain that this phone can never send the live
     * version [file] of a file's record, as its stream is not here, or as
     * the app read the one here and found it damaged. A version that does
     * not hold its stream gives way to a deletion, which removes the bytes
     * here. So when the row says that the bytes do not fit, this phone
     * hashes them again. If they do fit, the row says so from now on, and
     * the stream goes to the server again. Bytes that cannot be looked at or
     * read now are kept, and so are those that the app has not read with
     * their key yet ([lookAtStreams]), and those that a restore moves in
     * now, in the place of those the row is about.
     */
    private suspend fun SyncStore.holdsStream(file: SyncRecord): Boolean {
        val length = file.streamLength ?: return true
        if (!content.files.mayHaveStream(file.id, length)) return false
        val stream = stream(file.id)?.takeIf { it.doesNotFit } ?: return true
        if (content.files.isMovingIn(file.id) && content.files.hasStream(file.id, length)) return true
        val now = compared(stream)
        keepLook(stream, now)
        return now.damaged == null
    }

    /**
     * The stream of a live file's record that the server has, and that is
     * not on this phone, counts as on the server: this phone cannot send
     * it, and its own later versions of the record go only while their
     * stream counts as on the server. So a comparison, which forgot every
     * stream, does not hold them back ("Sending a file", point 7). The row
     * no longer says that it is here: one that is missing since the last
     * look would else never be fetched, as no look sees a stream that is
     * both here and on the server. One that a restore moves in now is here
     * soon, and this phone may have to send it: nothing changes for it.
     */
    private suspend fun SyncStore.countOnServerIfNotHere(fileId: String) {
        if (content.files.isMovingIn(fileId)) return
        val before = stream(fileId)?.takeUnless { it.onServer } ?: return
        // A row that says that the bytes do not fit can be older than the bytes, as when the app stopped after a restore.
        val now = if (before.doesNotFit) compared(before) else before
        keepLook(before, now)
        if (!isHere(now)) putStream(now.copy(onServer = true, here = false))
    }

    /**
     * What sync keeps of a file's record that it took. A deleted record
     * leaves its stream not known to be on the server. Taking a live
     * record keeps what the app knew of the same stream on this phone, so a
     * stream that a comparison has not checked yet stays not known to be
     * on the server until `streams` lists it, also after the fetching
     * ended ("Comparing everything", points 1 and 5). A stream new to the
     * app counts as on the server, unless a comparison is [fetching]. A
     * stream that is not on this phone counts as on the server: this
     * phone cannot send it, and its own later versions of the record go
     * only while their stream counts as on the server.
     */
    private suspend fun SyncStore.tookFile(record: SyncRecord, part: StreamPart?, fetching: Boolean) {
        if (!record.isFile) return
        val stream = stream(record.id)
        if (record.isDeleted) {
            // Every device removes its own copy of the stream when it takes the deleted record, wiped or not: once
            // this transaction has ended (finishPending). The row keeps the stream's hash for a record brought back.
            // The device that deleted the file may have deleted its stream on the server, so it is no longer known to be
            // there: a version that a restore brings back goes only once it is ("Sending a file", point 6).
            val known = stream ?: StreamState.of(record.id, part?.length ?: 0, here = false)
            putStream(known.copy(hash = part?.let { Hex.of(it.hash) } ?: known.hash, onServer = false, toRemove = true))
            return
        }
        if (part != null) {
            val hash = Hex.of(part.hash)
            val known = StreamState.of(record.id, part.length, here = content.files.hasStream(record.id, part.length))
                .copy(hash = hash, damaged = stream?.damaged, wrongAt = stream?.wrongAt)
            // The stream here was the one that the record names. Else it may be another one, or never was hashed.
            val row = if (stream != null && stream.hash == hash && !stream.doesNotFit) known else compared(known)
            val onServer = when {
                // This phone cannot send a stream that is not here, or that is not the one the version that came names.
                // So that one counts as on the server, as the version says: this phone's own versions of the record are
                // not held back for it. One that a restore moves in now is here soon.
                !row.here && !content.files.isMovingIn(record.id) -> true
                // What the app knows of the same stream stays: a comparison checks it, and an answer may have said that
                // the server lacks it.
                stream != null && stream.hash == hash -> stream.onServer
                // A stream new to the app counts as on the server, unless a comparison fetches.
                else -> !fetching
            }
            putStream(row.copy(onServer = onServer))
        }
    }

    private suspend fun SyncStore.anotherKey(state: SyncState, came: PageRecord, syncsWithServersKey: Boolean): SyncState {
        // An app that syncs with the server's current key answers with its own version, sealed with that key.
        if (syncsWithServersKey) content.find(came.id)?.let { sendOrdinary(came.id, it.changeNumber) }
        return state.copy(skippedAnotherKey = state.skippedAnotherKey + counted(state, came), skippedFrom = lowest(state.skippedFrom, came.number))
    }

    private suspend fun SyncStore.damaged(state: SyncState, came: PageRecord): SyncState {
        // Its own version answers a damaged one, once, until a version of the record opens.
        val stored = content.find(came.id)
        if (stored != null && !isDamaged(came.id)) {
            sendOrdinary(came.id, stored.changeNumber)
            addDamaged(came.id)
        }
        return state.copy(skippedDamaged = state.skippedDamaged + counted(state, came))
    }

    private fun newer(state: SyncState, came: PageRecord): SyncState = state.copy(
        skippedNewer = state.skippedNewer + 1,
        skippedFrom = lowest(state.skippedFrom, came.number),
        stopped = Stop.NEWER,
    )

    private fun notValid(state: SyncState, came: PageRecord): SyncState = state.copy(skippedNotValid = state.skippedNotValid + counted(state, came))

    /**
     * 1 for a skipped record that was not counted before, else 0. An update
     * moves the cursor back, and a record at or below the cursor of before
     * was counted when it was first skipped. The count of "newer" starts
     * again at the update, so it counts every such record once more.
     */
    private fun counted(state: SyncState, came: PageRecord): Long = if (came.number > state.countedThrough) 1 else 0

    private fun lowest(first: Long?, second: Long): Long = if (first == null) second else minOf(first, second)

    /** The key ID in bytes 6 to 9 of a sealed record, or null for one too short to name one. */
    private fun keyIdOf(blob: ByteArray): KeyId? {
        if (blob.size < SyncFormat.KEY_ID_OFFSET + 4) return null
        val reader = ByteReader(blob, SyncFormat.KEY_ID_OFFSET)
        return KeyId(reader.i32())
    }

    private fun plaintextOf(record: SyncRecord, hash: ByteArray?): ByteArray =
        SealedPlaintext.encode(content.dataVersion, record.entry, record.streamLength?.let { StreamPart(it, hash ?: NO_HASH) })

    /**
     * The hash of a stored file's stream, for the order of ties: the one
     * sync keeps. If it was never hashed, this phone told no other phone a
     * hash of it, so it takes the one that [came] with another version: a
     * hash of its own could name damaged bytes, and win. With none, it is
     * computed from the stored stream and then kept. Null for a record
     * without a stream, or one that was never hashed and whose stream is
     * not here or cannot be read now.
     */
    private suspend fun SyncStore.storedStreamHash(record: SyncRecord, came: StreamPart? = null): ByteArray? {
        val length = record.streamLength ?: return null
        val stream = stream(record.id)
        stream?.hash?.let { return Hex.parse(it) }
        if (came != null && came.length == length) return came.hash
        if (!content.files.hasStream(record.id, length)) return null
        // One file that cannot be read holds up nothing else of the app.
        val hash = hashHere(record.id) ?: return null
        putStream((stream ?: StreamState.of(record.id, length, here = true)).copy(hash = hash))
        return Hex.parse(hash)
    }

    /**
     * What the Sync app is to do with [stream] now, or null for nothing. It
     * keeps what it finds: the length that a live record names and whether
     * the stream is here ([lookedAt]), and whether its record is deleted,
     * which leaves the stream out of later looks until the record is live
     * again. The row of a deleted record stays, with the stream's hash, for
     * a record that is brought back.
     */
    private suspend fun SyncStore.workFor(stream: StreamState): StreamWork? {
        val record = content.find(stream.fileId)
        // A deletion waits for the number its record was stored under: a new epoch or server made the app forget it. The
        // chunks stay while a restore has the file live again, and while **Undo** can bring it back once more: they may
        // be all that is left of it.
        if (stream.toDelete && stream.deletedNumber != null && isDeletedForGood(record)) return StreamWork.DELETE
        if (record == null) {
            removeStream(stream.fileId)
            // A fetch that stopped part way leaves its bytes in the folder of fetches: nothing wants them now.
            partFile(stream.fileId).delete()
            return null
        }
        val length = record.streamLength
        if (record.isDeleted || length == null) {
            if (!stream.recordDeleted && !stream.toRemove) putStream(stream.copy(recordDeleted = true))
            // Deleted on this phone, as by the app's own write: the bytes of a fetch that stopped part way go. A version that
            // brings the file back fetches it again from the start.
            partFile(stream.fileId).delete()
            return null
        }
        val row = lookedAt(stream, length)
        // Another stream is about to take the place of the one here, which may be a damaged one that was never hashed.
        if (content.files.isMovingIn(row.fileId)) return null
        if (row.here) return if (row.onServer) null else StreamWork.SEND
        // What is here may be the good one of the two: it stays until the app has read it with its key.
        if (row.waitsForALook && content.files.mayHaveStream(row.fileId, length)) return null
        val wrongToday = row.wrongAt != null && clock.nowMillis() - row.wrongAt < DAY_MILLIS
        if (row.hash == null || wrongToday) return null
        // A file that the app does not want now, such as one whose note has not come, or one past the app's room for files,
        // waits: it is asked again at each look. Bytes of a fetch of it that stopped part way go, so none pile up meanwhile.
        if (!content.files.wantsStream(stream.fileId)) {
            partFile(stream.fileId).delete()
            return null
        }
        return StreamWork.FETCH
    }

    /**
     * True if only a restore can bring [record] back: it is gone, or it is
     * deleted and, in an app that wipes, wiped, as once **Undo** has ended.
     */
    private fun isDeletedForGood(record: SyncRecord?): Boolean = record == null || (record.isDeleted && (record.wiped || !content.wipes))

    /**
     * The row of [stream] made to fit [length], the length that its live
     * record names, and stored. A row made while the record was deleted
     * can name another length: 0, when sync never saw the record live. A
     * file's stream is the same in every version of its record, so the
     * row keeps the stream's hash, and a delete of its chunks that waits.
     * Everything else starts again: whether the stream is here, on the
     * server, or fits, and the bytes of a fetch.
     */
    private suspend fun SyncStore.fitted(stream: StreamState, length: Long): StreamState {
        if (stream.length == length) return stream
        partFile(stream.fileId).delete()
        val fitted = StreamState.of(stream.fileId, length, here = content.files.hasStream(stream.fileId, length))
            .copy(hash = stream.hash, toDelete = stream.toDelete, deletedNumber = stream.deletedNumber)
        putStream(fitted)
        return fitted
    }

    /**
     * Whether some stream has work now, and whether some has a file to send
     * or fetch, not only chunks to delete. A stream to send counts only
     * while the app [sends] records.
     */
    private suspend fun SyncStore.streamWork(sends: Boolean): StreamWorkFound {
        var afterId = ""
        var any = false
        while (true) {
            val page = streamPage(afterId, STREAM_PAGE)
            if (page.isEmpty()) return StreamWorkFound(any, moves = false)
            page.forEach { stream ->
                afterId = stream.fileId
                when (workFor(stream)) {
                    null -> Unit
                    StreamWork.DELETE -> any = true
                    StreamWork.SEND -> if (sends) return StreamWorkFound(any = true, moves = true)
                    StreamWork.FETCH -> return StreamWorkFound(any = true, moves = true)
                }
            }
        }
    }

    /** One entry of `streams`, with the hash of a stream to send computed and kept if it was not yet. */
    private suspend fun listed(stream: StreamState, work: StreamWork?): ListedStream? = when (work) {
        null -> null
        StreamWork.DELETE -> ListedStream(work, stream.fileId, NO_HASH, 0, 0, stream.deletedNumber ?: 0)
        StreamWork.FETCH -> {
            val part = partFile(stream.fileId)
            val here = if (part.isFile) part.length().coerceAtMost(stream.length) else 0L
            ListedStream(work, stream.fileId, Hex.parse(stream.hash!!)!!, stream.length, here, 0)
        }
        StreamWork.SEND -> {
            val hash = stream.hash ?: hashAndKeep(stream)
            hash?.let { ListedStream(work, stream.fileId, Hex.parse(it)!!, stream.length, 0, 0) }
        }
    }

    /** Hashes a stored stream outside any transaction, and keeps the hash. */
    private suspend fun hashAndKeep(stream: StreamState): String? {
        val hash = hashHere(stream.fileId) ?: return null
        database.withWriteTransaction {
            val store = SyncStore(this)
            store.stream(stream.fileId)?.takeIf { it.hash == null }?.let { store.putStream(it.copy(hash = hash)) }
        }
        return hash
    }

    private fun partFile(fileId: String): File = File(fetchFolder, RecordIds.toText(RecordIds.toBytes(fileId)))

    private companion object {
        const val CHANGE_PAGE = 500
        const val SEND_PAGE = 200
        const val STREAM_PAGE = 200
        const val DAY_MILLIS = 24L * 60 * 60 * 1000
        val NO_HASH = ByteArray(SyncFormat.HASH_BYTES)

        /** The SHA-256 of everything [input] holds, in hex. */
        fun sha256(input: InputStream): String = Hex.of(StreamHash.of(input))
    }
}

/** Calls [failed] when a write into [out], its flush or its close fails, and throws on. */
private class FailureNoting(private val out: OutputStream, private val failed: () -> Unit) : OutputStream() {
    override fun write(byte: Int) = noting { out.write(byte) }

    override fun write(buffer: ByteArray, offset: Int, count: Int) = noting { out.write(buffer, offset, count) }

    override fun flush() = noting { out.flush() }

    override fun close() = noting { out.close() }

    private inline fun noting(write: () -> Unit) {
        try {
            write()
        } catch (failure: IOException) {
            failed()
            throw failure
        }
    }
}

/** What [SyncClient]'s look at the streams found: some work, and some file to send or fetch. */
private class StreamWorkFound(val any: Boolean, val moves: Boolean) {
    companion object {
        val NONE = StreamWorkFound(any = false, moves = false)
    }
}

/** An output stream that takes at most [room] bytes, and refuses the first byte past them. */
private class BoundedOutputStream(private val out: OutputStream, private var room: Long) : OutputStream() {
    override fun write(byte: Int) {
        if (room < 1) throw IOException("More bytes than the stream's length")
        out.write(byte)
        room--
    }

    override fun write(buffer: ByteArray, offset: Int, count: Int) {
        if (count > room) throw IOException("More bytes than the stream's length")
        out.write(buffer, offset, count)
        room -= count
    }

    override fun flush() = out.flush()

    override fun close() = out.close()
}

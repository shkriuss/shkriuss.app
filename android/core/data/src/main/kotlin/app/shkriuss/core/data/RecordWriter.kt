package app.shkriuss.core.data

import androidx.room3.PooledConnection
import androidx.room3.RoomDatabase
import androidx.room3.executeSQL
import androidx.room3.withWriteTransaction

/** What [RecordWriter.takeFromBackup] did with one record of a backup. */
enum class BackupTake {
    /** The record of the backup is stored now: no record with its ID was stored, or the stored one was older. */
    TAKEN,

    /** The stored record has the same `updatedAt`. Nothing was written. */
    SAME,

    /** The stored record has a later `updatedAt`, so it stays. Nothing was written. */
    STORED_IS_NEWER,
}

/** What [RecordWriter.takeFromSync] did with one record that came through sync. */
enum class SyncTake {
    /** The record that came is stored now: no record with its ID was stored, or the one that came wins. */
    TAKEN,

    /** The stored record and the one that came are the same. Nothing was written. */
    SAME,

    /** The stored record wins, so it stays. Nothing was written. */
    STORED_WINS,
}

/**
 * The answer of [RecordWriter.takeFromSync]: what it did, and the change
 * number of the stored record now. After [SyncTake.TAKEN] it is the new
 * one that the record got.
 */
class SyncTaken(val answer: SyncTake, val changeNumber: Long) {
    override fun toString(): String = "SyncTaken($answer, $changeNumber)"
}

/**
 * The only way to write records of one table. Every write stamps the
 * [RecordFields] and gives the record a new change number, so no caller
 * sets them by hand:
 *
 * - [create] gives the record a new ID, and sets `createdAt` and
 *   `updatedAt` to now.
 * - [createCopy] stores a copy of a stored record under a new ID. It
 *   keeps the `createdAt` of the record it copies, and sets `updatedAt`
 *   to now.
 * - [update], [markDeleted] and [restore] move `updatedAt` forward.
 * - Deleting only marks: [markDeleted] sets `deletedAt`, and the row stays.
 * - Every one of them takes the next change number from [ChangeCounter],
 *   in the same write transaction as the write itself.
 * - [takeFromBackup] and [takeFromSync] are the writes that keep the
 *   [RecordFields] they are given: such a record was stamped when it was
 *   first written, on this device or another.
 * - [wipe] and [sealFileKeyAgain] are not edits by the user. They keep
 *   the four [RecordFields] as they are, `updatedAt` too, and give the
 *   record a new change number.
 * - [deleteAndWipeAt] deletes and wipes a record with the time of the
 *   record it belongs to, not now (ADR 0046).
 * - [repair] holds the times of a record that an older version stored
 *   outside the limits to the nearest times a record can hold (ADR 0049).
 *   It is the only write that changes `createdAt`. It moves `updatedAt`
 *   back only from a time past the year 9999.
 * - [reserveId] hands out the ID of a record before it is created, for a
 *   record whose file must be written first. [create] with that ID stores
 *   it.
 *
 * `updatedAt` always moves forward, even when the device's clock was set
 * back: a write sets it to now, or to one millisecond after the record's
 * last `updatedAt` if that is later. It never passes the last time a
 * record can hold ([RecordTimes]): a record that holds that time keeps
 * it. Now is the clock's time held to those limits: a clock before 1970
 * gives 0, and a clock past the year 9999 gives the last time. The
 * change number does not depend on the clock at all.
 *
 * Two records written in one transaction can be tied in time: [update],
 * [markDeleted] and [restore] take a time that `updatedAt` must not be
 * before, `notBefore`, and `create` with a reserved ID, [markDeleted] and
 * [restore] take the exact time to write, `at`, the time of the other
 * record. Notes writes a note first, then its files with the note's time,
 * when a file is added or comes back and when a note is deleted, so that
 * the note is never the older of the two (ADR 0046).
 *
 * Each write is one write transaction: it reads the stored record, takes a
 * change number and writes the record back, so two changes to the same
 * record cannot overwrite each other.
 */
class RecordWriter<T : Record<T>>(
    private val database: RoomDatabase,
    private val dao: RecordDao<T>,
    private val clock: Clock,
    private val ids: IdSource,
) {
    /** The IDs that [reserveId] handed out and [release] did not give up yet. Guarded by itself. */
    private val reserved = mutableSetOf<String>()

    /**
     * Stores a new record. [build] gets the new record's fields and change
     * number, and returns the record. Any change it makes to them is
     * ignored.
     */
    suspend fun create(build: (fields: RecordFields, changeNumber: Long) -> T): T = database.withWriteTransaction {
        insertNew(ids.newId(), build, NO_TIME)
    }

    /**
     * Stores a new record with the ID [reservedId], which [reserveId] of
     * this writer handed out, as [create] does with a new ID. It is for a
     * record whose file must be written before the record, under the
     * record's ID.
     *
     * Its `createdAt` and `updatedAt` are now, or [at] if it is given:
     * the time of another record written in the same transaction, never
     * the clock's.
     *
     * Throws [IllegalArgumentException] if this writer did not reserve
     * [reservedId], or [release] gave it up, or [at] is outside the times
     * a record can hold, and [IllegalStateException] if a record with
     * that ID is stored already. The reservation stays until [release]:
     * the record is seen by other reads only once the transaction around
     * this call commits.
     */
    suspend fun create(
        reservedId: String,
        at: Long = NO_TIME,
        build: (fields: RecordFields, changeNumber: Long) -> T,
    ): T = database.withWriteTransaction {
        require(isReserved(reservedId)) { "Only an ID that this writer reserved" }
        requireTime(at)
        check(dao.find(reservedId) == null) { "A record with the reserved ID is stored already" }
        insertNew(reservedId, build, at)
    }

    /**
     * Stores a copy of the record with [id] under a new ID from this
     * writer's [IdSource]. It is for a record that must take a new ID and
     * keep its place where an app sorts by age: Tasks copies a list or a
     * task whose own ID is not a version 4 UUID this way.
     *
     * The copy keeps the content and the `createdAt` of the stored
     * record: unlike [create], it does not set `createdAt` to now. Its
     * `updatedAt` is now, or that `createdAt` if the clock is behind it,
     * and its `deletedAt` is null. It gets a new change number. The record
     * it copies stays as it is: a caller that wants it gone marks it
     * deleted in the same transaction.
     *
     * Returns the copy, or null if there is no record with [id] or it is
     * deleted: then nothing was written.
     */
    suspend fun createCopy(id: String): T? = database.withWriteTransaction {
        val current = dao.find(id)
        if (current == null || current.record.isDeleted) return@withWriteTransaction null
        val createdAt = current.record.createdAt
        val updatedAt = maxOf(clockTime(), createdAt)
        val fields = RecordFields(id = ids.newId(), createdAt = createdAt, updatedAt = updatedAt, deletedAt = null)
        val copy = current.withRecord(fields, nextChangeNumber())
        dao.rawInsert(copy)
        copy
    }

    /**
     * Hands out the ID of a record that is not created yet, from this
     * writer's [IdSource], and keeps it reserved until [release]. A record
     * whose file must be written first gets its ID here, writes its file
     * under that ID, and is then stored with `create(reservedId)`. While
     * the ID is reserved, the app leaves the file alone when it removes
     * files that no record names ([reservedIds]).
     */
    fun reserveId(): String {
        val id = ids.newId()
        synchronized(reserved) { reserved += id }
        return id
    }

    /**
     * Gives up the reservation of [id]: the record was stored and its
     * transaction committed, or it will not be created. Nothing happens if
     * [id] is not reserved.
     */
    fun release(id: String) {
        synchronized(reserved) { reserved -= id }
    }

    /** The IDs reserved now: handed out by [reserveId], and not given up by [release]. */
    fun reservedIds(): Set<String> = synchronized(reserved) { reserved.toSet() }

    private fun isReserved(id: String): Boolean = synchronized(reserved) { id in reserved }

    private suspend fun PooledConnection.insertNew(id: String, build: (fields: RecordFields, changeNumber: Long) -> T, at: Long): T {
        val now = if (at == NO_TIME) clockTime() else at
        val fields = RecordFields(id = id, createdAt = now, updatedAt = now, deletedAt = null)
        val changeNumber = nextChangeNumber()
        val record = build(fields, changeNumber).withRecord(fields, changeNumber)
        dao.rawInsert(record)
        return record
    }

    /**
     * Changes the record with [id]. [change] gets the stored record and
     * returns the changed one. Any change it makes to the [RecordFields] or
     * the change number is ignored. Nothing is written if nothing changed.
     * The new `updatedAt` is not before [notBefore].
     *
     * Returns the stored record, or null if there is no record with [id] or
     * it is deleted. Throws [IllegalArgumentException] if [notBefore] is
     * outside the times a record can hold.
     */
    suspend fun update(id: String, notBefore: Long = NO_TIME, change: (T) -> T): T? = database.withWriteTransaction {
        requireTime(notBefore)
        val current = dao.find(id)
        if (current == null || current.record.isDeleted) return@withWriteTransaction null
        val changed = change(current).withRecord(current.record, current.changeNumber)
        if (changed == current) return@withWriteTransaction current
        val fields = current.record.copy(updatedAt = nextUpdatedAt(current.record, notBefore))
        write(changed.withRecord(fields, nextChangeNumber()))
    }

    /**
     * Marks the record with [id] as deleted. The row stays, with
     * `deletedAt` set, so the deletion can reach other devices later.
     *
     * Its new `updatedAt` and `deletedAt` are not before [notBefore]; or
     * they are [at], if that is given: the time of another record deleted
     * in the same transaction, never the clock's, so that one action
     * deletes several records at one time. [at] must be later than the
     * record's last `updatedAt`, unless it is the last time a record can
     * hold, which a record keeps.
     *
     * Returns the deleted record, or null if there is no record with [id]
     * or it was already deleted. Throws [IllegalArgumentException] if a
     * time is outside the times a record can hold, if both are given, or
     * if [at] is not later than the record's last `updatedAt`.
     */
    suspend fun markDeleted(id: String, notBefore: Long = NO_TIME, at: Long = NO_TIME): T? = database.withWriteTransaction {
        requireTime(notBefore)
        requireTime(at)
        require(notBefore == NO_TIME || at == NO_TIME) { "Either a time not to be before, or the time to write" }
        val current = dao.find(id)
        if (current == null || current.record.isDeleted) return@withWriteTransaction null
        require(at == NO_TIME || at > current.record.updatedAt || at == RecordTimes.LAST_MILLIS) {
            "The time to write must be later than the record's last"
        }
        val now = if (at == NO_TIME) nextUpdatedAt(current.record, notBefore) else at
        write(current.withRecord(current.record.copy(updatedAt = now, deletedAt = now), nextChangeNumber()))
    }

    /**
     * Brings back the deleted record with [id], for example to undo a
     * deletion.
     *
     * Its new `updatedAt` is not before [notBefore]; or it is [at], if
     * that is given: the time of another record written in the same
     * transaction, never the clock's. [at] must be later than the
     * record's last `updatedAt`, so that it still moves forward, unless it
     * is the last time a record can hold, which a record keeps.
     *
     * Returns the restored record, or null if there is no record with [id]
     * or it is not deleted. Throws [IllegalArgumentException] if a time is
     * outside the times a record can hold, if both are given, or if [at]
     * is not later than the record's last `updatedAt`.
     */
    suspend fun restore(id: String, notBefore: Long = NO_TIME, at: Long = NO_TIME): T? = database.withWriteTransaction {
        requireTime(notBefore)
        requireTime(at)
        require(notBefore == NO_TIME || at == NO_TIME) { "Either a time not to be before, or the time to write" }
        val current = dao.find(id)
        if (current == null || !current.record.isDeleted) return@withWriteTransaction null
        require(at == NO_TIME || at > current.record.updatedAt || at == RecordTimes.LAST_MILLIS) {
            "The time to write must be later than the record's last"
        }
        val updatedAt = if (at == NO_TIME) nextUpdatedAt(current.record, notBefore) else at
        val fields = current.record.copy(updatedAt = updatedAt, deletedAt = null)
        write(current.withRecord(fields, nextChangeNumber()))
    }

    /**
     * Clears the content of the deleted record with [id] (ADR 0042).
     * [wiped] gets the stored record and returns it with every content
     * column in its table's wiped form, which the app's specification
     * names. Any change it makes to the [RecordFields] or the change
     * number is ignored.
     *
     * A wipe is not an edit: it keeps the four record fields as they are,
     * `updatedAt` too, so it does not change which edit wins in a restore.
     * It gives the record a new change number. A wiped record is never
     * brought back with [restore]: the app wipes only once **Undo** has
     * ended.
     *
     * The wipe also marks the database file, so that the next [checkpoint]
     * writes it anew ([oweRewrite]). So does every other write here that
     * replaces the content of a stored record with that of a deleted one:
     * [deleteAndWipeAt], [takeFromBackup] and [takeFromSync].
     *
     * Returns the wiped record, or null if there is no record with [id], it
     * is not deleted, or it is wiped already: [wiped] gave it back as it
     * was, and nothing was written.
     */
    suspend fun wipe(id: String, wiped: (T) -> T): T? = database.withWriteTransaction {
        val current = dao.find(id)
        if (current == null || !current.record.isDeleted) return@withWriteTransaction null
        val changed = wiped(current).withRecord(current.record, current.changeNumber)
        if (changed == current) return@withWriteTransaction null
        oweRewrite()
        write(changed.withRecord(current.record, nextChangeNumber()))
    }

    /**
     * Deletes the record with [id] and clears its content, in one write,
     * with the time [at] of the record it belongs to, never the clock's
     * (ADR 0046, docs/architecture/data.md, "A deletion with another
     * record's time"). Notes uses it for a file of a note that is deleted
     * and wiped, with the note's `updatedAt`.
     *
     * It acts only on a record that is not deleted and whose `updatedAt`
     * is before [at]. It sets `updatedAt` and `deletedAt` to [at], keeps
     * `id` and `createdAt`, and gives the record a new change number.
     * [wiped] gets the stored record and returns it with every content
     * column in its table's wiped form, as for [wipe]. Any change it makes
     * to the [RecordFields] or the change number is ignored.
     *
     * So every device that has both records writes the very same record,
     * and the write never wins over a version made after [at]: such a
     * version has a later `updatedAt`, and a version with [at] itself is
     * left alone, because a deleted one would lose that tie in sync.
     *
     * Returns the written record, or null if there is no record with [id],
     * it is deleted, or its `updatedAt` is [at] or later: then nothing was
     * written. Throws [IllegalArgumentException] if [at] is not a time a
     * record can hold ([RecordTimes]).
     */
    suspend fun deleteAndWipeAt(id: String, at: Long, wiped: (T) -> T): T? {
        require(RecordTimes.allows(at)) { "A record's times are from 0 to ${RecordTimes.LAST_MILLIS}" }
        return database.withWriteTransaction {
            val current = dao.find(id)
            if (current == null || current.record.isDeleted || current.record.updatedAt >= at) return@withWriteTransaction null
            val fields = current.record.copy(updatedAt = at, deletedAt = at)
            oweRewrite()
            write(wiped(current).withRecord(fields, nextChangeNumber()))
        }
    }

    /**
     * Writes the record with [id] again with its three times held to the
     * times a record can hold ([RecordTimes]), and with [repaired] applied
     * to its content, under a new change number, so that sync sends it
     * (ADR 0049, docs/architecture/data.md, "Record fields"). It is for a
     * record that an older version stored while the phone's clock was
     * before 1970 or past the year 9999. Every backup check and every
     * other phone refuse such a record.
     *
     * A time before 1970 becomes 0. A time past the year 9999 becomes
     * [at], the time of the repair, or the latest of the record's times
     * that are within the limits if that is later. So a later edit or
     * delete, on this phone or another, still wins over the repaired
     * record. `createdAt` and `deletedAt` stay at or before `updatedAt`.
     * [at] is held to the limits; [NO_TIME] takes the clock's time. A
     * caller that repairs records whose times are compared, such as a
     * note and its files, gives them one [at]. It is the only write that
     * changes `createdAt`. It moves `updatedAt` back only from a time
     * past the year 9999. [repaired] gets the
     * stored record and returns it with its other values held to their
     * limits, such as a day. Any change it makes to the [RecordFields] or
     * the change number is ignored.
     *
     * Returns the written record, or null if there is no record with [id],
     * or its times are within the limits and [repaired] changed nothing:
     * then nothing was written.
     */
    suspend fun repair(id: String, at: Long = NO_TIME, repaired: (T) -> T = { it }): T? = database.withWriteTransaction {
        val current = dao.find(id) ?: return@withWriteTransaction null
        val held = current.record.heldToLimits(if (at == NO_TIME) clockTime() else at.coerceIn(0, RecordTimes.LAST_MILLIS))
        val changed = repaired(current).withRecord(held, current.changeNumber)
        if (changed == current) return@withWriteTransaction null
        write(changed.withRecord(held, nextChangeNumber()))
    }

    /**
     * Writes the record with [id] with its wrapped file key sealed again by
     * the key that seals file keys now (crypto-design.md, "The file-key
     * keyset without a recovery key", point 6). [sealedAgain] gets the
     * stored record, inside the write transaction, and returns it with its
     * wrapped file key sealed again and nothing else changed, or null to
     * leave it: a record that holds no key, or whose key needs no new seal.
     * Any change it makes to the [RecordFields] or the change number is
     * ignored.
     *
     * Sealing a key again is not an edit by the user: the four record
     * fields stay as they are, `updatedAt` too, and the record gets a new
     * change number. It also writes a deleted record, because a deletion
     * can be undone and the file must then open.
     *
     * Returns the written record, or null if there is no record with [id],
     * or [sealedAgain] gave null or the record as it was: then nothing was
     * written.
     */
    suspend fun sealFileKeyAgain(id: String, sealedAgain: (T) -> T?): T? = database.withWriteTransaction {
        val current = dao.find(id) ?: return@withWriteTransaction null
        val changed = sealedAgain(current)?.withRecord(current.record, current.changeNumber)
        if (changed == null || changed == current) return@withWriteTransaction null
        write(changed.withRecord(current.record, nextChangeNumber()))
    }

    /**
     * Takes one record of a backup, by the rule "the newest edit wins"
     * (ADR 0008, docs/architecture/backup-format.md). It is the only way
     * a record of a backup is written.
     *
     * [record] keeps its own ID, `createdAt`, `updatedAt` and `deletedAt`:
     * they are the ones it had when the backup was made. Its change
     * number is ignored. It gets a new one here, and only when it is
     * written.
     *
     * - No record with its ID is stored: it is stored.
     * - The stored record has an older `updatedAt`: it is replaced.
     * - The stored record has the same `updatedAt`, or a later one:
     *   nothing is written.
     *
     * So restoring the same backup twice writes nothing the second time,
     * and a record that was changed or deleted after the backup stays as
     * it is. A deleted record is taken like any other.
     *
     * A record whose `createdAt`, `updatedAt` or `deletedAt` is not a
     * time a record can hold ([RecordTimes]) is refused with
     * [IllegalArgumentException], and nothing is written. An app checks
     * the records of a backup first ([timesAreWithinLimits]) and gives
     * its own answer. Thrown inside the app's write transaction, it rolls
     * the whole restore back.
     *
     * This is the function for backups. Sync has [takeFromSync], where the
     * same `updatedAt` must end the same on every device.
     */
    suspend fun takeFromBackup(record: T): BackupTake = database.withWriteTransaction {
        require(record.record.timesAreWithinLimits) { "A record's times are from 0 to ${RecordTimes.LAST_MILLIS}" }
        val stored = dao.find(record.record.id)
        when {
            stored == null -> {
                dao.rawInsert(record.withRecord(record.record, nextChangeNumber()))
                BackupTake.TAKEN
            }
            stored.record.updatedAt < record.record.updatedAt -> {
                if (record.record.isDeleted) oweRewrite()
                write(record.withRecord(record.record, nextChangeNumber()))
                BackupTake.TAKEN
            }
            stored.record.updatedAt == record.record.updatedAt -> BackupTake.SAME
            else -> BackupTake.STORED_IS_NEWER
        }
    }

    /**
     * Takes one record that came through sync, by the conflict rules of
     * docs/architecture/sync-protocol.md ("Conflict rules"). It is the
     * only way a record from sync is written.
     *
     * [record] keeps its own ID, `createdAt`, `updatedAt` and `deletedAt`,
     * as they came. Its change number is ignored. It gets a new one here,
     * and only when it is written.
     *
     * - No record with its ID is stored: it is stored.
     * - The one with the later `updatedAt` wins.
     * - With the same `updatedAt`, [tie] decides: it gets the stored
     *   record and the one that came, and returns a positive number when
     *   the one that came wins, 0 when the two are the same, and a
     *   negative number when the stored one wins. Its order is the one of
     *   the protocol, which every device follows, so that every device
     *   ends with the same record whatever the order in which they came.
     * - A stored record that would win is still written over when
     *   [yields] returns true for it: the deletion of a file whose stream
     *   this phone does not have (protocol, conflict rules, point 14). Its
     *   `updatedAt` then moves back to the one that came.
     *
     * So taking the same record twice writes nothing the second time.
     * A record whose times are not ones a record can hold ([RecordTimes])
     * is refused with [IllegalArgumentException], and nothing is written.
     */
    suspend fun takeFromSync(
        record: T,
        yields: (stored: T) -> Boolean = { false },
        tie: (stored: T, came: T) -> Int,
    ): SyncTaken = database.withWriteTransaction {
        require(record.record.timesAreWithinLimits) { "A record's times are from 0 to ${RecordTimes.LAST_MILLIS}" }
        val stored = dao.find(record.record.id)
        val cameWins = when {
            stored == null -> true
            record.record.updatedAt != stored.record.updatedAt -> record.record.updatedAt > stored.record.updatedAt || yields(stored)
            else -> {
                val order = tie(stored, record)
                if (order == 0) return@withWriteTransaction SyncTaken(SyncTake.SAME, stored.changeNumber)
                order > 0 || yields(stored)
            }
        }
        when {
            !cameWins -> SyncTaken(SyncTake.STORED_WINS, stored!!.changeNumber)
            stored == null -> {
                val written = record.withRecord(record.record, nextChangeNumber())
                dao.rawInsert(written)
                SyncTaken(SyncTake.TAKEN, written.changeNumber)
            }
            else -> {
                if (record.record.isDeleted) oweRewrite()
                SyncTaken(SyncTake.TAKEN, write(record.withRecord(record.record, nextChangeNumber())).changeNumber)
            }
        }
    }

    private suspend fun write(record: T): T {
        check(dao.rawUpdate(record) == 1) { "The record to write is no longer stored" }
        return record
    }

    /**
     * The `updatedAt` of the next write to a record: now, or one
     * millisecond after its last `updatedAt`, or [notBefore], whichever is
     * latest. It never moves back, and it stops at the last time a record
     * can hold, so the sum cannot pass the end of a 64-bit number.
     */
    private fun nextUpdatedAt(fields: RecordFields, notBefore: Long = NO_TIME): Long {
        val last = fields.updatedAt
        if (last >= RecordTimes.LAST_MILLIS) return last
        return maxOf(clock.nowMillis(), last + 1, notBefore).coerceAtMost(RecordTimes.LAST_MILLIS)
    }

    /**
     * The clock's time, held to the times a record can hold
     * ([RecordTimes]). A clock before 1970 gives 0, and a clock past the
     * year 9999 gives the last time, so that a wrong clock never stamps a
     * record time that every backup check and every other phone refuse.
     */
    private fun clockTime(): Long = clock.nowMillis().coerceIn(0, RecordTimes.LAST_MILLIS)

    /**
     * These fields as [repair] writes them: a time before 1970 becomes 0,
     * and a time past the year 9999 becomes [at], or the latest of the
     * other times if that is later. `createdAt` and `deletedAt` stay at or
     * before `updatedAt`. A time within the limits stays as it is.
     */
    private fun RecordFields.heldToLimits(at: Long): RecordFields {
        val latestWithin = listOfNotNull(createdAt, updatedAt, deletedAt).filter { it <= RecordTimes.LAST_MILLIS }.maxOrNull() ?: 0
        val pastTheLimits = maxOf(at, latestWithin)
        fun Long.held(): Long = if (this > RecordTimes.LAST_MILLIS) pastTheLimits else coerceAtLeast(0)
        val updated = updatedAt.held()
        return copy(
            createdAt = minOf(createdAt.held(), updated),
            updatedAt = updated,
            deletedAt = deletedAt?.held()?.let { minOf(it, updated) },
        )
    }

    /** [time] is [NO_TIME], or a time a record can hold. */
    private fun requireTime(time: Long) {
        require(time == NO_TIME || RecordTimes.allows(time)) { "A time outside the times a record can hold" }
    }

    /** The `notBefore` or `at` of a write that has none. */
    companion object {
        /** No time given: the write takes now, or one millisecond after the record's last time. */
        const val NO_TIME: Long = Long.MIN_VALUE
    }

    /** Raises [ChangeCounter] by one and returns the new number. Call it inside the write transaction. */
    private suspend fun PooledConnection.nextChangeNumber(): Long {
        executeSQL(ChangeCounter.RAISE_SQL)
        return usePrepared(ChangeCounter.READ_SQL) { statement ->
            check(statement.step()) { "The change counter has no row" }
            statement.getLong(0)
        }
    }
}

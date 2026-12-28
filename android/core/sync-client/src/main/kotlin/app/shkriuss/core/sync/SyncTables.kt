package app.shkriuss.core.sync

import androidx.room3.Entity
import androidx.room3.Index
import androidx.room3.PrimaryKey
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL

/*
 * The tables of sync in a data app's database
 * (docs/architecture/sync-protocol.md, "What a data app keeps for sync").
 * They are not records: never backed up, never synced, and written only by
 * SyncStore, with the SQL of SyncSql, in the same transactions as the
 * records (docs/architecture/data.md, "Rules for DAOs", point 5). Every
 * data app that syncs lists all seven among the entities of its database,
 * as it lists ChangeCounter. No DAO reads or writes them.
 */

/** The state of sync of the app on this phone. One row, with [id] 1. */
@Entity(tableName = SyncSql.STATE)
class SyncStateRow(
    /** Always 1. */
    @PrimaryKey val id: Int,
    /** Whether sync is on in this app on this phone. */
    val isOn: Boolean,
    /** The server ID that the rest belongs to, 32 hex digits, or null before the first call. */
    val serverId: String?,
    /** The epoch that the cursor belongs to. */
    val epoch: String?,
    /** The device ID of the Sync app on this phone. */
    val deviceId: String?,
    /** The number up to which the app has taken in what the server holds. */
    val cursor: Long,
    /** The highest number the server ever told the app. Never below [cursor]. */
    val known: Long,
    /** S: the key ID the app syncs with, or null before it first synced. */
    val syncKeyId: Int?,
    /** The change number up to which every local change was looked at. */
    val sendMark: Long,
    /** The comparison of everything: 0 none, 1 fetching, 2 sending. */
    val comparison: Int,
    /** Why the app sends nothing, as it learned it: 0 it sends, 1 a newer record came, 2 the server refused its key. */
    val stopped: Int,
    /** After the server refused the app's key: C, the server's key ID that the Sync app named then. */
    val stoppedKeyId: Int?,
    /** The app's data version when sync last looked. A higher one means the app was updated. */
    val dataVersion: Int,
    /** The version of the plaintext this code reads, when sync last looked. A higher one also means an update. */
    val plaintextVersion: Int,
    /** The lowest number of a record skipped as "another recovery key" or "newer", or null. */
    val skippedFrom: Long?,
    /** Records skipped as "another recovery key". */
    val skippedAnotherKey: Long,
    /** Records skipped as "damaged". */
    val skippedDamaged: Long,
    /** Records skipped as "newer". */
    val skippedNewer: Long,
    /** Records skipped as "not valid". */
    val skippedNotValid: Long,
    /** Records not sent because they would be over the largest sealed record. */
    val tooLarge: Long,
    /** Records the server refused as not a sealed record. */
    val refused: Long,
    /** Fetched streams that did not fit their length or hash. */
    val wrongStreams: Long,
    /** The token of the last batch given out. */
    val lastToken: Long,
    /** Whether the app still has to seal its file keys again under the key it syncs with. */
    val sealFileKeys: Boolean,
    /** Whether the app still has to set its alarms again after the last page of a fetch. */
    val afterImportDue: Boolean,
    /** The cursor before an update moved it back: a record at or below it was counted when it was skipped first. */
    val countedThrough: Long,
)

/** **To send**: the records that must go to the server, "ordinary" (1) or "comparison" (2). */
@Entity(tableName = SyncSql.SEND, indices = [Index("kind", "position", "recordId")])
class SyncSendRow(
    @PrimaryKey val recordId: String,
    val kind: Int,
    /** The order within a kind: the change number when the record was put here. */
    val position: Long,
)

/** **Just taken**: each record that sync wrote, with the change number it got, until the send mark passes it. */
@Entity(tableName = SyncSql.TAKEN, indices = [Index("changeNumber")])
class SyncTakenRow(
    @PrimaryKey val recordId: String,
    val changeNumber: Long,
)

/** The IDs a comparison of everything saw on the server while it fetches. */
@Entity(tableName = SyncSql.SEEN)
class SyncSeenRow(
    @PrimaryKey val recordId: String,
)

/** The IDs of records whose damaged version the app answered once, until a version of them opens. */
@Entity(tableName = SyncSql.DAMAGED)
class SyncDamagedRow(
    @PrimaryKey val recordId: String,
)

/** The records of the batch given out last, in its order, so that `exported` can read the server's answer. */
@Entity(tableName = SyncSql.BATCH)
class SyncBatchRow(
    @PrimaryKey val position: Int,
    val recordId: String,
    /** True for a file's record that was deleted when it went into the batch. */
    val deletedFile: Boolean,
)

/** What sync knows of the stream of one file. */
@Entity(tableName = SyncSql.STREAM)
class SyncStreamRow(
    @PrimaryKey val fileId: String,
    /** The stream's length. */
    val length: Long,
    /** Its SHA-256, 64 hex digits, or null while not computed. */
    val hash: String?,
    /** Whether the server is known to have every chunk of it. */
    val onServer: Boolean,
    /** Whether the stored stream was on this phone, whole, when sync last looked. */
    val here: Boolean,
    /** Whether the file's record was deleted when sync last looked, with nothing left to do for it. */
    val recordDeleted: Boolean,
    /**
     * 0 while nothing says that the stored stream on this phone is another
     * one than its hash names, 1 when it is, or when that could not be
     * told, and a number below 0 when the app read it with the file's key
     * and found it damaged: the mark of those bytes ([StreamState.damaged]).
     */
    val doesNotFit: Long,
    /** Whether the server is to delete its chunks. */
    val toDelete: Boolean,
    /** The number under which this phone's batch stored the file's deleted record. */
    val deletedNumber: Long?,
    /** When a fetched stream last did not fit, or null. It is fetched again at most once a day. */
    val wrongAt: Long?,
    /** Whether this phone's copy of the stream is to be removed: sync took the deletion of its record. */
    val toRemove: Boolean,
)

/**
 * The seven `sync_` tables for a data app's migration: the step of the
 * app's database that first lists them runs [createAll]
 * (docs/architecture/data.md, "How to change a schema"). The SQL is the
 * one Room writes for the entities above, in every app alike. A test
 * holds it to the committed schema of the test database.
 */
object SyncTables {
    /** The names of the seven tables. They are not records: an app's test of the record conventions leaves them out. */
    val NAMES: Set<String> = setOf(SyncSql.STATE, SyncSql.SEND, SyncSql.TAKEN, SyncSql.SEEN, SyncSql.DAMAGED, SyncSql.BATCH, SyncSql.STREAM)

    /** The statements that create the seven tables and their indexes, empty. */
    val CREATE: List<String> = listOf(
        "CREATE TABLE IF NOT EXISTS `${SyncSql.STATE}` (`id` INTEGER NOT NULL, `isOn` INTEGER NOT NULL, `serverId` TEXT, " +
            "`epoch` TEXT, `deviceId` TEXT, `cursor` INTEGER NOT NULL, `known` INTEGER NOT NULL, `syncKeyId` INTEGER, " +
            "`sendMark` INTEGER NOT NULL, `comparison` INTEGER NOT NULL, `stopped` INTEGER NOT NULL, `stoppedKeyId` INTEGER, " +
            "`dataVersion` INTEGER NOT NULL, `plaintextVersion` INTEGER NOT NULL, `skippedFrom` INTEGER, " +
            "`skippedAnotherKey` INTEGER NOT NULL, `skippedDamaged` INTEGER NOT NULL, `skippedNewer` INTEGER NOT NULL, " +
            "`skippedNotValid` INTEGER NOT NULL, `tooLarge` INTEGER NOT NULL, `refused` INTEGER NOT NULL, " +
            "`wrongStreams` INTEGER NOT NULL, `lastToken` INTEGER NOT NULL, `sealFileKeys` INTEGER NOT NULL, " +
            "`afterImportDue` INTEGER NOT NULL, `countedThrough` INTEGER NOT NULL, PRIMARY KEY(`id`))",
        "CREATE TABLE IF NOT EXISTS `${SyncSql.SEND}` (`recordId` TEXT NOT NULL, `kind` INTEGER NOT NULL, " +
            "`position` INTEGER NOT NULL, PRIMARY KEY(`recordId`))",
        "CREATE INDEX IF NOT EXISTS `index_sync_send_kind_position_recordId` ON `${SyncSql.SEND}` (`kind`, `position`, `recordId`)",
        "CREATE TABLE IF NOT EXISTS `${SyncSql.TAKEN}` (`recordId` TEXT NOT NULL, `changeNumber` INTEGER NOT NULL, PRIMARY KEY(`recordId`))",
        "CREATE INDEX IF NOT EXISTS `index_sync_taken_changeNumber` ON `${SyncSql.TAKEN}` (`changeNumber`)",
        "CREATE TABLE IF NOT EXISTS `${SyncSql.SEEN}` (`recordId` TEXT NOT NULL, PRIMARY KEY(`recordId`))",
        "CREATE TABLE IF NOT EXISTS `${SyncSql.DAMAGED}` (`recordId` TEXT NOT NULL, PRIMARY KEY(`recordId`))",
        "CREATE TABLE IF NOT EXISTS `${SyncSql.BATCH}` (`position` INTEGER NOT NULL, `recordId` TEXT NOT NULL, " +
            "`deletedFile` INTEGER NOT NULL, PRIMARY KEY(`position`))",
        "CREATE TABLE IF NOT EXISTS `${SyncSql.STREAM}` (`fileId` TEXT NOT NULL, `length` INTEGER NOT NULL, `hash` TEXT, " +
            "`onServer` INTEGER NOT NULL, `here` INTEGER NOT NULL, `recordDeleted` INTEGER NOT NULL, `doesNotFit` INTEGER NOT NULL, " +
            "`toDelete` INTEGER NOT NULL, `deletedNumber` INTEGER, `wrongAt` INTEGER, `toRemove` INTEGER NOT NULL, PRIMARY KEY(`fileId`))",
    )

    /** Creates the seven tables in [connection], in the migration step that adds them. They start empty: sync is off. */
    fun createAll(connection: SQLiteConnection) = CREATE.forEach(connection::execSQL)
}

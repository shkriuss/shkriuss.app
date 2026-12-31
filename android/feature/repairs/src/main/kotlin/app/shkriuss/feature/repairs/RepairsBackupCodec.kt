package app.shkriuss.feature.repairs

import app.shkriuss.core.backup.BackupRecord
import app.shkriuss.core.backup.UnreadableBackupException
import app.shkriuss.core.data.Record
import app.shkriuss.core.data.RecordIds
import app.shkriuss.core.data.timesAreWithinLimits
import app.shkriuss.feature.repairs.data.EntryEntity
import app.shkriuss.feature.repairs.data.PhotoEntity
import app.shkriuss.feature.repairs.data.ThingEntity
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.util.UUID

/**
 * The content of the three record types, byte for byte as
 * docs/apps/repairs/spec.md, "Backup contents", fixes it. A released app
 * must read it for ever: any change of it is a new data version. The record
 * fields travel in the container. Numbers are big-endian, an ID is its 16
 * bytes, a code is three bytes of ASCII, and a text is its length in two
 * bytes, unsigned, and then its UTF-8.
 *
 * `thing`: the text `name`. Wiped, it is 2 zero bytes.
 *
 * `entry`: `thingId` (16, zero for none), `kind` (1), `day` (4), `costMinor`
 * (8, -1 for none), `currency` (3, zero for none), `photoChanges` (4),
 * `nextDay` (4, -1 for none), `nextMinute` (4, -1 for none), then the texts
 * `title` and `note`.
 *
 * `photo`: `entryId` (16), `position` (1), `size` (4), then the length of
 * `wrappedKey` (2) and its bytes, as they are in the row.
 */
object RepairsBackupCodec {
    private const val ID_LENGTH = 16
    private const val CODE_LENGTH = 3
    private const val ENTRY_LENGTH_WITHOUT_TEXTS = 48
    private const val PHOTO_LENGTH_WITHOUT_KEY = 23

    /** [row] as a record of a backup. */
    fun encode(row: Record<*>): BackupRecord = when (row) {
        is ThingEntity -> BackupRecord(ThingEntity.TABLE, row.record, content(row))
        is EntryEntity -> BackupRecord(EntryEntity.TABLE, row.record, content(row))
        is PhotoEntity -> BackupRecord(PhotoEntity.TABLE, row.record, content(row))
        else -> error("Repairs has only the three record types")
    }

    private fun content(row: ThingEntity): ByteArray {
        val name = row.name.toByteArray(Charsets.UTF_8)
        return ByteBuffer.allocate(Short.SIZE_BYTES + name.size).putPart(name).array()
    }

    private fun content(row: EntryEntity): ByteArray {
        val title = row.title.toByteArray(Charsets.UTF_8)
        val note = row.note.toByteArray(Charsets.UTF_8)
        return ByteBuffer.allocate(ENTRY_LENGTH_WITHOUT_TEXTS + title.size + note.size)
            .put(if (row.thingId == OTHER) ByteArray(ID_LENGTH) else idBytes(row.thingId))
            .put(row.kind.toByte())
            .putInt(row.day)
            .putLong(row.costMinor ?: NONE.toLong())
            .put(codeBytes(row.currency))
            .putInt(row.photoChanges)
            .putInt(row.nextDay ?: NONE)
            .putInt(row.nextMinute ?: NONE)
            .putPart(title)
            .putPart(note)
            .array()
    }

    private fun content(row: PhotoEntity): ByteArray = ByteBuffer.allocate(PHOTO_LENGTH_WITHOUT_KEY + row.wrappedKey.size)
        .put(idBytes(row.entryId))
        .put(row.position.toByte())
        .putInt(row.size.toInt())
        .putPart(row.wrappedKey)
        .array()

    /**
     * The thing, the entry or the photo that [record] holds, with a change
     * number that `takeFromBackup` replaces. It throws
     * [UnreadableBackupException] at anything that Repairs would never have
     * written there (spec, "Backup contents", point 2).
     */
    fun decode(record: BackupRecord): Record<*> {
        // takeFromBackup does not check the form of an ID. That of a photo names its stream on the phone.
        if (!RecordIds.allows(record.fields.id)) throw UnreadableBackupException("a record ID that is not a version 4 UUID")
        if (!record.fields.timesAreWithinLimits) throw UnreadableBackupException("a ${record.type} record with a time outside the limits")
        val fields = Reading(record)
        return when (record.type) {
            ThingEntity.TABLE -> fields.thing().also { fields.end(RepairsRules.mayBeTaken(it)) }
            EntryEntity.TABLE -> fields.entry().also { fields.end(RepairsRules.mayBeTaken(it)) }
            PhotoEntity.TABLE -> fields.photo().also { fields.end(RepairsRules.mayBeTaken(it)) }
            else -> throw UnreadableBackupException("a record of the type ${record.type}")
        }
    }

    /** Reads the fields of the content of [record], one after the other. The arguments below stand in the order of the bytes. */
    private class Reading(private val record: BackupRecord) {
        private val content = ByteBuffer.wrap(record.content)

        fun thing() = ThingEntity(record.fields, NO_CHANGE_NUMBER, name = text())

        fun entry() = EntryEntity(
            record.fields,
            NO_CHANGE_NUMBER,
            thingId = idOrNone(),
            kind = byte(),
            day = int(),
            costMinor = long().takeUnless { it == NONE.toLong() },
            currency = code(),
            photoChanges = int(),
            nextDay = int().takeUnless { it == NONE },
            nextMinute = int().takeUnless { it == NONE },
            title = text(),
            note = text(),
        )

        fun photo() = PhotoEntity(record.fields, NO_CHANGE_NUMBER, entryId = id(), position = byte(), size = int().toLong(), wrappedKey = part())

        /** The content must end here, and what it holds must be allowed. */
        fun end(mayBeTaken: Boolean) {
            if (content.hasRemaining()) throw wrongLength()
            if (!mayBeTaken) throw UnreadableBackupException("a ${record.type} record with a value outside its limits")
        }

        private fun byte(): Int = next(Byte.SIZE_BYTES).get().toInt() and BYTE_MASK

        private fun int(): Int = next(Int.SIZE_BYTES).int

        private fun long(): Long = next(Long.SIZE_BYTES).long

        private fun id(): String = next(ID_LENGTH).let { UUID(it.long, it.long).toString() }

        /** An ID, or [OTHER] for 16 zero bytes. */
        private fun idOrNone(): String = id().takeUnless { it == NO_ID } ?: OTHER

        /** Three bytes as a code. Other bytes than letters give a code that is not in the table of currencies, which `RepairsRules` refuses. */
        private fun code(): String {
            val bytes = bytes(CODE_LENGTH)
            return if (bytes.all { it == 0.toByte() }) "" else String(bytes, Charsets.ISO_8859_1)
        }

        /** Bytes with their length before them. */
        private fun part(): ByteArray = bytes(next(Short.SIZE_BYTES).short.toInt() and SHORT_MASK)

        private fun text(): String = try {
            // A new decoder refuses what is not UTF-8. `String` would put U+FFFD in its place.
            Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(part())).toString()
        } catch (_: CharacterCodingException) {
            throw UnreadableBackupException("a ${record.type} record with a text that is not UTF-8")
        }

        private fun bytes(count: Int): ByteArray = ByteArray(count).also { next(count).get(it) }

        /** The content, once it is certain that [count] bytes are left in it. */
        private fun next(count: Int): ByteBuffer = if (content.remaining() >= count) content else throw wrongLength()

        private fun wrongLength() =
            UnreadableBackupException("a ${record.type} record of ${record.content.size} bytes, which is not the length of its fields")
    }

    private fun idBytes(id: String): ByteArray = UUID.fromString(id).let {
        ByteBuffer.allocate(ID_LENGTH).putLong(it.mostSignificantBits).putLong(it.leastSignificantBits).array()
    }

    /** The three bytes of [code], or three zero bytes for none. */
    private fun codeBytes(code: String): ByteArray {
        if (code.isEmpty()) return ByteArray(CODE_LENGTH)
        return code.toByteArray(Charsets.US_ASCII).also { check(it.size == CODE_LENGTH) { "A code has three letters" } }
    }

    /** [bytes] with their length before them. */
    private fun ByteBuffer.putPart(bytes: ByteArray): ByteBuffer = putShort(bytes.size.toShort()).put(bytes)

    /** What stands for a cost, a day or a time that is not there. None of them is ever negative. */
    private const val NONE = -1
    private const val NO_ID = "00000000-0000-0000-0000-000000000000"
    private const val BYTE_MASK = 0xff
    private const val SHORT_MASK = 0xffff
    private const val NO_CHANGE_NUMBER = 0L
}

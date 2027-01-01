package app.shkriuss.feature.shelf

import app.shkriuss.core.backup.BackupRecord
import app.shkriuss.core.backup.UnreadableBackupException
import app.shkriuss.core.data.Record
import app.shkriuss.core.data.RecordIds
import app.shkriuss.core.data.timesAreWithinLimits
import app.shkriuss.feature.shelf.data.ItemEntity
import app.shkriuss.feature.shelf.data.PhotoEntity
import app.shkriuss.feature.shelf.data.PlaceEntity
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.util.UUID

/**
 * The content of the three record types, byte for byte as
 * docs/apps/shelf/spec.md, "Backup contents", fixes it. A released app must
 * read it for ever: any change of it is a new data version. The record
 * fields travel in the container. Numbers are big-endian, an ID is its 16
 * bytes, and a text or a key is its length in two bytes, unsigned, and then
 * its bytes. A text is in UTF-8.
 *
 * `place`: `name`.
 *
 * `item`: `placeId`, or 16 zero bytes for none, `pieces` (2 bytes),
 * `photoChanges` (4), then `name`, `spot` and `note`.
 *
 * `photo`: `itemId`, `position` (1), `size` (4), then `wrappedKey`.
 */
object ShelfBackupCodec {
    /** [row] as a record of a backup. */
    fun encode(row: Record<*>): BackupRecord = when (row) {
        is PlaceEntity -> BackupRecord(PlaceEntity.TABLE, row.record, content(row))
        is ItemEntity -> BackupRecord(ItemEntity.TABLE, row.record, content(row))
        is PhotoEntity -> BackupRecord(PhotoEntity.TABLE, row.record, content(row))
        else -> error("Shelf has only the three record types")
    }

    private fun content(row: PlaceEntity): ByteArray = bytes(0, row.name.toByteArray()) {}

    private fun content(row: ItemEntity): ByteArray =
        bytes(ID_BYTES + Short.SIZE_BYTES + Int.SIZE_BYTES, row.name.toByteArray(), row.spot.toByteArray(), row.note.toByteArray()) {
            putId(if (row.placeId == NO_PLACE) NO_ID else UUID.fromString(row.placeId))
            putShort(row.pieces.toShort())
            putInt(row.photoChanges)
        }

    private fun content(row: PhotoEntity): ByteArray = bytes(ID_BYTES + Byte.SIZE_BYTES + Int.SIZE_BYTES, row.wrappedKey) {
        putId(UUID.fromString(row.itemId))
        put(row.position.toByte())
        putInt(row.size.toInt())
    }

    /** The numbers and the ID that [first] puts, [length] bytes, then each of [parts] with its length before it. */
    private fun bytes(length: Int, vararg parts: ByteArray, first: ByteBuffer.() -> Unit): ByteArray =
        ByteBuffer.allocate(length + parts.sumOf { Short.SIZE_BYTES + it.size })
            .apply(first)
            .apply { parts.forEach { putShort(it.size.toShort()).put(it) } }
            .array()

    private fun ByteBuffer.putId(id: UUID) {
        putLong(id.mostSignificantBits).putLong(id.leastSignificantBits)
    }

    /**
     * The place, the item or the photo that [record] holds, with a change
     * number that `takeFromBackup` replaces. It throws
     * [UnreadableBackupException] at anything that Shelf would never have
     * written there (spec, "Backup contents", point 2).
     */
    fun decode(record: BackupRecord): Record<*> {
        // takeFromBackup does not check the form of an ID, and that of a photo names its stream on the phone.
        if (!RecordIds.allows(record.fields.id)) throw UnreadableBackupException("a record ID that is not a version 4 UUID")
        if (!record.fields.timesAreWithinLimits) throw UnreadableBackupException("a ${record.type} record with a time outside the limits")
        val fields = Fields(record)
        return when (record.type) {
            PlaceEntity.TABLE -> fields.place().also { fields.end(ShelfRules.mayBeTaken(it)) }
            ItemEntity.TABLE -> fields.item().also { fields.end(ShelfRules.mayBeTaken(it)) }
            PhotoEntity.TABLE -> fields.photo().also { fields.end(ShelfRules.mayBeTaken(it)) }
            else -> throw UnreadableBackupException("a record of the type ${record.type}")
        }
    }

    /** Reads the fields of [record] one after the other. The arguments of each row are read in the order of the bytes. */
    private class Fields(private val record: BackupRecord) {
        private val content = ByteBuffer.wrap(record.content)

        fun place() = PlaceEntity(record.fields, NO_CHANGE_NUMBER, name = text())

        fun item() = ItemEntity(
            record.fields,
            NO_CHANGE_NUMBER,
            placeId = id().let { if (it == NO_ID) NO_PLACE else it.toString() },
            pieces = short(),
            photoChanges = int(),
            name = text(),
            spot = text(),
            note = text(),
        )

        fun photo() = PhotoEntity(
            record.fields,
            NO_CHANGE_NUMBER,
            itemId = id().toString(),
            position = next(Byte.SIZE_BYTES).get().toInt() and BYTE_MASK,
            size = int().toLong(),
            wrappedKey = part(),
        )

        /** The content must end here, and its values must be [allowed]. */
        fun end(allowed: Boolean) {
            if (content.hasRemaining()) throw wrongLength()
            if (!allowed) throw UnreadableBackupException("a ${record.type} record with a value outside its limits")
        }

        private fun id(): UUID = next(ID_BYTES).let { UUID(it.long, it.long) }

        private fun int(): Int = next(Int.SIZE_BYTES).int

        private fun short(): Int = next(Short.SIZE_BYTES).short.toInt() and SHORT_MASK

        /** The next bytes, with their length before them. */
        private fun part(): ByteArray {
            val length = short()
            return ByteArray(length).also { next(length).get(it) }
        }

        private fun text(): String = try {
            // A new decoder refuses what is not UTF-8. `String` would put U+FFFD in its place.
            Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(part())).toString()
        } catch (_: CharacterCodingException) {
            throw UnreadableBackupException("a ${record.type} record with a text that is not UTF-8")
        }

        /** The content, if [length] more bytes of it are there. */
        private fun next(length: Int): ByteBuffer = if (content.remaining() >= length) content else throw wrongLength()

        private fun wrongLength() =
            UnreadableBackupException("a ${record.type} record of ${record.content.size} bytes, which is not the length of its fields")
    }

    /** What stands in an item's content for no place. No record has this ID: it is no version 4 UUID. */
    private val NO_ID = UUID(0, 0)

    private const val ID_BYTES = 16
    private const val BYTE_MASK = 0xff
    private const val SHORT_MASK = 0xffff
    private const val NO_CHANGE_NUMBER = 0L
}

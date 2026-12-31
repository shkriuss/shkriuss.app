package app.shkriuss.feature.trades

import app.shkriuss.core.backup.BackupRecord
import app.shkriuss.core.backup.UnreadableBackupException
import app.shkriuss.core.data.Record
import app.shkriuss.core.data.RecordIds
import app.shkriuss.core.data.timesAreWithinLimits
import app.shkriuss.feature.trades.data.FillEntity
import app.shkriuss.feature.trades.data.SettingsEntity
import app.shkriuss.feature.trades.data.TradeEntity
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.util.UUID

/**
 * The content of the three record types, byte for byte as
 * docs/apps/trades/spec.md, "Backup contents", fixes it. A released app
 * must read it for ever: any change of it is a new data version. The record
 * fields travel in the container. Numbers are big-endian, a code is three
 * bytes of ASCII, and a text is its length in two bytes, unsigned, and then
 * its UTF-8.
 *
 * `trade`: `currency` (3), `fillChanges` (4), then the texts `asset`,
 * `reason` and `lesson`. Wiped, it is 13 zero bytes.
 *
 * `fill`, 47 bytes: `tradeId` (16), `side` (1), `day` (4), `minuteOfDay`
 * (2), `quantity` (8), `price` (8), `feeMinor` (8). Wiped, all but the
 * `tradeId` is zero.
 *
 * `settings`: `currency` (3).
 */
object TradesBackupCodec {
    private const val TRADE_LENGTH_WITHOUT_TEXTS = 13
    private const val FILL_LENGTH = 47
    private const val CODE_LENGTH = 3

    /** [row] as a record of a backup. */
    fun encode(row: Record<*>): BackupRecord = when (row) {
        is TradeEntity -> BackupRecord(TradeEntity.TABLE, row.record, content(row))
        is FillEntity -> BackupRecord(FillEntity.TABLE, row.record, content(row))
        is SettingsEntity -> BackupRecord(SettingsEntity.TABLE, row.record, codeBytes(row.currency))
        else -> error("Trades has only the three record types")
    }

    private fun content(row: TradeEntity): ByteArray {
        val texts = listOf(row.asset, row.reason, row.lesson).map { it.toByteArray(Charsets.UTF_8) }
        return ByteBuffer.allocate(TRADE_LENGTH_WITHOUT_TEXTS + texts.sumOf { it.size })
            .put(codeBytes(row.currency))
            .putInt(row.fillChanges)
            .apply { texts.forEach { putShort(it.size.toShort()).put(it) } }
            .array()
    }

    private fun content(row: FillEntity): ByteArray {
        val tradeId = UUID.fromString(row.tradeId)
        return ByteBuffer.allocate(FILL_LENGTH)
            .putLong(tradeId.mostSignificantBits)
            .putLong(tradeId.leastSignificantBits)
            .put(row.side.toByte())
            .putInt(row.day)
            .putShort(row.minuteOfDay.toShort())
            .putLong(row.quantity)
            .putLong(row.price)
            .putLong(row.feeMinor)
            .array()
    }

    /**
     * The trade, the buy or sell, or the settings that [record] holds, with
     * a change number that `takeFromBackup` replaces. It throws
     * [UnreadableBackupException] at anything that Trades would never have
     * written there (spec, "Backup contents", point 2).
     */
    fun decode(record: BackupRecord): Record<*> {
        // takeFromBackup does not check the form of an ID.
        if (!RecordIds.allows(record.fields.id)) throw UnreadableBackupException("a record ID that is not a version 4 UUID")
        if (!record.fields.timesAreWithinLimits) throw UnreadableBackupException("a ${record.type} record with a time outside the limits")
        return when (record.type) {
            TradeEntity.TABLE -> decodeTrade(record).also { checkLimits(TradesRules.mayBeTaken(it), record) }
            FillEntity.TABLE -> decodeFill(record).also { checkLimits(TradesRules.mayBeTaken(it), record) }
            SettingsEntity.TABLE -> decodeSettings(record).also { checkLimits(TradesRules.mayBeTaken(it), record) }
            else -> throw UnreadableBackupException("a record of the type ${record.type}")
        }
    }

    private fun decodeTrade(record: BackupRecord): TradeEntity {
        if (record.content.size < TRADE_LENGTH_WITHOUT_TEXTS) throw wrongLength(record)
        val content = ByteBuffer.wrap(record.content)
        // The arguments are read in the order of the bytes, here and in decodeFill.
        return TradeEntity(
            record.fields,
            NO_CHANGE_NUMBER,
            currency = content.code(),
            fillChanges = content.int,
            asset = content.text(record),
            reason = content.text(record),
            lesson = content.text(record),
        ).also { if (content.hasRemaining()) throw wrongLength(record) }
    }

    private fun decodeFill(record: BackupRecord): FillEntity {
        if (record.content.size != FILL_LENGTH) throw wrongLength(record)
        val content = ByteBuffer.wrap(record.content)
        return FillEntity(
            record.fields,
            NO_CHANGE_NUMBER,
            tradeId = UUID(content.long, content.long).toString(),
            side = content.get().toInt() and BYTE_MASK,
            day = content.int,
            minuteOfDay = content.short.toInt() and SHORT_MASK,
            quantity = content.long,
            price = content.long,
            feeMinor = content.long,
        )
    }

    private fun decodeSettings(record: BackupRecord): SettingsEntity {
        if (record.content.size != CODE_LENGTH) throw wrongLength(record)
        return SettingsEntity(record.fields, NO_CHANGE_NUMBER, ByteBuffer.wrap(record.content).code())
    }

    /** The three bytes of [code], or three zero bytes for the `""` of a wiped trade. */
    private fun codeBytes(code: String): ByteArray {
        if (code.isEmpty()) return ByteArray(CODE_LENGTH)
        return code.toByteArray(Charsets.US_ASCII).also { check(it.size == CODE_LENGTH) { "A code has three letters" } }
    }

    /** The next three bytes as a code. Other bytes than letters give a code that is not in the table, which `TradesRules` refuses. */
    private fun ByteBuffer.code(): String {
        val bytes = ByteArray(CODE_LENGTH).also { get(it) }
        return if (bytes.all { it == 0.toByte() }) "" else String(bytes, Charsets.ISO_8859_1)
    }

    /** The next text, with its length before it. */
    private fun ByteBuffer.text(record: BackupRecord): String {
        val length = if (remaining() >= Short.SIZE_BYTES) short.toInt() and SHORT_MASK else throw wrongLength(record)
        if (remaining() < length) throw wrongLength(record)
        val bytes = ByteArray(length).also { get(it) }
        return try {
            // A new decoder refuses what is not UTF-8. `String` would put U+FFFD in its place.
            Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
        } catch (_: CharacterCodingException) {
            throw UnreadableBackupException("a ${record.type} record with a text that is not UTF-8")
        }
    }

    private fun checkLimits(areKept: Boolean, record: BackupRecord) {
        if (!areKept) throw UnreadableBackupException("a ${record.type} record with a value outside its limits")
    }

    private fun wrongLength(record: BackupRecord) =
        UnreadableBackupException("a ${record.type} record of ${record.content.size} bytes, which is not the length of its fields")

    private const val BYTE_MASK = 0xff
    private const val SHORT_MASK = 0xffff
    private const val NO_CHANGE_NUMBER = 0L
}

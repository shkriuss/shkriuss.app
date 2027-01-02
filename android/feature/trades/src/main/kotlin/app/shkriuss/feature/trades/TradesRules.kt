package app.shkriuss.feature.trades

import app.shkriuss.core.data.RecordIds
import app.shkriuss.core.data.isDeleted
import app.shkriuss.core.money.Currencies
import app.shkriuss.feature.trades.data.FillEntity
import app.shkriuss.feature.trades.data.SettingsEntity
import app.shkriuss.feature.trades.data.TradeEntity

/** The limits of docs/apps/trades/spec.md, "Data" and "Counts", but those of a price and a quantity ([HundredMillionths], [FillValue]). */
object TradesLimits {
    /** No form of a new trade opens while this many are shown. A restore, sync or Undo can bring more. */
    const val MOST_TRADES: Int = 10_000

    /** No form of a new buy or sell opens while this many are shown. A restore, sync or Undo can bring more. */
    const val MOST_FILLS: Int = 50_000

    /** The largest fee, in minor units: 9,999,999,999.99 USD. */
    const val MOST_FEE_MINOR: Long = 999_999_999_999L

    /** The minutes of a day, after midnight. */
    val MINUTES: IntRange = 0..1_439
}

/** Why a text is refused at Save: the words under its field. */
enum class TextProblem {
    /** "Enter the asset, such as AAPL." A reason and a lesson may be empty. */
    EMPTY,

    /** "An asset has at most 40 characters.", and the same for a reason and a lesson with 2,000. */
    TOO_LONG,
}

/** The three texts of a trade and what each may hold (docs/apps/trades/spec.md, "Rules of the three forms", rules 2 to 4). */
enum class TradeText(
    /** The most characters, in code points. */
    val most: Int,
    /** True for a text of one line, which may not be empty. */
    private val isName: Boolean,
) {
    /** The asset's name: one line, in which line breaks and control characters become spaces. */
    ASSET(40, isName = true),

    /** Why the trade was opened, on as many lines as it needs. */
    REASON(2_000, isName = false),

    /** What the user learned, as [REASON]. */
    LESSON(2_000, isName = false),
    ;

    /** [typed] as its field keeps it. */
    fun inField(typed: String): String =
        if (isName) {
            typed.replace(BREAK_OR_CONTROL, " ")
        } else {
            typed.replace(CARRIAGE_RETURN, "\n").filter { it == '\n' || !it.isISOControl() }
        }

    /** [typed] as it is stored: without the spaces and line breaks at both ends. */
    fun toStore(typed: String): String = inField(typed).trim { it in SPACES }

    /** Why [typed] cannot be stored, or null if it can. */
    fun problemOf(typed: String): TextProblem? {
        val text = toStore(typed)
        return when {
            isName && text.isEmpty() -> TextProblem.EMPTY
            text.codePointCount(0, text.length) > most -> TextProblem.TOO_LONG
            else -> null
        }
    }

    /** True if [text] is within the limits of its column. */
    fun allows(text: String): Boolean = toStore(text) == text && problemOf(text) == null

    private companion object {
        /** `\r\n` is one line break. The last two are Unicode's own line breaks. */
        val BREAK_OR_CONTROL = Regex("\\r\\n|[\\p{Cc}\\u2028\\u2029]")
        val CARRIAGE_RETURN = Regex("\\r\\n?")

        /**
         * Unicode's space separators and line breaks. Android's own answer
         * changed between 16 and 17, for U+180E: then one phone would refuse
         * the text that another one stored, in a backup and in sync.
         */
        val SPACES = (listOf('\n', ' ', '\u00A0', '\u1680', '\u2028', '\u2029', '\u202F', '\u205F', '\u3000') + ('\u2000'..'\u200A')).toSet()
    }
}

/**
 * The limits of every column of the three tables, also the one that joins
 * a quantity and a price, the wiped form of each table, and which settings
 * record counts (docs/apps/trades/spec.md, "Data"). The repository never
 * writes a value outside them, and a restore or sync takes none.
 */
object TradesRules {
    /** True if the content of the trade [row] is within the limits. */
    fun isAllowed(row: TradeEntity): Boolean =
        TradeText.ASSET.allows(row.asset) &&
            Currencies.isCode(row.currency) &&
            TradeText.REASON.allows(row.reason) &&
            TradeText.LESSON.allows(row.lesson) &&
            row.fillChanges >= 0

    /** True if the content of the buy or sell [row] is within the limits. Nothing here needs its trade, since sync can bring it first. */
    fun isAllowed(row: FillEntity): Boolean =
        RecordIds.allows(row.tradeId) &&
            Side.ofCode(row.side) != null &&
            row.day in TradeDays.STORED &&
            row.minuteOfDay in TradesLimits.MINUTES &&
            row.quantity in 1..HundredMillionths.MOST &&
            row.price in 0..HundredMillionths.MOST &&
            row.feeMinor in 0..TradesLimits.MOST_FEE_MINOR &&
            FillValue.isAllowed(row.quantity, row.price)

    /** True if the content of the settings [row] is within the limits. */
    fun isAllowed(row: SettingsEntity): Boolean = Currencies.isCode(row.currency)

    /** The trade [row] with its content in the wiped form. */
    fun wiped(row: TradeEntity): TradeEntity = row.copy(asset = "", currency = "", reason = "", lesson = "", fillChanges = 0)

    /** The buy or sell [row] with its content in the wiped form, in which it still names its trade. */
    fun wiped(row: FillEntity): FillEntity = row.copy(side = 0, day = 0, minuteOfDay = 0, quantity = 0, price = 0, feeMinor = 0)

    /**
     * True if a restore or sync may take the trade [row]: its content is
     * within the limits, or it is deleted and exactly in the wiped form
     * ("The wiped form", points 1 and 2). Its record fields are not checked
     * here.
     */
    fun mayBeTaken(row: TradeEntity): Boolean = isAllowed(row) || (row.record.isDeleted && row == wiped(row))

    /** As for a trade. A wiped buy or sell still names a trade. */
    fun mayBeTaken(row: FillEntity): Boolean =
        isAllowed(row) || (row.record.isDeleted && row == wiped(row) && RecordIds.allows(row.tradeId))

    /** True if a restore or sync may take the settings [row]. A deleted one is refused: Trades never deletes one. */
    fun mayBeTaken(row: SettingsEntity): Boolean = isAllowed(row) && !row.record.isDeleted

    /**
     * The settings record in use among [records]: the newest that is not
     * deleted, and of two with the same `updatedAt` the larger `id`, on
     * every phone. Null if there is none.
     */
    fun settingsInUse(records: List<SettingsEntity>): SettingsEntity? =
        records.filterNot { it.record.isDeleted }.maxWithOrNull(compareBy({ it.record.updatedAt }, { it.record.id }))
}

package app.shkriuss.feature.budget

import app.shkriuss.core.data.RecordIds
import app.shkriuss.core.data.RepairedText
import app.shkriuss.core.data.isDeleted
import app.shkriuss.core.money.Currencies
import app.shkriuss.feature.budget.data.CategoryEntity
import app.shkriuss.feature.budget.data.EntryEntity
import app.shkriuss.feature.budget.data.MonthLimitEntity
import app.shkriuss.feature.budget.data.SettingsEntity

/** The limits of docs/apps/budget/spec.md: of a name, a note, an amount, a day, a month and the number of records. */
object BudgetLimits {
    /** **New category** adds none while this many are not deleted ("Counts"). A restore or sync can bring more. */
    const val MOST_CATEGORIES: Int = 100

    /** The form adds no entry while this many are not deleted ("Counts"). A restore or sync can bring more. */
    const val MOST_ENTRIES: Int = 100_000

    /** The longest category name, in Unicode code points. */
    const val MOST_NAME_CODE_POINTS: Int = 40

    /** The longest note, in Unicode code points. */
    const val MOST_NOTE_CODE_POINTS: Int = 100

    /** The largest amount, in minor units: 9,999,999,999.99 GEL, 999,999,999,999 JPY (ADR 0048). */
    const val MOST_AMOUNT_MINOR: Long = 999_999_999_999L

    /** The amounts an entry or a limit can hold, in minor units. */
    val AMOUNTS: LongRange = 1L..MOST_AMOUNT_MINOR
}

/** Why a name or a note is refused: the words under the field. */
enum class TextProblem {
    /** "Enter a name." A note may be empty. */
    EMPTY,

    /** "A name has at most 40 characters." or "A note has at most 100 characters." */
    TOO_LONG,
}

/**
 * A line of text the user types, a category name or a note: up to
 * [mostCodePoints] code points, one line, with no space at either end, as
 * Reminders' title (docs/apps/budget/spec.md, "The entry form", rule 2,
 * and "The category dialog"). A note may be empty, a name may not.
 */
class TextRules(private val mostCodePoints: Int, private val mayBeEmpty: Boolean) {
    /** The text as stored, from what the user typed: on one line, without the spaces at either end. */
    fun clean(typed: String): String = oneLine(typed).trim()

    /** [typed] on one line: each line break becomes a space. The field has one line. */
    fun oneLine(typed: String): String =
        buildString(typed.length) { typed.forEach { append(if (it in LINE_BREAKS) ' ' else it) } }

    /** Why the text of [typed] is refused, or null if it is not. */
    fun problemOf(typed: String): TextProblem? {
        val text = clean(typed)
        return when {
            text.isEmpty() && !mayBeEmpty -> TextProblem.EMPTY
            text.codePointCount(0, text.length) > mostCodePoints -> TextProblem.TOO_LONG
            else -> null
        }
    }

    /** True if [text] is as it is stored: within its limits, on one line, without spaces at either end. */
    fun isStored(text: String): Boolean = text == clean(text) && text.none { it in LINE_BREAKS } && problemOf(text) == null

    /** [stored], which an older version may have stored outside the limits, within them (ADR 0061). */
    fun repaired(stored: String): String = when {
        isStored(stored) -> stored
        mayBeEmpty -> RepairedText.of(stored, mostCodePoints, ::clean)
        else -> RepairedText.ofName(stored, mostCodePoints, ::clean)
    }

    /** The rules of a name and of a note. */
    companion object {
        /** A category's name: 1 to 40 code points. */
        val NAME: TextRules = TextRules(BudgetLimits.MOST_NAME_CODE_POINTS, mayBeEmpty = false)

        /** An entry's note: 0 to 100 code points. */
        val NOTE: TextRules = TextRules(BudgetLimits.MOST_NOTE_CODE_POINTS, mayBeEmpty = true)

        /** The characters that end a line. */
        private val LINE_BREAKS = setOf('\n', '\r', '\u000B', '\u000C', '\u0085', ' ', ' ')
    }
}

/**
 * The limits of every column of the four tables, also the rules that join
 * two columns, and the wiped form of each (docs/apps/budget/spec.md,
 * "Data" and "Every stored value has limits"). The repository never
 * writes a value outside them, and a restore refuses one.
 */
object BudgetRules {
    /** True if the category [row] can be stored, not deleted. Its record fields are not checked here. */
    fun isStored(row: CategoryEntity): Boolean = TextRules.NAME.isStored(row.name) && Kind.ofCode(row.kind) != null

    /** True if the entry [row] can be stored, not deleted. Its record fields are not checked here. */
    fun isStored(row: EntryEntity): Boolean =
        Kind.ofCode(row.kind) != null &&
            row.amountMinor in BudgetLimits.AMOUNTS &&
            Currencies.isCode(row.currency) &&
            isCategoryId(row.categoryId) &&
            row.day in Days.RANGE &&
            TextRules.NOTE.isStored(row.note)

    /**
     * True if the limit [row] can be stored, not deleted: it names a
     * category, counts from a month the month bar shows, and has an amount
     * with its currency, or neither ("no limit").
     */
    fun isStored(row: MonthLimitEntity): Boolean =
        RecordIds.allows(row.categoryId) &&
            row.fromMonth in Months.RANGE &&
            if (row.amountMinor == null) row.currency.isEmpty() else row.amountMinor in BudgetLimits.AMOUNTS && Currencies.isCode(row.currency)

    /** True if the settings [row] can be stored. A settings record is never deleted. */
    fun isStored(row: SettingsEntity): Boolean = Currencies.isCode(row.currency)

    /** The category [row], not deleted, with its name within the limits, as the sweep repairs it (ADR 0061). */
    fun repaired(row: CategoryEntity): CategoryEntity = row.copy(name = TextRules.NAME.repaired(row.name))

    /** The entry [row], not deleted, with its note within the limits, as the sweep repairs it (ADR 0061). */
    fun repaired(row: EntryEntity): EntryEntity = row.copy(note = TextRules.NOTE.repaired(row.note))

    /**
     * The category [row] as a restore takes it from a backup of an older
     * version: its name without the spaces at the ends, and not empty (ADR
     * 0061). A deleted one with an empty name stays as it is: it may be in
     * the wiped form.
     */
    fun ofBackup(row: CategoryEntity): CategoryEntity {
        val name = row.name.trim()
        return row.copy(name = if (name.isEmpty() && !row.record.isDeleted) RepairedText.FOR_AN_EMPTY_NAME else name)
    }

    /** The entry [row] as a restore takes it from a backup of an older version: its note without the spaces at the ends (ADR 0061). */
    fun ofBackup(row: EntryEntity): EntryEntity = row.copy(note = row.note.trim())

    /**
     * True if a restore may take the category [row]: its content is within
     * the limits, deleted or not, or it is deleted and exactly in its wiped
     * form. A deleted category that is partly wiped is refused (spec, "The
     * wiped form", point 2). Its record fields are not checked here.
     */
    fun mayBeTaken(row: CategoryEntity): Boolean = isStored(row) || (row.record.isDeleted && row == wiped(row))

    /** True if a restore may take the entry [row], as for a category: within the limits, or deleted and exactly wiped. */
    fun mayBeTaken(row: EntryEntity): Boolean = isStored(row) || (row.record.isDeleted && row == wiped(row))

    /** True if a restore may take the limit [row], as for a category: within the limits, or deleted and exactly wiped. */
    fun mayBeTaken(row: MonthLimitEntity): Boolean = isStored(row) || (row.record.isDeleted && row == wiped(row))

    /**
     * True if a restore may take the settings [row]: within the limits and
     * not deleted. Budget never deletes a settings record, so a deleted one
     * would wait for a wipe that cannot come (spec, "Table `settings`").
     */
    fun mayBeTaken(row: SettingsEntity): Boolean = isStored(row) && !row.record.isDeleted

    /** True if [categoryId] is [NO_CATEGORY] or can be the ID of a category ([RecordIds]). */
    fun isCategoryId(categoryId: String): Boolean = categoryId == NO_CATEGORY || RecordIds.allows(categoryId)

    /** [row] in its wiped form: `name` `""`, `kind` 0 (spec, "The wiped form"). The record fields stay. */
    fun wiped(row: CategoryEntity): CategoryEntity = row.copy(name = "", kind = 0)

    /** [row] in its wiped form: every content column empty or 0 (spec, "The wiped form"). The record fields stay. */
    fun wiped(row: EntryEntity): EntryEntity = row.copy(kind = 0, amountMinor = 0, currency = "", categoryId = "", day = 0, note = "")

    /** [row] in its wiped form: no category, month 0, an amount of 0 and no currency (spec, "The wiped form"). The record fields stay. */
    fun wiped(row: MonthLimitEntity): MonthLimitEntity = row.copy(categoryId = "", fromMonth = 0, amountMinor = 0, currency = "")

    /**
     * The settings record in use: not deleted, the newest `updatedAt`, and
     * of two with the same `updatedAt`, the larger `id`, as in Water
     * (spec, "Table `settings`"). Null if there is none: then the default
     * currency counts.
     */
    fun settingsInUse(records: List<SettingsEntity>): SettingsEntity? =
        records.filter { it.record.deletedAt == null }
            .maxWithOrNull(compareBy<SettingsEntity>({ it.record.updatedAt }, { it.record.id }))

    /**
     * The limit that counts in [month] among [limits], which are those of
     * one category that are not deleted (spec, "Limits", point 1): the
     * latest `fromMonth` that is [month] or earlier; of two with the same
     * `fromMonth`, the later `updatedAt`, then the larger `id`. Null if
     * none counts. One with no amount counts too: then the category has
     * no limit that month.
     */
    fun limitThatCounts(limits: List<MonthLimit>, month: Int): MonthLimit? =
        limits.filter { it.fromMonth <= month }
            .maxWithOrNull(compareBy<MonthLimit>({ it.fromMonth }, { it.updatedAt }, { it.id }))
}

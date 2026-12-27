package app.shkriuss.feature.budget

import app.shkriuss.core.money.CurrencyDialogOpener
import app.shkriuss.core.money.Money
import java.time.LocalDate

/**
 * The `categoryId` of an entry in No category, the fixed group of entries
 * that name no category. No category is no record (docs/apps/budget/spec.md,
 * "Words used on this page").
 */
const val NO_CATEGORY: String = ""

/** Spending or income: the kind of an entry and of a category. */
enum class Kind(
    /** How it is stored: 0 for spending, 1 for income. */
    val code: Int,
) {
    /** Money spent. */
    SPENDING(0),

    /** Money received. */
    INCOME(1),
    ;

    /** How a kind is read back. */
    companion object {
        /** The kind stored as [code], or null for any other number. */
        fun ofCode(code: Int): Kind? = entries.firstOrNull { it.code == code }
    }
}

/** What opened the currency dialog of `core/money`. One opened from the form or the limit dialog closes with it. */
enum class CurrencyOpener : CurrencyDialogOpener {
    /** The row **Currency** of the entry form. */
    FORM,

    /** The row **Currency** of the limit dialog. */
    LIMIT_DIALOG,

    /** The row **Currency** of Settings. */
    SETTINGS,
}

/** One category that the user made, as the screens show it. No category is none of them. */
data class Category(
    /** The record's ID. */
    val id: String,
    /** The name. */
    val name: String,
    /** Spending or income. It never changes. */
    val kind: Kind,
    /** When it was created, in milliseconds since 1970 UTC. Of two names that sort the same, the older comes first. */
    val createdAt: Long,
)

/** One entry, as the screens show it. */
data class Entry(
    /** The record's ID. */
    val id: String,
    /** Spending or income. */
    val kind: Kind,
    /** The amount and its currency. The amount is 1 to 999,999,999,999 minor units ([BudgetLimits.AMOUNTS]). */
    val money: Money,
    /** The `id` of its category as stored, or [NO_CATEGORY]. It may name a category that is deleted or not stored. */
    val categoryId: String,
    /** The day. */
    val day: LocalDate,
    /** The note, perhaps empty. */
    val note: String,
    /** When it was created, in milliseconds since 1970 UTC. Within a day, the latest first. */
    val createdAt: Long,
)

/** A limit of a spending category, from the month it counts from on. */
data class MonthLimit(
    /** The record's ID. */
    val id: String,
    /** The `id` of its category. */
    val categoryId: String,
    /** The first month it counts for ([Months]). */
    val fromMonth: Int,
    /** The limit, or null for "no limit" from [fromMonth] on. */
    val money: Money?,
    /** When it last changed, in milliseconds since 1970 UTC. Of two with the same [fromMonth], the later counts. */
    val updatedAt: Long,
)

/** What a new entry holds, from the form. */
data class NewEntry(
    /** Spending or income. */
    val kind: Kind,
    /** The amount and its currency, within their limits. */
    val money: Money,
    /** The category chosen, or [NO_CATEGORY]. */
    val categoryId: String,
    /** The day, from 1 January 1970 to 31 December 2100. */
    val day: LocalDate,
    /** The note, as stored: within its limits, on one line, without spaces at either end. */
    val note: String,
)

/**
 * What a save of the form changes in a stored entry (docs/apps/budget/spec.md,
 * "The entry form", rule 5). Each part that is null stays as it is stored
 * now. The amount and the currency are one part, and so are the kind and
 * the category, so a save never joins two values that the form did not
 * show together.
 */
data class EntryEdit(
    /** The new amount and currency. */
    val money: Money? = null,
    /** The new kind, with the category the form showed with it. */
    val kindAndCategory: Pair<Kind, String>? = null,
    /** The new day. */
    val day: LocalDate? = null,
    /** The new note, as stored. */
    val note: String? = null,
)

/**
 * The records one month needs, read at one moment, so that a screen never
 * shows a mix of two moments: the categories and the limits that are not
 * deleted, the entries of the month that are not deleted, and the
 * settings currency.
 */
data class MonthRecords(
    /** The month ([Months]). */
    val month: Int,
    /** Every category that is not deleted, in no order. */
    val categories: List<Category>,
    /** Every limit that is not deleted, of every month and category, in no order. */
    val limits: List<MonthLimit>,
    /** The entries of the month that are not deleted, in no order. */
    val entries: List<Entry>,
    /** The settings currency: new entries and limits start in it, and its card comes first. */
    val currency: String,
)

/**
 * The categories that are not deleted and the settings currency, read at
 * one moment, for the entry form.
 */
data class FormRecords(
    /** Every category that is not deleted, in no order. */
    val categories: List<Category>,
    /** The settings currency. */
    val currency: String,
)

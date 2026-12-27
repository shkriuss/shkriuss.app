package app.shkriuss.feature.budget

import app.shkriuss.core.money.Money
import java.math.BigInteger
import java.text.Collator
import java.time.LocalDate
import java.util.Locale

/** A sum of amounts of one currency, in minor units, exact at any size ("Money", point 9). */
data class Total(
    /** The currency's code. */
    val currency: String,
    /** The sum, in minor units. */
    val minor: BigInteger,
)

/** One card of Month: what was spent and received in one currency in the shown month. */
data class CurrencyCard(
    /** The currency's code. */
    val currency: String,
    /** "Spent 1,240.50 GEL", or "Nothing spent" for zero. */
    val spent: BigInteger,
    /** "Income 3,000.00 GEL", or "Nothing received" for zero. */
    val received: BigInteger,
)

/** The line under a category's name, on Month and on the category (docs/apps/budget/spec.md, "Month", points 3 and 4). */
sealed interface CategoryLine {
    /**
     * A spending category with a limit in the shown month: "320.50 of
     * 500.00 GEL · 179.50 left" or "540.50 of 500.00 GEL · 40.50 over",
     * and a progress bar. Then "· Also 40.00 USD" for spending in other
     * currencies.
     */
    data class AgainstLimit(
        /** The spending of the month in the limit's currency. */
        val spent: BigInteger,
        /** The limit. */
        val limit: Money,
        /** What is left, from zero up, or null when over. */
        val left: BigInteger?,
        /** How much the spending is over the limit, or null when it is not. */
        val over: BigInteger?,
        /** The bar, in ten-thousandths of full: from 0 to [Progress.FULL], full when over. */
        val progress: Int,
        /** The spending in each other currency: "· Also 40.00 USD". */
        val also: List<Total>,
    ) : CategoryLine

    /** What was spent or received in each currency, "85.00 GEL · 12.00 USD"; empty for "Nothing spent" or "Nothing received". */
    data class Totals(
        /** Each currency's sum, the settings currency first, then by code. */
        val totals: List<Total>,
    ) : CategoryLine
}

/** The bar of a limit, worked out in minor units ("Limits", point 4). */
object Progress {
    /** A full bar. */
    const val FULL: Int = 10_000

    /** The bar for [spent] of [limit], at most full. [limit] is above zero. */
    fun of(spent: BigInteger, limit: Long): Int =
        spent.multiply(BigInteger.valueOf(FULL.toLong())).divide(BigInteger.valueOf(limit)).min(BigInteger.valueOf(FULL.toLong())).toInt()
}

/** One row of the sections of Month: a category, or No category. */
data class CategoryRow(
    /** The category, or null for No category. */
    val category: Category?,
    /** The section it is in: the category's kind, or the kind of No category's section. */
    val kind: Kind,
    /** The line under the name. */
    val line: CategoryLine,
) {
    /** The `id` that opens it: the category's, or [NO_CATEGORY]. */
    val categoryId: String
        get() = category?.id ?: NO_CATEGORY
}

/** The two sections of Month. */
data class MonthSections(
    /** Each spending category, then No category if it has spending. */
    val spending: List<CategoryRow>,
    /** Each income category, then No category if it has income. */
    val income: List<CategoryRow>,
)

/** One row of an entry, on Entries and on a category. */
data class EntryRow(
    /** The entry. */
    val entry: Entry,
    /** The category it shows under, or null for No category ([BudgetSummaries.categoryOf]). */
    val category: Category?,
)

/** The entries of one day, under the heading "Wednesday 16 December". */
data class EntryDay(
    /** The day. */
    val day: LocalDate,
    /** Its entries, the latest `createdAt` first, then by `id`. */
    val rows: List<EntryRow>,
)

/** The limit of a spending category in the shown month, for its row **Limit** (docs/apps/budget/spec.md, "A category", point 3). */
data class LimitRow(
    /** The limit that counts, or null for "No limit". */
    val money: Money?,
    /** The month it counts from, "From December 2026", while [money] is not null. */
    val fromMonth: Int?,
    /** True in this month or a later one: a tap opens the limit dialog. Else "Past months keep their limit." */
    val canChange: Boolean,
)

/**
 * What Month, Entries and a category show, worked out from the records
 * of one month (docs/apps/budget/spec.md, "Screens"), in minor units and
 * exact sums only. An entry counts in the section of its own kind, in its
 * category when that category is stored, not deleted and of its kind, and
 * else under No category ("Data", table `entry`, points 2 and 3).
 */
object BudgetSummaries {
    /** The order of currencies in a line or of the cards: [settingsCurrency] first, then the others by code. */
    fun currencyOrder(settingsCurrency: String): Comparator<String> = compareBy<String>({ it != settingsCurrency }, { it })

    /** The order of categories: by name in the order of [locale], then `createdAt`, then `id`. */
    fun categoryOrder(locale: Locale): Comparator<Category> {
        val collator = Collator.getInstance(locale)
        return Comparator<Category> { a, b -> collator.compare(a.name, b.name) }.thenBy { it.createdAt }.thenBy { it.id }
    }

    /** The cards of Month: one for each currency that an entry of the month has. */
    fun cards(records: MonthRecords): List<CurrencyCard> {
        val spent = sums(records.entries.filter { it.kind == Kind.SPENDING })
        val received = sums(records.entries.filter { it.kind == Kind.INCOME })
        return (spent.keys + received.keys).sortedWith(currencyOrder(records.currency)).map { currency ->
            CurrencyCard(currency, spent[currency] ?: BigInteger.ZERO, received[currency] ?: BigInteger.ZERO)
        }
    }

    /**
     * The `id` of the category [entry] shows under: its own, when that
     * category is among [categories] (those not deleted) and of the
     * entry's kind, else [NO_CATEGORY].
     */
    fun categoryOf(entry: Entry, categories: Map<String, Category>): String {
        val category = categories[entry.categoryId] ?: return NO_CATEGORY
        return if (category.kind == entry.kind) category.id else NO_CATEGORY
    }

    /** The sections of Month, each category in the order of [locale]. */
    fun sections(records: MonthRecords, locale: Locale): MonthSections {
        val byId = records.categories.associateBy { it.id }
        val entriesOf = records.entries.groupBy { it.kind to categoryOf(it, byId) }
        val ordered = records.categories.sortedWith(categoryOrder(locale))
        fun section(kind: Kind): List<CategoryRow> {
            val rows = ordered.filter { it.kind == kind }.map { category ->
                CategoryRow(category, kind, lineOf(category, kind, entriesOf[kind to category.id].orEmpty(), records))
            }
            val none = entriesOf[kind to NO_CATEGORY].orEmpty()
            return if (none.isEmpty()) rows else rows + CategoryRow(null, kind, lineOf(null, kind, none, records))
        }
        return MonthSections(spending = section(Kind.SPENDING), income = section(Kind.INCOME))
    }

    /** The entries of [kind] that show under [category], or under No category for null, in the month of [records]. */
    fun entriesOf(category: Category?, kind: Kind, records: MonthRecords): List<Entry> {
        val byId = records.categories.associateBy { it.id }
        val id = category?.id ?: NO_CATEGORY
        return records.entries.filter { it.kind == kind && categoryOf(it, byId) == id }
    }

    /**
     * The line under [category], or No category for null, in the section
     * of [kind], for its [entries] of the month: against the limit that
     * counts for a spending category, or each currency's sum.
     */
    fun lineOf(category: Category?, kind: Kind, entries: List<Entry>, records: MonthRecords): CategoryLine {
        val order = currencyOrder(records.currency)
        val sums = sums(entries)
        val limit = category?.let { limitOf(it, records) }
        if (limit == null) {
            return CategoryLine.Totals(sums.entries.sortedWith(compareBy(order) { it.key }).map { Total(it.key, it.value) })
        }
        val spent = sums[limit.currency] ?: BigInteger.ZERO
        val limitMinor = BigInteger.valueOf(limit.minor)
        return CategoryLine.AgainstLimit(
            spent = spent,
            limit = limit,
            left = (limitMinor - spent).takeIf { it.signum() >= 0 },
            over = (spent - limitMinor).takeIf { it.signum() > 0 },
            progress = Progress.of(spent, limit.minor),
            also = sums.filterKeys { it != limit.currency }.entries.sortedWith(compareBy(order) { it.key }).map { Total(it.key, it.value) },
        )
    }

    /**
     * The limit of [category] that counts in the month of [records], or
     * null for none: a limit counts only for a spending category that is
     * stored and not deleted ("Limits", points 1 and 3).
     */
    fun limitOf(category: Category, records: MonthRecords): Money? {
        if (category.kind != Kind.SPENDING) return null
        return BudgetRules.limitThatCounts(records.limits.filter { it.categoryId == category.id }, records.month)?.money
    }

    /**
     * The row **Limit** of the spending [category] in the month of
     * [records], while this month is [thisMonth]. Null for an income
     * category, which has none.
     */
    fun limitRowOf(category: Category, records: MonthRecords, thisMonth: Int): LimitRow? {
        if (category.kind != Kind.SPENDING) return null
        val counting = BudgetRules.limitThatCounts(records.limits.filter { it.categoryId == category.id }, records.month)
        val money = counting?.money
        return LimitRow(money = money, fromMonth = counting?.fromMonth?.takeIf { money != null }, canChange = records.month >= thisMonth)
    }

    /**
     * [entries] grouped by day, the latest day first; within a day the
     * latest `createdAt` first, then by `id` (docs/apps/budget/spec.md,
     * "Entries", point 2). Each row has the category it shows under,
     * among [categories].
     */
    fun days(entries: List<Entry>, categories: List<Category>): List<EntryDay> {
        val byId = categories.associateBy { it.id }
        return entries.sortedWith(compareByDescending<Entry> { it.day }.thenByDescending { it.createdAt }.thenBy { it.id })
            .groupBy { it.day }
            .map { (day, list) -> EntryDay(day, list.map { EntryRow(it, byId[categoryOf(it, byId)]) }) }
    }

    /** Each currency's sum of [entries], in minor units. */
    private fun sums(entries: List<Entry>): Map<String, BigInteger> {
        val sums = HashMap<String, BigInteger>()
        for (entry in entries) sums.merge(entry.money.currency, BigInteger.valueOf(entry.money.minor), BigInteger::add)
        return sums
    }
}

package app.shkriuss.feature.budget

import android.database.SQLException
import androidx.room3.withReadTransaction
import androidx.room3.withWriteTransaction
import app.shkriuss.core.data.Clock
import app.shkriuss.core.data.IdSource
import app.shkriuss.core.data.RecordTimes
import app.shkriuss.core.data.RecordWriter
import app.shkriuss.core.data.WriteAheadFile
import app.shkriuss.core.data.checkpoint
import app.shkriuss.core.data.isDeleted
import app.shkriuss.core.data.readEach
import app.shkriuss.core.data.startedAgain
import app.shkriuss.core.money.Currencies
import app.shkriuss.core.money.Money
import app.shkriuss.feature.budget.data.BudgetDatabase
import app.shkriuss.feature.budget.data.CategoryEntity
import app.shkriuss.feature.budget.data.EntryEntity
import app.shkriuss.feature.budget.data.LimitOfWipedCategory
import app.shkriuss.feature.budget.data.MonthLimitEntity
import app.shkriuss.feature.budget.data.SettingsEntity
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.withContext

/**
 * What **Undo** acts on: the records of one snackbar, each with the change
 * number that the action's write gave it (docs/apps/budget/spec.md, "A
 * press twice or late", Undo). A record changed since then has another
 * change number and stays as it is. When the Undo ends, pressed or not,
 * the records of the action that are still deleted are wiped
 * ([BudgetRepository.wipe]).
 */
class Undo internal constructor(
    /** What the action did. */
    val action: Action,
    /** The records it deleted. */
    internal val steps: List<UndoStep>,
) {
    /** The two actions with **Undo**. */
    enum class Action {
        /** **Delete** in the form: one entry. */
        ENTRY_DELETED,

        /** **Delete category**: the category and all its limits. */
        CATEGORY_DELETED,
    }

    /** The `id` of every record of the action. The sweep leaves them alone while the Undo is open. */
    val ids: Set<String>
        get() = steps.mapTo(HashSet()) { it.id }
}

/** One record that [Undo] acts on, in its table, with the change number the action's write gave it. */
internal data class UndoStep(val table: UndoTable, val id: String, val changeNumber: Long)

/** The tables whose records an [Undo] brings back. */
internal enum class UndoTable { CATEGORY, ENTRY, LIMIT }

/** What a write that may change nothing did. */
enum class Written {
    /** It wrote the change. */
    WRITTEN,

    /** Nothing changed: nothing was written. */
    NOTHING,

    /** The record is deleted or not stored: nothing was written. */
    GONE,
}

/**
 * Deletes and wipes each of [older] with its category's time
 * (`RecordWriter.deleteAndWipeAt`, ADR 0046), inside the caller's
 * transaction (docs/apps/budget/spec.md, "A limit of a deleted
 * category"). Returns how many it wrote.
 */
internal suspend fun RecordWriter<MonthLimitEntity>.deleteWithTheirCategory(older: List<LimitOfWipedCategory>): Int =
    older.count { deleteAndWipeAt(it.id, it.categoryUpdatedAt, BudgetRules::wiped) != null }

/**
 * The categories, entries, limits and settings of Budget. Every write goes
 * through a `RecordWriter`, so it is stamped, gets a change number and
 * never removes a row (docs/architecture/data.md). Every read that shows
 * records leaves deleted ones out. Each action is one transaction
 * (docs/apps/budget/spec.md, "Stopped between two writes").
 *
 * Once a write has begun, it runs to its end, also when its caller is
 * cancelled. A write the database refuses throws its
 * `android.database.SQLException`, and nothing of the action is written
 * (spec, "A write fails").
 *
 * After each write of Budget's own that wrote, outside its transaction, it
 * calls [changed], so that the Sync app is poked (spec, "Pokes").
 * [defaultCurrency] is the settings currency while no settings record is
 * stored: the currency of the phone's region, or USD. It is read when the
 * repository is made and again at each [checkRegion], and the reads that
 * hold the settings currency follow it.
 */
class BudgetRepository(
    private val database: BudgetDatabase,
    clock: Clock,
    ids: IdSource,
    /** Where a checkpoint that could not finish is tried again, so that no caller waits for it. None: it waits for the next wipe or start. */
    background: CoroutineScope? = null,
    checkpoint: suspend () -> Boolean = { database.checkpoint() },
    wait: suspend (Long) -> Unit = { delay(it) },
    /** Called after each write of Budget's own that wrote, outside its transaction. */
    private val changed: () -> Unit = {},
    private val defaultCurrency: () -> String = { Currencies.defaultFor(Locale.getDefault()) },
) {
    private val categories = database.categories()
    private val entries = database.entries()
    private val limits = database.limits()
    private val settings = database.settings()
    private val categoryWriter = RecordWriter(database, categories, clock, ids)
    private val entryWriter = RecordWriter(database, entries, clock, ids)
    private val limitWriter = RecordWriter(database, limits, clock, ids)
    private val settingsWriter = RecordWriter(database, settings, clock, ids)

    /** Cuts the write-ahead file after each wipe and at every start: it holds what was wiped until then. */
    private val writeAhead = WriteAheadFile(background, checkpoint, wait)

    /** The currency of the phone's region as [checkRegion] read it last: the settings currency while no settings record is stored. */
    private val regionCurrency = MutableStateFlow(defaultCurrency())

    /**
     * Reads the phone's region again. While no settings record is stored,
     * the settings currency is the region's, so the screens, a new entry
     * and a new limit follow a change of the region (spec, "Table
     * `settings`"). The screens call it each time Budget comes to the
     * front, which it also does after a change of the region.
     */
    fun checkRegion() {
        regionCurrency.value = defaultCurrency()
    }

    /** The failure of Room to start to watch the tables, once it happened: Budget then cannot follow a write until it starts again ([startedAgain]). */
    private val cannotWatch = MutableStateFlow<SQLException?>(null)

    /**
     * What [read] gives with the region's currency, read again after each
     * write of Budget, of any of the four tables, and after a change of
     * the region ([checkRegion]). A read that fails gives its failure and
     * is tried again until it works ([readEach]). While a table cannot be
     * read at all, the reads start again too ([startedAgain]).
     *
     * It follows every table, also those that [read] does not need: so
     * Room starts to watch them all with the first screen, and a form or a
     * dialog that opens later cannot fail at that start.
     */
    private fun <T> reads(read: suspend (region: String) -> T): Flow<Result<T>> =
        database.invalidationTracker.createFlow(CategoryEntity.TABLE, EntryEntity.TABLE, MonthLimitEntity.TABLE, SettingsEntity.TABLE)
            .combine(regionCurrency) { _, region -> region }
            .readEach(read)
            .startedAgain(cannotWatch) { settings.tryTables() }

    /**
     * The records of [month], all in one read transaction, and again after
     * each write ([reads]). A write of several, such as **Delete
     * category**, a restore or what sync brings, is seen whole.
     */
    fun month(month: Int): Flow<Result<MonthRecords>> {
        val days = Months.daysOf(month)
        return reads { region ->
            database.withReadTransaction {
                MonthRecords(
                    month = month,
                    categories = categories.live().map(::categoryOf),
                    limits = limits.live().map(::limitOf),
                    entries = entries.liveBetween(days.first, days.last).map(::entryOf),
                    currency = currencyOf(settings.live(), region),
                )
            }
        }
    }

    /** The categories and the settings currency, in one read transaction, and again after each write ([reads]). */
    fun formRecords(): Flow<Result<FormRecords>> = reads { region ->
        database.withReadTransaction { FormRecords(categories.live().map(::categoryOf), currencyOf(settings.live(), region)) }
    }

    /** The settings currency, and again after each write ([reads]). */
    fun currency(): Flow<Result<String>> = reads { region -> currencyOf(settings.live(), region) }

    /**
     * The entry [id], and again after each write ([reads]). Null while it
     * is deleted or not stored: a form open on it closes.
     */
    fun entry(id: String): Flow<Result<Entry?>> = reads { findEntry(id) }

    /**
     * The category [id], and again after each write ([reads]). Null while
     * it is deleted or not stored: it closes, and so does a dialog open on
     * it.
     */
    fun category(id: String): Flow<Result<Category?>> = reads { findCategory(id) }

    /**
     * The limit of the category [categoryId] that counts in [month], and
     * again after each write ([reads]): null while none counts, or the one
     * that counts is "no limit". The limit dialog follows it for **No
     * limit**.
     */
    fun limitIn(categoryId: String, month: Int): Flow<Result<Money?>> =
        reads { BudgetRules.limitThatCounts(limits.liveOf(categoryId).map(::limitOf), month)?.money }

    /** The entry with [id], or null if there is none or it is deleted. */
    suspend fun findEntry(id: String): Entry? = entries.find(id)?.takeUnless { it.record.isDeleted }?.let(::entryOf)

    /** The category with [id], or null if there is none or it is deleted. */
    suspend fun findCategory(id: String): Category? = categories.find(id)?.takeUnless { it.record.isDeleted }?.let(::categoryOf)

    /** How many entries are not deleted and name the category [id], in every month: the count of **Delete category**. */
    suspend fun entryCountOf(id: String): Int = entries.liveCountOf(id)

    /**
     * The currencies **In use** in the currency dialog: the settings
     * currency, and each currency of an entry or a limit that is not
     * deleted, read at one moment (spec, "The currency dialog", point 2).
     */
    suspend fun currenciesInUse(): Set<String> = database.withReadTransaction {
        buildSet {
            add(currencyOf(settings.live(), regionCurrency.value))
            addAll(entries.liveCurrencies().filter(Currencies::isCode))
            addAll(limits.liveCurrencies().filter(Currencies::isCode))
        }
    }

    /**
     * **New category**: adds a category named [name] of [kind], unless
     * [BudgetLimits.MOST_CATEGORIES] are kept: then it adds none and
     * returns null.
     */
    suspend fun addCategory(name: String, kind: Kind): Category? = withContext(NonCancellable) {
        database.withWriteTransaction<CategoryEntity?> {
            if (categories.liveCount() >= BudgetLimits.MOST_CATEGORIES) {
                null
            } else {
                categoryWriter.create { fields, number -> stored(CategoryEntity(fields, number, name, kind.code)) }
            }
        }?.let { added ->
            changed()
            categoryOf(added)
        }
    }

    /** **Rename**: gives the category [id] the name [name]. Nothing is written if it had it. */
    suspend fun renameCategory(id: String, name: String): Written = withContext(NonCancellable) {
        val result = database.withWriteTransaction<Written> {
            val before = categories.find(id)?.takeUnless { it.record.isDeleted } ?: return@withWriteTransaction Written.GONE
            val after = categoryWriter.update(id) { stored(it.copy(name = name)) } ?: return@withWriteTransaction Written.GONE
            if (after.changeNumber == before.changeNumber) Written.NOTHING else Written.WRITTEN
        }
        if (result == Written.WRITTEN) changed()
        result
    }

    /**
     * **Delete category**: marks the category [id] and all its limits, of
     * every month, deleted, in one transaction. Its entries are not
     * changed: they show under No category (spec, "Deleting and the
     * wipe", point 7). Their content stays until the Undo ends. Null if it
     * was deleted or not stored.
     *
     * The [Undo] holds the limits in the order of the limit that counts
     * (spec, "Limits", point 1): the oldest `updatedAt` first, then the
     * smaller `id`. Every delete gives them all one new `updatedAt`, so
     * only this order tells [undo] which of two limits of one month
     * counted.
     */
    suspend fun deleteCategory(id: String): Undo? = withContext(NonCancellable) {
        database.withWriteTransaction<Undo?> {
            val category = categoryWriter.markDeleted(id) ?: return@withWriteTransaction null
            val deleted = limits.liveOf(id)
                .sortedWith(compareBy<MonthLimitEntity>({ it.record.updatedAt }, { it.record.id }))
                .mapNotNull { limitWriter.markDeleted(it.record.id) }
            Undo(
                Undo.Action.CATEGORY_DELETED,
                listOf(UndoStep(UndoTable.CATEGORY, id, category.changeNumber)) +
                    deleted.map { UndoStep(UndoTable.LIMIT, it.record.id, it.changeNumber) },
            )
        }?.also { changed() }
    }

    /**
     * Adds [entry], unless [BudgetLimits.MOST_ENTRIES] are kept: then it
     * adds none and returns null. Its category is written as the form
     * chose it, also one that was deleted in that moment: the entry then
     * shows under No category (spec, "The entry form", rule 5).
     */
    suspend fun addEntry(entry: NewEntry): Entry? = withContext(NonCancellable) {
        database.withWriteTransaction<EntryEntity?> {
            if (entries.liveCount() >= BudgetLimits.MOST_ENTRIES) {
                null
            } else {
                entryWriter.create { fields, number ->
                    stored(
                        EntryEntity(
                            fields,
                            number,
                            kind = entry.kind.code,
                            amountMinor = entry.money.minor,
                            currency = entry.money.currency,
                            categoryId = entry.categoryId,
                            day = Days.of(entry.day),
                            note = entry.note,
                        ),
                    )
                }
            }
        }?.let { added ->
            changed()
            entryOf(added)
        }
    }

    /**
     * Changes the entry [id] as [edit] says, and keeps every other part as
     * it is stored now (spec, "The entry form", rule 5). Nothing is
     * written if nothing changed.
     */
    suspend fun changeEntry(id: String, edit: EntryEdit): Written = withContext(NonCancellable) {
        val result = database.withWriteTransaction<Written> {
            val before = entries.find(id)?.takeUnless { it.record.isDeleted } ?: return@withWriteTransaction Written.GONE
            val after = entryWriter.update(id) { stored(edited(it, edit)) } ?: return@withWriteTransaction Written.GONE
            if (after.changeNumber == before.changeNumber) Written.NOTHING else Written.WRITTEN
        }
        if (result == Written.WRITTEN) changed()
        result
    }

    /** **Delete** in the form: marks the entry [id] deleted. Its content stays until the Undo ends. Null if it was deleted or not stored. */
    suspend fun deleteEntry(id: String): Undo? = withContext(NonCancellable) {
        entryWriter.markDeleted(id)?.let { deleted ->
            changed()
            Undo(Undo.Action.ENTRY_DELETED, listOf(UndoStep(UndoTable.ENTRY, id, deleted.changeNumber)))
        }
    }

    /**
     * Sets the limit of the spending category [categoryId] from [month] on
     * to [money], or to "no limit" for null (spec, "Limits", point 2). If
     * the limit that counts in [month] has that `fromMonth`, it is
     * updated; otherwise a new limit is created from [month]. A limit of a
     * later month stays. Nothing is written when the limit that counts is
     * already [money], or when no limit counts and [money] is null.
     * [Written.GONE] if the category is deleted, not stored, or of income.
     */
    suspend fun setLimit(categoryId: String, month: Int, money: Money?): Written = withContext(NonCancellable) {
        require(month in Months.RANGE) { "The months are from January 1970 to December 2100" }
        val result = database.withWriteTransaction<Written> {
            val category = categories.find(categoryId)
            if (category == null || category.record.isDeleted || category.kind != Kind.SPENDING.code) return@withWriteTransaction Written.GONE
            val counting = BudgetRules.limitThatCounts(limits.liveOf(categoryId).map(::limitOf), month)
            val amountMinor = money?.minor
            val currency = money?.currency ?: ""
            when {
                counting?.money == money || (counting == null && money == null) -> Written.NOTHING
                counting != null && counting.fromMonth == month -> {
                    limitWriter.update(counting.id) { stored(it.copy(amountMinor = amountMinor, currency = currency)) }
                    Written.WRITTEN
                }
                else -> {
                    limitWriter.create { fields, number -> stored(MonthLimitEntity(fields, number, categoryId, month, amountMinor, currency)) }
                    Written.WRITTEN
                }
            }
        }
        if (result == Written.WRITTEN) changed()
        result
    }

    /**
     * Chooses [currency] as the settings currency (spec, "Settings"). The
     * first change creates the settings record; every later change updates
     * the record in use. Choosing the currency in use writes nothing: with
     * no settings record, that is the region's as the screens show it.
     */
    suspend fun setCurrency(currency: String): Written = withContext(NonCancellable) {
        require(Currencies.isCode(currency)) { "Not a currency of Budget's table" }
        val result = database.withWriteTransaction<Written> {
            val inUse = BudgetRules.settingsInUse(settings.live())
            when {
                (inUse?.currency ?: regionCurrency.value) == currency -> Written.NOTHING
                inUse == null -> {
                    settingsWriter.create { fields, number -> stored(SettingsEntity(fields, number, currency)) }
                    Written.WRITTEN
                }
                else -> {
                    settingsWriter.update(inUse.record.id) { stored(it.copy(currency = currency)) }
                    Written.WRITTEN
                }
            }
        }
        if (result == Written.WRITTEN) changed()
        result
    }

    /**
     * **Undo**. It acts only on the records of [undo] whose change number
     * is still the one the action gave them, and that are still deleted,
     * in one transaction. Undo may bring a count past its limit. True if
     * it brought anything back.
     *
     * The limits come back in the order the [Undo] holds them, each one
     * at least a millisecond after the one before, so of two limits of one
     * month the one that counted before the delete counts again (spec,
     * "Limits", point 1), also when the clock stands still.
     */
    suspend fun undo(undo: Undo): Boolean = withContext(NonCancellable) {
        val brought = database.withWriteTransaction<Boolean> {
            var lastLimit: MonthLimitEntity? = null
            undo.steps.count { step ->
                when (step.table) {
                    UndoTable.CATEGORY -> categories.find(step.id)?.changeNumber == step.changeNumber && categoryWriter.restore(step.id) != null
                    UndoTable.ENTRY -> entries.find(step.id)?.changeNumber == step.changeNumber && entryWriter.restore(step.id) != null
                    UndoTable.LIMIT -> limits.find(step.id)?.changeNumber == step.changeNumber &&
                        limitWriter.restore(step.id, notBefore = lastLimit?.let(::justAfter) ?: RecordWriter.NO_TIME)?.also { lastLimit = it } != null
                }
            } > 0
        }
        if (brought) changed()
        brought
    }

    /**
     * Wipes the records of [undo] that are still deleted, as its action
     * left them, in one transaction, once its Undo has ended (spec,
     * "Deleting and the wipe", point 3). A record that changed since, such
     * as one brought back and deleted again, is left to its own Undo, or
     * to the sweep at the next start. With a wiped category go, with its
     * time, the older limits of it that sync brought while the Undo was
     * open ("A limit of a deleted category"). Then the write-ahead file is
     * checkpointed. A wipe or a checkpoint that fails is tried again at the
     * next end of an Undo or the next start.
     *
     * [whenWiped] runs last in the transaction: from then on no Undo can
     * bring the records back.
     */
    suspend fun wipe(undo: Undo, whenWiped: () -> Unit = {}) = withContext(NonCancellable) {
        val wiped = database.withWriteTransaction<Int> {
            val ofTheUndo = undo.steps.count { step ->
                when (step.table) {
                    UndoTable.CATEGORY ->
                        categories.find(step.id)?.changeNumber == step.changeNumber && categoryWriter.wipe(step.id, BudgetRules::wiped) != null
                    UndoTable.ENTRY ->
                        entries.find(step.id)?.changeNumber == step.changeNumber && entryWriter.wipe(step.id, BudgetRules::wiped) != null
                    UndoTable.LIMIT ->
                        limits.find(step.id)?.changeNumber == step.changeNumber && limitWriter.wipe(step.id, BudgetRules::wiped) != null
                }
            }
            val withTheirCategory = undo.steps.filter { it.table == UndoTable.CATEGORY }
                .sumOf { limitWriter.deleteWithTheirCategory(limits.olderThanTheirWipedCategory(it.id)) }
            whenWiped()
            ofTheUndo + withTheirCategory
        }
        // The deletions wait on this phone until they are wiped: now they can go.
        if (wiped > 0) changed()
        writeAhead.checkpointOrRetry()
    }

    /**
     * Wipes every deleted record that is not wiped yet, but those of an
     * Undo that is still open, [openUndo], then deletes and wipes, with the
     * category's time, each limit that is older than its deleted and wiped
     * category ("A limit of a deleted category"; a category whose Undo is
     * open is not wiped, so its limits stay), all in one transaction. Then
     * it checkpoints the write-ahead file (spec, "Deleting and the wipe",
     * points 4 and 5). It runs at every start, before a backup lists its
     * records and after a restore, so a stop before a wipe or its
     * checkpoint is mended. If it wrote, the Sync app is poked. Returns
     * false if the checkpoint could not finish now. If the database
     * refuses the wipe, it still checkpoints, then throws the refusal.
     */
    suspend fun sweep(openUndo: Set<String> = emptySet()): Boolean = withContext(NonCancellable) {
        val wiped = try {
            database.withWriteTransaction<Int> {
                categories.deletedNotWipedIds().filter { it !in openUndo }.count { categoryWriter.wipe(it, BudgetRules::wiped) != null } +
                    entries.deletedNotWipedIds().filter { it !in openUndo }.count { entryWriter.wipe(it, BudgetRules::wiped) != null } +
                    limits.deletedNotWipedIds().filter { it !in openUndo }.count { limitWriter.wipe(it, BudgetRules::wiped) != null } +
                    limitWriter.deleteWithTheirCategory(limits.olderThanTheirWipedCategory())
            }
        } catch (refused: SQLException) {
            // The content of an earlier wipe may still be in the write-ahead file.
            writeAhead.checkpointOrRetry()
            throw refused
        }
        if (wiped > 0) changed()
        writeAhead.checkpointOrRetry()
    }

    /**
     * After a page of sync that took a deletion: its content is gone from
     * the tables, so the write-ahead file is checkpointed, as after every
     * wipe (spec, "Deleting and the wipe", point 5). It pokes nothing:
     * sync wrote, not Budget. Returns false if the checkpoint could not
     * finish now; it is tried again as after a wipe.
     */
    internal suspend fun checkpointAfterSync(): Boolean = withContext(NonCancellable) { writeAhead.checkpointOrRetry() }

    /** The settings currency of the stored [records]: the one in use, or the [region]'s. */
    private fun currencyOf(records: List<SettingsEntity>, region: String): String = BudgetRules.settingsInUse(records)?.currency ?: region

    private companion object {
        /** A millisecond after the `updatedAt` of [limit], within the times a record can hold. */
        fun justAfter(limit: MonthLimitEntity): Long = (limit.record.updatedAt + 1).coerceIn(0L, RecordTimes.LAST_MILLIS)

        /** [row] with the parts of [edit] that are not null. */
        fun edited(row: EntryEntity, edit: EntryEdit): EntryEntity {
            var next = row
            edit.money?.let { next = next.copy(amountMinor = it.minor, currency = it.currency) }
            edit.kindAndCategory?.let { (kind, categoryId) -> next = next.copy(kind = kind.code, categoryId = categoryId) }
            edit.day?.let { next = next.copy(day = Days.of(it)) }
            edit.note?.let { next = next.copy(note = it) }
            return next
        }

        fun categoryOf(row: CategoryEntity): Category =
            Category(row.record.id, row.name, Kind.ofCode(row.kind) ?: Kind.SPENDING, row.record.createdAt)

        fun entryOf(row: EntryEntity): Entry = Entry(
            id = row.record.id,
            kind = Kind.ofCode(row.kind) ?: Kind.SPENDING,
            money = Money(row.amountMinor, row.currency),
            categoryId = row.categoryId,
            day = Days.dateOf(row.day),
            note = row.note,
            createdAt = row.record.createdAt,
        )

        fun limitOf(row: MonthLimitEntity): MonthLimit = MonthLimit(
            id = row.record.id,
            categoryId = row.categoryId,
            fromMonth = row.fromMonth,
            money = row.amountMinor?.let { Money(it, row.currency) },
            updatedAt = row.record.updatedAt,
        )

        /** [row], checked against the limits: the repository never writes a value outside them. */
        fun stored(row: CategoryEntity): CategoryEntity = row.also { require(BudgetRules.isStored(it)) { "A category outside its limits" } }

        /** [row], checked against the limits: the repository never writes a value outside them. */
        fun stored(row: EntryEntity): EntryEntity = row.also { require(BudgetRules.isStored(it)) { "An entry outside its limits" } }

        /** [row], checked against the limits: the repository never writes a value outside them. */
        fun stored(row: MonthLimitEntity): MonthLimitEntity = row.also { require(BudgetRules.isStored(it)) { "A limit outside its limits" } }

        /** [row], checked against the limits: the repository never writes a value outside them. */
        fun stored(row: SettingsEntity): SettingsEntity = row.also { require(BudgetRules.isStored(it)) { "A settings record outside its limits" } }
    }
}

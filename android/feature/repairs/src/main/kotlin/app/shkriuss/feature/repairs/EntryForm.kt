package app.shkriuss.feature.repairs

import android.os.Bundle
import app.shkriuss.core.money.AmountProblem
import app.shkriuss.core.money.AmountText
import app.shkriuss.core.money.Currencies
import app.shkriuss.core.money.CurrencyDialogOpener
import app.shkriuss.core.money.DecimalMarks
import app.shkriuss.core.money.Money
import app.shkriuss.core.money.TypedAmount
import app.shkriuss.core.photos.FormPhotos
import app.shkriuss.core.photos.PhotoStep
import app.shkriuss.core.photos.PhotosInForm
import java.time.LocalDate

/** What opens the currency dialog of `core/money` in Repairs. */
enum class CurrencyOpener : CurrencyDialogOpener {
    /** **Currency** in the entry form. The dialog closes with the form. */
    ENTRY_FORM,
}

/** The fields of the entry form, as they are typed and chosen. */
data class EntryFields(
    /** **What was done**. */
    val title: String,
    /** **Repair** or **Service**. */
    val kind: EntryKind,
    /** **Thing**: the `id` that the entry names, or [OTHER]. It stays if that thing is deleted, until the user chooses another. */
    val thingId: String,
    /** **Date**. */
    val day: LocalDate,
    /** **Cost**. Empty for none. */
    val cost: String,
    /** **Currency**: a code of the table, also with no cost. */
    val currency: String,
    /** **Note**. */
    val note: String,
    /** **Next one**, or null for "No next one". */
    val next: NextOne?,
)

/** The words under the fields after a Save that a wrong one refused (docs/apps/repairs/spec.md, "The entry form", rules 1 to 5). */
data class EntryProblems(
    /** Under **What was done**. */
    val title: TextProblem? = null,
    /** Under **Date**: "That day has not come yet." */
    val dayHasNotCome: Boolean = false,
    /** Under **Cost**, in the words of `core/money`. */
    val cost: AmountProblem? = null,
    /** Under **Note**. */
    val note: TextProblem? = null,
    /** Under **Next one**: "That time has passed." */
    val nextHasPassed: Boolean = false,
) {
    /** True if a field is wrong. */
    val any: Boolean
        get() = this != NONE

    /** The words that show now, once the fields have the problems [now]: each changes or goes with its field. New ones wait for the next Save. */
    internal fun following(now: EntryProblems): EntryProblems = EntryProblems(
        title = now.title.takeIf { title != null },
        dayHasNotCome = dayHasNotCome && now.dayHasNotCome,
        cost = now.cost.takeIf { cost != null },
        note = now.note.takeIf { note != null },
        nextHasPassed = nextHasPassed && now.nextHasPassed,
    )

    internal companion object {
        /** Every field is right. */
        val NONE = EntryProblems()
    }
}

/** Why a Save with right fields wrote nothing: the words above the buttons. */
enum class SaveProblem {
    /** "Could not save the entry. Try again." */
    REFUSED,

    /** "Repairs keeps 20,000 entries. Delete some to add more." */
    TOO_MANY_ENTRIES,
}

/** What the form is busy with. It then takes no press and no change. */
enum class FormWork {
    /** **Save** writes. */
    SAVING,

    /** **Log it** opens the form that follows. */
    LOGGING,
}

/** The open entry form, "New entry" or "Edit entry" (docs/apps/repairs/spec.md, "The entry form"). Its photos are in [FormPhotos]. */
data class EntryForm(
    /** The entry that it edits, or null for a new one. */
    val entryId: String?,
    /** The old entry, if **Log it** opened this form. */
    val logged: LoggedEntry? = null,
    /** The fields as the form opened. Save writes what differs. */
    val first: EntryFields,
    /** The cost that it opened with. The text of it follows the phone's language, so the amount stays here too. */
    internal val firstCost: Money? = null,
    /** The fields now. */
    val fields: EntryFields = first,
    /** The words under the fields. */
    val problems: EntryProblems = EntryProblems.NONE,
    /** Goes up with each Save that a wrong field refused. The screen then goes to the first wrong field. */
    val refusals: Int = 0,
    /** Why the last Save wrote nothing, until the next one. */
    val saveProblem: SaveProblem? = null,
    /** True while "Discard your changes?" shows. */
    val asksDiscard: Boolean = false,
    /** What it is busy with, or null. */
    val busyWith: FormWork? = null,
    /** True if the user swiped the sheet away while Save wrote. It shows again only if that Save is refused. */
    val isAway: Boolean = false,
    /** Which form this is, counted from 1. The screen starts each one afresh. */
    val opening: Int = 0,
    /** The `id` of a record that the running Save makes: the new entry, or the first new photo. Null if it makes none. */
    internal val makes: String? = null,
    /** True once the ViewModel is gone while Save writes. If that is refused, the form ends. */
    internal val isLeft: Boolean = false,
) {
    /** True while Save writes. */
    val isSaving: Boolean
        get() = busyWith == FormWork.SAVING

    /** True while it is busy with anything: **Save** and the buttons of **Photos** are off. */
    val isBusy: Boolean
        get() = busyWith != null

    /** True while a press counts. */
    internal val takesPresses: Boolean
        get() = busyWith == null && !asksDiscard

    /** True if a field has another value than it opened with. Spaces that Save cuts count for nothing, and so does a currency with no cost. */
    internal val isTyped: Boolean
        get() = fields.copy(title = first.title, note = first.note, currency = first.currency) != first ||
            TextLimits.TITLE.toStore(fields.title) != first.title ||
            TextLimits.NOTE.toStore(fields.note) != first.note ||
            (fields.cost.isNotEmpty() && fields.currency != first.currency)

    /** What the entry held when the form opened. */
    internal val opened: EntryContent
        get() = contentOf(first, firstCost)

    /** The cost that the fields say, with the decimal [marks] of the phone. A field that was not touched is always right. */
    private fun cost(marks: DecimalMarks): CostRead = when {
        fields.cost == first.cost && fields.currency == first.currency -> CostRead(firstCost)
        fields.cost.isEmpty() -> CostRead(null)
        else -> when (val read = AmountText.read(fields.cost, fields.currency, marks, RepairsRules.MOST_COST_MINOR)) {
            is TypedAmount.Amount -> CostRead(Money(read.minor, fields.currency))
            is TypedAmount.Refused -> CostRead(null, read.problem)
        }
    }

    /** A read of the field **Cost**: the cost, or null for none, or why it is refused. */
    private class CostRead(val cost: Money?, val problem: AmountProblem? = null)

    /** What is wrong in the fields when the phone says [phone]. The date and the next one count only once they are changed. */
    internal fun problemsAt(phone: PhoneReading): EntryProblems = EntryProblems(
        title = TextLimits.TITLE.problemOf(fields.title),
        dayHasNotCome = fields.day != first.day && fields.day > phone.today,
        cost = cost(phone.marks).problem,
        note = TextLimits.NOTE.problemOf(fields.note),
        nextHasPassed = fields.next != null && hasPassed(fields.next, phone),
    )

    /** True if Save refuses [next]: "That time has passed." The one that the form opened with is never refused. */
    internal fun hasPassed(next: NextOne, phone: PhoneReading): Boolean = next != first.next && phone.hasPassed(next)

    /** What Save writes, once no field is wrong. */
    internal fun content(phone: PhoneReading): EntryContent = contentOf(
        fields.copy(title = TextLimits.TITLE.toStore(fields.title), note = TextLimits.NOTE.toStore(fields.note)),
        cost(phone.marks).cost,
    )

    private fun contentOf(fields: EntryFields, cost: Money?) =
        EntryContent(fields.thingId, fields.kind, fields.title, fields.day, cost, fields.note, fields.next)

    internal companion object {
        /** The form of the entry [id], or of a new one, that opens with [content]. Its **Currency** is that of the cost, or [currency]. */
        fun opening(id: String?, content: EntryContent, currency: String, phone: PhoneReading, logged: LoggedEntry? = null): EntryForm = EntryForm(
            entryId = id,
            logged = logged,
            first = EntryFields(
                title = content.title,
                kind = content.kind,
                thingId = content.thingId,
                day = content.day,
                cost = content.cost?.let { AmountText.of(it.minor, it.currency, phone.marks) }.orEmpty(),
                currency = content.cost?.currency ?: currency,
                note = content.note,
                next = content.next,
            ),
            firstCost = content.cost,
        )
    }
}

/** The phone's decimal and grouping marks, for what is typed in **Cost**. */
internal val PhoneReading.marks: DecimalMarks
    get() = DecimalMarks.of(language)

/** What Android keeps of an open entry form while Repairs is in the background. The form comes back from it after a stop. */
internal class KeptForm(
    /** The form. */
    val form: EntryForm,
    /** Its photos, without the new ones: those had only a key in memory. */
    val photos: PhotosInForm,
) {
    companion object {
        /** [form] with its [photos], for Android. */
        fun toBundle(form: EntryForm, photos: PhotosInForm?): Bundle = Bundle().apply {
            putString(ENTRY, form.entryId)
            form.logged?.let {
                putString(LOGGED, it.id)
                putNext(LOGGED, it.next)
            }
            putBundle(FIRST, form.first.toBundle())
            form.firstCost?.let { putLong(FIRST_COST, it.minor) }
            putBundle(FIELDS, form.fields.toBundle())
            putString(MAKES, form.makes)
            putStringArrayList(REMOVED, ArrayList(photos?.removed.orEmpty()))
            // The answer of the picker comes after a stop too. That of the camera also, but its file is gone by then.
            putBoolean(IS_PICKING, photos?.step == PhotoStep.PICKER)
            putBoolean(ARE_LOST, photos != null && (photos.areLost || photos.new.isNotEmpty() || photos.step in LOST_STEPS))
        }

        /** What [toBundle] kept, or null if a part is missing. */
        fun of(kept: Bundle): KeptForm? {
            val entryId = kept.getString(ENTRY)
            val first = kept.getBundle(FIRST)?.toFields() ?: return null
            val logged = kept.getString(LOGGED)?.let { LoggedEntry(it, kept.getNext(LOGGED) ?: return null) }
            return KeptForm(
                EntryForm(
                    entryId = entryId,
                    logged = logged,
                    first = first,
                    firstCost = if (kept.containsKey(FIRST_COST)) Money(kept.getLong(FIRST_COST), first.currency) else null,
                    fields = kept.getBundle(FIELDS)?.toFields() ?: return null,
                    makes = kept.getString(MAKES),
                ),
                PhotosInForm(
                    opening = 0,
                    ownerId = entryId,
                    stored = if (entryId == null) emptyList() else null,
                    removed = kept.getStringArrayList(REMOVED).orEmpty().toSet(),
                    areLost = kept.getBoolean(ARE_LOST),
                    step = if (kept.getBoolean(IS_PICKING)) PhotoStep.PICKER else PhotoStep.NONE,
                ),
            )
        }

        private val LOST_STEPS = setOf(PhotoStep.CAMERA, PhotoStep.MAKING_TAKEN, PhotoStep.MAKING_CHOSEN)

        private const val ENTRY = "entry"
        private const val LOGGED = "logged"
        private const val FIRST = "first"
        private const val FIRST_COST = "firstCost"
        private const val FIELDS = "fields"
        private const val MAKES = "makes"
        private const val REMOVED = "removed"
        private const val IS_PICKING = "isPicking"
        private const val ARE_LOST = "areLost"

        private const val TITLE = "title"
        private const val KIND = "kind"
        private const val THING = "thing"
        private const val DAY = "day"
        private const val COST = "cost"
        private const val CURRENCY = "currency"
        private const val NOTE = "note"
        private const val NEXT = "next"

        private fun EntryFields.toBundle(): Bundle = Bundle().also {
            it.putString(TITLE, title.start())
            it.putInt(KIND, kind.stored)
            it.putString(THING, thingId)
            it.putLong(DAY, day.toEpochDay())
            it.putString(COST, cost.start())
            it.putString(CURRENCY, currency)
            it.putString(NOTE, note.start())
            next?.let { next -> it.putNext(NEXT, next) }
        }

        private fun Bundle.toFields(): EntryFields? = EntryFields(
            title = getString(TITLE) ?: return null,
            kind = EntryKind.of(getInt(KIND)),
            thingId = getString(THING) ?: return null,
            day = LocalDate.ofEpochDay(getLong(DAY)),
            cost = getString(COST) ?: return null,
            currency = getString(CURRENCY)?.takeIf(Currencies::isCode) ?: return null,
            note = getString(NOTE) ?: return null,
            next = getNext(NEXT),
        )

        private fun Bundle.putNext(name: String, next: NextOne) = putLongArray(name + AT, longArrayOf(next.day.toEpochDay(), next.minute.toLong()))

        private fun Bundle.getNext(name: String): NextOne? =
            getLongArray(name + AT)?.let { (day, minute) -> NextOne(LocalDate.ofEpochDay(day), minute.toInt()) }

        private const val AT = "At"

        /** Android keeps so many characters of a typed text. An app that gives it too much to keep is stopped. */
        private const val MOST_KEPT = 10_000

        private fun String.start(): String = if (codePointCount(0, length) <= MOST_KEPT) this else substring(0, offsetByCodePoints(0, MOST_KEPT))
    }
}

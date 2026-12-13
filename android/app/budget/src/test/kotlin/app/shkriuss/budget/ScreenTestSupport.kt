package app.shkriuss.budget

import android.app.Application
import androidx.annotation.StringRes
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.performSemanticsAction
import androidx.room3.executeSQL
import androidx.room3.useWriterConnection
import androidx.test.core.app.ApplicationProvider
import app.shkriuss.feature.budget.BudgetRepository
import app.shkriuss.feature.budget.Category
import app.shkriuss.feature.budget.Entry
import app.shkriuss.feature.budget.Kind
import app.shkriuss.feature.budget.Money
import app.shkriuss.feature.budget.MonthLimit
import app.shkriuss.feature.budget.Months
import app.shkriuss.feature.budget.NO_CATEGORY
import app.shkriuss.feature.budget.NewEntry
import java.time.LocalDate
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

/** The app class of the test. */
val testApp: BudgetTestApp
    get() = ApplicationProvider.getApplicationContext<Application>() as BudgetTestApp

/** The words of string [id] of the app, with [args]. */
fun words(@StringRes id: Int, vararg args: Any): String =
    ApplicationProvider.getApplicationContext<Application>().getString(id, *args)

/** Writes what a test starts with, before the screen starts, as the user would have. */
fun <T> seed(write: suspend BudgetRepository.() -> T): T = runBlocking { testApp.test.services.repository.write() }

/** The day of [THE_TIME]: Wednesday 16 December 2026. */
val TODAY: LocalDate = THE_TIME.toLocalDate()

/** December 2026, the month of [THE_TIME]. */
val DECEMBER: Int = Months.of(TODAY)

/** Adds a category as the category dialog would have. */
suspend fun BudgetRepository.newCategory(name: String, kind: Kind = Kind.SPENDING): Category = checkNotNull(addCategory(name, kind))

/** Adds an entry as the form would have: [minor] units of [currency], in [category] or No category. */
suspend fun BudgetRepository.newEntry(
    minor: Long,
    category: Category? = null,
    note: String = "",
    day: LocalDate = TODAY,
    kind: Kind = category?.kind ?: Kind.SPENDING,
    currency: String = "GEL",
): Entry = checkNotNull(addEntry(NewEntry(kind, Money(minor, currency), category?.id ?: NO_CATEGORY, day, note)))

/** The entries of the month of [day] that are not deleted, as the database holds them now. */
fun storedEntries(day: LocalDate = TODAY): List<Entry> = runBlocking {
    testApp.test.services.repository.month(Months.of(day)).first().entries
}

/** The categories that are not deleted, as the database holds them now. */
fun storedCategories(): List<Category> = runBlocking {
    testApp.test.services.repository.month(DECEMBER).first().categories
}

/** The limits that are not deleted, as the database holds them now. */
fun storedLimits(): List<MonthLimit> = runBlocking {
    testApp.test.services.repository.month(DECEMBER).first().limits
}

/** The settings currency, as the database holds it now. */
fun storedCurrency(): String = runBlocking { testApp.test.services.repository.currency().first() }

/** Every write to the table [table] fails from now on, as on a disk that refuses. */
fun refuseWritesTo(table: String) = runBlocking {
    testApp.test.database.useWriterConnection {
        it.executeSQL("CREATE TRIGGER refuse_insert_$table BEFORE INSERT ON $table BEGIN SELECT RAISE(ABORT, 'refused'); END")
        it.executeSQL("CREATE TRIGGER refuse_update_$table BEFORE UPDATE ON $table BEGIN SELECT RAISE(ABORT, 'refused'); END")
    }
}

/** Waits up to five seconds, for the database, until something matches [matcher]. */
fun ComposeTestRule.waitFor(matcher: SemanticsMatcher, useUnmergedTree: Boolean = false) {
    waitUntil(WAIT_MILLIS) { onAllNodes(matcher, useUnmergedTree).fetchSemanticsNodes().isNotEmpty() }
}

/** Waits until nothing matches [matcher] any more. */
fun ComposeTestRule.waitForGone(matcher: SemanticsMatcher) {
    waitUntil(WAIT_MILLIS) { onAllNodes(matcher).fetchSemanticsNodes().isEmpty() }
}

/** Waits until something shows [text]. */
fun ComposeTestRule.waitForText(text: String, substring: Boolean = false) = waitFor(hasText(text, substring = substring))

/** A field whose error, which TalkBack announces, is [text]. */
fun hasError(text: String): SemanticsMatcher = SemanticsMatcher.expectValue(SemanticsProperties.Error, text)

/** What can be typed in: a text field. */
val IS_EDITABLE: SemanticsMatcher = SemanticsMatcher.keyIsDefined(SemanticsProperties.EditableText)

/** The text field labelled [label]. */
fun field(label: String): SemanticsMatcher = IS_EDITABLE and hasText(label, substring = true)

/**
 * Taps the one thing that can be tapped and shows [text], or is labelled
 * [text] for TalkBack, as an icon button is, as TalkBack does: also below
 * the edge of the window, and without a ripple. It waits for it first.
 */
fun ComposeTestRule.tap(text: String, substring: Boolean = false) =
    tap(hasText(text, substring = substring) or hasContentDescription(text, substring = substring))

/** Taps the one thing that can be tapped with the words of string [id]. */
fun ComposeTestRule.tap(@StringRes id: Int) = tap(words(id))

/** Taps the one thing that can be tapped and matches [matcher], once it shows. */
fun ComposeTestRule.tap(matcher: SemanticsMatcher) {
    val target = matcher and hasClickAction() and !IS_EDITABLE
    waitFor(target)
    onNode(target).tapAsTalkBack()
    waitForIdle()
}

/** A tap as TalkBack makes it. */
fun SemanticsNodeInteraction.tapAsTalkBack(): SemanticsNodeInteraction = performSemanticsAction(SemanticsActions.OnClick)

/** The item that TalkBack reads as words that start with [start], one item that can be tapped. */
fun ComposeTestRule.row(start: String): SemanticsNodeInteraction = onNode(rowMatcher(start))

/** What [row] finds. */
fun rowMatcher(start: String): SemanticsMatcher =
    SemanticsMatcher("TalkBack reads \"$start…\"") { node ->
        node.config.getOrElse(SemanticsProperties.ContentDescription) { emptyList() }.any { it.startsWith(start) }
    } and hasClickAction()

/**
 * Taps the row of the category [name] on Month and waits for its pane. A
 * tapped category opens only once the database has answered for the tap,
 * a moment after the tap.
 */
fun ComposeTestRule.openCategory(name: String) {
    tap(rowMatcher("$name, "))
    waitFor(hasText(name) and isHeading())
}

/** An item that TalkBack reads as exactly [words]. */
fun readsAs(words: String): SemanticsMatcher = SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf(words))

private const val WAIT_MILLIS = 5_000L

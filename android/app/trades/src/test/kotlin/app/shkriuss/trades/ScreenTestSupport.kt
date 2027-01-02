package app.shkriuss.trades

import android.app.Application
import android.provider.Settings
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.room3.executeSQL
import androidx.room3.useWriterConnection
import androidx.test.core.app.ApplicationProvider
import app.shkriuss.core.design.R as DesignR
import app.shkriuss.core.security.R as SecurityR
import app.shkriuss.core.sync.R as SyncR
import app.shkriuss.core.testing.IS_EDITABLE
import app.shkriuss.core.testing.rowMatcher
import app.shkriuss.core.testing.tap
import app.shkriuss.core.testing.waitFor
import app.shkriuss.core.testing.waitForText
import app.shkriuss.core.testing.words
import app.shkriuss.feature.trades.Dealing
import app.shkriuss.feature.trades.FillContent
import app.shkriuss.feature.trades.NewTrade
import app.shkriuss.feature.trades.R
import app.shkriuss.feature.trades.Side
import app.shkriuss.feature.trades.Trade
import app.shkriuss.feature.trades.TradeEdit
import app.shkriuss.feature.trades.TradesRepository
import app.shkriuss.feature.trades.Written
import java.io.File
import java.math.BigDecimal
import java.time.LocalDateTime
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

/** The app class of the test. */
val testApp: TradesTestApp
    get() = ApplicationProvider.getApplicationContext<Application>() as TradesTestApp

/** Writes what a test starts with, or what a sync would bring while a screen shows. */
fun <T> seed(write: suspend TradesRepository.() -> T): T = runBlocking { testApp.test.services.repository.write() }

/** The number [text] in hundred-millionths. */
fun units(text: String): Long = BigDecimal(text).movePointRight(8).longValueExact()

/** A buy of [quantity] at [price], with a fee in minor units. The time is written as "2026-11-12T14:05". */
fun buy(quantity: String, price: String, time: String = "2026-11-12T14:05", feeMinor: Long = 0): FillContent =
    FillContent(Dealing(Side.BUY, units(quantity), units(price)), LocalDateTime.parse(time), feeMinor)

/** A sell of [quantity] at [price], as [buy]. */
fun sell(quantity: String, price: String, time: String = "2026-12-16T10:30", feeMinor: Long = 0): FillContent =
    buy(quantity, price, time, feeMinor).let { it.copy(dealing = it.dealing.copy(side = Side.SELL)) }

/** Adds a trade with [fills] as the forms would have, and gives it as it is stored. */
suspend fun TradesRepository.newTrade(
    asset: String,
    vararg fills: FillContent,
    currency: String = "USD",
    reason: String = "",
    lesson: String = "",
): Trade {
    val id = newTradeId()
    addTrade(id, NewTrade(asset, currency, reason, fills.first()))
    fills.drop(1).forEach { check(addFill(newFillId(), id, it) == Written.WRITTEN) }
    if (lesson.isNotEmpty()) check(changeTrade(id, TradeEdit(lesson = lesson)) == Written.WRITTEN)
    return checkNotNull(findTrade(id))
}

/** The trade of the specification's example, which gave +120.50 USD. */
suspend fun TradesRepository.newAapl(reason: String = "", lesson: String = ""): Trade =
    newTrade("AAPL", buy("10", "100", feeMinor = 100), sell("10", "112.25", feeMinor = 100), reason = reason, lesson = lesson)

/** Every trade that is not deleted, as the database holds it now, the first added first. */
fun storedTrades(): List<Trade> = seed {
    journal().first().getOrThrow().trades.sortedBy { it.createdAt }.map { checkNotNull(findTrade(it.id)) }
}

/** The settings currency, as the database holds it now. */
fun storedCurrency(): String = seed { findCurrency() }

/** Runs [statements] on the database of the test. */
fun sql(vararg statements: String) = runBlocking {
    testApp.test.database.useWriterConnection { connection -> statements.forEach { connection.executeSQL(it) } }
}

/** Every write to [table] fails from now on, as on a disk that refuses. */
fun refuseWritesTo(table: String) = sql(
    "CREATE TRIGGER no_insert_$table BEFORE INSERT ON $table BEGIN SELECT RAISE(ABORT, 'refused'); END",
    "CREATE TRIGGER no_update_$table BEFORE UPDATE ON $table BEGIN SELECT RAISE(ABORT, 'refused'); END",
)

/** Ends [refuseWritesTo]. */
fun acceptWritesTo(table: String) = sql("DROP TRIGGER no_insert_$table", "DROP TRIGGER no_update_$table")

/** The text field labelled [label]. */
fun field(label: String): SemanticsMatcher = IS_EDITABLE and hasText(label, substring = true)

/** Taps the destination with the words of string [label] in the navigation. */
fun ComposeTestRule.destination(label: Int) =
    tap(hasText(words(label)) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected) and !isHeading())

/** Taps the row of the trade of [asset] in the list, and waits for its page. */
fun ComposeTestRule.openTrade(asset: String) {
    tap(rowMatcher("$asset, "))
    waitFor(hasText(asset) and isHeading())
}

/** Opens the menu of the top bar in front. */
fun ComposeTestRule.openMenu() = tap(hasContentDescription(words(DesignR.string.shk_more_options)))

/** Opens the form "Edit trade" from the menu of the open trade. */
fun ComposeTestRule.openTradeForm() {
    openMenu()
    tap(R.string.trades_edit)
    waitFor(hasText(words(R.string.trades_edit_trade)) and isHeading())
}

/** Presses **New trade**, and waits for its form. */
fun ComposeTestRule.openNewTrade() {
    tap(hasContentDescription(words(R.string.trades_new_trade)))
    waitFor(field(words(R.string.trades_asset)))
}

/** Presses **Add a buy or sell** in the open trade, and waits for its form. */
fun ComposeTestRule.openNewFill() {
    tap(hasContentDescription(words(R.string.trades_add_fill)))
    waitForWhatIsOpen()
}

/** Scrolls the open trade to the buy or sell that TalkBack reads as [start] and more, taps it, and waits for its form. */
fun ComposeTestRule.openFill(start: String) {
    waitForText(words(R.string.trades_reason))
    // On a tablet the list of trades is before it.
    onAllNodes(hasScrollToNodeAction()).onLast().performScrollToNode(rowMatcher(start))
    tap(rowMatcher(start))
    waitForWhatIsOpen()
}

/** Waits for the form of a buy or sell with the line under **Quantity**, "Holds 10 now.", which comes a read of the database later than the form. */
private fun ComposeTestRule.waitForWhatIsOpen() {
    waitFor(field(words(R.string.trades_quantity)))
    waitForText(" now.", substring = true)
}

/** Swipes the form's sheet down, as its drag handle's "Dismiss" does for TalkBack. */
fun ComposeTestRule.swipeTheSheetDown() {
    val handle = hasContentDescription(words(DesignR.string.shk_drag_handle))
    waitFor(handle)
    onNode(handle).performSemanticsAction(SemanticsActions.Dismiss)
    waitForIdle()
}

/** The phone's "Use 24-hour format", as in the spec's examples: "14:05". */
fun use24HourClock() {
    Settings.System.putString(ApplicationProvider.getApplicationContext<Application>().contentResolver, Settings.System.TIME_12_24, "24")
}

/**
 * Opens Settings, and waits until it shows all of its sections. The
 * currency comes once the database was read, and Backup, Sync and Security
 * once the keys and the state of sync were, on threads Compose does not
 * wait for.
 */
fun ComposeTestRule.openSettings() {
    destination(R.string.trades_settings)
    waitFor(rowMatcher("${words(R.string.trades_currency)}, "))
    waitForTheKeys()
}

/** Waits until Settings shows Backup, Sync and Security, which come together once the keys and the state of sync were read. */
fun ComposeTestRule.waitForTheKeys() {
    waitFor(rowMatcher("${words(SecurityR.string.sec_settings_app_lock)}, "))
    waitForText(words(SyncR.string.appsync_switch))
}

/** Android cannot read the key file [name] of the test's app from now on: a folder stands in its place. */
fun keyFileCannotBeRead(name: String) {
    val file = File(ApplicationProvider.getApplicationContext<Application>().filesDir, "shk-keys/$name")
    check(file.delete() && file.mkdir()) { "The key file of the test was not there" }
}

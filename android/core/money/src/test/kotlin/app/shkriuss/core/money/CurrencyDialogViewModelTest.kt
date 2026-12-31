package app.shkriuss.core.money

import android.database.SQLException
import app.shkriuss.core.testing.StartedModels
import java.text.Collator
import java.util.Locale
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The currency dialog of every app with money (docs/apps/budget/spec.md,
 * "The currency dialog"): its two lists, the search, what a tap chooses,
 * what closes it, and a database that is slow or cannot be read. Its work
 * runs at once, so each state is there when a call returns.
 */
@RunWith(RobolectricTestRunner::class)
class CurrencyDialogViewModelTest {
    /** What opens the dialog in a made-up app. */
    private enum class Opener : CurrencyDialogOpener { FORM, SETTINGS }

    private val models = StartedModels()
    private val clock = MutableStateFlow(0)
    private var language = Locale.ENGLISH
    private val chosen = mutableListOf<String>()

    @After
    fun close() = models.end()

    /** What the dialog's work did not catch: in an app it closes the app. */
    private val escaped = mutableListOf<Throwable>()
    private val work = Dispatchers.Unconfined + CoroutineExceptionHandler { _, failure -> escaped += failure }

    @After
    fun nothingEscapes() = assertEquals(emptyList<Throwable>(), escaped)

    private fun dialog(currenciesInUse: suspend () -> Set<String>) =
        models.started(CurrencyDialogViewModel(currenciesInUse, clock, work) { language })

    private fun CurrencyDialogViewModel.shown(): CurrencyDialog = checkNotNull(state.value) { "The dialog is closed" }

    private fun List<CurrencyRow>.codes(): List<String> = map { it.code }

    @Test
    fun itListsTheCurrenciesInUseAndAllByName() {
        val dialog = dialog { setOf("USD", "GEL", "JPY") }
        assertNull(dialog.state.value)
        dialog.open(Opener.SETTINGS, "GEL", chosen::add)
        assertEquals("", dialog.shown().search)
        assertEquals("Georgian lari, Japanese yen, US dollar", listOf("GEL", "JPY", "USD"), dialog.shown().inUse.codes())
        assertEquals(Currencies.codes, dialog.shown().all.codes().sorted())
        val names = dialog.shown().all.map { it.name ?: it.code }
        assertEquals(names.sortedWith(Collator.getInstance(Locale.ENGLISH)), names)
    }

    @Test
    fun theSearchKeepsTheRowsOfBothListsThatMatch() {
        val dialog = dialog { setOf("GEL", "USD") }
        dialog.open(Opener.SETTINGS, "GEL", chosen::add)
        dialog.onSearchChange("LARI")
        assertEquals("LARI", dialog.shown().search)
        assertEquals(listOf("GEL"), dialog.shown().inUse.codes())
        assertEquals(listOf("GEL"), dialog.shown().all.codes())
        dialog.onSearchChange("jpy")
        assertEquals(emptyList<String>(), dialog.shown().inUse.codes())
        assertEquals(listOf("JPY"), dialog.shown().all.codes())
        assertEquals(false, dialog.shown().noMatch)
        dialog.onSearchChange("zzzz")
        assertTrue(dialog.shown().noMatch)
    }

    @Test
    fun aTapChoosesOneCurrencyOnceAndClosesTheDialog() {
        val dialog = dialog { setOf("GEL") }
        dialog.open(Opener.SETTINGS, "GEL", chosen::add)
        dialog.choose("ZZZ")
        assertNotNull("A code that is not in the table is not chosen", dialog.state.value)
        dialog.choose("USD")
        assertNull(dialog.state.value)
        dialog.choose("EUR")
        assertEquals(listOf("USD"), chosen)
    }

    @Test
    fun cancelChoosesNothingAndTheNextOpeningStartsAfresh() {
        val dialog = dialog { setOf("GEL") }
        dialog.open(Opener.SETTINGS, "GEL", chosen::add)
        dialog.onSearchChange("usd")
        dialog.cancel()
        assertNull(dialog.state.value)
        dialog.onSearchChange("eur")
        assertNull("Nothing is typed into a closed dialog", dialog.state.value)
        dialog.open(Opener.FORM, "GEL") { }
        assertEquals("", dialog.shown().search)
        dialog.choose("USD")
        assertEquals("What an earlier opening was for gets nothing", emptyList<String>(), chosen)
    }

    @Test
    fun itClosesWithWhatOpenedItAndNothingIsChosen() {
        val dialog = dialog { setOf("GEL") }
        dialog.open(Opener.FORM, "GEL", chosen::add)
        dialog.closeIfOpenedBy(Opener.SETTINGS)
        assertNotNull(dialog.state.value)
        dialog.closeIfOpenedBy(Opener.FORM)
        assertNull(dialog.state.value)
        dialog.choose("USD")
        assertEquals(emptyList<String>(), chosen)
    }

    @Test
    fun itOffersAndChoosesOnlyTheCurrenciesItIsOpenedWith() {
        val dialog = dialog { setOf("USD", "GEL", "JPY") }
        val twoPlaces = Currencies.codes.filter { Currencies.placesOf(it) == 2 }
        dialog.open(Opener.FORM, "USD", twoPlaces.toSet(), chosen::add)
        assertTrue(dialog.shown().offersOnlySome)
        assertEquals("Without the yen, which is in use too", listOf("GEL", "USD"), dialog.shown().inUse.codes())
        assertEquals(twoPlaces, dialog.shown().all.codes().sorted())
        dialog.onSearchChange("jpy")
        assertTrue("The search finds no other currency", dialog.shown().noMatch)
        assertTrue("The dialog still says why", dialog.shown().offersOnlySome)
        dialog.choose("JPY")
        assertNotNull("A currency that is not offered is not chosen", dialog.state.value)
        dialog.choose("EUR")
        assertNull(dialog.state.value)
        assertEquals(listOf("EUR"), chosen)
    }

    @Test
    fun anOpeningWithAllCurrenciesAfterOneWithSomeOffersAll() {
        val dialog = dialog { setOf("USD") }
        dialog.open(Opener.FORM, "USD", setOf("USD"), chosen::add)
        dialog.open(Opener.SETTINGS, "USD", chosen::add)
        assertEquals(false, dialog.shown().offersOnlySome)
        assertEquals(Currencies.codes, dialog.shown().all.codes().sorted())
        dialog.choose("JPY")
        assertEquals(listOf("JPY"), chosen)
    }

    @Test
    fun aRefusedReadLeavesTheFirstCurrencyInUse() {
        val dialog = dialog { throw SQLException("Not now") }
        dialog.open(Opener.FORM, "JPY", chosen::add)
        assertEquals(listOf("JPY"), dialog.shown().inUse.codes())
        dialog.choose("JPY")
        assertEquals(listOf("JPY"), chosen)
    }

    @Test
    fun whatIsTypedWhileTheReadRunsStaysAndALateReadChangesNoOtherOpening() {
        val reads = List(2) { CompletableDeferred<Set<String>>() }
        var opened = 0
        val dialog = dialog { reads[opened++].await() }
        dialog.open(Opener.FORM, "GEL", chosen::add)
        assertEquals("Until the read is done", listOf("GEL"), dialog.shown().inUse.codes())
        dialog.cancel()
        dialog.open(Opener.FORM, "EUR", chosen::add)
        dialog.onSearchChange("e")
        reads[0].complete(setOf("GEL", "SEK"))
        assertEquals("The read of the first opening", listOf("EUR"), dialog.shown().inUse.codes())
        reads[1].complete(setOf("SEK"))
        assertEquals("e", dialog.shown().search)
        assertEquals(listOf("SEK"), dialog.shown().inUse.codes())
    }

    @Test
    fun theNamesFollowThePhonesLanguageAtTheNextReadingOfTheClock() {
        val dialog = dialog { setOf("GEL") }
        dialog.open(Opener.SETTINGS, "GEL", chosen::add)
        val english = dialog.shown().inUse.single().name
        language = Locale.GERMAN
        clock.value++
        val german = dialog.shown().inUse.single().name
        assertEquals(CurrencyNames.nameOf("GEL", Locale.ENGLISH), english)
        assertEquals(CurrencyNames.nameOf("GEL", Locale.GERMAN), german)
        assertTrue("$english and $german", english != german)
    }
}

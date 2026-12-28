package app.shkriuss.feature.trades

import java.math.BigInteger
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The value of a buy or sell and the result of a trade (docs/apps/trades/spec.md, "The result"). */
class TradeSumsTest {
    private fun sums(vararg fills: FillContent, currency: String = "USD"): TradeSums =
        TradeSums.of(fills.mapIndexed { index, fill -> fill.asFill("$index") }, currency)

    private fun value(quantity: String, price: String, currency: String = "USD"): Long = FillValue.minorOf(units(quantity), units(price), currency)

    private fun big(value: Long): BigInteger = BigInteger.valueOf(value)

    @Test
    fun theValueIsRoundedOnceAndAHalfGoesUp() {
        assertEquals(533, value("0.00012345", "43210.55"))
        assertEquals(101, value("3", "0.335"))
        assertEquals("Just below a half", 100, value("1", "1.00499999"))
        assertEquals("A very small one is 0", 0, value("0.00000001", "0.00000001"))
        assertEquals(0, value("10", "0"))
        assertEquals("No decimal places", 13, value("1", "12.5", "JPY"))
        assertEquals("Just below a half", 12, value("1", "12.49999999", "JPY"))
        assertEquals("Three", 1235, value("1", "1.2345", "KWD"))
        assertEquals("Just below a half", 1234, value("1", "1.23449999", "KWD"))
    }

    @Test
    fun theProductHasALimitAndTheValueAtItFits() {
        assertTrue(FillValue.isAllowed(units("1000000"), units("999999.999999")))
        assertTrue(FillValue.isAllowed(units("1"), HundredMillionths.MOST))
        val quantity = units("999999999.999")
        assertTrue("Exactly the most", FillValue.isAllowed(quantity, units("1000")))
        assertFalse("One hundred-millionth more", FillValue.isAllowed(quantity + 1, units("1000")))
        assertFalse(FillValue.isAllowed(HundredMillionths.MOST, HundredMillionths.MOST))
        assertEquals(999_999_999_999_000L, FillValue.minorOf(quantity, units("1000"), "KWD"))
    }

    @Test
    fun theExampleOfTheSpecificationWins() {
        val sums = sums(BOUGHT, SOLD)
        assertTrue(sums.isClosed)
        assertEquals(big(12_050), sums.resultMinor)
        assertEquals(big(100_000), sums.boughtMinor)
        assertEquals(big(112_250), sums.soldMinor)
        assertEquals(big(200), sums.feesMinor)
        assertEquals(big(units("10")), sums.boughtQuantity)
        assertEquals(LocalDate.of(2026, 11, 12), sums.since)
        assertEquals(LocalDate.of(2026, 12, 16), sums.closedOn)
    }

    @Test
    fun aShortTradeGivesTheSameSum() {
        val short = sums(sell("10", "112.25", "2026-11-12T14:05", 100), buy("10", "100", "2026-12-16T10:30", 100))
        assertEquals(big(12_050), short.resultMinor)
    }

    @Test
    fun anOpenTradeHasNoResultAndSaysWhatIsOpen() {
        val held = sums(BOUGHT, sell("3", "112"))
        assertFalse(held.isClosed)
        assertNull(held.resultMinor)
        assertNull(held.closedOn)
        assertEquals(big(units("7")), held.held)
        assertEquals(big(-units("0.00000001")), sums(buy("1", "1"), sell("1.00000001", "1")).held)
    }

    @Test
    fun aTradeWithNoBuyOrSellIsOpen() {
        val none = sums()
        assertFalse(none.isClosed)
        assertNull(none.resultMinor)
        assertNull(none.since)
        assertEquals(BigInteger.ZERO, none.held)
    }

    @Test
    fun theSumsAreExactPast64Bits() {
        val buys = List(20) { buy("9999999999.99999999", "1", feeMinor = TradesLimits.MOST_FEE_MINOR) }
        val open = sums(*buys.toTypedArray())
        assertEquals(big(HundredMillionths.MOST).multiply(big(20)), open.held)
        val closed = sums(*buys.toTypedArray(), *Array(20) { sell("9999999999.99999999", "2") })
        assertTrue("Equal past 64 bits too", closed.isClosed)
        val oneLess = sums(*buys.toTypedArray(), *Array(19) { sell("9999999999.99999999", "2") }, sell("9999999999.99999998", "2"))
        assertFalse(oneLess.isClosed)
        assertEquals(BigInteger.ONE, oneLess.held)
    }

    @Test
    fun theRowsAddUpToTheResultAlsoWhenEachIsRounded() {
        // Each buy is 0.335, so 0.34. The three as one would be 1.005, so 1.01.
        val sums = sums(buy("1", "0.335"), buy("1", "0.335"), buy("1", "0.335"), sell("3", "1"))
        assertEquals(big(102), sums.boughtMinor)
        assertEquals(big(300 - 102), sums.resultMinor)
    }

    @Test
    fun aTradeAddsUpInTheDecimalPlacesOfItsCurrency() {
        fun of(currency: String, vararg fills: FillContent) = sums(*fills, currency = currency).let { listOf(it.boughtMinor, it.soldMinor, it.feesMinor, it.resultMinor) }
        assertEquals("None", listOf(big(1_001), big(1_505), big(80), big(424)), of("JPY", buy("10", "100.05", feeMinor = 50), sell("10", "150.5", feeMinor = 30)))
        assertEquals("Three", listOf(big(12_346), big(15_001), big(375), big(2_280)), of("KWD", buy("10", "1.23455", feeMinor = 250), sell("10", "1.50005", feeMinor = 125)))
    }

    @Test
    fun theFeesOfBothSidesLowerTheResult() {
        assertEquals(big(-300), sums(buy("1", "1", feeMinor = 100), sell("1", "1", feeMinor = 200)).resultMinor)
        assertEquals(Outcome.LOST, Outcome.of(big(-1)))
        assertEquals(Outcome.EVEN, Outcome.of(BigInteger.ZERO))
        assertEquals(Outcome.WON, Outcome.of(BigInteger.ONE))
    }

    @Test
    fun theSpecialCasesOfTheSpecificationWorkOut() {
        // "What to type for special cases".
        assertEquals("Worthless shares", big(-100_000), sums(buy("10", "100"), sell("10", "0")).resultMinor)
        assertEquals("A split of 10 into 20", big(10_000), sums(buy("10", "100"), buy("10", "0"), sell("20", "55")).resultMinor)
        val coins = sums(buy("100000000", "0.00000812", feeMinor = 30), sell("100000000", "0.00000813", feeMinor = 70))
        assertEquals("812.00 + 0.30 and 813.00 - 0.70 are both 812.30", BigInteger.ZERO, coins.resultMinor)
    }

    @Test
    fun theOrderIsByDayThenTimeThenWhenAddedThenId() {
        val ordered = listOf(
            buy("1", "1", "2026-11-11T23:59").asFill("z", createdAt = 9),
            buy("1", "1", "2026-11-12T09:00").asFill("y", createdAt = 8),
            buy("1", "1", "2026-11-12T10:00").asFill("x", createdAt = 1),
            buy("1", "1", "2026-11-12T10:00").asFill("a", createdAt = 2),
            buy("1", "1", "2026-11-12T10:00").asFill("b", createdAt = 2),
        )
        assertEquals(ordered, ordered.reversed().sortedWith(Fill.ORDER))
        val sums = TradeSums.of(ordered.shuffled(), "USD")
        assertEquals("z", sums.first?.id)
        assertEquals("b", sums.last?.id)
    }

    @Test
    fun whatIsHeldNeedsNoCurrency() {
        assertEquals(big(units("7")), listOf(BOUGHT.asFill(), sell("3", "1").asFill()).held())
        assertEquals(BigInteger.ZERO, emptyList<Fill>().held())
    }
}

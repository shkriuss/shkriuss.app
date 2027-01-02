package app.shkriuss.feature.trades

import app.shkriuss.core.data.RecordFields
import app.shkriuss.core.testing.TestIdSource
import app.shkriuss.feature.trades.data.FillEntity
import app.shkriuss.feature.trades.data.SettingsEntity
import app.shkriuss.feature.trades.data.TradeEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The limits of every column, the texts and the wiped forms (docs/apps/trades/spec.md, "Data" and "Rules of the three forms"). */
class TradesRulesTest {
    private val fields = RecordFields(TestIdSource.idNumber(1), createdAt = 1, updatedAt = 1, deletedAt = null)
    private val deleted = fields.copy(updatedAt = 2, deletedAt = 2)
    private val trade = TradeEntity(fields, 1, "AAPL", "USD", "Strong quarter", "", fillChanges = 1)
    private val fill = FillEntity(fields, 1, TestIdSource.idNumber(2), side = 1, day = 20_000, minuteOfDay = 600, quantity = units("10"), price = units("100"), feeMinor = 100)
    private val settings = SettingsEntity(fields, 1, "USD")

    private val face = "\uD83D\uDE00"

    @Test
    fun aTradeWithinItsLimitsIsAllowed() {
        listOf(
            trade,
            trade.copy(asset = "E"),
            trade.copy(asset = face.repeat(40)),
            trade.copy(asset = "EUR / USD"),
            trade.copy(currency = "KWD"),
            trade.copy(reason = "", lesson = ""),
            trade.copy(reason = face.repeat(2_000), lesson = "One\n\nTwo"),
            trade.copy(fillChanges = 0),
            trade.copy(fillChanges = Int.MAX_VALUE),
        ).forEach { assertTrue("$it", TradesRules.isAllowed(it)) }
    }

    @Test
    fun aTradeOutsideALimitIsNot() {
        listOf(
            trade.copy(asset = ""),
            trade.copy(asset = face.repeat(41)),
            trade.copy(asset = " AAPL"),
            trade.copy(asset = "AAPL "),
            trade.copy(asset = "AA\nPL"),
            trade.copy(asset = "AA\u0007PL"),
            trade.copy(asset = "AA\u2028PL"),
            trade.copy(currency = ""),
            trade.copy(currency = "usd"),
            trade.copy(currency = "XAU"),
            trade.copy(reason = "a".repeat(2_001)),
            trade.copy(reason = "One\r\nTwo"),
            trade.copy(reason = "One\u0000"),
            trade.copy(reason = "One\n"),
            trade.copy(lesson = " One"),
            trade.copy(lesson = "a".repeat(2_001)),
            trade.copy(fillChanges = -1),
        ).forEach { assertFalse("$it", TradesRules.isAllowed(it)) }
    }

    @Test
    fun aBuyOrSellWithinItsLimitsIsAllowed() {
        listOf(
            fill,
            fill.copy(side = 0),
            fill.copy(day = 0, minuteOfDay = 0),
            fill.copy(day = 47_846, minuteOfDay = 1439),
            fill.copy(quantity = 1),
            fill.copy(quantity = 999_999_999_999_999_999, price = 0),
            fill.copy(quantity = 1, price = 999_999_999_999_999_999),
            fill.copy(feeMinor = 0),
            fill.copy(feeMinor = 999_999_999_999),
        ).forEach { assertTrue("$it", TradesRules.isAllowed(it)) }
    }

    @Test
    fun aBuyOrSellOutsideALimitIsNot() {
        listOf(
            fill.copy(tradeId = ""),
            fill.copy(tradeId = fill.tradeId.replace("-4000-", "-1000-")),
            fill.copy(tradeId = "3E8B1F5C-7A2D-4C61-9B0E-5D4F6A7C8B92"),
            fill.copy(side = 2),
            fill.copy(side = -1),
            fill.copy(day = -1),
            fill.copy(day = 47_847),
            fill.copy(minuteOfDay = -1),
            fill.copy(minuteOfDay = 1440),
            fill.copy(quantity = 0),
            fill.copy(quantity = -1),
            fill.copy(quantity = 1_000_000_000_000_000_000, price = 0),
            fill.copy(price = -1),
            fill.copy(quantity = 1, price = 1_000_000_000_000_000_000),
            fill.copy(quantity = 999_999_999_999_999_999, price = 999_999_999_999_999_999),
            fill.copy(feeMinor = -1),
            fill.copy(feeMinor = 1_000_000_000_000),
        ).forEach { assertFalse("$it", TradesRules.isAllowed(it)) }
    }

    @Test
    fun theLastDayIsTheEndOf2100() {
        assertEquals(47_846, TradeDays.LAST.toEpochDay().toInt())
        assertEquals(0..47_846, TradeDays.STORED)
    }

    @Test
    fun aDeletedRecordIsTakenWithItsContentOrExactlyWiped() {
        val gone = trade.copy(record = deleted, lesson = "Wait longer")
        // Written out, because the other tests compare with `wiped` itself.
        assertEquals(TradeEntity(deleted, 1, asset = "", currency = "", reason = "", lesson = "", fillChanges = 0), TradesRules.wiped(gone))
        assertTrue(TradesRules.mayBeTaken(gone))
        assertTrue(TradesRules.mayBeTaken(TradesRules.wiped(gone)))
        assertFalse("Not deleted, but wiped", TradesRules.mayBeTaken(TradesRules.wiped(trade)))
        listOf(gone.copy(asset = ""), gone.copy(currency = ""), TradesRules.wiped(gone).copy(fillChanges = 1), TradesRules.wiped(gone).copy(reason = "a"))
            .forEach { assertFalse("Partly wiped: $it", TradesRules.mayBeTaken(it)) }

        val goneFill = fill.copy(record = deleted)
        val wipedFill = TradesRules.wiped(goneFill)
        assertEquals(FillEntity(deleted, 1, fill.tradeId, side = 0, day = 0, minuteOfDay = 0, quantity = 0, price = 0, feeMinor = 0), wipedFill)
        assertTrue(TradesRules.mayBeTaken(goneFill))
        assertTrue(TradesRules.mayBeTaken(wipedFill))
        assertFalse(TradesRules.mayBeTaken(TradesRules.wiped(fill)))
        assertFalse(TradesRules.mayBeTaken(wipedFill.copy(tradeId = "")))
        assertFalse(TradesRules.mayBeTaken(wipedFill.copy(feeMinor = 1)))
        assertFalse(TradesRules.mayBeTaken(goneFill.copy(quantity = 0)))
    }

    @Test
    fun aSettingsRecordIsNeverDeleted() {
        assertTrue(TradesRules.mayBeTaken(settings))
        assertFalse(TradesRules.mayBeTaken(settings.copy(record = deleted)))
        assertFalse(TradesRules.mayBeTaken(settings.copy(currency = "XXX")))
    }

    @Test
    fun theNewestSettingsCountThenTheLargerId() {
        fun row(id: Long, createdAt: Long, updatedAt: Long, currency: String) =
            SettingsEntity(RecordFields(TestIdSource.idNumber(id), createdAt, updatedAt, deletedAt = null), id, currency)
        // The one that was made last is not the newest.
        val rows = listOf(row(1, 5, 5, "USD"), row(3, 1, 7, "EUR"), row(2, 2, 7, "GEL"))
        assertEquals("EUR", TradesRules.settingsInUse(rows)?.currency)
        assertEquals("EUR", TradesRules.settingsInUse(rows.reversed())?.currency)
        assertNull(TradesRules.settingsInUse(emptyList()))
        assertNull(TradesRules.settingsInUse(listOf(settings.copy(record = deleted))))
    }

    @Test
    fun anAssetHasOneLine() {
        assertEquals("EUR USD", TradeText.ASSET.inField("EUR\r\nUSD"))
        assertEquals("A B C D E", TradeText.ASSET.inField("A\nB\rC\tD\u2029E"))
        assertEquals("The space at the end stays while typing", "BTC ", TradeText.ASSET.inField("BTC "))
        assertEquals("BTC", TradeText.ASSET.toStore(" \tBTC\n"))
        assertEquals(TextProblem.EMPTY, TradeText.ASSET.problemOf(" \n "))
        assertNull(TradeText.ASSET.problemOf(" " + face.repeat(40) + " "))
        assertEquals(TextProblem.TOO_LONG, TradeText.ASSET.problemOf("a".repeat(41)))
    }

    @Test
    fun aReasonAndALessonKeepTheirLines() {
        listOf(TradeText.REASON, TradeText.LESSON).forEach { text ->
            assertEquals("One\nTwo\nThree\n\nFour", text.inField("One\r\nTwo\rThree\n\nFour"))
            assertEquals("OneTwo", text.inField("One\u0000\t\u0085Two"))
            assertEquals("One\n Two", text.toStore("\n  One\n Two \r\n"))
            assertNull(text.problemOf(""))
            assertNull(text.problemOf(" \n" + "a".repeat(2_000) + "\n"))
            assertEquals(TextProblem.TOO_LONG, text.problemOf("a".repeat(2_001)))
        }
    }

    /**
     * The same on every phone, whatever its Android counts as a space: a
     * text that one phone stores and another refuses could neither sync nor
     * be restored. Android 15 and 16 count U+180E as one, Android 17 and
     * this machine do not.
     */
    @Test
    fun whichCharactersAreSpacesIsFixed() {
        val spaces = " \n\u00A0\u1680\u2000\u2001\u2002\u2003\u2004\u2005\u2006\u2007\u2008\u2009\u200A\u2028\u2029\u202F\u205F\u3000"
        val isSpace = { char: Char -> TradeText.REASON.toStore("${char}a$char") == "a" }
        // Control characters go before, at whichever place.
        val others = (Char.MIN_VALUE..Char.MAX_VALUE).filter { !it.isSurrogate() && !it.isISOControl() && it !in spaces }
        assertEquals("", spaces.filterNot(isSpace))
        assertEquals(emptyList<Char>(), others.filter(isSpace))
        assertEquals("\u180EBTC\u180E", TradeText.ASSET.toStore(" \u180EBTC\u180E "))
        assertEquals("this machine counts no others", emptyList<Char>(), others.filter { it.isWhitespace() })
    }

    @Test
    fun theCountsThatStopAForm() {
        assertNull(ShownCounts(9_999, 49_999).refusalOfATrade)
        assertEquals(TradesMessage.TooManyTrades, ShownCounts(10_000, 50_000).refusalOfATrade)
        assertEquals("A new trade brings a buy or sell", TradesMessage.TooManyFills, ShownCounts(1, 50_000).refusalOfATrade)
        assertNull("Many trades stop no buy or sell", ShownCounts(20_000, 49_999).refusalOfAFill)
        assertEquals(TradesMessage.TooManyFills, ShownCounts(1, 50_001).refusalOfAFill)
    }
}

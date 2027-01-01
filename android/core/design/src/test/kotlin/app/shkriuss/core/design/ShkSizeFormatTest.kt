package app.shkriuss.core.design

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** How [ShkSizeFormat] writes the size of a file, and what TalkBack reads for it. */
@RunWith(RobolectricTestRunner::class)
class ShkSizeFormatTest {
    private val format = formatIn(Locale.US)

    @Test
    fun aSizeHasStepsOfOneThousandAndOneDecimalUnderTen() {
        assertEquals("0 B", format.shown(0))
        assertEquals("999 B", format.shown(999))
        assertEquals("1 kB", format.shown(1_000))
        assertEquals("1.1 kB", format.shown(1_149))
        assertEquals("2.4 MB", format.shown(2_400_000))
        assertEquals("10 MB", format.shown(9_960_000))
        assertEquals("160 MB", format.shown(160_000_000))
        assertEquals("1.2 GB", format.shown(1_234_000_000))
    }

    @Test
    fun aSizeThatRoundsToOneThousandTakesTheNextUnit() {
        assertEquals("1 kB", format.shown(1_000))
        assertEquals("1 MB", format.shown(999_999))
        assertEquals("1 GB", format.shown(999_500_000))
        assertEquals("There is no unit above", "12,000 GB", format.shown(12_000_000_000_000))
    }

    @Test
    fun aSizeUnderNothingIsNothing() {
        assertEquals("0 B", format.shown(-1))
        assertEquals("0 bytes", format.spoken(-1))
    }

    @Test
    fun talkBackReadsTheUnitInFull() {
        assertEquals("1 byte", format.spoken(1))
        assertEquals("1 megabyte", format.spoken(1_000_000))
        assertEquals("1.5 megabytes", format.spoken(1_500_000))
        assertEquals("160 megabytes", format.spoken(160_000_000))
        assertEquals("2 gigabytes", format.spoken(2_000_000_000))
        assertEquals("512 kilobytes", format.spoken(512_000))
    }

    @Test
    fun theNumberIsInThePhonesLanguage() {
        assertEquals("2,4 MB", formatIn(Locale.GERMANY).shown(2_400_000))
    }

    private fun formatIn(locale: Locale) =
        ShkSizeFormat(ApplicationProvider.getApplicationContext<Application>().resources, locale)
}

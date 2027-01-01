package app.shkriuss.core.design

import android.content.res.Resources
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import java.math.RoundingMode
import java.text.NumberFormat
import java.util.Locale

/**
 * The size of a file as every app shows it, in the numbers of [locale] and
 * in steps of 1,000, as Android shows sizes: "2.4 MB", with one decimal
 * under 10. It is plain code, so the rules are tested without a screen.
 *
 * Make it where the other words of a screen are made, again when the
 * phone's language changes.
 */
class ShkSizeFormat(private val resources: Resources, private val locale: Locale) {
    /** [bytes] as a screen shows them: "2.4 MB", "160 MB", "2 GB", "512 B". Less than 0 counts as 0. */
    fun shown(bytes: Long): String = Scaled.of(bytes).let { resources.getString(it.unit.shown, numberOf(it.value)) }

    /** [bytes] as TalkBack reads them: "2.4 megabytes". */
    fun spoken(bytes: Long): String = Scaled.of(bytes).let {
        // A whole 1 reads as one; any other number, also 1.5, as many.
        resources.getQuantityString(it.unit.spoken, if (it.value == 1.0) 1 else MANY, numberOf(it.value))
    }

    private fun numberOf(value: Double): String =
        NumberFormat.getNumberInstance(locale).apply { maximumFractionDigits = if (value < ONE_DECIMAL_BELOW) 1 else 0 }.format(value)

    /** A size in the largest [unit] that keeps its [value], rounded as it shows, under 1,000. */
    private class Scaled(val value: Double, val unit: SizeUnit) {
        companion object {
            fun of(bytes: Long): Scaled {
                var value = bytes.coerceAtLeast(0).toDouble()
                var unit = SizeUnit.entries.first()
                while (unit != SizeUnit.entries.last() && rounded(value) >= STEP) {
                    value /= STEP
                    unit = SizeUnit.entries[unit.ordinal + 1]
                }
                return Scaled(rounded(value), unit)
            }

            private fun rounded(value: Double): Double =
                value.toBigDecimal().setScale(if (value < ONE_DECIMAL_BELOW) 1 else 0, RoundingMode.HALF_UP).toDouble()
        }
    }

    /** The units, with the words that show and those that TalkBack reads. */
    private enum class SizeUnit(@param:StringRes val shown: Int, @param:PluralsRes val spoken: Int) {
        BYTES(R.string.shk_size_b, R.plurals.shk_size_b_spoken),
        KILOBYTES(R.string.shk_size_kb, R.plurals.shk_size_kb_spoken),
        MEGABYTES(R.string.shk_size_mb, R.plurals.shk_size_mb_spoken),
        GIGABYTES(R.string.shk_size_gb, R.plurals.shk_size_gb_spoken),
    }

    private companion object {
        const val STEP = 1_000.0
        const val ONE_DECIMAL_BELOW = 10.0

        /** A quantity that picks the plural for many. */
        const val MANY = 2
    }
}

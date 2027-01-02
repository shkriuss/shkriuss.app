package app.shkriuss.core.backup

import android.content.res.Resources
import android.text.format.DateFormat
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import app.shkriuss.core.design.ShkSizeFormat
import app.shkriuss.core.design.shkDateTimeFormatter
import java.text.NumberFormat
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

/**
 * An app's own words in the dialogs of a backup and a restore
 * ([BackupFlow]). The words that are the same in every app are in this
 * module, and name the app with [appName].
 */
class BackupWords(
    /** The app's name, such as "Water". */
    @param:StringRes val appName: Int,
    /**
     * How many records of the type that the app counts
     * ([AppBackup.countedType]) a backup holds, with the number as `%s`,
     * already in the phone's format: "1 drink", "1,250 drinks". It ends
     * the sentence "It holds 2 drinks."
     */
    @param:PluralsRes val counted: Int,
    /**
     * In an app that wipes ([BackupWipe.BeforeEach]), the text of the
     * dialog that says why no backup was made when the wipe failed: "Budget
     * could not finish deleting some entries or categories first. Try
     * again.", and what to do about the file. The title is "The backup
     * could not be written". An app that wipes nothing has no such dialog.
     */
    @param:StringRes val notWiped: Int? = null,
    /**
     * In an app that stores files ([BackupFiles.Stored]), its words about
     * them. An app that stores none says null. There is no default: without
     * these words the dialogs would not say that a backup leaves files out.
     */
    val files: BackupFileWords?,
)

/**
 * The words about its files in the dialogs of an app that stores some
 * ([BackupFiles.Stored]). Each names what the files are in that app, such as
 * "files" or "photos", so all of them come from the app.
 */
class BackupFileWords(
    /**
     * How many files a backup holds, with the number as `%s`, already in the
     * phone's format: "1 file", "12 files". It follows [BackupWords.counted]:
     * "It holds 42 notes and 12 files."
     */
    @param:PluralsRes val counted: Int,
    /** What the app does before it writes a backup: "Checking your files". */
    @param:StringRes val checking: Int,
    /**
     * That files are not in the backup, why, and what the user can do, with
     * the number as `%s`. It follows the text of a backup that was written.
     */
    @param:PluralsRes val leftOut: Int,
    /**
     * Why no backup was made while some file keys cannot move to the
     * recovery key yet, and what to do. The title is "No backup was made".
     */
    @param:StringRes val stillMoving: Int,
    /**
     * That some files did not come in at a restore, and that restoring the
     * same backup again brings them. It follows the text of a restore that
     * ended.
     */
    @param:StringRes val notMovedIn: Int,
    /**
     * True to name the files before the records: "It holds 1,204 files and
     * 37 folders.", in an app whose files are what the user counts.
     */
    val first: Boolean = false,
)

/**
 * The numbers, dates and times in the dialogs of a backup and a restore:
 * numbers in the phone's format, times in its 12-hour or 24-hour format,
 * and dates in its language.
 *
 * It is plain code, so the rules are tested without a screen.
 */
internal class BackupWordsFormat(private val resources: Resources, locale: Locale, is24Hour: Boolean) {
    private val numbers = NumberFormat.getIntegerInstance(locale)
    private val percents = NumberFormat.getPercentInstance(locale)
    private val sizes = ShkSizeFormat(resources, locale)
    private val clock = shkDateTimeFormatter(locale, if (is24Hour) "Hm" else "hm")
    private val longDate = DateTimeFormatter.ofLocalizedDate(FormatStyle.LONG).withLocale(locale)

    /** [fraction], from 0 to 1, as TalkBack reads a bar: "40%". */
    fun percent(fraction: Float): String = percents.format(fraction.toDouble())

    /** How much room the user must make for [missing] bytes: "13 GB". Never less than that, and at most a tenth more. */
    fun toFree(missing: Long): String {
        // A storage app can name any length, and half of the longest one is as impossible.
        val bytes = missing.coerceAtMost(Long.MAX_VALUE / 2)
        var step = 1L
        while (bytes / step >= TWO_DIGITS) step *= 10
        return sizes.shown((bytes + step - 1) / step * step)
    }

    /** When a backup was made, as the question before a restore says it: "13 November 2026, 14:05". */
    fun madeAt(at: LocalDateTime): String = resources.getString(R.string.backup_made_at, longDate.format(at), clock.format(at.toLocalTime()))

    /** [count] records or files in the words of the app, [counted] ([BackupWords.counted]): "1,250 drinks". */
    fun counted(@PluralsRes counted: Int, count: Long): String =
        resources.getQuantityString(counted, count.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(), numbers.format(count))

    /** What a backup holds, in the words of the app, [words]: "2 drinks", or "42 notes and 12 files" in an app that stores files. */
    fun holds(words: BackupWords, count: Long, files: Long): String {
        val records = counted(words.counted, count)
        val ofFiles = words.files ?: return records
        val stored = counted(ofFiles.counted, files)
        val (first, second) = if (ofFiles.first) stored to records else records to stored
        return resources.getString(R.string.backup_records_and_files, first, second)
    }

    /** [text], and after it, if [leftOut] files are not in the backup, that sentence of the app, [words]. */
    fun withLeftOut(text: String, words: BackupWords, leftOut: Long): String {
        val ofFiles = words.files
        if (ofFiles == null || leftOut <= 0) return text
        return resources.getString(R.string.backup_two_sentences, text, counted(ofFiles.leftOut, leftOut))
    }

    private companion object {
        /** A number below it has at most two digits. */
        const val TWO_DIGITS = 100L
    }
}

/** A [BackupWordsFormat] for the phone's language and clock now. It is made again when they change. */
@Composable
internal fun rememberBackupWordsFormat(): BackupWordsFormat {
    val resources = LocalResources.current
    val locale = LocalConfiguration.current.locales[0]
    val is24Hour = DateFormat.is24HourFormat(LocalContext.current)
    return remember(resources, locale, is24Hour) { BackupWordsFormat(resources, locale, is24Hour) }
}

package app.shkriuss.feature.drive.ui

import android.content.res.Resources
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalResources
import app.shkriuss.core.design.ShkSizeFormat
import app.shkriuss.core.design.shkDateTimeFormatter
import app.shkriuss.core.photos.files.AddProblem
import app.shkriuss.core.photos.files.Adding
import app.shkriuss.core.photos.files.CopyResult
import app.shkriuss.core.photos.files.FileNames
import app.shkriuss.core.photos.files.FileState
import app.shkriuss.core.photos.files.TrashAge
import app.shkriuss.feature.drive.DetailsScreen
import app.shkriuss.feature.drive.DriveItem
import app.shkriuss.feature.drive.DriveLimits
import app.shkriuss.feature.drive.DriveMessage
import app.shkriuss.feature.drive.EraseQuestion
import app.shkriuss.feature.drive.FileKind
import app.shkriuss.feature.drive.FileTotals
import app.shkriuss.feature.drive.MoveProblem
import app.shkriuss.feature.drive.NameProblem
import app.shkriuss.feature.drive.R
import app.shkriuss.feature.drive.TrashRow
import java.text.NumberFormat
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.TimeUnit

/** The time zone and the clock of the phone, which the user can change while Drive runs. */
data class PhoneTime(
    /** The zone that days and times show in. */
    val zone: ZoneId,
    /** True for "14:05", false for "2:05 PM". */
    val is24Hour: Boolean,
)

/**
 * Every line, count, size and date that Drive's screens show, and the words
 * TalkBack reads for them (docs/apps/drive/spec.md, "Screens", "Limits,
 * defaults and units" and "TalkBack"). Counts are in the phone's number
 * format, dates in its language and in its time zone.
 *
 * It is plain code, so the rules are tested without a screen.
 */
class DriveFormat(private val resources: Resources, private val locale: Locale, private val time: PhoneTime) {
    private val numbers = NumberFormat.getIntegerInstance(locale)
    private val sizes = ShkSizeFormat(resources, locale)
    private val shortDate = shkDateTimeFormatter(locale, "dMMMy")
    private val longDate = shkDateTimeFormatter(locale, "dMMMMy")
    private val clock = shkDateTimeFormatter(locale, if (time.is24Hour) "Hm" else "hm")

    /** [count] in the phone's format: "1,204". */
    fun number(count: Int): String = numbers.format(count.toLong())

    /** "2.4 MB". */
    fun size(bytes: Long): String = sizes.shown(bytes)

    // The rows of Files.

    /** Under the name of an item: "12 items" or "Empty" of a folder, and of a file "2.4 MB · 16 Nov 2026", or why it does not open. */
    fun line(item: DriveItem, state: FileState?): String = when {
        item.isFolder -> itemCount(item.items)
        else -> cannotOpen(state) ?: joined(R.string.drive_line_parts, listOf(size(item.size), dayOf(item.createdAt, shortDate)))
    }

    /** An item as TalkBack reads it: "ticket.jpg, picture, 2.4 megabytes, added 16 November 2026", "Trip, folder, 12 items". In a search its place follows. */
    fun spoken(item: DriveItem, state: FileState?): String = spoken(
        listOf(item.name, text(spokenKind(item.kind))) +
            when {
                item.isFolder -> listOf(itemCount(item.items))
                else -> cannotOpen(state)?.let(::listOf)
                    ?: listOf(sizes.spoken(item.size), text(R.string.drive_spoken_added, dayOf(item.createdAt, longDate)))
            } + listOfNotNull(item.path?.let(::path)),
    )

    /** How many items a folder has: "12 items", "1 item" or "Empty". */
    private fun itemCount(items: Int): String = if (items == 0) text(R.string.drive_empty) else counted(R.plurals.drive_item_count, items)

    /** The place of an item that is in the folders [names]: "Files / Trips / 2026". */
    fun path(names: List<String>): String = joined(R.string.drive_path_parts, listOf(text(R.string.drive_files)) + names)

    /** "3 chosen", above the rows while some are chosen. */
    fun chosen(items: Int): String = counted(R.plurals.drive_chosen_count, items)

    /** Why a file does not open, or null if it does, or if that is not known yet. */
    fun cannotOpen(state: FileState?): String? = when (state) {
        null, FileState.READY -> null
        FileState.NOT_ON_PHONE -> text(R.string.drive_not_on_phone)
        FileState.KEYS_NOT_USABLE -> text(R.string.drive_keys_not_usable)
        FileState.NO_LONGER_OPENS -> text(R.string.drive_no_longer_opens)
        FileState.DAMAGED -> text(R.string.drive_damaged)
    }

    /** What an item is: "PDF document", or the type of a file that Drive does not know. */
    fun kind(item: DriveItem): String = when (item.kind) {
        null -> text(R.string.drive_kind_folder)
        FileKind.PICTURE -> text(R.string.drive_kind_picture)
        FileKind.VIDEO -> text(R.string.drive_kind_video)
        FileKind.SOUND -> text(R.string.drive_kind_sound)
        FileKind.TEXT -> text(R.string.drive_kind_text)
        FileKind.PDF -> text(R.string.drive_kind_pdf)
        FileKind.OTHER -> item.mimeType.orEmpty()
    }

    /** Under the name of an open file: "PDF document · 2.4 MB", or why it does not open. */
    fun openFileLine(item: DriveItem, state: FileState?): String =
        cannotOpen(state) ?: joined(R.string.drive_line_parts, listOf(kind(item), size(item.size)))

    /** The lines of **Details**. */
    fun details(screen: DetailsScreen): List<String> = buildList {
        add(screen.item.name)
        add(kind(screen.item))
        add(if (screen.item.isFolder) files(screen.files) else size(screen.item.size))
        add(text(if (screen.item.isFolder) R.string.drive_details_made else R.string.drive_details_added, dateAndTime(screen.item.createdAt)))
        screen.modifiedAt?.let { add(text(R.string.drive_details_changed, dateAndTime(it))) }
        add(path(screen.path))
    }

    private fun dateAndTime(millis: Long): String = text(R.string.drive_date_and_time, dayOf(millis, longDate), dayOf(millis, clock))

    private fun dayOf(millis: Long, format: DateTimeFormatter): String = format.format(Instant.ofEpochMilli(millis).atZone(time.zone))

    // Trash and Settings.

    /** "14 files, 1.2 GB" or "No files". */
    fun files(totals: FileTotals): String =
        if (totals.count == 0) text(R.string.drive_no_files) else counted(R.plurals.drive_files_and_size, totals.count, size(totals.bytes))

    /** Under the name of an item in the trash: "2.4 MB · 12 days left", or for a folder "14 files, 1.2 GB · 12 days left". */
    fun line(row: TrashRow): String {
        val size = if (row.item.mimeType == null) files(row.item.files) else size(row.item.files.bytes)
        return joined(R.string.drive_line_parts, listOf(size, daysLeft(row.daysLeft)))
    }

    /** An item of the trash as TalkBack reads it: "ticket.jpg, 2.4 megabytes, 12 days left". */
    fun spoken(row: TrashRow): String {
        val files = row.item.files
        val size = when {
            row.item.mimeType != null -> sizes.spoken(files.bytes)
            files.count == 0 -> text(R.string.drive_no_files)
            else -> counted(R.plurals.drive_files_and_size, files.count, sizes.spoken(files.bytes))
        }
        return spoken(listOf(row.item.name, size, daysLeft(row.daysLeft)))
    }

    private fun daysLeft(days: Int): String = if (days == 0) text(R.string.drive_less_than_a_day) else counted(R.plurals.drive_days_left, days)

    /** "Drive erases what is here after 30 days." */
    fun trashNote(): String = counted(R.plurals.drive_trash_note, TimeUnit.MILLISECONDS.toDays(TrashAge.MILLIS).toInt())

    /** "Erase 3 items?" */
    fun eraseTitle(question: EraseQuestion): String = counted(R.plurals.drive_erase_question, question.ids.size)

    /** "This erases 214 files, 3.2 GB. You cannot undo this, and …". Of folders with no file it says nothing of files. */
    fun eraseText(question: EraseQuestion): String {
        val warning = resources.getQuantityString(R.plurals.drive_erase_text, question.ids.size)
        if (question.files.count == 0) return warning
        return text(R.string.drive_two_sentences, counted(R.plurals.drive_erase_files, question.files.count, size(question.files.bytes)), warning)
    }

    // Naming and moving.

    /** The words under the field **Name**. */
    fun nameProblem(problem: NameProblem): String = when (problem) {
        NameProblem.EMPTY -> text(R.string.drive_name_empty)
        NameProblem.TOO_LONG -> counted(R.plurals.drive_name_too_long, FileNames.MOST)
        NameProblem.SLASH -> text(R.string.drive_name_slash)
        NameProblem.DOTS -> text(R.string.drive_name_dots)
        NameProblem.TAKEN -> text(R.string.drive_name_taken)
        NameProblem.TOO_MANY -> counted(R.plurals.drive_too_many_folders, DriveLimits.MOST_FOLDERS)
        NameProblem.TOO_DEEP -> tooDeep()
        NameProblem.NOT_SAVED -> text(R.string.drive_name_not_saved)
    }

    /** "Move 3 items". */
    fun moveTitle(items: Int): String = counted(R.plurals.drive_move_items, items)

    /** The line in the sheet of **Move**. */
    fun moveProblem(problem: MoveProblem): String = when (problem) {
        MoveProblem.TOO_DEEP -> tooDeep()
        MoveProblem.NOT_MOVED -> text(R.string.drive_could_not_change)
    }

    private fun tooDeep(): String = counted(R.plurals.drive_too_deep, DriveLimits.MOST_LEVELS)

    // Adding.

    /** "Adding 3 of 12". */
    fun adding(number: Int, asked: Int): String = text(R.string.drive_adding, number(number), number(asked))

    /** [fraction], from 0 to 1, as a whole percent, which TalkBack reads for the bar. */
    fun percent(fraction: Float): String =
        NumberFormat.getPercentInstance(locale).format((fraction.coerceIn(0f, 1f) * PERCENT).toInt() / PERCENT)

    /** What the line of adding says once nothing is added any more, each on a line of its own. */
    fun linesOf(line: Adding): List<String> = buildList {
        if (line.isStopped) add(resources.getQuantityString(R.plurals.drive_stopped, line.asked, number(line.added), number(line.asked)))
        if (line.isNotConfirmed) add(counted(R.plurals.drive_not_confirmed, line.added))
        if (line.tooManyPicked > 0) {
            val most = counted(R.plurals.drive_files_at_a_time, DriveLimits.MOST_OF_A_PICK)
            add(text(R.string.drive_two_sentences, most, counted(R.plurals.drive_too_many_picked, line.tooManyPicked)))
        }
        if (line.notAdded.isNotEmpty()) add(notAdded(line.notAdded.size))
    }

    /** "2 files were not added". */
    fun notAdded(files: Int): String = counted(R.plurals.drive_not_added, files)

    /** "Drive stopped while it added 300 files. …" */
    fun interrupted(files: Int): String = counted(R.plurals.drive_interrupted, files)

    /** Why a file was not added. */
    fun addProblem(problem: AddProblem): String = when (problem) {
        AddProblem.TOO_LARGE -> text(R.string.drive_too_large, size(DriveLimits.MOST_BYTES))
        AddProblem.NO_ROOM -> text(R.string.drive_no_room, size(DriveLimits.KEEP_FREE_BYTES))
        AddProblem.INCOMPLETE -> text(R.string.drive_incomplete)
        AddProblem.NOT_READ -> text(R.string.drive_not_read)
        AddProblem.NOT_STORED -> text(R.string.drive_not_stored)
        AddProblem.TOO_MANY -> counted(R.plurals.drive_too_many_files, DriveLimits.MOST_FILES)
        AddProblem.KEYS_NOT_USABLE -> text(R.string.drive_cannot_add_now)
        // Drive takes every kind of file, and empty ones: it never answers these two.
        AddProblem.WRONG_TYPE, AddProblem.EMPTY -> text(R.string.drive_not_read)
    }

    // The snackbar.

    /** The words of the snackbar [message]. */
    fun message(message: DriveMessage): String = when (message) {
        is DriveMessage.Trashed -> counted(R.plurals.drive_trashed, message.undo.items)
        // The same words, and Undo with the first: the press can be tried again.
        is DriveMessage.NotUndone, DriveMessage.NotChanged -> text(R.string.drive_could_not_change)
        is DriveMessage.ItemsMoved -> counted(R.plurals.drive_moved, message.items, placeName(message.place))
        is DriveMessage.ItemsRestored -> message.restored.place?.let { text(R.string.drive_restored_to, placeName(it)) } ?: text(R.string.drive_restored)
        is DriveMessage.FilesAdded -> counted(R.plurals.drive_files_added, message.files)
        is DriveMessage.Copied -> text(copyWords(message.result))
        DriveMessage.CopyStopped -> text(R.string.drive_copy_stopped)
    }

    /** The name of a folder, or "Files" for the first level, whose name is empty. */
    private fun placeName(name: String): String = name.ifEmpty { text(R.string.drive_files) }

    /** What **Save a copy** did. A busy copy never ends, so it has words only for safety. */
    @StringRes
    private fun copyWords(result: CopyResult): Int = when (result) {
        CopyResult.SAVED -> R.string.drive_copy_saved
        CopyResult.DAMAGED -> R.string.drive_copy_damaged
        CopyResult.DAMAGED_PART_LEFT -> R.string.drive_copy_damaged_part
        CopyResult.FAILED, CopyResult.BUSY -> R.string.drive_copy_failed
        CopyResult.FAILED_PART_LEFT -> R.string.drive_copy_failed_part
    }

    @StringRes
    private fun spokenKind(kind: FileKind?): Int = when (kind) {
        null -> R.string.drive_spoken_folder
        FileKind.PICTURE -> R.string.drive_spoken_picture
        FileKind.VIDEO -> R.string.drive_spoken_video
        FileKind.SOUND -> R.string.drive_spoken_sound
        FileKind.TEXT -> R.string.drive_spoken_text
        FileKind.PDF -> R.string.drive_spoken_pdf
        FileKind.OTHER -> R.string.drive_spoken_file
    }

    /** [parts] as TalkBack reads them, one after the other. */
    private fun spoken(parts: List<String>): String = joined(R.string.drive_spoken_parts, parts)

    private fun joined(@StringRes joint: Int, parts: List<String>): String = parts.reduce { line, next -> text(joint, line, next) }

    /** The words of [plural] for [count], which stands first in them, in the phone's format, and then [more]. */
    private fun counted(@PluralsRes plural: Int, count: Int, vararg more: String): String = resources.getQuantityString(plural, count, number(count), *more)

    private fun text(@StringRes words: Int, vararg parts: String): String = resources.getString(words, *parts)

    private companion object {
        const val PERCENT = 100.0
    }
}

/** The [DriveFormat] of the phone's language, zone and clock, made again when one of them changes. */
@Composable
internal fun rememberDriveFormat(models: DriveModels): DriveFormat {
    val resources = LocalResources.current
    val configuration = LocalConfiguration.current
    val time by models.time.collectAsState()
    return remember(resources, configuration, time) { DriveFormat(resources, configuration.locales[0], time) }
}

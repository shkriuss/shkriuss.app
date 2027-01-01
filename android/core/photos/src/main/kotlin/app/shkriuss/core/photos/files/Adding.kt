package app.shkriuss.core.photos.files

import android.os.CancellationSignal

/** Why a picked file was not added ([NotAdded]). The app gives the words ("Adding files", point 10, in docs/apps/drive/spec.md). */
enum class AddProblem {
    /** It has more bytes than the app takes for one file. */
    TOO_LARGE,

    /** With it, less room would stay free on the phone than the app leaves. */
    NO_ROOM,

    /** It ended before the size that its provider gave. */
    INCOMPLETE,

    /** Its provider could not give it, or stopped giving it. */
    NOT_READ,

    /** The phone could not store it: it may be full. */
    NOT_STORED,

    /** The app holds as many files as it keeps. */
    TOO_MANY,

    /** No file can be added until the recovery key is entered. */
    KEYS_NOT_USABLE,

    /** It is of a type that the app does not keep. */
    WRONG_TYPE,

    /** It has no bytes, and the app keeps no empty file. */
    EMPTY,
}

/** A file that was not added, in the dialog that **Show** opens. Nothing of it is stored. */
data class NotAdded(
    /** Its name, as it would have been stored. */
    val name: String,
    /** Why. */
    val problem: AddProblem,
)

/** The file that is being added now: "Adding 3 of 12". */
data class FileBeingAdded(
    /** Its number among the files that the app was asked to add, from 1. */
    val number: Int,
    /** Its name, or empty until its provider has said it. */
    val name: String = "",
    /** The size that its provider gave, for the progress bar, or null. */
    val size: Long? = null,
    /** How many bytes are written. */
    val written: Long = 0,
)

/**
 * The line of adding, above the lists ("The line of adding" in
 * docs/apps/drive/spec.md). It goes by itself once all files were added and
 * the database was flushed. Else it stays until **Close**.
 */
data class Adding(
    /** How many files the app was asked to add since the line came. */
    val asked: Int = 0,
    /** How many of them are added. */
    val added: Int = 0,
    /** How many of them were not added because the app has each of them already ([Looked.HereAlready]). */
    val hereAlready: Int = 0,
    /** The file that is being added, or the last one while the database is flushed. Null once all of that ended. */
    val now: FileBeingAdded? = null,
    /** The files that were not added, for **Show**, but for those that a **Stop** dropped. */
    val notAdded: List<NotAdded> = emptyList(),
    /** How many files of a pick were too many ([FilesPicked.tooMany]). */
    val tooManyPicked: Int = 0,
    /** True after **Stop**: "Stopped. 3 of 12 files were added." */
    val isStopped: Boolean = false,
    /** True if the flush failed: "12 files were added, but the phone could not confirm it. Keep the originals for now." */
    val isNotConfirmed: Boolean = false,
    /** How many files the app was adding when it stopped last time: "Some may be missing." 0 if it did not. */
    val interrupted: Int = 0,
) {
    /** True while files are added or the database is flushed after them: the line has **Stop**, and no **Close**. */
    val isRunning: Boolean get() = now != null

    /** How many of the files that were asked for are in the app now. */
    internal val isHere: Int get() = added + hereAlready

    /** True if the files that were asked for since the line came are not all here and flushed. */
    internal val hasNews: Boolean
        get() = notAdded.isNotEmpty() || tooManyPicked > 0 || isStopped || isNotConfirmed
}

/** What an app decides of a new file once it is written whole ([FilesToAdd.look]). */
sealed interface Looked<out R> {
    /** It is added, with [record], which can hold what was found in it. */
    class Add<R>(val record: R) : Looked<R>

    /** The app has this very file already, and whatever had to be written about that is written. Nothing of the new one is kept. */
    data object HereAlready : Looked<Nothing>

    /** It is not added, for [problem]. Nothing of it is kept. */
    class Refuse(val problem: AddProblem) : Looked<Nothing>
}

/**
 * What an app answers [FileAdds] about the files that the user picked, one
 * file at a time. [P] is what was open when they were picked, such as a
 * folder or an album. [R] is what the app will store of a file beside its
 * content, as it makes it from what the provider says.
 *
 * Only [added] has a default: an app that forgot another answer could lose
 * a file, or say that one was added that was not. What the database refuses
 * may leave each of the others as an `SQLException`: then the file could not
 * be stored, or the flush did not work.
 */
interface FilesToAdd<P, R : Any> {
    /** What the app will store of a file of which its provider says [facts]. */
    fun recordOf(facts: PickedFacts, place: P): R

    /** The name of a file, for the line of adding. */
    fun nameOf(record: R): String

    /** Why the app does not take the file, before a byte of it is read, or null if it does. */
    suspend fun problemOf(record: R): AddProblem?

    /**
     * What the app finds in the file once it is written whole, before it is
     * kept ([PickedFileWriter.write]). It may take long: once [stop] is
     * cancelled, its answer no longer counts, unless it is
     * [Looked.HereAlready], and it may throw what `stop.throwIfCanceled`
     * throws.
     *
     * It runs also while the app is locked, and holds up the move of the
     * file keys and every other file. So it must not wait for an unlock, as
     * [StreamReader.open] of another file does: end such a read once the
     * file keys may not be used. An `IOException` that leaves it says that
     * the phone could not store the file, and so does the end of a read that
     * the app cancelled. So catch those of what is only looked for, such as
     * the time of a photo or the same file.
     */
    suspend fun look(record: R, content: NewContent, stop: CancellationSignal): Looked<R>

    /** Writes the record of [file], with [record]. False if the app holds too many files by now. Then, and if it throws, nothing is written. */
    suspend fun write(file: NewFile, record: R): Boolean

    /**
     * What the app makes of a [file] whose record is written, such as its
     * thumbnail. The next file is read only after it, so that the two are
     * not in memory at the same time. A **Stop** ends that wait, not this
     * work. The file is added whatever comes of it, so it must not throw.
     */
    suspend fun added(file: NewFile, record: R) = Unit

    /** Removes the stream of [file], whose record nothing will write. */
    suspend fun drop(file: NewFile)

    /** Flushes what was written to the storage, so that it survives a loss of power. False if that did not work now. */
    suspend fun flush(): Boolean
}

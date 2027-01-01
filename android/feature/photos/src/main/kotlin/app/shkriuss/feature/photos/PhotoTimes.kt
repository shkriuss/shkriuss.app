package app.shkriuss.feature.photos

import android.media.MediaDataSource
import android.media.MediaMetadataRetriever
import android.os.CancellationSignal
import androidx.exifinterface.media.ExifInterface
import app.shkriuss.core.data.Clock
import app.shkriuss.core.photos.files.FileBytes
import app.shkriuss.core.photos.files.OpenPlaces
import app.shkriuss.core.photos.files.ReaderThread
import app.shkriuss.feature.photos.data.isVideo
import java.io.IOException
import java.time.DateTimeException
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset

/**
 * Finds the time of a photo when it is added (docs/apps/photos/spec.md, "The
 * time of a photo"): the time that the photo holds ([inPhoto]), else when
 * the file last changed, else now ([without]).
 *
 * It asks a photo for its time and for nothing else. The place, the camera
 * and the other details are not looked at, and nothing here writes to the
 * phone's log (ADR 0057).
 */
class PhotoTimes(
    private val clock: Clock,
    /** The zone of the phone, for the times that are moments and not clock times. */
    private val zone: () -> ZoneId = ZoneId::systemDefault,
    /** What Android says of the time of a video. Tests have no such service and pass their own. */
    private val dateOfVideo: (MediaDataSource) -> String? = ::dateFromAndroid,
    /** How long a photo may be read for its time. Long enough for the largest on a slow phone. */
    mostMillis: Long = 10_000,
) {
    private val reader = ReaderThread(mostMillis)

    /** The time of a photo that holds none: when its file last changed, at [changedAt], or now if that is null or outside the limits. */
    fun without(changedAt: Long?): TakenTime {
        val zone = zone()
        changedAt?.let { ClockTime.at(it, zone) }?.let { return TakenTime(it, TakenFrom.FILE) }
        val now = ClockTime.at(clock.nowMillis(), zone) ?: ClockTime.LAST
        return TakenTime(now, TakenFrom.ADDED)
    }

    /**
     * The clock time that the photo [content] of the type [mimeType] holds,
     * or null if it holds none that can be read. A picture that is too large
     * is not read. A photo can be made to break whatever reads it, or to keep
     * it busy for hours, and then has no time. Throws an [IOException] if the
     * storage does not give back the photo. Once [stop] is cancelled, it ends
     * soon, and its answer means nothing.
     */
    fun inPhoto(content: OpenPlaces, mimeType: String, stop: CancellationSignal): Long? {
        val isVideo = isVideo(mimeType)
        if (!isVideo && content.size > PhotosLimits.MOST_BYTES_OF_A_PICTURE_READ) return null
        val givenUp = CancellationSignal()
        val bytes = FileBytes(content, givenUp)
        val found = reader.ask(stop, givenUp) {
            try {
                if (isVideo) ofVideo(dateOfVideo(bytes.asMedia())) else ofPicture(ExifInterface(bytes.asStream())::getAttribute)
            } catch (_: IOException) {
                null
            } catch (_: RuntimeException) {
                null
            } catch (_: OutOfMemoryError) {
                null
            } catch (_: StackOverflowError) {
                null
            }
        }
        bytes.throwWhatFailed()
        return found
    }

    /** The first time of a picture that is one, from what [tag] says. They are clock times already. */
    private fun ofPicture(tag: (String) -> String?): Long? = EXIF_TIMES.firstNotNullOfOrNull { (time, part) ->
        val dateTime = tag(time)?.let { EXIF_TIME.matchEntire(it.trim()) }?.let(::dateTimeIn)
        dateTime?.plusNanos(nanosOf(tag(part)?.trim()))?.let(ClockTime::of)
    }

    /** The time of a video that Android says as [date], which is in UTC. Files with no time say 1904. */
    private fun ofVideo(date: String?): Long? {
        val parts = date?.let { VIDEO_TIME.matchEntire(it.trim()) } ?: return null
        val moment = dateTimeIn(parts)?.plusNanos(nanosOf(parts.groups[FRACTION]?.value))?.toInstant(ZoneOffset.UTC)?.toEpochMilli()
        return moment?.takeIf { it >= 0 }?.let { ClockTime.at(it, zone()) }
    }

    private companion object {
        /** The times of a picture in the order in which they count, each with its part of a second. */
        val EXIF_TIMES = listOf(
            ExifInterface.TAG_DATETIME_ORIGINAL to ExifInterface.TAG_SUBSEC_TIME_ORIGINAL,
            ExifInterface.TAG_DATETIME_DIGITIZED to ExifInterface.TAG_SUBSEC_TIME_DIGITIZED,
            ExifInterface.TAG_DATETIME to ExifInterface.TAG_SUBSEC_TIME,
        )

        /** "2026:12:24 14:05:12". Some programs write the date with "-", and a "T" before the time. */
        val EXIF_TIME = Regex("([0-9]{4})[:-]([0-9]{2})[:-]([0-9]{2})[ T]([0-9]{2}):([0-9]{2}):([0-9]{2})")

        /** "20261224T100512.000Z". */
        val VIDEO_TIME = Regex("([0-9]{4})([0-9]{2})([0-9]{2})T([0-9]{2})([0-9]{2})([0-9]{2})(?:[.]([0-9]+))?Z")

        /** The group of [VIDEO_TIME] with the part of a second. */
        const val FRACTION = 7

        private const val NANO_DIGITS = 9

        /** The date and the time in the first six groups of [parts], or null if there is no such one, such as "0000:00:00 00:00:00". */
        fun dateTimeIn(parts: MatchResult): LocalDateTime? {
            val numbers = parts.groupValues.subList(1, 7).map(String::toInt)
            return try {
                LocalDateTime.of(numbers[0], numbers[1], numbers[2], numbers[3], numbers[4], numbers[5])
            } catch (_: DateTimeException) {
                null
            }
        }

        /** The part of a second that [digits] say after the point: "345" and "345000" are the same. 0 if they say nothing. */
        fun nanosOf(digits: String?): Long =
            digits?.takeIf { text -> text.isNotEmpty() && text.all { it in '0'..'9' } }?.take(NANO_DIGITS)?.padEnd(NANO_DIGITS, '0')?.toLong() ?: 0

        fun dateFromAndroid(video: MediaDataSource): String? = MediaMetadataRetriever().use { retriever ->
            retriever.setDataSource(video)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DATE)
        }
    }
}

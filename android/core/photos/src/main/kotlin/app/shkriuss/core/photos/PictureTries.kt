package app.shkriuss.core.photos

import android.content.SharedPreferences
import androidx.core.content.edit
import java.util.concurrent.ConcurrentHashMap

/**
 * Keeps on the phone which pictures are being decoded in the app. A small
 * picture can be made so that it fills the memory, and Android then ends the
 * app. A row or a view that decodes it by itself would end the app at each
 * start. So each picture has a number in the preferences [file] of the app:
 * how often its decoding began and never ended ("A picture that fills the
 * memory" in docs/architecture/large-files.md). It names the picture by its
 * random `id` and nothing else of it.
 */
class PictureTries(private val file: SharedPreferences) {
    /** The pictures that are being decoded now, with those that were given up and still hold their memory. */
    private val running: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /**
     * True if the picture [id] may be decoded without the user asking for it.
     * It is false once the app has ended [MOST_ENDS] times while it was
     * decoded. Once alone says little: the user closes the app too, or the
     * battery is empty.
     */
    fun mayTry(id: String): Boolean = endsOf(id) < MOST_ENDS

    /**
     * True while the picture [id] is being decoded, also after it was given
     * up, as when its view closed. Wait for the end before the next
     * [decode]: a picture that opens again at once would else give null.
     */
    fun isDecoding(id: String): Boolean = id in running

    /**
     * Runs [decode] for the picture [id], and remembers on the phone that it
     * runs until it has ended, with an image or without. Call it on the
     * thread that decodes, so that a picture that was given up counts until
     * that thread is done. While this picture is being decoded already, it
     * gives null and decodes nothing: two would need twice the memory.
     *
     * If the phone is so full that it cannot remember, the picture is decoded
     * all the same: it shows, as one whose thumbnail cannot be stored does.
     */
    fun <T : Any> decode(id: String, decode: () -> T?): T? {
        if (!running.add(id)) return null
        try {
            val before = endsOf(id)
            keep { putInt(KEY + id, before + 1) }
            return decode()
        } finally {
            keep { remove(KEY + id) }
            running -= id
        }
    }

    /** Forgets every picture that is not there any more. Call it at the start of the app, off the main thread. */
    fun forgetMissing(isThere: (id: String) -> Boolean) {
        val gone = file.all.keys.filter { it.startsWith(KEY) && it.removePrefix(KEY).let { id -> id !in running && !isThere(id) } }
        if (gone.isNotEmpty()) keep { gone.forEach(::remove) }
    }

    /** A number that cannot be read counts as none. */
    private fun endsOf(id: String): Int = try {
        file.getInt(KEY + id, 0).coerceIn(0, MOST_ENDS)
    } catch (_: ClassCastException) {
        0
    }

    /** Writes at once. What is written later would be lost with the app. */
    private fun keep(change: SharedPreferences.Editor.() -> Unit) = file.edit(commit = true, change)

    private companion object {
        const val KEY = "picture-"
        const val MOST_ENDS = 2
    }
}

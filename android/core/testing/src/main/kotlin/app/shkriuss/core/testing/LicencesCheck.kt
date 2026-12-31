package app.shkriuss.core.testing

import android.app.Application
import android.content.res.Resources
import androidx.test.core.app.ApplicationProvider
import app.shkriuss.core.design.ShkLicensedPart
import java.security.MessageDigest

/**
 * The licence that a part has at its source, as
 * docs/development/third-party.md records it: its [name], and the
 * [sha256] of the file with its full text. [shipped] is where the same
 * file also is on the class path, for a part that ships with its licence
 * beside it, as the word list of `core/crypto` does.
 */
class LicenceSource(val name: String, val sha256: String, val shipped: String? = null)

/**
 * The check of an app's own list for the Licences screen
 * (docs/apps/water/spec.md, "Licences"). The `LicencesTest` of each app
 * calls it. What must be in the list, and the licence of each part, is in
 * docs/development/third-party.md. That a part ships, and is not missing
 * there, is checked by hand, as that page says.
 */
object LicencesCheck {
    /**
     * Fails unless [parts] are those of [sources], whose keys are the IDs
     * of all parts that ship in the app [appName]: each once, and sorted
     * by name. And unless each part has
     *
     * - its own notice, not that of another part: the first line is the
     *   name of the part. It may say more before a comma and at its end,
     *   as "Protocol Buffers for Java, inside Tink" does for the part
     *   "Protocol Buffers, inside Tink".
     * - a notice that says whose it is and where it comes from, and names
     *   no other app. The notices of all apps start from the same text and
     *   say "In Water: ..." of what is in the app.
     * - the licence of its source: that name, and its full text byte for
     *   byte.
     *
     * [resources] holds the texts. Leave it out: it is the app's own.
     */
    fun check(
        appName: String,
        parts: List<ShkLicensedPart>,
        sources: Map<String, LicenceSource>,
        resources: Resources = ApplicationProvider.getApplicationContext<Application>().resources,
    ) {
        val ids = parts.map { it.id }
        if (ids.sorted() != sources.keys.sorted()) throw AssertionError("The list has $ids, but these parts ship: ${sources.keys}")
        val names = parts.map { resources.getString(it.name) }
        if (names.any { it.isBlank() }) throw AssertionError("A part has no name: $names")
        if (names.toSet().size != names.size) throw AssertionError("Two parts have the same name: $names")
        if (names != names.sortedBy { it.lowercase() }) throw AssertionError("The parts are not sorted by name: $names")
        parts.zip(names).forEach { (part, name) ->
            val notice = resources.bytes(part.notice).decodeToString()
            checkFirstLine(part.id, notice.lineSequence().first(), name, names)
            checkNotice(part.id, notice, appName)
            checkLicence(part.id, resources.getString(part.licence), resources.bytes(part.text), sources.getValue(part.id))
        }
    }

    /** Of all [names] that fit [line], the longest is meant: a part "Tink" must not pass with the notice of "Tink for Java". */
    private fun checkFirstLine(id: String, line: String, name: String, names: List<String>) {
        val meant = names.filter { firstLineOf(it).matches(line) }.maxByOrNull { it.length }
        if (meant != name) throw AssertionError("The notice of $id is not its own: it begins with \"$line\", not with its name \"$name\"")
    }

    /** [name], with more words before a comma or at the end, or without. */
    private fun firstLineOf(name: String) = Regex(name.split(",").joinToString("( [^,]*)?,", postfix = "([ ,].*)?") { Regex.escape(it) })

    private fun checkNotice(id: String, notice: String, appName: String) {
        if (!notice.contains("Copyright")) throw AssertionError("The notice of $id does not say whose it is")
        if (!notice.contains("Source: ")) throw AssertionError("The notice of $id does not say where it comes from")
        // Any name counts, not only those of the apps there are, so that no list of apps can be out of date.
        val others = NAMED_APP.findAll(notice).map { it.groupValues[1] }.filter { it != appName }.toList()
        if (others.isNotEmpty()) throw AssertionError("The notice of $id in $appName names another app: $others")
    }

    private fun checkLicence(id: String, name: String, text: ByteArray, source: LicenceSource) {
        if (name != source.name) throw AssertionError("The licence of $id is called \"$name\", not \"${source.name}\"")
        val sha256 = MessageDigest.getInstance("SHA-256").digest(text).joinToString("") { "%02x".format(it) }
        if (sha256 != source.sha256) throw AssertionError("The licence text of $id is not the one of its source: its SHA-256 is $sha256")
        if (source.shipped == null) return
        val shipped = LicencesCheck::class.java.getResourceAsStream(source.shipped) ?: throw AssertionError("$id has no licence at ${source.shipped}")
        if (!shipped.use { it.readBytes() }.contentEquals(text)) throw AssertionError("The licence text of $id is not the one at ${source.shipped}")
    }

    private fun Resources.bytes(id: Int): ByteArray = openRawResource(id).use { it.readBytes() }

    /** "In" and a word with a capital letter, as in "In Water: ...". */
    private val NAMED_APP = Regex("""In (\p{Lu}[\p{L}\d]*)""")
}

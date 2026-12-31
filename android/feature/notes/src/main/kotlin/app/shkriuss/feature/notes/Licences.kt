package app.shkriuss.feature.notes

import androidx.annotation.RawRes
import androidx.annotation.StringRes
import app.shkriuss.core.design.ShkLicensedPart

/**
 * Every third-party part that ships in Notes, in the order the screen
 * lists them: by name. It is filled from
 * docs/development/third-party.md, which says for each part where it
 * comes from and how the list was made. One entry is one project, not
 * one file of it: the AndroidX libraries are one entry.
 *
 * "Ships" means: it is in the release APK. Some libraries are on the
 * build's class path and R8 removes them, because nothing in Notes uses
 * them, such as Gson, which Tink names. They are not listed here. The
 * page lists them, and says how to check the APK again.
 *
 * When a library is added, changed or removed, or one of those starts to
 * ship, change this list, the page and the texts in `res/raw` together.
 * Water, Reminders and Tasks each have a list of their own, with the same
 * parts today (the owner's decision: each app keeps its own list).
 */
object Licences {
    /** The parts, sorted by name. */
    val parts: List<ShkLicensedPart> = listOf(
        apache("androidx", R.string.notes_part_androidx, R.raw.notes_notice_androidx),
        ShkLicensedPart("bip39", R.string.notes_part_bip39, R.string.notes_licence_name_mit, R.raw.notes_notice_bip39, R.raw.notes_licence_bip39),
        apache("compose", R.string.notes_part_compose, R.raw.notes_notice_compose),
        apache("kotlin", R.string.notes_part_kotlin, R.raw.notes_notice_kotlin),
        apache("coroutines", R.string.notes_part_coroutines, R.raw.notes_notice_coroutines),
        ShkLicensedPart(
            "protobuf",
            R.string.notes_part_protobuf,
            R.string.notes_licence_name_bsd_3_clause,
            R.raw.notes_notice_protobuf,
            R.raw.notes_licence_protobuf,
        ),
        apache("tink", R.string.notes_part_tink, R.raw.notes_notice_tink),
    )

    /** A part under the Apache License 2.0, whose text every such part shares. */
    private fun apache(id: String, @StringRes name: Int, @RawRes notice: Int) =
        ShkLicensedPart(id, name, R.string.notes_licence_name_apache_2_0, notice, R.raw.notes_licence_apache_2_0)
}

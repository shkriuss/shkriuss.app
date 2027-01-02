package app.shkriuss.feature.photos

import androidx.annotation.RawRes
import androidx.annotation.StringRes
import app.shkriuss.core.design.ShkLicensedPart

/**
 * Every third-party part that ships in Photos, in the order the screen
 * lists them: by name. It is filled from
 * docs/development/third-party.md, which says for each part where it
 * comes from and how the list was made. One entry is one project, not
 * one file of it: the AndroidX libraries are one entry.
 *
 * "Ships" means: it is in the release APK. Some libraries are on the
 * build's class path and R8 removes them, because nothing in Photos uses
 * them, such as Gson, which Tink names. They are not listed here. The
 * page lists them, and says how to check the APK again.
 *
 * When a library is added, changed or removed, or one of those starts to
 * ship, change this list, the page and the texts in `res/raw` together.
 * Every other app of the suite has a list of its own, with the same
 * parts today (the owner's decision: each app keeps its own list). Only
 * the notice of the AndroidX libraries names one more here, ExifInterface.
 */
object Licences {
    /** The parts, sorted by name. */
    val parts: List<ShkLicensedPart> = listOf(
        apache("androidx", R.string.photos_part_androidx, R.raw.photos_notice_androidx),
        ShkLicensedPart("bip39", R.string.photos_part_bip39, R.string.photos_licence_name_mit, R.raw.photos_notice_bip39, R.raw.photos_licence_bip39),
        apache("compose", R.string.photos_part_compose, R.raw.photos_notice_compose),
        apache("kotlin", R.string.photos_part_kotlin, R.raw.photos_notice_kotlin),
        apache("coroutines", R.string.photos_part_coroutines, R.raw.photos_notice_coroutines),
        ShkLicensedPart(
            "protobuf",
            R.string.photos_part_protobuf,
            R.string.photos_licence_name_bsd_3_clause,
            R.raw.photos_notice_protobuf,
            R.raw.photos_licence_protobuf,
        ),
        apache("tink", R.string.photos_part_tink, R.raw.photos_notice_tink),
    )

    /** A part under the Apache License 2.0, whose text every such part shares. */
    private fun apache(id: String, @StringRes name: Int, @RawRes notice: Int) =
        ShkLicensedPart(id, name, R.string.photos_licence_name_apache_2_0, notice, R.raw.photos_licence_apache_2_0)
}

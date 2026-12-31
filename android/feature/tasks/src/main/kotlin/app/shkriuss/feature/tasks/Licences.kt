package app.shkriuss.feature.tasks

import androidx.annotation.RawRes
import androidx.annotation.StringRes
import app.shkriuss.core.design.ShkLicensedPart

/**
 * Every third-party part that ships in Tasks, in the order the screen
 * lists them: by name. It is filled from
 * docs/development/third-party.md, which says for each part where it
 * comes from and how the list was made. One entry is one project, not
 * one file of it: the AndroidX libraries are one entry.
 *
 * "Ships" means: it is in the release APK. Some libraries are on the
 * build's class path and R8 removes them, because nothing in Tasks uses
 * them, such as Gson, which Tink names. They are not listed here. The
 * page lists them, and says how to check the APK again.
 *
 * When a library is added, changed or removed, or one of those starts to
 * ship, change this list, the page and the texts in `res/raw` together.
 * Water and Reminders each have a list of their own, with the same parts
 * today (the owner's decision: each app keeps its own list).
 */
object Licences {
    /** The parts, sorted by name. */
    val parts: List<ShkLicensedPart> = listOf(
        apache("androidx", R.string.tasks_part_androidx, R.raw.tasks_notice_androidx),
        ShkLicensedPart("bip39", R.string.tasks_part_bip39, R.string.tasks_licence_name_mit, R.raw.tasks_notice_bip39, R.raw.tasks_licence_bip39),
        apache("compose", R.string.tasks_part_compose, R.raw.tasks_notice_compose),
        apache("kotlin", R.string.tasks_part_kotlin, R.raw.tasks_notice_kotlin),
        apache("coroutines", R.string.tasks_part_coroutines, R.raw.tasks_notice_coroutines),
        ShkLicensedPart(
            "protobuf",
            R.string.tasks_part_protobuf,
            R.string.tasks_licence_name_bsd_3_clause,
            R.raw.tasks_notice_protobuf,
            R.raw.tasks_licence_protobuf,
        ),
        apache("tink", R.string.tasks_part_tink, R.raw.tasks_notice_tink),
    )

    /** A part under the Apache License 2.0, whose text every such part shares. */
    private fun apache(id: String, @StringRes name: Int, @RawRes notice: Int) =
        ShkLicensedPart(id, name, R.string.tasks_licence_name_apache_2_0, notice, R.raw.tasks_licence_apache_2_0)
}

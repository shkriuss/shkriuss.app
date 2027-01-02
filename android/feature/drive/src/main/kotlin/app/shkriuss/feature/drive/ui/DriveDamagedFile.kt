package app.shkriuss.feature.drive.ui

import app.shkriuss.core.data.Remains
import app.shkriuss.core.security.DamagedFileWords
import app.shkriuss.feature.drive.R

/** The words of Drive about its damaged file, for the question in place of its screens and for Settings. */
val DriveDamagedFile: DamagedFileWords = DamagedFileWords(
    title = R.string.drive_damaged_title,
    body = R.string.drive_damaged_body,
    startEmpty = R.string.drive_damaged_start_empty,
    delete = R.string.drive_damaged_delete,
    lost = mapOf(
        Remains.FILES to DamagedFileWords(
            title = R.string.drive_lost_title,
            body = R.string.drive_lost_body,
            startEmpty = R.string.drive_lost_start_empty,
            delete = R.string.drive_lost_delete,
        ),
        Remains.CHANGES to DamagedFileWords(
            title = R.string.drive_lost_title,
            body = R.string.drive_lost_changes_body,
            startEmpty = R.string.drive_lost_changes_start_empty,
            delete = R.string.drive_lost_changes_delete,
        ),
        Remains.NOTHING to DamagedFileWords(
            title = R.string.drive_lost_title,
            body = R.string.drive_lost_nothing_body,
            startEmpty = R.string.drive_lost_nothing_start_empty,
            delete = null,
        ),
    ),
)

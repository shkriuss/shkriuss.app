package app.shkriuss.feature.photos.ui

import app.shkriuss.core.data.Remains
import app.shkriuss.core.security.DamagedFileWords
import app.shkriuss.feature.photos.R

/** The words of Photos about its damaged file, for the question in place of its screens and for Settings. */
val PhotosDamagedFile: DamagedFileWords = DamagedFileWords(
    title = R.string.photos_damaged_title,
    body = R.string.photos_damaged_body,
    startEmpty = R.string.photos_damaged_start_empty,
    delete = R.string.photos_damaged_delete,
    lost = mapOf(
        Remains.FILES to DamagedFileWords(
            title = R.string.photos_lost_title,
            body = R.string.photos_lost_body,
            startEmpty = R.string.photos_lost_start_empty,
            delete = R.string.photos_lost_delete,
        ),
        Remains.CHANGES to DamagedFileWords(
            title = R.string.photos_lost_title,
            body = R.string.photos_lost_changes_body,
            startEmpty = R.string.photos_lost_changes_start_empty,
            delete = R.string.photos_lost_changes_delete,
        ),
        Remains.NOTHING to DamagedFileWords(
            title = R.string.photos_lost_title,
            body = R.string.photos_lost_nothing_body,
            startEmpty = R.string.photos_lost_nothing_start_empty,
            delete = null,
        ),
    ),
)

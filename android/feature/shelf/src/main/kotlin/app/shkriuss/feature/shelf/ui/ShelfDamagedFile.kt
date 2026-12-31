package app.shkriuss.feature.shelf.ui

import app.shkriuss.core.data.Remains
import app.shkriuss.core.security.DamagedFileWords
import app.shkriuss.feature.shelf.R

/** The words of Shelf about its damaged file, for the question in place of its screens and for Settings. */
val ShelfDamagedFile: DamagedFileWords = DamagedFileWords(
    title = R.string.shelf_damaged_title,
    body = R.string.shelf_damaged_body,
    startEmpty = R.string.shelf_damaged_start_empty,
    delete = R.string.shelf_damaged_delete,
    lost = mapOf(
        Remains.FILES to DamagedFileWords(
            title = R.string.shelf_lost_title,
            body = R.string.shelf_lost_body,
            startEmpty = R.string.shelf_lost_start_empty,
            delete = R.string.shelf_lost_delete,
        ),
        Remains.CHANGES to DamagedFileWords(
            title = R.string.shelf_lost_title,
            body = R.string.shelf_lost_changes_body,
            startEmpty = R.string.shelf_lost_changes_start_empty,
            delete = R.string.shelf_lost_changes_delete,
        ),
        Remains.NOTHING to DamagedFileWords(
            title = R.string.shelf_lost_title,
            body = R.string.shelf_lost_nothing_body,
            startEmpty = R.string.shelf_lost_nothing_start_empty,
            delete = null,
        ),
    ),
)

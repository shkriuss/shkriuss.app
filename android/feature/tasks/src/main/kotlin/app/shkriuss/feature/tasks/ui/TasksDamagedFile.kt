package app.shkriuss.feature.tasks.ui

import app.shkriuss.core.data.Remains
import app.shkriuss.core.security.DamagedFileWords
import app.shkriuss.feature.tasks.R

/** The words of Tasks about its damaged file, for the question in place of its screens and for Settings. */
val TasksDamagedFile: DamagedFileWords = DamagedFileWords(
    title = R.string.tasks_damaged_title,
    body = R.string.tasks_damaged_body,
    startEmpty = R.string.tasks_damaged_start_empty,
    delete = R.string.tasks_damaged_delete,
    lost = mapOf(
        Remains.CHANGES to DamagedFileWords(
            title = R.string.tasks_lost_title,
            body = R.string.tasks_lost_body,
            startEmpty = R.string.tasks_lost_start_empty,
            delete = R.string.tasks_lost_delete,
        ),
        Remains.NOTHING to DamagedFileWords(
            title = R.string.tasks_lost_title,
            body = R.string.tasks_lost_nothing_body,
            startEmpty = R.string.tasks_lost_nothing_start_empty,
            delete = null,
        ),
    ),
)

package app.shkriuss.feature.calendar.ui

import app.shkriuss.core.data.Remains
import app.shkriuss.core.security.DamagedFileWords
import app.shkriuss.feature.calendar.R

/** The words of Calendar about its damaged file, for the question in place of its screens and for Settings. */
val CalendarDamagedFile: DamagedFileWords = DamagedFileWords(
    title = R.string.calendar_damaged_title,
    body = R.string.calendar_damaged_body,
    startEmpty = R.string.calendar_damaged_start_empty,
    delete = R.string.calendar_damaged_delete,
    lost = mapOf(
        Remains.CHANGES to DamagedFileWords(
            title = R.string.calendar_lost_title,
            body = R.string.calendar_lost_body,
            startEmpty = R.string.calendar_lost_start_empty,
            delete = R.string.calendar_lost_delete,
        ),
        Remains.NOTHING to DamagedFileWords(
            title = R.string.calendar_lost_title,
            body = R.string.calendar_lost_nothing_body,
            startEmpty = R.string.calendar_lost_nothing_start_empty,
            delete = null,
        ),
    ),
)

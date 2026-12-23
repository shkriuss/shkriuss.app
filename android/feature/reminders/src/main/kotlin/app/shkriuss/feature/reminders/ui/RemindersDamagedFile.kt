package app.shkriuss.feature.reminders.ui

import app.shkriuss.core.data.Remains
import app.shkriuss.core.security.DamagedFileWords
import app.shkriuss.feature.reminders.R

/** The words of Reminders about its damaged file, for the question in place of its screens and for Settings. */
val RemindersDamagedFile: DamagedFileWords = DamagedFileWords(
    title = R.string.reminders_damaged_title,
    body = R.string.reminders_damaged_body,
    startEmpty = R.string.reminders_damaged_start_empty,
    delete = R.string.reminders_damaged_delete,
    lost = mapOf(
        Remains.CHANGES to DamagedFileWords(
            title = R.string.reminders_lost_title,
            body = R.string.reminders_lost_body,
            startEmpty = R.string.reminders_lost_start_empty,
            delete = R.string.reminders_lost_delete,
        ),
        Remains.NOTHING to DamagedFileWords(
            title = R.string.reminders_lost_title,
            body = R.string.reminders_lost_nothing_body,
            startEmpty = R.string.reminders_lost_nothing_start_empty,
            delete = null,
        ),
    ),
)

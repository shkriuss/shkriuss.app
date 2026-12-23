package app.shkriuss.feature.notes.ui

import app.shkriuss.core.data.Remains
import app.shkriuss.core.security.DamagedFileWords
import app.shkriuss.feature.notes.R

/** The words of Notes about its damaged file, for the question in place of its screens and for Settings. */
val NotesDamagedFile: DamagedFileWords = DamagedFileWords(
    title = R.string.notes_damaged_title,
    body = R.string.notes_damaged_body,
    startEmpty = R.string.notes_damaged_start_empty,
    delete = R.string.notes_damaged_delete,
    lost = mapOf(
        Remains.FILES to DamagedFileWords(
            title = R.string.notes_lost_title,
            body = R.string.notes_lost_body,
            startEmpty = R.string.notes_lost_start_empty,
            delete = R.string.notes_lost_delete,
        ),
        Remains.CHANGES to DamagedFileWords(
            title = R.string.notes_lost_title,
            body = R.string.notes_lost_changes_body,
            startEmpty = R.string.notes_lost_changes_start_empty,
            delete = R.string.notes_lost_changes_delete,
        ),
        Remains.NOTHING to DamagedFileWords(
            title = R.string.notes_lost_title,
            body = R.string.notes_lost_nothing_body,
            startEmpty = R.string.notes_lost_nothing_start_empty,
            delete = null,
        ),
    ),
)

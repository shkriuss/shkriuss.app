package app.shkriuss.feature.notes.ui

import app.shkriuss.core.security.DamagedFileWords
import app.shkriuss.feature.notes.R

/** The words of Notes about its damaged file, for the question in place of its screens and for Settings. */
val NotesDamagedFile: DamagedFileWords = DamagedFileWords(
    title = R.string.notes_damaged_title,
    body = R.string.notes_damaged_body,
    startEmpty = R.string.notes_damaged_start_empty,
    delete = R.string.notes_damaged_delete,
    lost = DamagedFileWords(
        title = R.string.notes_lost_title,
        body = R.string.notes_lost_body,
        startEmpty = R.string.notes_lost_start_empty,
        delete = R.string.notes_lost_delete,
    ),
)

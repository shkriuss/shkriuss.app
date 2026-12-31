package app.shkriuss.feature.repairs.ui

import app.shkriuss.core.data.Remains
import app.shkriuss.core.security.DamagedFileWords
import app.shkriuss.feature.repairs.R

/** The words of Repairs about its damaged file, for the question in place of its screens and for Settings. */
val RepairsDamagedFile: DamagedFileWords = DamagedFileWords(
    title = R.string.repairs_damaged_title,
    body = R.string.repairs_damaged_body,
    startEmpty = R.string.repairs_damaged_start_empty,
    delete = R.string.repairs_damaged_delete,
    lost = mapOf(
        Remains.FILES to DamagedFileWords(
            title = R.string.repairs_lost_title,
            body = R.string.repairs_lost_body,
            startEmpty = R.string.repairs_lost_start_empty,
            delete = R.string.repairs_lost_delete,
        ),
        Remains.CHANGES to DamagedFileWords(
            title = R.string.repairs_lost_title,
            body = R.string.repairs_lost_changes_body,
            startEmpty = R.string.repairs_lost_changes_start_empty,
            delete = R.string.repairs_lost_changes_delete,
        ),
        Remains.NOTHING to DamagedFileWords(
            title = R.string.repairs_lost_title,
            body = R.string.repairs_lost_nothing_body,
            startEmpty = R.string.repairs_lost_nothing_start_empty,
            delete = null,
        ),
    ),
)

package app.shkriuss.feature.budget.ui

import app.shkriuss.core.data.Remains
import app.shkriuss.core.security.DamagedFileWords
import app.shkriuss.feature.budget.R

/** The words of Budget about its damaged file, for the question in place of its screens and for Settings. */
val BudgetDamagedFile: DamagedFileWords = DamagedFileWords(
    title = R.string.budget_damaged_title,
    body = R.string.budget_damaged_body,
    startEmpty = R.string.budget_damaged_start_empty,
    delete = R.string.budget_damaged_delete,
    lost = mapOf(
        Remains.CHANGES to DamagedFileWords(
            title = R.string.budget_lost_title,
            body = R.string.budget_lost_body,
            startEmpty = R.string.budget_lost_start_empty,
            delete = R.string.budget_lost_delete,
        ),
        Remains.NOTHING to DamagedFileWords(
            title = R.string.budget_lost_title,
            body = R.string.budget_lost_nothing_body,
            startEmpty = R.string.budget_lost_nothing_start_empty,
            delete = null,
        ),
    ),
)

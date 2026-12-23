package app.shkriuss.feature.meals.ui

import app.shkriuss.core.data.Remains
import app.shkriuss.core.security.DamagedFileWords
import app.shkriuss.feature.meals.R

/** The words of Meals about its damaged file, for the question in place of its screens and for Settings. */
val MealsDamagedFile: DamagedFileWords = DamagedFileWords(
    title = R.string.meals_damaged_title,
    body = R.string.meals_damaged_body,
    startEmpty = R.string.meals_damaged_start_empty,
    delete = R.string.meals_damaged_delete,
    lost = mapOf(
        Remains.FILES to DamagedFileWords(
            title = R.string.meals_lost_title,
            body = R.string.meals_lost_body,
            startEmpty = R.string.meals_lost_start_empty,
            delete = R.string.meals_lost_delete,
        ),
        Remains.CHANGES to DamagedFileWords(
            title = R.string.meals_lost_title,
            body = R.string.meals_lost_changes_body,
            startEmpty = R.string.meals_lost_changes_start_empty,
            delete = R.string.meals_lost_changes_delete,
        ),
        Remains.NOTHING to DamagedFileWords(
            title = R.string.meals_lost_title,
            body = R.string.meals_lost_nothing_body,
            startEmpty = R.string.meals_lost_nothing_start_empty,
            delete = null,
        ),
    ),
)

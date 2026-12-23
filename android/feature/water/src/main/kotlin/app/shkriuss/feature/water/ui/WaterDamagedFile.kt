package app.shkriuss.feature.water.ui

import app.shkriuss.core.data.Remains
import app.shkriuss.core.security.DamagedFileWords
import app.shkriuss.feature.water.R

/** The words of Water about its damaged file, for the question in place of its screens and for Settings. */
val WaterDamagedFile: DamagedFileWords = DamagedFileWords(
    title = R.string.water_damaged_title,
    body = R.string.water_damaged_body,
    startEmpty = R.string.water_damaged_start_empty,
    delete = R.string.water_damaged_delete,
    lost = mapOf(
        Remains.CHANGES to DamagedFileWords(
            title = R.string.water_lost_title,
            body = R.string.water_lost_body,
            startEmpty = R.string.water_lost_start_empty,
            delete = R.string.water_lost_delete,
        ),
        Remains.NOTHING to DamagedFileWords(
            title = R.string.water_lost_title,
            body = R.string.water_lost_nothing_body,
            startEmpty = R.string.water_lost_nothing_start_empty,
            delete = null,
        ),
    ),
)

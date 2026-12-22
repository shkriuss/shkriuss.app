package app.shkriuss.meals

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import app.shkriuss.core.design.ShkTheme
import app.shkriuss.core.security.AppLockGate
import app.shkriuss.core.security.DamagedFileGate
import app.shkriuss.feature.meals.mealsServices
import app.shkriuss.feature.meals.ui.MealsDamagedFile
import app.shkriuss.feature.meals.ui.MealsModels
import app.shkriuss.feature.meals.ui.MealsScreens

/**
 * The one activity of Meals (docs/apps/meals/spec.md, "As in Water, Tasks
 * and Notes", navigation). All of its content, with every sheet, dialog
 * and menu, the photo view and the system screens it starts, is inside
 * [AppLockGate], inside [ShkTheme]: while the app is locked, nothing of it
 * is drawn. `EveryScreenIsBehindTheAppLockTest` checks it. Each time Meals
 * comes to the front it reads the clock, so today is right at once, the
 * form reads the states of its photos again, and photos may be made from
 * then on; when it leaves the screen, no new photo key is made and the
 * Undo of the snackbar ends (spec, "Deleting and the wipe", as in Notes),
 * but not when it is only made again for a turn of the phone.
 */
class MealsActivity : ComponentActivity() {
    private lateinit var models: MealsModels

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        models = MealsModels(this, mealsServices)
        val versionName = packageManager.getPackageInfo(packageName, 0).versionName.orEmpty()
        setContent {
            ShkTheme {
                AppLockGate {
                    DamagedFileGate(mealsServices.databaseFile, MealsDamagedFile) { MealsScreens(models, versionName) }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        mealsServices.onScreen(true)
        models.check()
    }

    override fun onStop() {
        mealsServices.onScreen(false)
        // Turning the phone, or another change of the window, stops the activity too, but Meals stays on the screen:
        // the Undo of a snackbar stays.
        if (!isChangingConfigurations) models.leftScreen()
        super.onStop()
    }
}

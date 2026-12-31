package app.shkriuss.meals

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.DEFAULT_ARGS_KEY
import androidx.lifecycle.viewmodel.CreationExtras
import androidx.lifecycle.viewmodel.MutableCreationExtras
import app.shkriuss.core.design.ShkTheme
import app.shkriuss.core.security.DataAppGate
import app.shkriuss.feature.meals.mealsServices
import app.shkriuss.feature.meals.ui.MealsDamagedFile
import app.shkriuss.feature.meals.ui.MealsModels
import app.shkriuss.feature.meals.ui.MealsScreens

/**
 * The one activity of Meals (docs/apps/meals/spec.md, "As in Water, Tasks
 * and Notes", navigation). All of its content, with every sheet, dialog
 * and menu, the photo view and the system screens it starts, is inside
 * [DataAppGate], inside [ShkTheme]: while the app is locked, nothing of it
 * is drawn. `EveryScreenIsBehindTheAppLockTest` checks it. Each time Meals
 * comes to the front it reads the clock, so today is right at once, the
 * form reads the states of its photos again, and photos may be made from
 * then on; when it leaves the screen, no new photo key is made and the
 * Undo of the snackbar ends (spec, "Deleting and the wipe", as in Notes),
 * but not when it is only made again for a turn of the phone.
 *
 * Any app can start it, and it reads nothing of the intent that did.
 */
class MealsActivity : ComponentActivity() {
    private lateinit var models: MealsModels

    /**
     * What a ViewModel gets when it is made, without the extras of the
     * intent. AndroidX puts them where a `SavedStateHandle` starts from, so
     * another app could open the form with its own words in it, or close
     * Meals with a value of the wrong kind.
     */
    override val defaultViewModelCreationExtras: CreationExtras
        get() = MutableCreationExtras(super.defaultViewModelCreationExtras).also { it[DEFAULT_ARGS_KEY] = Bundle() }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        models = MealsModels(this, mealsServices)
        val versionName = packageManager.getPackageInfo(packageName, 0).versionName.orEmpty()
        setContent {
            ShkTheme {
                DataAppGate(mealsServices.databaseFile, MealsDamagedFile) { MealsScreens(models, versionName) }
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

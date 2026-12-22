package app.shkriuss.budget

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import app.shkriuss.core.design.ShkTheme
import app.shkriuss.core.security.AppLockGate
import app.shkriuss.core.security.DamagedFileGate
import app.shkriuss.feature.budget.budgetServices
import app.shkriuss.feature.budget.ui.BudgetDamagedFile
import app.shkriuss.feature.budget.ui.BudgetModels
import app.shkriuss.feature.budget.ui.BudgetScreens

/**
 * The one activity of Budget (docs/apps/budget/spec.md, "As in Water,
 * Tasks and Notes", navigation). All of its content, with every sheet,
 * dialog and menu, is inside [AppLockGate], inside [ShkTheme]: while the
 * app is locked, nothing of it is drawn. `EveryScreenIsBehindTheAppLockTest`
 * checks it. Each time Budget comes to the front it reads the clock, so
 * today and this month are right at once; when it leaves the screen, the
 * Undo of the snackbar ends (spec, "Deleting and the wipe", point 3), but
 * not when it is only made again for a turn of the phone.
 */
class BudgetActivity : ComponentActivity() {
    private lateinit var models: BudgetModels

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        models = BudgetModels(this, budgetServices)
        val versionName = packageManager.getPackageInfo(packageName, 0).versionName.orEmpty()
        setContent {
            ShkTheme {
                AppLockGate {
                    DamagedFileGate(budgetServices.databaseFile, BudgetDamagedFile) { BudgetScreens(models, versionName) }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        models.check()
    }

    override fun onStop() {
        // Turning the phone, or another change of the window, stops the activity too, but Budget stays on the
        // screen: the Undo of a snackbar stays.
        if (!isChangingConfigurations) models.leftScreen()
        super.onStop()
    }
}

package app.shkriuss.trades

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.DEFAULT_ARGS_KEY
import androidx.lifecycle.viewmodel.CreationExtras
import androidx.lifecycle.viewmodel.MutableCreationExtras
import app.shkriuss.core.design.ShkTheme
import app.shkriuss.core.security.DataAppGate
import app.shkriuss.feature.trades.tradesServices
import app.shkriuss.feature.trades.ui.TradesDamagedFile
import app.shkriuss.feature.trades.ui.TradesModels
import app.shkriuss.feature.trades.ui.TradesScreens

/**
 * The one activity of Trades. All of its content, with every sheet, dialog
 * and menu, is inside [DataAppGate], inside [ShkTheme]: while the app is
 * locked, nothing of it is drawn, and while the database file is damaged,
 * one question stands in its place. `EveryScreenIsBehindTheAppLockTest`
 * checks it.
 *
 * Each time Trades comes to the front it reads the clock and the phone's
 * region again. When it leaves the screen, the Undo of the snackbar ends
 * (docs/apps/trades/spec.md, "Deleting and the wipe", point 4), but not
 * when it is only made again for a turn of the phone.
 *
 * Any app can start it, and it reads nothing of the intent that did.
 */
class TradesActivity : ComponentActivity() {
    private lateinit var models: TradesModels

    /**
     * What a ViewModel gets when it is made, without the extras of the
     * intent. AndroidX puts them where a `SavedStateHandle` starts from, so
     * another app could open a form with its own words in it, or close
     * Trades with a value of the wrong kind.
     */
    override val defaultViewModelCreationExtras: CreationExtras
        get() = MutableCreationExtras(super.defaultViewModelCreationExtras).also { it[DEFAULT_ARGS_KEY] = Bundle() }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        models = TradesModels(this, tradesServices)
        val versionName = packageManager.getPackageInfo(packageName, 0).versionName.orEmpty()
        setContent {
            ShkTheme {
                DataAppGate(tradesServices.databaseFile, TradesDamagedFile) { TradesScreens(models, versionName) }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        models.check()
    }

    override fun onStop() {
        // A turn of the phone also stops the activity, to make it again. Trades stays on the screen, and so does its Undo.
        if (!isChangingConfigurations) models.leftScreen()
        super.onStop()
    }
}

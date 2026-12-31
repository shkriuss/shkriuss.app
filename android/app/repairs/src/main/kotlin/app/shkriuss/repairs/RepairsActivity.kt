package app.shkriuss.repairs

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.DEFAULT_ARGS_KEY
import androidx.lifecycle.viewmodel.CreationExtras
import androidx.lifecycle.viewmodel.MutableCreationExtras
import app.shkriuss.core.design.ShkTheme
import app.shkriuss.core.security.DataAppGate
import app.shkriuss.feature.repairs.repairsServices
import app.shkriuss.feature.repairs.ui.RepairsDamagedFile
import app.shkriuss.feature.repairs.ui.RepairsModels
import app.shkriuss.feature.repairs.ui.RepairsScreens

/**
 * The one activity of Repairs. All that it draws, with every sheet, dialog
 * and menu, is inside [DataAppGate], so nothing of it shows while the app
 * is locked (`EveryScreenIsBehindTheAppLockTest`).
 *
 * It tells `RepairsServices` when Repairs is on the screen: the keys of the
 * photos are used only then. An **Undo** ends when Repairs leaves the
 * screen, and what was deleted is wiped (docs/apps/repairs/spec.md,
 * "Deleting and the wipe").
 *
 * A tap on a notification starts it with the entry's `id` as the intent's
 * identifier, and the entry's thing opens with the entry's form, after the
 * app lock (spec, "The notification", point 3). Any app can start this
 * screen the same way, so the identifier is all that is read of an intent:
 * then the form of that entry opens, or Things if no entry has that `id`.
 */
class RepairsActivity : ComponentActivity() {
    private lateinit var models: RepairsModels

    /**
     * AndroidX would hand the values that another app sends along with the
     * intent to every ViewModel, as if Android had kept them for the open
     * form or the open thing. They start from no value here.
     */
    override val defaultViewModelCreationExtras: CreationExtras
        get() = MutableCreationExtras(super.defaultViewModelCreationExtras).also { it[DEFAULT_ARGS_KEY] = Bundle() }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        models = RepairsModels(this, repairsServices)
        tappedEntryOf(savedInstanceState)?.let(models.reminders::tapped)
        val versionName = packageManager.getPackageInfo(packageName, 0).versionName.orEmpty()
        setContent {
            ShkTheme {
                DataAppGate(repairsServices.databaseFile, RepairsDamagedFile) { RepairsScreens(models, versionName) }
            }
        }
    }

    /**
     * The `id` of the entry whose notification was tapped, or null. Only on
     * a new start: when the phone is turned, the screen is as the user left
     * it. Not when Repairs is opened again from Recents: the tap is old by
     * then, and Android passes its intent again, with
     * `FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY`.
     */
    private fun tappedEntryOf(savedInstanceState: Bundle?): String? {
        if (savedInstanceState != null) return null
        if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return null
        return intent.identifier
    }

    override fun onStart() {
        super.onStart()
        // Every screen shows today now, also if the clock changed while the app was away.
        repairsServices.onScreen(true)
        models.check()
    }

    override fun onStop() {
        repairsServices.onScreen(false)
        // Android also stops the activity to make it anew, as when the phone is turned. Repairs stays on the screen then.
        if (!isChangingConfigurations) repairsServices.snackbars.endUndo()
        super.onStop()
    }
}

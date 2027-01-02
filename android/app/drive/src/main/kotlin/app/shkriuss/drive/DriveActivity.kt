package app.shkriuss.drive

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.DEFAULT_ARGS_KEY
import androidx.lifecycle.viewmodel.CreationExtras
import androidx.lifecycle.viewmodel.MutableCreationExtras
import app.shkriuss.core.design.ShkTheme
import app.shkriuss.core.security.DataAppGate
import app.shkriuss.feature.drive.driveServices
import app.shkriuss.feature.drive.ui.DriveDamagedFile
import app.shkriuss.feature.drive.ui.DriveModels
import app.shkriuss.feature.drive.ui.DriveScreens

/**
 * The one activity of Drive. All of its content, with every sheet, dialog
 * and menu and the system screens it starts, is inside [DataAppGate],
 * inside [ShkTheme]: while the app is locked, nothing of it is drawn, and
 * while the database file is damaged, one question stands in its place.
 * `EveryScreenIsBehindTheAppLockTest` checks it.
 *
 * It says when Drive is on the screen: only then are the keys of the files
 * used, and the next picked file is added. Each time it comes to the front,
 * the screens look again at what may have changed meanwhile, such as the
 * phone's time and its free room. When it leaves the screen, the Undo of
 * the snackbar ends (docs/apps/drive/spec.md, "The trash", point 2), but
 * not when it is only made again for a turn of the phone.
 *
 * Any app can start it, and it reads nothing of the intent that did.
 */
class DriveActivity : ComponentActivity() {
    private lateinit var models: DriveModels

    /**
     * What a ViewModel gets when it is made, without the extras of the
     * intent. AndroidX puts them where a `SavedStateHandle` starts from, so
     * another app could open a folder or a file, or close Drive with a value
     * of the wrong kind.
     */
    override val defaultViewModelCreationExtras: CreationExtras
        get() = MutableCreationExtras(super.defaultViewModelCreationExtras).also { it[DEFAULT_ARGS_KEY] = Bundle() }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        models = DriveModels(this, this, driveServices)
        val versionName = packageManager.getPackageInfo(packageName, 0).versionName.orEmpty()
        setContent {
            ShkTheme {
                DataAppGate(driveServices.databaseFile, DriveDamagedFile) { DriveScreens(models, versionName) }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        driveServices.onScreen(true)
        models.check()
    }

    override fun onStop() {
        driveServices.onScreen(false)
        // A turn of the phone also stops the activity, to make it again. Drive stays on the screen, and so does its Undo.
        if (!isChangingConfigurations) models.leftScreen()
        super.onStop()
    }
}

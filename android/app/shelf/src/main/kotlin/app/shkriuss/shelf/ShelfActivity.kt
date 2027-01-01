package app.shkriuss.shelf

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.DEFAULT_ARGS_KEY
import androidx.lifecycle.viewmodel.CreationExtras
import androidx.lifecycle.viewmodel.MutableCreationExtras
import app.shkriuss.core.design.ShkTheme
import app.shkriuss.core.security.DataAppGate
import app.shkriuss.feature.shelf.shelfServices
import app.shkriuss.feature.shelf.ui.ShelfDamagedFile
import app.shkriuss.feature.shelf.ui.ShelfModels
import app.shkriuss.feature.shelf.ui.ShelfScreens

/**
 * The one activity of Shelf. All of its content, with every sheet, dialog
 * and menu, the photo view and the system screens it starts, is inside
 * [DataAppGate], inside [ShkTheme]: while the app is locked, nothing of it
 * is drawn, and while the database file is damaged, one question stands in
 * its place. `EveryScreenIsBehindTheAppLockTest` checks it.
 *
 * It says when Shelf is on the screen: only then are the keys of the photos
 * used. Each time it comes to the front, Settings reads again what it shows
 * about the keys, and the form the states of its photos. When it leaves the
 * screen, the Undo of the snackbar ends (docs/apps/shelf/spec.md, "Deleting
 * and the wipe", point 3), but not when it is only made again for a turn of
 * the phone.
 *
 * Any app can start it, and it reads nothing of the intent that did.
 */
class ShelfActivity : ComponentActivity() {
    private lateinit var models: ShelfModels

    /**
     * What a ViewModel gets when it is made, without the extras of the
     * intent. AndroidX puts them where a `SavedStateHandle` starts from, so
     * another app could open a form with its own words in it, or close
     * Shelf with a value of the wrong kind.
     */
    override val defaultViewModelCreationExtras: CreationExtras
        get() = MutableCreationExtras(super.defaultViewModelCreationExtras).also { it[DEFAULT_ARGS_KEY] = Bundle() }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        models = ShelfModels(this, shelfServices)
        val versionName = packageManager.getPackageInfo(packageName, 0).versionName.orEmpty()
        setContent {
            ShkTheme {
                DataAppGate(shelfServices.databaseFile, ShelfDamagedFile) { ShelfScreens(models, versionName) }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        shelfServices.onScreen(true)
        models.check()
    }

    override fun onStop() {
        shelfServices.onScreen(false)
        // A turn of the phone also stops the activity, to make it again. Shelf stays on the screen, and so does its Undo.
        if (!isChangingConfigurations) models.leftScreen()
        super.onStop()
    }
}

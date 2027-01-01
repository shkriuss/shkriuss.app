package app.shkriuss.photos

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.DEFAULT_ARGS_KEY
import androidx.lifecycle.viewmodel.CreationExtras
import androidx.lifecycle.viewmodel.MutableCreationExtras
import app.shkriuss.core.design.ShkTheme
import app.shkriuss.core.security.DataAppGate
import app.shkriuss.feature.photos.photosServices
import app.shkriuss.feature.photos.ui.PhotosDamagedFile
import app.shkriuss.feature.photos.ui.PhotosModels
import app.shkriuss.feature.photos.ui.PhotosScreens

/**
 * The one activity of Photos. All of its content, with every sheet, dialog
 * and menu and the system screens it starts, is inside [DataAppGate], inside
 * [ShkTheme]: while the app is locked, nothing of it is drawn, and while the
 * database file is damaged, one question stands in its place.
 * `EveryScreenIsBehindTheAppLockTest` checks it.
 *
 * It says when Photos is on the screen: only then are the keys of the photos
 * used, and the next picked photo is added. Each time it comes to the front,
 * the screens look again at what may have changed meanwhile, such as the
 * phone's date and its free room. When it leaves the screen, the Undo of the
 * snackbar ends, as in every app, but not when it is only made again for a
 * turn of the phone.
 *
 * Any app can start it, and it reads nothing of the intent that did.
 */
class PhotosActivity : ComponentActivity() {
    private lateinit var models: PhotosModels

    /**
     * What a ViewModel gets when it is made, without the extras of the
     * intent. AndroidX puts them where a `SavedStateHandle` starts from, so
     * another app could open an album, or close Photos with a value of the
     * wrong kind.
     */
    override val defaultViewModelCreationExtras: CreationExtras
        get() = MutableCreationExtras(super.defaultViewModelCreationExtras).also { it[DEFAULT_ARGS_KEY] = Bundle() }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        models = PhotosModels(this, photosServices)
        val versionName = packageManager.getPackageInfo(packageName, 0).versionName.orEmpty()
        setContent {
            ShkTheme {
                DataAppGate(photosServices.databaseFile, PhotosDamagedFile) { PhotosScreens(models, versionName) }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        photosServices.onScreen(true)
        models.check()
    }

    override fun onStop() {
        photosServices.onScreen(false)
        // A turn of the phone also stops the activity, to make it again. Photos stays on the screen, and so does its Undo.
        if (!isChangingConfigurations) models.leftScreen()
        super.onStop()
    }
}

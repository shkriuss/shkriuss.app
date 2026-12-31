package app.shkriuss.feature.sync.ui

import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import app.shkriuss.core.crypto.DeviceJoinRequest
import app.shkriuss.core.design.ShkDestination
import app.shkriuss.core.design.ShkDialog
import app.shkriuss.core.design.ShkDialogAction
import app.shkriuss.core.design.ShkLicencesScreen
import app.shkriuss.core.design.ShkNavigationScaffold
import app.shkriuss.feature.sync.JoinStep
import app.shkriuss.feature.sync.Licences
import app.shkriuss.feature.sync.R
import app.shkriuss.feature.sync.Stage

/**
 * Every screen of Sync (docs/apps/sync/spec.md, "As in Water",
 * navigation). Until the phone has joined, the join steps take the whole
 * screen, with no destinations. Then Apps, Devices and Settings, in a
 * navigation bar under 600dp and a rail from 600dp, with Apps first.
 *
 * - Each destination keeps its scroll position when the user switches
 *   between them. Back from Devices or Settings goes to Apps; Licences,
 *   which Settings opens in its own place, closes first. Back from Apps
 *   leaves the app.
 * - The dialog of a close that ended shows over any screen, until **OK**,
 *   also at the next start.
 * - A setup code that **Copy** put on the clipboard is taken back each
 *   time the user comes back to Sync, on any screen, also from an app
 *   beside it in a split screen.
 *
 * Nothing is inside an app lock: Sync holds no key that opens data.
 * [sign] opens the data app that join step 6 names, with the request to
 * sign. [versionName] is shown in Settings.
 */
@Composable
fun SyncScreens(models: SyncModels, versionName: String, sign: (DeviceJoinRequest) -> Unit) {
    val state by models.services.store.state.collectAsState()
    val join by models.join.state.collectAsState()
    val front by models.front.collectAsState()
    // The phone's clock, read again each minute: the time zone is read with it, as Android tells no screen of a new zone.
    val clock by models.apps.state.collectAsState()
    val zone = remember(clock.now, front) { models.parts.zone() }
    val format = rememberSyncFormat(zone)
    val top by models.top.collectAsState()
    TakeSetupCodeBackEachReturn(top, leftSinceTop = { models.leftSinceTop }, relaunch = models.relaunch)
    val joining = state.stage == Stage.NOT_JOINED || state.stage == Stage.JOINING || state.stage == Stage.ENROL_SENT ||
        join.step == JoinStep.DELETE_SETUP_CODE
    if (joining) {
        JoinContent(models.join, format, sign)
    } else {
        Destinations(models, format, versionName, front)
    }
    if (SyncModels.closeEnded(state)) {
        ShkDialog(
            title = stringResource(R.string.sync_closed_title),
            text = stringResource(R.string.sync_closed_text),
            confirmAction = ShkDialogAction(stringResource(R.string.sync_ok), onClick = models::closeRead),
            // Only OK reads it: the dialog shows again until then.
            onDismissRequest = {},
        )
    }
}

@Composable
private fun Destinations(models: SyncModels, format: SyncFormat, versionName: String, front: Int) {
    var destination by rememberSaveable { mutableStateOf(SyncDestination.APPS) }
    var licencesOpen by rememberSaveable { mutableStateOf(false) }
    val state by models.services.store.state.collectAsState()
    val apps by models.apps.state.collectAsState()
    // Before the content, so that the own Back of Licences comes first.
    BackHandler(enabled = destination != SyncDestination.APPS) { destination = SyncDestination.APPS }
    val saved = rememberSaveableStateHolder()
    ShkNavigationScaffold(
        destinations = SyncDestination.entries.map { ShkDestination(stringResource(it.label), painterResource(it.icon)) },
        selectedIndex = destination.ordinal,
        onSelect = { destination = SyncDestination.entries[it] },
    ) {
        val licences = destination == SyncDestination.SETTINGS && licencesOpen
        saved.SaveableStateProvider(if (licences) LICENCES_KEY else destination.name) {
            when (destination) {
                SyncDestination.APPS -> AppsContent(
                    model = models.apps,
                    parts = models.parts,
                    format = format,
                    front = front,
                    onJoinAgain = { keep -> models.join.joinAgain(keep) { saved -> if (!saved) models.apps.showNotSaved() } },
                    onDevices = { destination = SyncDestination.DEVICES },
                )
                SyncDestination.DEVICES -> DevicesContent(
                    model = models.devices,
                    format = format,
                    joined = state.stage == Stage.JOINED,
                    front = front,
                    now = apps.now,
                    thisPhoneName = state.name,
                )
                SyncDestination.SETTINGS -> if (licences) {
                    ShkLicencesScreen(stringResource(R.string.sync_app_name), Licences.parts, onBack = { licencesOpen = false })
                } else {
                    SettingsContent(models.settings, versionName, onLicences = { licencesOpen = true })
                }
            }
        }
    }
}

/** The key of the saved state of Licences. No destination has this name. */
private const val LICENCES_KEY = "licences"

/** The three destinations of Sync, in the order the navigation shows them. */
private enum class SyncDestination(@param:StringRes val label: Int, @param:DrawableRes val icon: Int) {
    APPS(R.string.sync_apps, R.drawable.sync_icon_apps),
    DEVICES(R.string.sync_devices, R.drawable.sync_icon_devices),
    SETTINGS(R.string.sync_settings, R.drawable.sync_icon_settings),
}

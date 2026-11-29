package app.shkriuss.sync

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import app.shkriuss.core.design.ShkTheme
import app.shkriuss.feature.sync.DeviceSigner
import app.shkriuss.feature.sync.SyncHost
import app.shkriuss.feature.sync.ui.SyncModels
import app.shkriuss.feature.sync.ui.SyncScreens

/**
 * The one activity of Sync (docs/apps/sync/spec.md, "As in Water",
 * navigation). Nothing of Sync is behind an app lock: it holds no key that
 * opens data. The call that asks a data app to sign a join is made here,
 * in `onCreate`, so that its answer reaches the join steps also after
 * Android ended Sync while that app was in front.
 */
class SyncActivity : ComponentActivity() {
    private lateinit var models: SyncModels
    private lateinit var signer: DeviceSigner

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val host = application as SyncHost
        models = SyncModels(this, host.sync, host.screenParts)
        signer = host.screenParts.signer(this, asked = { models.join.asking }) { app, answer -> models.join.signAnswer(app, answer) }
        val versionName = packageManager.getPackageInfo(packageName, 0).versionName.orEmpty()
        setContent {
            ShkTheme { SyncScreens(models, versionName, sign = signer::ask) }
        }
    }

    override fun onStart() {
        super.onStart()
        models.cameToTheFront()
    }

    override fun onTopResumedActivityChanged(isTopResumedActivity: Boolean) {
        super.onTopResumedActivityChanged(isTopResumedActivity)
        if (isTopResumedActivity) models.cameToTheTop() else models.leftTheTop(isChangingConfigurations)
    }
}

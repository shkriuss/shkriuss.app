package app.shkriuss.trades

import android.app.Application
import app.shkriuss.core.crypto.ShkCrypto
import app.shkriuss.core.data.Clock
import app.shkriuss.core.data.IdSource
import app.shkriuss.core.security.AppLockWatcher
import app.shkriuss.core.security.SecurityHost
import app.shkriuss.core.sync.CourierAnswers
import app.shkriuss.core.sync.CourierHost
import app.shkriuss.feature.trades.TradesHost
import app.shkriuss.feature.trades.TradesServices
import app.shkriuss.feature.trades.data.TradesDatabase

/**
 * The app class of Trades. It builds the one [ShkCrypto], [AppLockWatcher]
 * and [TradesServices] of the app, and hands them to the screens, which
 * Android creates itself (docs/architecture/security-screens.md, "What an
 * app does"). The courier provider of `core/sync-client` takes the answers
 * of Trades to the Sync app from it.
 */
class TradesApp : Application(), SecurityHost, TradesHost, CourierHost {
    override val crypto: ShkCrypto by lazy { ShkCrypto.create(this, TradesServices.APP_NAME).also { it.start() } }

    // Trades shows no notifications: the app lock has no text to hide, and its screen leaves out that setting.
    override val appLock: AppLockWatcher by lazy { AppLockWatcher(this, crypto, onTextHidden = null) }

    override val trades: TradesServices by lazy {
        val file = TradesDatabase.file(this)
        TradesServices(this, file, TradesDatabase.open(file), Clock.System, IdSource.RandomUuid, crypto)
    }

    override val courier: CourierAnswers get() = trades.courier

    override fun onCreate() {
        super.onCreate()
        // Before any screen starts, so that every screen's gate knows it (AppLockGate).
        appLock.start()
        trades.start()
    }
}

package app.shkriuss.budget

import android.app.Application
import app.shkriuss.core.crypto.ShkCrypto
import app.shkriuss.core.data.Clock
import app.shkriuss.core.data.IdSource
import app.shkriuss.core.security.AppLockWatcher
import app.shkriuss.core.security.SecurityHost
import app.shkriuss.core.sync.CourierAnswers
import app.shkriuss.core.sync.CourierHost
import app.shkriuss.feature.budget.BudgetHost
import app.shkriuss.feature.budget.BudgetServices
import app.shkriuss.feature.budget.data.BudgetDatabase

/**
 * The app class of Budget. It builds the one [ShkCrypto], the one
 * [AppLockWatcher] and the one [BudgetServices] of the app, and hands them
 * to the screens, which Android creates itself
 * (docs/architecture/security-screens.md, "What an app does").
 * [BudgetServices] builds the app's `Backups` with the backup keys of
 * [crypto], and [onCreate] starts it (docs/architecture/backup-format.md,
 * "Staging"). When it starts, Budget sweeps: it wipes what is still
 * deleted (docs/apps/budget/spec.md, "Deleting and the wipe", point 4).
 * The courier provider of `core/sync-client` reaches Budget's answers to
 * the Sync app through [courier].
 */
class BudgetApp : Application(), SecurityHost, BudgetHost, CourierHost {
    override val crypto: ShkCrypto by lazy { ShkCrypto.create(this, BudgetServices.APP_NAME).also { it.start() } }

    // Budget shows no notifications: there is no text the app lock must hide, and its screen offers no choice about it.
    override val appLock: AppLockWatcher by lazy { AppLockWatcher(this, crypto, onTextHidden = null) }

    override val budget: BudgetServices by lazy {
        val file = BudgetDatabase.file(this)
        BudgetServices(this, file, BudgetDatabase.open(file), Clock.System, IdSource.RandomUuid, crypto)
    }

    override val courier: CourierAnswers get() = budget.courier

    override fun onCreate() {
        super.onCreate()
        // Before any screen starts, so that every screen's gate knows it (AppLockGate).
        appLock.start()
        budget.start()
    }
}

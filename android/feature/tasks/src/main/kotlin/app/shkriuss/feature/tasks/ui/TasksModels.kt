package app.shkriuss.feature.tasks.ui

import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.shkriuss.core.backup.BackupViewModel
import app.shkriuss.core.data.DatabaseFile
import app.shkriuss.core.security.KeysViewModel
import app.shkriuss.core.sync.SyncSectionViewModel
import app.shkriuss.feature.tasks.ListNameViewModel
import app.shkriuss.feature.tasks.ListViewModel
import app.shkriuss.feature.tasks.ListsViewModel
import app.shkriuss.feature.tasks.NotificationsViewModel
import app.shkriuss.feature.tasks.TaskFormViewModel
import app.shkriuss.feature.tasks.TasksServices
import app.shkriuss.feature.tasks.TodayViewModel

/**
 * The ViewModels of Tasks' screens, made once for the activity [owner]
 * and kept while the phone is turned. Tasks has no navigation library
 * (ADR 0003, point 2): the three destinations, the open list and the open
 * forms are these ViewModels and the screen's saved state.
 *
 * Today and Lists each have a form of their own, so each keeps its open
 * task while the user is on another destination, as each list of
 * Reminders keeps its open reminder.
 */
class TasksModels(owner: ViewModelStoreOwner, services: TasksServices) {
    /** The file of the database, for the section "Damaged file" of Settings. */
    internal val databaseFile: DatabaseFile = services.databaseFile

    /** The clock of the screens: the one source that every ViewModel observes. */
    private val now = services.now.also { it.check() }

    /** The line about notifications, the question for notifications, and a tap on a notification. */
    val notifications: NotificationsViewModel = ViewModelProvider(
        owner,
        viewModelFactory { initializer { NotificationsViewModel(services.alarms, services.repository) } },
    )[NotificationsViewModel::class.java]

    private val provider = notifications.let { asks ->
        ViewModelProvider(
            owner,
            viewModelFactory {
                initializer { TodayViewModel(services.repository, services.time, now) }
                initializer { ListsViewModel(services.repository, now) }
                initializer { ListViewModel(services.repository, services.time, now) }
                initializer { ListNameViewModel(services.repository) }
                // A form outlives this object when the phone is turned, so it holds the question's ViewModel only, not this.
                initializer { TaskFormViewModel(services.repository, services.time, now, onSaved = asks::saved) }
                initializer { KeysViewModel(services.keys) }
                initializer { SyncSectionViewModel(services.sync) }
            },
        )
    }

    /** Today, with its two sections. */
    val today: TodayViewModel = provider[TodayViewModel::class.java]

    /** Lists: Inbox and every list, with their counts of open tasks. */
    val lists: ListsViewModel = provider[ListsViewModel::class.java]

    /** The open list, or Inbox, with its menu and its questions. */
    val list: ListViewModel = provider[ListViewModel::class.java]

    /** The dialog of **New list** and **Rename**. */
    val listName: ListNameViewModel = provider[ListNameViewModel::class.java]

    /** The form that Today opens: a new task due today, or one of its rows. */
    val todayForm: TaskFormViewModel = provider[TODAY_FORM_KEY, TaskFormViewModel::class.java]

    /** The form that a list opens: a new task in it, or one of its rows. */
    val listForm: TaskFormViewModel = provider[LIST_FORM_KEY, TaskFormViewModel::class.java]

    /** What Settings shows about the keys: the rows "Recovery key" and "App lock", and the note of "Backup". */
    val keys: KeysViewModel = provider[KeysViewModel::class.java]

    // Backup has a factory of its own: it reads the keys through the ViewModel above, so that the rows follow.
    private val backupProvider = ViewModelProvider(
        owner,
        viewModelFactory { initializer { BackupViewModel(services.backups, keys::read) } },
    )

    /** Backup and restore, and the ways on after the recovery key was first needed. */
    val backup: BackupViewModel = backupProvider[BackupViewModel::class.java]

    /** The section "Sync" of Settings. */
    val sync: SyncSectionViewModel = provider[SyncSectionViewModel::class.java]

    /**
     * The clock is read again, so every screen shows what is overdue and
     * what is due today now, also if the clock, the time zone or the
     * phone's language changed while the app was away. The line about
     * notifications reads their state again: the user can change it in
     * Android's settings at any moment. Settings reads the keys again: on
     * the way back from a screen of `core/security` the recovery key or
     * the app lock may have changed. The section "Sync" asks the Sync app
     * again: on the way back from it, the phone may have joined a server.
     * The activity calls it each time it comes to the front.
     */
    fun check() {
        now.check()
        notifications.refresh()
        keys.refresh()
        sync.refresh()
    }

    private companion object {
        const val TODAY_FORM_KEY = "app.shkriuss.tasks.todayForm"
        const val LIST_FORM_KEY = "app.shkriuss.tasks.listForm"
    }
}

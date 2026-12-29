package app.shkriuss.core.security

import android.app.Activity
import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.os.Looper
import android.os.PowerManager
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.compose.foundation.ComposeFoundationFlags
import androidx.compose.foundation.ExperimentalFoundationApi
import app.shkriuss.core.crypto.AppLockState
import app.shkriuss.core.crypto.RecoveryKey
import java.io.File
import java.security.Provider
import java.security.Security
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config

/**
 * When the app lock locks the app, what every window hides, and what the
 * watcher tells notifications (docs/architecture/security-screens.md,
 * "When the app locks"). The screens are started and stopped as Android
 * does; the clock the user cannot change is the test's.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = TestHostApp::class)
class AppLockWatcherTest {
    private val app = RuntimeEnvironment.getApplication() as TestHostApp
    private val watcher get() = app.appLock
    private val power = shadowOf(app.getSystemService(PowerManager::class.java))

    @Before
    fun aPhoneWithItsScreenOn() {
        shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        power.turnScreenOn(true)
    }

    /** Gives the app a recovery key and turns the app lock on, as the turn-on screen does. The app is unlocked. */
    private fun turnOn(): RecoveryKey {
        val key = app.crypto.setup.createRecoveryKey()
        app.crypto.setup.storeDerivedKeys(key)
        val step = app.crypto.appLock.beginTurnOn(app.crypto.setup.checkAllWords(key)!!)
        val mark = watcher.unlockMark()
        step.finish()
        watcher.turnedOn(mark)
        return key
    }

    /** One screen of the app, started and on the screen. */
    private fun screen(): ActivityController<ComponentActivity> = Robolectric.buildActivity(ComponentActivity::class.java).setup()

    private fun leave(screen: ActivityController<*>) {
        screen.pause().stop()
    }

    private fun comeBack(screen: ActivityController<*>) {
        screen.restart().resume()
    }

    private fun assertLocked() {
        assertEquals(AppGate.LOCKED, watcher.gate.value)
        assertEquals(AppGate.LOCKED, watcher.gateNow)
        assertTrue("the file keys left memory", app.crypto.appLock.isLocked())
    }

    private fun assertOpen() {
        assertEquals(AppGate.OPEN, watcher.gate.value)
        assertFalse(app.crypto.appLock.isLocked())
    }

    // When it locks.

    @Test
    fun byDefaultTheAppLocksAsSoonAsItLeavesTheScreen() {
        turnOn()
        val screen = screen()
        assertOpen()

        leave(screen)

        assertLocked()
        comeBack(screen)
        assertLocked()
    }

    @Test
    fun aLockBetweenTheLastPromptAndTheEndOfTurningItOnKeepsTheAppLocked() {
        val key = app.crypto.setup.createRecoveryKey()
        app.crypto.setup.storeDerivedKeys(key)
        val screen = screen()
        val step = app.crypto.appLock.beginTurnOn(app.crypto.setup.checkAllWords(key)!!)
        // The last prompt ended. Before the app lock is stored, the user leaves the app.
        val mark = watcher.unlockMark()
        leave(screen)
        step.finish()

        watcher.turnedOn(mark)

        assertLocked()
        comeBack(screen)
        assertLocked()
    }

    @Test
    fun aReadThatStartedBeforeTheAppLockWasTurnedOnOpensNothingAndSaysNothing() {
        // The answers of the reads wait for the main thread, so that an old one can come after the app lock was turned on.
        val answers = ArrayDeque<Runnable>()
        val watcher = AppLockWatcher(app, app.crypto, onTextHidden = {}, elapsed = { app.now }, background = atOnce, main = { answers += it })
        watcher.start()
        val key = app.crypto.setup.createRecoveryKey()
        app.crypto.setup.storeDerivedKeys(key)
        val screen = screen()
        while (answers.isNotEmpty()) answers.removeFirst().run()
        val step = app.crypto.appLock.beginTurnOn(app.crypto.setup.checkAllWords(key)!!)
        val mark = watcher.unlockMark()

        // After the last prompt, the user leaves the app and comes back. The read on the way back finds the app lock off.
        leave(screen)
        comeBack(screen)
        step.finish()
        watcher.turnedOn(mark)
        assertEquals(AppGate.LOCKED, watcher.gateNow)

        while (answers.isNotEmpty()) {
            answers.removeFirst().run()
            assertEquals("the old read does not open the gate", AppGate.LOCKED, watcher.gateNow)
        }
        assertEquals(AppGate.LOCKED, watcher.gate.value)
        assertNull("nor does it say that the app lock went off", watcher.notice)
    }

    @Test
    fun withATimerTheAppLocksOnlyWhenItComesBackAfterTheTimeAway() {
        turnOn()
        watcher.lockAfter = LockAfter.FIVE_MINUTES
        val screen = screen()

        leave(screen)
        assertOpen()
        app.now += FIVE_MINUTES - 1
        comeBack(screen)
        assertOpen()

        leave(screen)
        app.now += FIVE_MINUTES
        comeBack(screen)
        assertLocked()
    }

    @Test
    fun eachChoiceOfTimeLocksAtItsOwnTime() {
        turnOn()
        val screen = screen()
        LockAfter.entries.filter { it != LockAfter.LEAVING }.forEach { choice ->
            watcher.lockAfter = choice
            leave(screen)
            app.now += choice.millis - 1
            comeBack(screen)
            assertEquals("$choice, a moment early", AppGate.OPEN, watcher.gate.value)
            leave(screen)
            app.now += choice.millis
            comeBack(screen)
            assertEquals("$choice, on time", AppGate.LOCKED, watcher.gate.value)
            app.crypto.appLock.beginUnlock().finish()
            watcher.unlocked(watcher.unlockMark())
        }
    }

    @Test
    fun theScreenTurningOffWithTheAppOnItLocksAtOnceWhateverTheTimer() {
        turnOn()
        watcher.lockAfter = LockAfter.ONE_HOUR
        val screen = screen()

        power.turnScreenOn(false)
        leave(screen)

        assertLocked()
    }

    @Test
    fun aScreenOffBroadcastLocksOnlyWhileTheScreenIsStillOff() {
        turnOn()
        watcher.lockAfter = LockAfter.ONE_HOUR
        leave(screen())

        // Android holds the broadcast back while the app waits. One that comes after the screen is on again is ignored.
        app.sendBroadcast(Intent(Intent.ACTION_SCREEN_OFF))
        shadowOf(Looper.getMainLooper()).idle()
        assertOpen()

        power.turnScreenOn(false)
        app.sendBroadcast(Intent(Intent.ACTION_SCREEN_OFF))
        shadowOf(Looper.getMainLooper()).idle()
        assertLocked()
    }

    @Test
    fun aTurnOfThePhoneIsNoLeaving() {
        turnOn()
        val screen = screen()

        screen.configurationChange(Configuration(app.resources.configuration).apply { orientation = Configuration.ORIENTATION_LANDSCAPE })

        assertOpen()
    }

    @Test
    fun goingFromOneScreenOfTheAppToAnotherIsNoLeaving() {
        turnOn()
        val first = screen()
        val second = screen()

        leave(first)
        assertOpen()

        leave(second)
        assertLocked()
    }

    @Test
    fun anAppWhoseFileKeysAreNotInMemoryStartsLocked() {
        turnOn()
        // What Android stopping the app leaves: no file keys in memory.
        app.crypto.appLock.lock()
        val fresh = AppLockWatcher(app, app.crypto, onTextHidden = {}, elapsed = { app.now }, background = atOnce, main = atOnce)
        assertEquals("nothing shows before the first read", AppGate.CHECKING, fresh.gate.value)

        fresh.refresh()

        assertEquals(AppGate.LOCKED, fresh.gate.value)
    }

    @Test
    fun aKeysetWriteThatDropsTheKeysIsSeenAtTheNextRead() {
        val key = turnOn()
        assertOpen()

        // Keeping the recovery key writes a keyset file, and every keyset leaves memory with it.
        app.crypto.setup.beginKeepRecoveryKey(key)!!.finish()
        watcher.refresh()

        assertLocked()
    }

    // A prompt whose file keys come after a newer lock.

    @Test
    fun anUnlockOfTheLockScreenThatFinishesAfterTheAppLockedAgainDoesNotCount() {
        turnOn()
        val screen = screen()
        leave(screen)
        comeBack(screen)
        assertLocked()
        val queued = QueuedDispatcher()
        val model = UnlockViewModel(app.crypto, watcher, queued)
        model.onLocked(watcher.locks)
        queued.runAll()

        // The prompt succeeds, and the app leaves the screen before the file keys are in memory.
        model.onPromptResult(model.state.value.prompt!!, PromptOutcome.SUCCEEDED)
        leave(screen)
        queued.runAll()

        assertLocked()
        comeBack(screen)
        assertLocked()
        assertEquals("the lock screen is ready to ask again", LockScreen(), model.state.value)
        model.onLocked(watcher.locks)
        queued.runAll()
        model.onPromptResult(model.state.value.prompt!!, PromptOutcome.SUCCEEDED)
        queued.runAll()
        assertOpen()
    }

    @Test
    fun anUnlockThatFinishesAfterTheLockScreenWasToldOfTheNewerLockMakesItAskAgain() {
        turnOn()
        val screen = screen()
        leave(screen)
        comeBack(screen)
        val queued = QueuedDispatcher()
        val model = UnlockViewModel(app.crypto, watcher, queued)
        model.onLocked(watcher.locks)
        queued.runAll()

        model.onPromptResult(model.state.value.prompt!!, PromptOutcome.SUCCEEDED)
        leave(screen)
        comeBack(screen)
        // The lock screen is back before the file keys are in memory. Its prompt cannot show yet.
        model.onLocked(watcher.locks)
        val told = watcher.locks
        queued.runAll()

        assertLocked()
        assertTrue("a lock more, so the lock screen shows its prompt by itself", watcher.locks > told)
        model.onLocked(watcher.locks)
        queued.runAll()
        assertNotNull(model.state.value.prompt)
    }

    @Test
    fun anUnlockThatFinishesWhileTheAppIsAwayButNotLockedCounts() {
        turnOn()
        val screen = screen()
        leave(screen)
        comeBack(screen)
        watcher.lockAfter = LockAfter.FIVE_MINUTES
        val queued = QueuedDispatcher()
        val model = UnlockViewModel(app.crypto, watcher, queued)
        model.onLocked(watcher.locks)
        queued.runAll()

        model.onPromptResult(model.state.value.prompt!!, PromptOutcome.SUCCEEDED)
        leave(screen)
        queued.runAll()

        assertOpen()
        comeBack(screen)
        assertOpen()
    }

    @Test
    fun aPromptOfTheAppLockScreenThatFinishesAfterTheAppLockedDoesNotCountAndTheScreenAsksAgain() {
        turnOn()
        val screen = screen()
        val queued = QueuedDispatcher()
        val model = AppLockViewModel(app.crypto, watcher, queued)
        model.refresh()
        queued.runAll()
        model.onAsk()
        queued.runAll()

        // The prompt succeeds, and the app leaves the screen before the file keys are in memory.
        model.onPromptResult((model.state.value as AppLockAsking).prompt!!, PromptOutcome.SUCCEEDED)
        leave(screen)
        queued.runAll()

        assertLocked()
        assertEquals("nothing of the settings shows", AppLockAsking(), model.state.value)
        comeBack(screen)
        model.refresh()
        queued.runAll()
        assertEquals(AppLockAsking(), model.state.value)
        model.onAsk()
        queued.runAll()
        model.onPromptResult((model.state.value as AppLockAsking).prompt!!, PromptOutcome.SUCCEEDED)
        queued.runAll()
        assertOpen()
        assertTrue(model.state.value is AppLockSettingsScreen)
    }

    @Test
    fun afterALockOnlyAPromptOpensTheGateNotAReadOfTheKeys() {
        turnOn()
        leave(screen())
        assertLocked()

        // The file keys of a prompt that came too late are in memory for a moment, and a read of the keys sees them.
        app.crypto.appLock.beginUnlock().finish()
        watcher.refresh()

        assertEquals(AppGate.LOCKED, watcher.gate.value)
    }

    // What the windows hide.

    @Test
    fun theOptionBlocksScreenshotsInEveryScreenOfTheAppButLeavesTheWordScreensAlone() {
        val screen = screen().get()
        val words = Robolectric.buildActivity(EnterRecoveryKeyActivity::class.java).setup().get()
        assertFalse(screen.isSecure())

        watcher.blocksScreenshots = true
        assertTrue(screen.isSecure())
        assertTrue("a new screen too", screen().get().isSecure())

        watcher.blocksScreenshots = false
        assertFalse(screen.isSecure())
        assertTrue("the word screens always block screenshots", words.isSecure())
    }

    private fun ComponentActivity.isSecure() = window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0

    @Test
    fun whileTheAppIsLockedEveryScreenOfItHidesOtherAppsWindows() {
        app.allowHidingOtherAppsWindows(true)
        turnOn()
        val screen = screen()
        assertFalse("unlocked: the app's screens leave other apps alone", screen.get().hidesOtherAppsWindows())

        leave(screen)
        assertLocked()
        assertTrue(screen.get().hidesOtherAppsWindows())
        assertTrue("a screen that starts while locked too", screen().get().hidesOtherAppsWindows())

        app.crypto.appLock.beginUnlock().finish()
        watcher.unlocked(watcher.unlockMark())
        assertOpen()
        assertFalse(screen.get().hidesOtherAppsWindows())
    }

    @Test
    fun aLockOnTheWayBackHidesOtherAppsWindowsBeforeTheScreenStarts() {
        app.allowHidingOtherAppsWindows(true)
        turnOn()
        watcher.lockAfter = LockAfter.FIVE_MINUTES
        val screen = screen()
        leave(screen)
        assertFalse(screen.get().hidesOtherAppsWindows())
        var hidingWhenStarted: Boolean? = null
        app.registerActivityLifecycleCallbacks(
            object : EmptyLifecycleCallbacks() {
                // Called after the watcher's own, before onStart: Android has not drawn the screen again yet.
                override fun onActivityPreStarted(activity: Activity) {
                    hidingWhenStarted = activity.hidesOtherAppsWindows()
                }
            },
        )

        app.now += FIVE_MINUTES
        comeBack(screen)

        assertLocked()
        assertEquals("set before the screen starts again and is drawn", true, hidingWhenStarted)
    }

    @Test
    fun theScreensOfTheModuleHideOtherAppsWindowsAlsoWhileTheAppIsUnlocked() {
        app.allowHidingOtherAppsWindows(true)
        turnOn()
        val words = Robolectric.buildActivity(EnterRecoveryKeyActivity::class.java).setup().get()
        val settings = Robolectric.buildActivity(AppLockActivity::class.java).setup().get()

        assertOpen()
        assertTrue(words.hidesOtherAppsWindows())
        assertTrue(settings.hidesOtherAppsWindows())
    }

    @Test
    fun withoutThePermissionALockedAppStillShowsItsLockScreen() {
        app.allowHidingOtherAppsWindows(false)
        turnOn()
        val screen = screen()

        leave(screen)
        comeBack(screen)

        assertLocked()
        assertFalse(screen.get().hidesOtherAppsWindows())
    }

    /** Lifecycle callbacks that do nothing, so a test overrides only the one it needs. */
    private open class EmptyLifecycleCallbacks : Application.ActivityLifecycleCallbacks {
        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit

        override fun onActivityStarted(activity: Activity) = Unit

        override fun onActivityResumed(activity: Activity) = Unit

        override fun onActivityPaused(activity: Activity) = Unit

        override fun onActivityStopped(activity: Activity) = Unit

        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit

        override fun onActivityDestroyed(activity: Activity) = Unit
    }

    // Notifications.

    @Test
    fun notificationsHideTheirTextWhileTheFileKeyFileCannotBeRead() {
        turnOn()
        watcher.showsNotificationText = true
        assertFalse(watcher.hidesNotificationText())

        val file = File(app.filesDir, "shk-keys/file-key")
        file.writeBytes(file.readBytes().copyOf(4))

        assertTrue("the app lock may be on: the state is not certain", watcher.hidesNotificationText())
    }

    // A state that cannot be read.

    /** Cuts the `file-key` keyset file after its first four bytes: no Lock key can be named, so nobody knows whether the app lock is on. */
    private fun cutTheFileKeyFile() = cut(File(app.filesDir, "shk-keys/file-key"))

    /** The keys leave memory first. A running app would store them again over the damaged file. */
    private fun cutTheFileKeyFileOfAnAppThatIsNotRunning() {
        app.crypto.appLock.lock()
        cutTheFileKeyFile()
    }

    /** A watcher of an app that Android started again: nothing is read yet, and the file keys are not in memory. */
    private fun startedAgain(): AppLockWatcher {
        app.crypto.appLock.lock()
        return AppLockWatcher(app, app.crypto, onTextHidden = {}, elapsed = { app.now }, background = atOnce, main = atOnce)
    }

    /** Cuts the key file, starts the app again, and checks that it is locked until a prompt, which opens it. */
    private fun assertStartsLockedUntilAPrompt() {
        cutTheFileKeyFileOfAnAppThatIsNotRunning()
        assertEquals("the state reads as off", AppLockState.OFF, app.crypto.appLock.state())
        val fresh = startedAgain()

        fresh.refresh()

        assertEquals(AppGate.LOCKED, fresh.gate.value)
        assertTrue(fresh.unsureNow)
        fresh.refresh()
        assertEquals("a read of the keys does not open it", AppGate.LOCKED, fresh.gate.value)
        assertTrue(fresh.unlocked(fresh.unlockMark()))
        assertEquals("a prompt opens it", AppGate.OPEN, fresh.gate.value)
    }

    @Test
    fun anAppWhoseAppLockStateCannotBeReadStartsLockedAndOnlyAPromptOpensIt() {
        turnOn()
        assertStartsLockedUntilAPrompt()
    }

    @Test
    fun soDoesOneWhoseAppLockWasOffBecauseNobodyCanTellFromTheFile() {
        app.crypto.setup.storeDerivedKeys(app.crypto.setup.createRecoveryKey())
        assertStartsLockedUntilAPrompt()
    }

    /** Cuts the key file, starts the app again, and checks that the gate opens: the app lock cannot be on. */
    private fun assertStartsOpen() {
        cutTheFileKeyFileOfAnAppThatIsNotRunning()
        assertFalse("nobody can tell from the file", app.crypto.appLock.isStateCertain())
        val fresh = startedAgain()

        fresh.refresh()

        assertEquals(AppGate.OPEN, fresh.gate.value)
        assertFalse(fresh.unsureNow)
    }

    @Test
    fun aRecordFileThatCannotBeReadDoesNotLockAnAppWhoseAppLockCannotBeOn() {
        turnOn()
        app.keys.screenLock = false
        // The status of the keys refuses while the record file cannot be read. The screen lock is read without it.
        app.keys.keysetReadFails = { name -> name == "record" }
        assertStartsOpen()
    }

    @Test
    fun aKeyFileThatCannotBeReadOnAPhoneWithoutAScreenLockLeavesTheGateOpen() {
        turnOn()
        app.keys.screenLock = false
        // No prompt could open the gate, and without a screen lock the app lock is not on.
        assertStartsOpen()
    }

    @Test
    fun anAppWithoutARecoveryKeyStillStartsLockedUntilAPrompt() {
        app.crypto.files.wrap("0f1e2d3c-4b5a-4978-8695-a4b3c2d1e0ff", app.crypto.files.newFileKey())
        // Its `record` keyset may only be lost or unreadable, so the app lock may be on. The prompt still opens it.
        assertStartsLockedUntilAPrompt()
    }

    @Test
    fun aFileKeyFileThatGoesBadWhileAnAppWithoutARecoveryKeyRunsIsStoredAgainWhenItLeavesTheScreen() {
        app.crypto.files.wrap("0f1e2d3c-4b5a-4978-8695-a4b3c2d1e0ff", app.crypto.files.newFileKey())
        val screen = screen()
        cutTheFileKeyFile()

        leave(screen)
        comeBack(screen)

        assertTrue("the file is whole again", app.crypto.appLock.isStateCertain())
        assertEquals(AppGate.OPEN, watcher.gate.value)
    }

    @Test
    fun whileTheStateCannotBeReadTheAppLocksWhenItLeavesTheScreenWhateverTheTimer() {
        turnOn()
        watcher.lockAfter = LockAfter.ONE_HOUR
        val screen = screen()
        cutTheFileKeyFile()
        watcher.refresh()
        assertEquals("the app was unlocked, and stays so while it is on the screen", AppGate.OPEN, watcher.gate.value)

        leave(screen)

        assertEquals(AppGate.LOCKED, watcher.gate.value)
        comeBack(screen)
        assertEquals(AppGate.LOCKED, watcher.gate.value)
        assertTrue(watcher.unlocked(watcher.unlockMark()))
        assertEquals(AppGate.OPEN, watcher.gate.value)
    }

    @Test
    fun whileTheStateCannotBeReadAndroidKeepsNoPictureOfTheApp() {
        val screen = screen()
        assertTrue("with the app lock off, Android may keep a picture", watcher.allowsRecentsPicture())
        app.crypto.setup.storeDerivedKeys(app.crypto.setup.createRecoveryKey())

        cutTheFileKeyFile()
        leave(screen)
        comeBack(screen)

        assertFalse(watcher.allowsRecentsPicture())
        assertTrue(watcher.unlocked(watcher.unlockMark()))
        assertFalse("not even once unlocked", watcher.allowsRecentsPicture())
    }

    @Test
    fun aKeyFileThatCanNoLongerBeReadWhileTheAppShowsTellsAndroidToKeepNoPicture() {
        shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, RecentsScreen::class.java))
        app.crypto.setup.storeDerivedKeys(app.crypto.setup.createRecoveryKey())
        val screen = Robolectric.buildActivity(RecentsScreen::class.java).setup().get()
        assertEquals("with the app lock off, Android may keep a picture", true, screen.recentsPicture)

        cutTheFileKeyFile()
        watcher.refresh()

        assertEquals("a read alone shuts no gate", AppGate.OPEN, watcher.gate.value)
        assertEquals("the window that shows is told at once", false, screen.recentsPicture)
    }

    /** A screen that keeps what it was last told about Android's picture of it: Robolectric keeps no record of it. */
    internal class RecentsScreen : ComponentActivity() {
        var recentsPicture: Boolean? = null
            private set

        override fun setRecentsScreenshotEnabled(enabled: Boolean) {
            recentsPicture = enabled
            super.setRecentsScreenshotEnabled(enabled)
        }
    }

    @Test
    fun aKeyFileThatCanNoLongerBeReadHidesTheTextOfShownNotificationsOnce() {
        app.crypto.setup.storeDerivedKeys(app.crypto.setup.createRecoveryKey())
        watcher.refresh()
        val before = app.textHidden

        cutTheFileKeyFile()
        watcher.refresh()

        assertEquals("the notifications shown before lose their text", before + 1, app.textHidden)
        watcher.refresh()
        assertEquals("once", before + 1, app.textHidden)

        // So do those that an earlier run of the app showed.
        var hidden = 0
        val fresh = AppLockWatcher(app, app.crypto, onTextHidden = { hidden++ }, elapsed = { app.now }, background = atOnce, main = atOnce)
        fresh.refresh()
        assertEquals(1, hidden)
    }

    @Test
    fun aReadThatFailsHidesTheTextOfShownNotificationsOnce() {
        app.crypto.setup.storeDerivedKeys(app.crypto.setup.createRecoveryKey())
        watcher.refresh()
        val before = app.textHidden
        // Every use of the keys refuses while this provider is installed, as when Play services adds it.
        val provider = object : Provider("GmsCore_OpenSSL", 1.0, "a provider that the key code refuses") {}
        Security.addProvider(provider)
        try {
            assertTrue("new notifications hide their text", watcher.hidesNotificationText())
            watcher.refresh()
            assertEquals("the notifications shown before lose it too", before + 1, app.textHidden)
            watcher.refresh()
            assertEquals("once", before + 1, app.textHidden)
        } finally {
            Security.removeProvider(provider.name)
        }
        watcher.refresh()
        assertEquals("a read that works again hides nothing more", before + 1, app.textHidden)
    }

    @Test
    fun aReadOfTheKeyFileThatFailsInTheMiddleOfADecisionNeitherShowsTheTextNorSaysTheAppLockWentOff() {
        turnOn()
        leave(screen())
        assertLocked()
        watcher.showsNotificationText = false
        for (failing in 1..12) {
            // Only read number [failing] of the file-key file fails, as storage can for a moment.
            var reads = 0
            app.keys.keysetReadFails = { name -> name == "file-key" && ++reads == failing }
            assertTrue("read $failing", watcher.hidesNotificationText())
            reads = 0
            watcher.refresh()
            assertNull("read $failing", watcher.notice)
            assertEquals("read $failing", AppGate.LOCKED, watcher.gate.value)

            app.keys.keysetReadFails = null
            watcher.refresh()
        }
    }

    @Test
    fun aKeyFileThatCanNoLongerBeReadDoesNotSayThatTheAppLockWentOff() {
        turnOn()
        cutTheFileKeyFile()

        watcher.refresh()

        assertNull(watcher.notice)
        assertTrue(watcher.unsureNow)
    }

    @OptIn(ExperimentalFoundationApi::class)
    @Test
    fun startTurnsOffSmartSelectionForTheWholeApp() {
        ComposeFoundationFlags.isSmartSelectionEnabled = true

        AppLockWatcher(app, app.crypto, onTextHidden = {}, elapsed = { 0L }, background = { it.run() }, main = { it.run() }).start()

        assertFalse("no field hands its text to Android's text classifier", ComposeFoundationFlags.isSmartSelectionEnabled)
    }

    @Test
    fun notificationsHideTheirTextWhileTheAppLockIsOnUnlessTheUserAsks() {
        assertFalse(watcher.hidesNotificationText())
        turnOn()
        assertTrue(watcher.hidesNotificationText())

        watcher.showsNotificationText = true
        assertFalse(watcher.hidesNotificationText())
    }

    @Test
    fun theTextOfShownNotificationsIsHiddenWhenTheAppLockTurnsOnOrTheSwitchGoesOff() {
        watcher.showsNotificationText = false
        assertEquals("the app lock is off: nothing to hide", 0, app.textHidden)

        turnOn()
        assertEquals(1, app.textHidden)

        watcher.showsNotificationText = true
        assertEquals(1, app.textHidden)
        watcher.showsNotificationText = false
        assertEquals(2, app.textHidden)
    }

    // What the user is told.

    @Test
    fun aRemovedScreenLockWhileLockedResetsTheAppLockAndSaysSoOnce() {
        turnOn()
        leave(screen())
        assertLocked()

        app.keys.screenLock = false
        watcher.refresh()

        assertEquals(AppLockState.RESET, app.crypto.appLock.state())
        assertEquals(AppLockNotice.RESET, watcher.notice)
        assertEquals("the records are no longer behind the lock", AppGate.OPEN, watcher.gate.value)
        watcher.dismissNotice()
        watcher.refresh()
        assertNull(watcher.notice)
    }

    @Test
    fun aRemovedScreenLockWhileUnlockedTurnsTheAppLockOffAndSaysSo() {
        turnOn()

        app.keys.screenLock = false
        watcher.refresh()

        assertEquals(AppLockState.OFF, app.crypto.appLock.state())
        assertEquals(AppLockNotice.TURNED_OFF, watcher.notice)
    }

    @Test
    fun turningItOffYourselfSaysNothing() {
        turnOn()

        app.crypto.appLock.turnOff()
        watcher.turnedOff()

        assertNull(watcher.notice)
        assertEquals(AppGate.OPEN, watcher.gate.value)
    }

    @Test
    fun aQuietReadSaysNothing() {
        turnOn()

        app.keys.screenLock = false
        watcher.refresh(announce = false)

        assertNull(watcher.notice)
    }

    private companion object {
        const val FIVE_MINUTES = 5 * 60_000L
    }
}

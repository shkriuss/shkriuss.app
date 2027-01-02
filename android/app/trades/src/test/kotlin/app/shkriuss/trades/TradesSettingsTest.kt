package app.shkriuss.trades

import android.content.Intent
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import app.shkriuss.core.backup.R as BackupR
import app.shkriuss.core.design.R as DesignR
import app.shkriuss.core.security.AppLockActivity
import app.shkriuss.core.security.CreateRecoveryKeyActivity
import app.shkriuss.core.security.EnterRecoveryKeyActivity
import app.shkriuss.core.security.R as SecurityR
import app.shkriuss.core.security.SecurityActivity
import app.shkriuss.core.sync.R as SyncR
import app.shkriuss.core.sync.SyncAppAnswer
import app.shkriuss.core.sync.SyncAppState
import app.shkriuss.core.sync.SyncStop
import app.shkriuss.core.testing.giveTheAppARecoveryKey
import app.shkriuss.core.testing.openedForResult
import app.shkriuss.core.testing.tap
import app.shkriuss.core.testing.theOpenedScreenCloses
import app.shkriuss.core.testing.waitFor
import app.shkriuss.core.testing.waitForText
import app.shkriuss.core.testing.words
import app.shkriuss.feature.trades.R
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The order of the sections of Settings, Sync, Security and About, the
 * moment the recovery key is first needed for sync or the app lock, and
 * Licences (docs/apps/trades/spec.md, "Settings", "In Settings" and "The
 * recovery key", and docs/apps/water/spec.md, "Licences"), with the real
 * activity on a phone. The screens of `core/security` do not open in
 * a test: it reads which one Trades opened, and closes it. The section
 * Backup is in [TradesBackupScreensTest].
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = UnlockedTradesApp::class, qualifiers = PHONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TradesSettingsTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private lateinit var scenario: ActivityScenario<TradesActivity>

    @After
    fun closeTheScreen() {
        if (::scenario.isInitialized) scenario.close()
    }

    private fun openSettings(ready: String = words(R.string.trades_empty_title)) {
        use24HourClock()
        scenario = ActivityScenario.launch(TradesActivity::class.java)
        compose.waitForText(ready)
        compose.openSettings()
    }

    private fun assertRow(reads: String) = compose.onNode(hasContentDescription(reads) and hasClickAction()).assertExists()

    private fun assertNotShown(text: String) = compose.onAllNodes(hasText(text)).assertCountEquals(0)

    /** The screen of core/security that Trades opened for a result, and that has not closed yet. */
    private fun openedForAResult(): String? = scenario.openedForResult()?.component?.className

    /** Waits until Trades has opened a screen that gives no result, and gives its class. */
    private fun opened(): String? = openedIntent()?.component?.className

    private fun openedIntent(): Intent? {
        var opened: Intent? = null
        compose.waitUntil(30_000) {
            scenario.onActivity { opened = shadowOf(it).peekNextStartedActivity() }
            opened != null
        }
        scenario.onActivity { shadowOf(it).nextStartedActivity }
        return opened
    }

    /** The screen that Trades opened for a result closes. It gives none. */
    private fun theScreenCloses() {
        // Robolectric keeps the same start a second time, among those that give no result. It gives the latest of those
        // first, so this one must go before the way on can open the next screen.
        scenario.onActivity { shadowOf(it).nextStartedActivity }
        compose.theOpenedScreenCloses(scenario)
    }

    private fun pressBack() {
        scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    // Security.

    @Test
    fun theSectionsComeInTheOrderOfTheSpecAndTheRowsSayTheirState() {
        openSettings()

        val tops = listOf(
            R.string.trades_section_money,
            BackupR.string.backup_section,
            SyncR.string.appsync_section,
            SecurityR.string.sec_settings_section,
            R.string.trades_section_about,
        ).map { compose.onNode(hasText(words(it)) and isHeading()).fetchSemanticsNode().boundsInRoot.top }
        assertEquals(tops.sorted(), tops)
        assertRow("Recovery key, Set up")
        assertRow("App lock, Off")
    }

    @Test
    fun recoveryKeyOpensTheSecurityScreenAndAppLockItsScreen() {
        openSettings()

        compose.tap(SecurityR.string.sec_settings_recovery_key)
        assertEquals(SecurityActivity::class.java.name, opened())

        compose.tap(SecurityR.string.sec_settings_app_lock)
        assertEquals(AppLockActivity::class.java.name, opened())
    }

    @Test
    @Config(application = AppLockOnTradesApp::class)
    fun withTheAppLockOnItsRowSaysOn() {
        openSettings()

        assertRow("App lock, On")
    }

    @Test
    @Config(application = NewTradesApp::class)
    fun theAppLockWithNoRecoveryKeyAsksForItFirstAndThenGoesOn() {
        openSettings()
        assertRow("Recovery key, Not set up")

        compose.tap(SecurityR.string.sec_settings_app_lock)
        compose.waitForText(words(SecurityR.string.sec_first_need_app_lock_text))
        compose.tap(words(SecurityR.string.sec_first_need_create))
        assertEquals(CreateRecoveryKeyActivity::class.java.name, openedForAResult())
        giveTheAppARecoveryKey()
        theScreenCloses()

        assertEquals("Without another tap", AppLockActivity::class.java.name, opened())
    }

    @Test
    @Config(application = NewTradesApp::class)
    fun leavingTheScreenOfTheRecoveryKeyOrNotNowOpensNothing() {
        openSettings()

        compose.tap(SecurityR.string.sec_settings_app_lock)
        compose.waitForText(words(SecurityR.string.sec_first_need_set_up_title))
        compose.tap(words(SecurityR.string.sec_first_need_have_one))
        assertEquals(EnterRecoveryKeyActivity::class.java.name, openedForAResult())
        theScreenCloses()
        assertNotShown(words(SecurityR.string.sec_first_need_set_up_title))

        // Until the keys were read again, on a thread of their own, the row starts nothing: press until it answers.
        compose.waitUntil(30_000) {
            compose.tap(SecurityR.string.sec_settings_app_lock)
            compose.onAllNodes(hasText(words(SecurityR.string.sec_first_need_set_up_title))).fetchSemanticsNodes().isNotEmpty()
        }
        compose.tap(words(SecurityR.string.sec_first_need_not_now))
        assertNotShown(words(SecurityR.string.sec_first_need_set_up_title))
        assertNull(scenario.openedForResult())
        scenario.onActivity { assertNull(shadowOf(it).peekNextStartedActivity()) }
    }

    /** As on the way back from the screen that the row "Recovery key" opens. */
    @Test
    @Config(application = NewTradesApp::class)
    fun whenTradesComesBackTheRowsAreReadAgain() {
        openSettings()
        assertRow("Recovery key, Not set up")

        scenario.moveToState(Lifecycle.State.CREATED)
        giveTheAppARecoveryKey()
        scenario.moveToState(Lifecycle.State.RESUMED)

        compose.waitFor(hasContentDescription("Recovery key, Set up"))
    }

    @Test
    @Config(application = StoppedSetupTradesApp::class)
    fun afterASetupThatStoppedTheRowSaysSoAndTheAppLockOffersToFinishIt() {
        openSettings()
        assertRow("Recovery key, Setup not finished")

        compose.tap(SecurityR.string.sec_settings_app_lock)
        compose.waitForText(words(SecurityR.string.sec_first_need_finish_title))
        compose.tap(words(SecurityR.string.sec_first_need_open_security))
        assertEquals(SecurityActivity::class.java.name, openedForAResult())
    }

    /** Broken storage. The screen behind the row says what to do. */
    @Test
    fun whileTheRecoveryKeyCannotBeReadItsRowSaysSo() {
        keyFileCannotBeRead("record")
        openSettings()

        assertRow("Recovery key, Could not be read now")
        assertRow("App lock, Off")
        compose.tap(SecurityR.string.sec_settings_recovery_key)
        assertEquals(SecurityActivity::class.java.name, opened())
    }

    // Sync.

    @Test
    fun theSwitchTurnsSyncOnSaysWhatWaitsAndTurnsItOffAgain() {
        seed { newAapl() }
        val sync = testApp.test.syncApp
        sync.passes = true
        sync.answer = SyncAppAnswer.Answered(SyncAppState(true, 0, SyncStop.NONE, 0, filesWaitForUnmetered = false))
        openSettings(ready = "AAPL")

        compose.tap(SyncR.string.appsync_switch)
        compose.waitForText(words(SyncR.string.appsync_has_changes))
        assertEquals("turning on pokes", 1, sync.pokes.get())
        seed { newTrade("BTC", buy("0.5", "61250.75")) }
        compose.waitUntil(30_000) { sync.pokes.get() == 2 }

        // That a write then pokes nothing is checked without timing in DataAppSyncTest of core/sync-client.
        compose.tap(SyncR.string.appsync_switch)
        compose.waitUntil(30_000) { runBlocking { testApp.test.services.sync.now(withLine = false)?.isOn == false } }
    }

    @Test
    fun openSyncShowsOnlyWhileTheSyncAppPasses() {
        openSettings()
        assertNotShown(words(SyncR.string.appsync_open_sync))

        testApp.test.syncApp.passes = true
        scenario.moveToState(Lifecycle.State.CREATED)
        scenario.moveToState(Lifecycle.State.RESUMED)
        compose.tap(SyncR.string.appsync_open_sync)

        assertEquals(testApp.test.syncApp.opens.action, openedIntent()?.action)
    }

    @Test
    @Config(application = NewTradesApp::class)
    fun syncWithNoRecoveryKeyAsksForItFirstAndThenTurnsOn() {
        openSettings()

        compose.tap(SyncR.string.appsync_switch)
        compose.waitForText(words(SecurityR.string.sec_first_need_sync_text))
        compose.tap(words(SecurityR.string.sec_first_need_create))
        assertEquals(CreateRecoveryKeyActivity::class.java.name, openedForAResult())
        assertEquals("not before the key is there", false, runBlocking { testApp.test.services.sync.now(withLine = false)?.isOn })
        giveTheAppARecoveryKey()
        theScreenCloses()

        compose.waitUntil(30_000) { runBlocking { testApp.test.services.sync.now(withLine = false)?.isOn == true } }
        compose.waitForText(words(SyncR.string.appsync_install, "Trades"))
    }

    // Licences.

    @Test
    fun licencesListsEveryPartByNameAndATapShowsItsNoticeAndItsLicence() {
        val intro = words(DesignR.string.shk_licences_intro, "Trades")
        openSettings()
        compose.tap(DesignR.string.shk_licences)
        compose.waitForText(intro)
        listOf(
            "AndroidX libraries",
            "BIP-39 English word list",
            "Jetpack Compose and Material 3",
            "Kotlin standard library",
            "kotlinx.coroutines",
            "Protocol Buffers, inside Tink",
            "Tink for Java",
        ).forEach { compose.onNode(hasText(it) and hasClickAction()).assertExists() }

        compose.tap("BIP-39 English word list")
        compose.waitForText("Copyright (c) 2013-2016 Pavol Rusnak", substring = true)
        compose.onNode(hasText("MIT License")).assert(isHeading())
        compose.onNode(hasText("Permission is hereby granted, free of charge", substring = true)).assertExists()

        // Back closes the notice, then Licences, then goes to Trades.
        pressBack()
        compose.waitForText(intro)
        pressBack()
        compose.waitForText(words(R.string.trades_version))
        assertNotShown(intro)
        pressBack()
        compose.waitForText(words(R.string.trades_empty_title))
    }

    @Test
    fun aTurnOfThePhoneKeepsLicencesAndItsOpenNotice() {
        openSettings()
        compose.tap(DesignR.string.shk_licences)
        compose.tap("Tink for Java")
        compose.waitForText("Copyright 2017 Google Inc.", substring = true)
        scenario.recreate()

        compose.waitForText("Copyright 2017 Google Inc.", substring = true)
        pressBack()
        compose.waitForText(words(DesignR.string.shk_licences_intro, "Trades"))
    }

    @Test
    fun theNoticeOfAndroidXNamesTrades() {
        openSettings()
        compose.tap(DesignR.string.shk_licences)
        compose.tap("AndroidX libraries")

        compose.waitForText("In Trades: Activity", substring = true)
    }
}

/** A phone, close to the Pixel 9 Pro, as in the screenshots. */
private const val PHONE = "w411dp-h914dp-normal-long-notround-port-420dpi"

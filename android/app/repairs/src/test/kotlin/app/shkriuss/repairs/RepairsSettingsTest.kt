package app.shkriuss.repairs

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
import app.shkriuss.core.testing.giveTheAppARecoveryKey
import app.shkriuss.core.testing.openedForResult
import app.shkriuss.core.testing.tap
import app.shkriuss.core.testing.theOpenedScreenCloses
import app.shkriuss.core.testing.waitFor
import app.shkriuss.core.testing.waitForText
import app.shkriuss.core.testing.words
import app.shkriuss.feature.repairs.R
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The order of the sections of Settings, Security, the moment the recovery
 * key is first needed for the app lock, and Licences
 * (docs/apps/repairs/spec.md, "Settings", and Water's, "Settings screen",
 * "The recovery key when first needed" and "Licences"), with the real
 * activity on a phone. The screens of `core/security` do not open in a
 * test: it reads which one Repairs opened, and closes it. The section
 * Backup is in [RepairsBackupScreensTest].
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = UnlockedRepairsApp::class, qualifiers = PHONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RepairsSettingsTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private lateinit var scenario: ActivityScenario<RepairsActivity>

    @Before
    fun thePhone() {
        use24HourClock()
        allowNotifications()
    }

    @After
    fun closeTheScreen() {
        if (::scenario.isInitialized) scenario.close()
    }

    private fun openSettings() {
        scenario = ActivityScenario.launch(RepairsActivity::class.java)
        compose.waitForText(words(R.string.repairs_no_things))
        compose.openSettings()
    }

    private fun assertRow(reads: String) = compose.onNode(hasContentDescription(reads) and hasClickAction()).assertExists()

    private fun assertNotShown(text: String) = compose.onAllNodes(hasText(text)).assertCountEquals(0)

    /** The screen of core/security that Repairs opened for a result, and that has not closed yet. */
    private fun openedForAResult(): String? = scenario.openedForResult()?.component?.className

    /** Waits until Repairs has opened a screen that gives no result, and gives its class. */
    private fun opened(): String? {
        var opened: Intent? = null
        compose.waitUntil(WAIT_MILLIS) {
            scenario.onActivity { opened = shadowOf(it).peekNextStartedActivity() }
            opened != null
        }
        scenario.onActivity { shadowOf(it).nextStartedActivity }
        return opened?.component?.className
    }

    /** The screen that Repairs opened for a result closes. It gives none. */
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

        val tops = listOf(R.string.repairs_photos, BackupR.string.backup_section, SecurityR.string.sec_settings_section, R.string.repairs_section_about)
            .map { compose.onNode(hasText(words(it)) and isHeading()).fetchSemanticsNode().boundsInRoot.top }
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
    @Config(application = AppLockOnRepairsApp::class)
    fun withTheAppLockOnItsRowSaysOn() {
        openSettings()

        assertRow("App lock, On")
    }

    @Test
    @Config(application = NewRepairsApp::class)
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
    @Config(application = NewRepairsApp::class)
    fun leavingTheScreenOfTheRecoveryKeyOrNotNowOpensNothing() {
        openSettings()

        compose.tap(SecurityR.string.sec_settings_app_lock)
        compose.waitForText(words(SecurityR.string.sec_first_need_set_up_title))
        compose.tap(words(SecurityR.string.sec_first_need_have_one))
        assertEquals(EnterRecoveryKeyActivity::class.java.name, openedForAResult())
        theScreenCloses()
        assertNotShown(words(SecurityR.string.sec_first_need_set_up_title))

        // Until the keys were read again, on a thread of their own, the row starts nothing: press until it answers.
        compose.waitUntil(WAIT_MILLIS) {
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
    @Config(application = NewRepairsApp::class)
    fun whenRepairsComesBackTheRowsAreReadAgain() {
        openSettings()
        assertRow("Recovery key, Not set up")

        scenario.moveToState(Lifecycle.State.CREATED)
        giveTheAppARecoveryKey()
        scenario.moveToState(Lifecycle.State.RESUMED)

        compose.waitFor(hasContentDescription("Recovery key, Set up"))
    }

    @Test
    @Config(application = StoppedSetupRepairsApp::class)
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

    // Licences.

    @Test
    fun licencesListsEveryPartByNameAndATapShowsItsNoticeAndItsLicence() {
        val intro = words(DesignR.string.shk_licences_intro, "Repairs")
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

        // Back closes the notice, then Licences, then goes to Repairs.
        pressBack()
        compose.waitForText(intro)
        pressBack()
        compose.waitForText(words(R.string.repairs_version))
        assertNotShown(intro)
        pressBack()
        compose.waitForText(words(R.string.repairs_no_things))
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
        compose.waitForText(words(DesignR.string.shk_licences_intro, "Repairs"))
    }

    @Test
    fun theNoticeOfAndroidXNamesRepairs() {
        openSettings()
        compose.tap(DesignR.string.shk_licences)
        compose.tap("AndroidX libraries")

        compose.waitForText("In Repairs: Activity", substring = true)
    }
}

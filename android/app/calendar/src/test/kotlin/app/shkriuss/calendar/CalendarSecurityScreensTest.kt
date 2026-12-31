package app.shkriuss.calendar

import android.content.Intent
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import app.shkriuss.core.backup.R as BackupR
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
import app.shkriuss.feature.calendar.R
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
 * The order of the sections of Settings, the section Security, and the
 * moment the recovery key is first needed for the app lock
 * (docs/apps/calendar/spec.md, "Settings" and "The recovery key"), with the
 * real activity on a phone. The screens of `core/security` do not open in a
 * test: it reads which one Calendar opened, and closes it. The section
 * Backup is in [CalendarBackupScreensTest], the rest of Settings in
 * [SettingsScreensTest].
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = UnlockedCalendarApp::class, qualifiers = PHONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CalendarSecurityScreensTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private lateinit var scenario: ActivityScenario<CalendarActivity>

    @After
    fun closeTheScreen() {
        if (::scenario.isInitialized) scenario.close()
    }

    private fun openSettings() {
        use24HourClock()
        scenario = ActivityScenario.launch(CalendarActivity::class.java)
        compose.waitForText(words(R.string.calendar_nothing_on_this_day))
        compose.openSettings()
    }

    private fun assertRow(reads: String) = compose.onNode(hasContentDescription(reads) and hasClickAction()).assertExists()

    private fun assertNotShown(text: String) = compose.onAllNodes(hasText(text)).assertCountEquals(0)

    /** The screen of core/security that Calendar opened for a result, and that has not closed yet. */
    private fun openedForAResult(): String? = scenario.openedForResult()?.component?.className

    /** Waits until Calendar has opened a screen that gives no result, and gives its class. */
    private fun opened(): String? {
        var opened: Intent? = null
        compose.waitUntil(30_000) {
            scenario.onActivity { opened = shadowOf(it).peekNextStartedActivity() }
            opened != null
        }
        scenario.onActivity { shadowOf(it).nextStartedActivity }
        return opened?.component?.className
    }

    /** The screen that Calendar opened for a result closes. It gives none. */
    private fun theScreenCloses() {
        // Robolectric keeps the same start a second time, among those that give no result. It gives the latest of those
        // first, so this one must go before the way on can open the next screen.
        scenario.onActivity { shadowOf(it).nextStartedActivity }
        compose.theOpenedScreenCloses(scenario)
    }

    @Test
    fun theSectionsComeInTheOrderOfTheSpecAndTheRowsSayTheirState() {
        openSettings()

        val tops = listOf(R.string.calendar_section_calendars, BackupR.string.backup_section, SecurityR.string.sec_settings_section, R.string.calendar_section_about)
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
    @Config(application = AppLockOnCalendarApp::class)
    fun withTheAppLockOnItsRowSaysOn() {
        openSettings()

        assertRow("App lock, On")
    }

    @Test
    @Config(application = NewCalendarApp::class)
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
    @Config(application = NewCalendarApp::class)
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
    @Config(application = NewCalendarApp::class)
    fun whenCalendarComesBackTheRowsAreReadAgain() {
        openSettings()
        assertRow("Recovery key, Not set up")

        scenario.moveToState(Lifecycle.State.CREATED)
        giveTheAppARecoveryKey()
        scenario.moveToState(Lifecycle.State.RESUMED)

        compose.waitFor(hasContentDescription("Recovery key, Set up"))
    }

    @Test
    @Config(application = StoppedSetupCalendarApp::class)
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
}

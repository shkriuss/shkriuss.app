package app.shkriuss.sync

import android.os.Looper
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import app.shkriuss.core.crypto.AppName
import app.shkriuss.core.design.R as DesignR
import app.shkriuss.core.security.CourierApp
import app.shkriuss.core.security.KeyApp
import app.shkriuss.core.security.SigningApps
import app.shkriuss.core.security.SilentApp
import app.shkriuss.core.sync.ComparisonState
import app.shkriuss.core.sync.ListedStream
import app.shkriuss.core.sync.StreamWork
import app.shkriuss.core.sync.SendBlock
import app.shkriuss.core.sync.SyncCounts
import app.shkriuss.core.sync.SyncId
import app.shkriuss.core.sync.SyncStatus
import app.shkriuss.core.testing.ScreenshotConfig
import app.shkriuss.core.testing.hasError
import app.shkriuss.core.testing.waitFor
import app.shkriuss.core.testing.waitUntilDrawn
import app.shkriuss.core.testing.words
import app.shkriuss.feature.sync.CourierAnswer
import app.shkriuss.feature.sync.DayWait
import app.shkriuss.feature.sync.R
import app.shkriuss.feature.sync.Stage
import app.shkriuss.feature.sync.Stop
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureScreenRoboImage
import java.time.Duration
import kotlin.concurrent.thread
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Screenshots of Sync's screens, steps and dialogs, in the four standard
 * configurations: phone light at font scale 1.0, phone dark at 2.0,
 * tablet light at 2.0 and tablet dark at 1.0. Each starts the real
 * activity on a state written as the phone would have it, on Monday 16
 * November 2026 at 15:00 in Tbilisi, with the 24-hour clock of the spec's
 * examples. A dialog is captured with the screen dimmed behind it; a
 * screen that scrolls is captured to its end, in parts.
 *
 * A run shows on Apps only while it goes: the test of a row that moves
 * files starts one and holds it at its files request. The other lines of
 * a row are tested in feature/sync.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(application = TestSyncApp::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SyncScreenshotTest(private val config: ScreenshotConfig) {
    private val compose = createEmptyComposeRule()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(config.rule()).around(compose)

    private var scenario: ActivityScenario<SyncActivity>? = null

    private val test get() = testApp.test

    @After
    fun closeTheScreen() {
        test.server.release()
        scenario?.close()
    }

    private fun start() {
        use24HourClock()
        test.startChecksDone()
        scenario = ActivityScenario.launch(SyncActivity::class.java)
        compose.waitForIdle()
    }

    @OptIn(ExperimentalRoborazziApi::class)
    private fun captureWindows(name: String) {
        compose.waitUntilDrawn()
        captureScreenRoboImage("src/test/screenshots/${name}_${config.name}.png")
    }

    // The join steps.

    @Test
    fun step1WithASetupCodeToDelete() {
        test.startChecksDone()
        test.store.update { it.copy(deleteSetupCode = listOf("https://old.example.workers.dev")) }
        start()
        compose.waitForText(R.string.sync_join_a_server)
        compose.captureWholeScreen("JoinStart", config)
    }

    /** Step 2 after **Next**, with the line for a clock that is off. */
    @Test
    fun step2WithAClockThatIsOff() {
        test.server.clockOffset = 7 * 60_000L
        start()
        compose.tap(R.string.sync_join_a_server)
        compose.type("sync.example.workers.dev")
        compose.tap(R.string.sync_next)
        compose.waitFor(hasError(words(R.string.sync_clock_off_join, "7 minutes")))
        compose.captureWholeScreen("JoinAddress", config)
    }

    /** Step 2 after **Next**, with the line for a certificate that Android refuses for its dates, as with a clock that is far off. */
    @Test
    fun step2WithACertificateRefusedForItsDates() {
        test.server.certificateDates = true
        start()
        compose.tap(R.string.sync_join_a_server)
        compose.type("sync.example.workers.dev")
        compose.tap(R.string.sync_next)
        compose.waitFor(hasError(words(R.string.sync_certificate_dates_join)))
        compose.captureWholeScreen("JoinAddressCertificateDates", config)
    }

    private fun toStep3() {
        start()
        compose.tap(R.string.sync_join_a_server)
        compose.type("sync.example.workers.dev")
        compose.tap(R.string.sync_next)
        compose.waitForText(R.string.sync_setup_code_row)
    }

    @Test
    fun step3() {
        toStep3()
        compose.captureWholeScreen("JoinHow", config)
    }

    /** Step 3 after Android ended Sync at step 5: it asks `info` again, and the server cannot be reached. */
    @Test
    fun step3AfterARestartWhenTheServerCannotBeReached() {
        test.startChecksDone()
        test.store.update {
            it.copy(
                stage = Stage.JOINING,
                address = test.server.address,
                serverId = test.server.serverId,
                joinedAt = test.clock.nowMillis,
                codeKind = app.shkriuss.feature.sync.CodeKind.SETUP_CODE,
                setupCode = "GC6S879PRXCTSHURB8LCY6UJLD",
            )
        }
        start()
        compose.waitForText(R.string.sync_setup_code_save)
        test.server.unreachable = true
        androidx.test.espresso.Espresso.pressBack()
        compose.waitForText(R.string.sync_try_again)
        compose.captureWholeScreen("JoinHowCouldNotReach", config)
    }

    @Test
    fun step3OfAServerWithNoDevices() {
        test.server.serverState = 0
        toStep3()
        compose.waitForText(R.string.sync_no_devices_yet)
        compose.captureWholeScreen("JoinHowNoDevices", config)
    }

    @Test
    fun step4WithACodeThatIsNotOne() {
        toStep3()
        compose.tap(R.string.sync_code_from_device)
        compose.type("ABC")
        compose.tap(R.string.sync_next)
        compose.waitFor(hasError(words(R.string.sync_enter_the_code)))
        compose.captureWholeScreen("JoinDeviceCode", config)
    }

    private fun toStep5() {
        toStep3()
        // The code of the screenshots: a new one is made at random, and the step shows a stored one again.
        test.store.update { it.copy(setupCode = "GC6S879PRXCTSHURB8LCY6UJLD") }
        compose.tap(R.string.sync_setup_code_row)
        compose.waitForText(R.string.sync_setup_code_save)
    }

    @Test
    fun step5() {
        toStep5()
        compose.captureWholeScreen("JoinSetupCode", config)
    }

    /** Step 5 after `enrol` answered that the setup code is wrong: both lines under the code. */
    @Test
    fun step5AfterAWrongSetupCode() {
        test.parts.answer = { request -> app.shkriuss.core.security.SignDeviceAnswer.Signed(test.sign(request)) }
        test.server.refusals["/v1/enrol"] = 0x09
        toStep5()
        compose.tap(R.string.sync_continue)
        compose.tap(R.string.sync_continue_in, "Water")
        compose.waitForText(R.string.sync_check_setup_code)
        compose.captureWholeScreen("JoinSetupCodeWrong", config)
    }

    /** Step 5 while eight setup codes of other servers wait to be deleted: no new code is made. */
    @Test
    fun step5WithEightSetupCodesWaiting() {
        test.startChecksDone()
        test.store.update { it.copy(deleteSetupCode = (1..8).map { number -> "https://old$number.example.workers.dev" }) }
        toStep3()
        compose.tap(R.string.sync_setup_code_row)
        compose.waitForText(R.string.sync_too_many_setup_codes)
        compose.captureWholeScreen("JoinSetupCodeTooMany", config)
    }

    @Test
    fun step6WithAKeeperAndAnAppThatDidNotAnswer() {
        test.parts.apps = SigningApps(
            listOf(KeyApp("app.shkriuss.water", "Water", "b19d376f", keeps = true)),
            listOf(SilentApp("app.shkriuss.notes", "Notes")),
        )
        toStep5()
        compose.tap(R.string.sync_continue)
        compose.waitForText(R.string.sync_continue_in, "Water")
        compose.captureWholeScreen("JoinAllow", config)
    }

    @Test
    fun step6WithNoKeeper() {
        test.parts.apps = SigningApps(listOf(KeyApp("app.shkriuss.water", "Water", "b19d376f", keeps = false)), emptyList())
        toStep5()
        compose.tap(R.string.sync_continue)
        compose.waitForText(R.string.sync_enter_words_in, "Water")
        compose.captureWholeScreen("JoinAllowNoKeeper", config)
    }

    @Test
    fun step6WithNoAppThatHasKeys() {
        test.parts.apps = SigningApps(emptyList(), emptyList())
        toStep5()
        compose.tap(R.string.sync_continue)
        compose.waitForText(R.string.sync_no_app_with_keys)
        compose.captureWholeScreen("JoinAllowNoApp", config)
    }

    /** Step 7 while `enrol` is on its way. */
    @Test
    fun step7WhileItJoins() {
        test.parts.answer = { request -> app.shkriuss.core.security.SignDeviceAnswer.Signed(test.sign(request)) }
        toStep5()
        compose.tap(R.string.sync_continue)
        test.server.holdNext("/v1/enrol")
        compose.tap(R.string.sync_continue_in, "Water")
        compose.waitForText(R.string.sync_joining_the_server)
        compose.captureWholeScreen("JoinJoiningBusy", config)
    }

    @Test
    fun step7WhenTheServerCannotBeReached() {
        test.parts.answer = { request -> app.shkriuss.core.security.SignDeviceAnswer.Signed(test.sign(request)) }
        toStep5()
        compose.tap(R.string.sync_continue)
        test.server.unreachable = true
        compose.tap(R.string.sync_continue_in, "Water")
        compose.waitForText(R.string.sync_could_not_reach)
        compose.captureWholeScreen("JoinJoining", config)
    }

    /** Step 7 with the line of step 2 for a certificate that Android refuses for its dates, and **Try again**. */
    @Test
    fun step7WithACertificateRefusedForItsDates() {
        test.parts.answer = { request -> app.shkriuss.core.security.SignDeviceAnswer.Signed(test.sign(request)) }
        toStep5()
        compose.tap(R.string.sync_continue)
        test.server.certificateDates = true
        compose.tap(R.string.sync_continue_in, "Water")
        compose.waitForText(R.string.sync_certificate_dates_join)
        compose.captureWholeScreen("JoinJoiningCertificateDates", config)
    }

    /** Step 7 after `enrol` was answered `04` twice: "Try again later.", with no button. */
    @Test
    fun step7WhenTheServerRefused() {
        test.parts.answer = { request -> app.shkriuss.core.security.SignDeviceAnswer.Signed(test.sign(request)) }
        test.server.refusals["/v1/enrol"] = 0x04
        toStep5()
        compose.tap(R.string.sync_continue)
        compose.tap(R.string.sync_continue_in, "Water")
        compose.waitForText(R.string.sync_server_refused)
        compose.captureWholeScreen("JoinJoiningRefused", config)
    }

    @Test
    fun step8() {
        test.parts.answer = { request -> app.shkriuss.core.security.SignDeviceAnswer.Signed(test.sign(request)) }
        toStep5()
        compose.tap(R.string.sync_continue)
        compose.tap(R.string.sync_continue_in, "Water")
        compose.waitForText(R.string.sync_joined_delete_setup_code)
        compose.captureWholeScreen("JoinDeleteSetupCode", config)
    }

    // Apps.

    private fun app(name: String) = CourierApp("app.shkriuss.$name", name.replaceFirstChar { it.uppercase() }, AppName.of(name))

    private fun status(
        on: Boolean = true,
        changes: Boolean = false,
        comparison: ComparisonState = ComparisonState.NONE,
        block: SendBlock = SendBlock.NONE,
        counts: SyncCounts = SyncCounts(0, 0, 0, 0, 0, 0, 0),
        epoch: SyncId? = null,
    ) = CourierAnswer.Done(SyncStatus(1, 1, on, true, epoch, 0, 0, null, comparison, changes, false, false, false, block, counts))

    /** Five data apps, each with another line. */
    private fun fiveApps() {
        test.couriers.answers[app("water")] = status()
        test.couriers.answers[app("notes")] = status(changes = true, counts = SyncCounts(12, 0, 0, 0, 2, 1, 1))
        test.couriers.answers[app("tasks")] = status(on = false)
        test.couriers.answers[app("reminders")] = CourierAnswer.NoAnswer
        test.couriers.answers[app("budget")] = status(block = SendBlock.ENTER_THE_NEW_RECOVERY_KEY)
        test.store.update { it.withApp("water") { app -> app.copy(on = true, goodAt = tbilisi("2026-11-16T14:05")) } }
    }

    /**
     * Waits until each of the [fiveApps] answered. Apps asks them one at a time, in that order, on another thread,
     * and a row has no line until its app answered. So Budget's line, the last, means every row has its line.
     */
    private fun waitForTheFiveAnswers() {
        compose.waitForText(R.string.sync_enter_new_key, "Budget")
    }

    @Test
    fun apps() {
        test.joined()
        fiveApps()
        test.store.update { it.copy(deleteSetupCode = listOf(test.server.address)) }
        start()
        waitForTheFiveAnswers()
        compose.captureWholeScreen("Apps", config)
    }

    /** A run left Water out, because the server could not handle one item of it. The next apps synced. */
    @Test
    fun appsWhenTheServerCannotHandleOneItem() {
        test.joined()
        fiveApps()
        test.couriers.answers[app("water")] = status(changes = true)
        test.store.update { state ->
            state.copy(syncedAt = tbilisi("2026-11-16T14:05")).withApp("water") { it.copy(work = true, failed = 1, goodAt = tbilisi("2026-11-15T14:05")) }
        }
        start()
        compose.waitForText(R.string.sync_item_failed, "Water")
        waitForTheFiveAnswers()
        compose.captureWholeScreen("AppsItemFailed", config)
    }

    @Test
    fun appsWithAProblemAndNoDataApp() {
        test.joined()
        test.store.update { it.copy(stage = Stage.STOPPED, stop = Stop.REMOVED) }
        start()
        compose.waitForText(R.string.sync_problem_removed)
        compose.waitForText(R.string.sync_no_data_app)
        compose.captureWholeScreen("AppsProblem", config)
    }

    @Test
    fun appsWhenTheServerCannotBeReached() {
        test.joined()
        test.store.update { it.copy(failedRuns = 3, retryAt = THE_TIME + 3_600_000) }
        fiveApps()
        start()
        compose.waitForText(R.string.sync_problem_cannot_reach_since, "14:05")
        waitForTheFiveAnswers()
        compose.captureWholeScreen("AppsCannotReach", config)
    }

    /** The same after runs that ended because Android refused the server's certificate for its dates: the line names the phone's clock. */
    @Test
    fun appsWhenTheCertificateIsRefusedForItsDates() {
        test.joined()
        test.store.update { it.copy(failedRuns = 3, retryAt = THE_TIME + 3_600_000, certificateDates = true) }
        fiveApps()
        start()
        compose.waitForText(R.string.sync_problem_certificate_dates)
        waitForTheFiveAnswers()
        compose.captureWholeScreen("AppsCertificateDates", config)
    }

    /** Apps while a run fetches Water's files: "Syncing", and Water's row with how far it got and its bar. */
    @Test
    fun appsWhileARunFetchesFiles() {
        test.joined()
        fiveApps()
        test.couriers.answers[app("water")] = status(epoch = test.server.epoch)
        test.couriers.streams[app("water")] = listOf(
            ListedStream(StreamWork.FETCH, "0b0b0b0b-0b0b-4b0b-8b0b-0b0b0b0b0b0b", ByteArray(32) { 7 }, 3_400_000, 1_200_000, 0),
        )
        start()
        waitForTheFiveAnswers()
        test.server.holdNext("/v1/files/fetch")
        thread(isDaemon = true) { runBlocking { test.services.run.run(asked = true) } }
        compose.waitForText(R.string.sync_syncing)
        compose.waitForText("Fetching files:", substring = true)
        compose.captureWholeScreen("AppsFiles", config)
    }

    /** The day's limit of requests is used: the line says when Sync goes on, with no button. */
    @Test
    fun appsWhenTheDaysLimitIsUsed() {
        test.joined()
        test.store.update { it.copy(dayWait = DayWait.EVERYTHING, dayWaitUntil = test.dayOf("2026-11-17")) }
        fiveApps()
        start()
        compose.waitForText(R.string.sync_problem_day_limit, "04:00")
        waitForTheFiveAnswers()
        compose.captureWholeScreen("AppsDayLimit", config)
    }

    /** The server was put back: the line, and **Devices** to check the list. */
    @Test
    fun appsAfterAPutBack() {
        test.joined()
        test.store.update { it.copy(putBack = true) }
        fiveApps()
        start()
        compose.waitForText(R.string.sync_problem_put_back)
        waitForTheFiveAnswers()
        compose.captureWholeScreen("AppsPutBack", config)
    }

    @Test
    fun theDialogOfAnApp() {
        test.joined()
        fiveApps()
        start()
        waitForTheFiveAnswers()
        compose.tap("Water")
        compose.waitForText(R.string.sync_compare_everything)
        captureWindows("AppDialog")
    }

    @Test
    fun theQuestionBeforeCompareEverything() {
        test.joined()
        fiveApps()
        start()
        waitForTheFiveAnswers()
        compose.tap("Water")
        compose.tap(R.string.sync_compare_everything)
        compose.waitForText(R.string.sync_compare_question, "Water")
        captureWindows("CompareQuestion")
    }

    // Devices.

    private fun toDevices() {
        val state = test.joined()
        test.server.devices += ListedOnServer(SyncId(ByteArray(16) { 9 }), ByteArray(65), tbilisi("2026-10-02T12:00"), test.dayOf("2026-11-14"), ByteArray(60))
        check(state.stage == Stage.JOINED)
        start()
        compose.tap(R.string.sync_devices)
        compose.waitForText("Pixel 9 Pro")
    }

    @Test
    fun devices() {
        toDevices()
        compose.waitForText(R.string.sync_unreadable_name)
        compose.captureWholeScreen("Devices", config)
    }

    @Test
    fun devicesWhileTheListIsRead() {
        test.joined()
        start()
        test.server.holdNext("/v1/devices")
        compose.tap(R.string.sync_devices)
        compose.waitForText(R.string.sync_reading_devices)
        compose.captureWholeScreen("DevicesLoading", config)
    }

    @Test
    fun devicesWhenTheListCouldNotBeRead() {
        test.joined()
        start()
        test.server.unreachable = true
        compose.tap(R.string.sync_devices)
        compose.waitForText(R.string.sync_could_not_read_devices)
        compose.captureWholeScreen("DevicesFailed", config)
    }

    /** A list read earlier stays when the next read fails, with the line above it. */
    @Test
    fun devicesWhenTheListCouldNotBeReadAgain() {
        toDevices()
        compose.waitForText(R.string.sync_unreadable_name)
        test.server.unreachable = true
        // A minute later, Devices comes to the front again and reads the list.
        test.clock.advanceBy(61_000)
        scenario!!.moveToState(androidx.lifecycle.Lifecycle.State.CREATED)
        scenario!!.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
        compose.waitForText(R.string.sync_could_not_read_devices)
        compose.captureWholeScreen("DevicesKept", config)
    }

    /**
     * In a window too short for the error state at font scale 2.0, **Try
     * again** can be scrolled to, and it ends clear of **Add a device**.
     * No screenshot: it checks where the button can be.
     */
    @Test
    fun tryAgainOnDevicesCanBeReachedAndIsClearOfTheButton() {
        RuntimeEnvironment.setQualifiers("+h320dp")
        test.joined()
        start()
        test.server.unreachable = true
        compose.tap(R.string.sync_devices)
        compose.waitForText(R.string.sync_could_not_read_devices)

        val tryAgain = compose.onNode(hasText(words(R.string.sync_try_again)) and hasClickAction())
        tryAgain.performScrollTo().assertIsDisplayed()

        val addDevice = compose.onNode(hasContentDescription(words(R.string.sync_add_a_device)) and hasClickAction()).fetchSemanticsNode().boundsInRoot
        val shown = tryAgain.fetchSemanticsNode().boundsInRoot
        assertFalse("Try again, $shown, is under Add a device, $addDevice", shown.overlaps(addDevice))
    }

    /**
     * In a window too short for the loading state at font scale 2.0, the
     * words of Devices while the list is read can be reached, and they end
     * clear of **Add a device** and above the end of the screen's content,
     * where the button ends. No screenshot: it checks where the words can be.
     */
    @Test
    fun readingTheDevicesCanBeReachedAndIsClearOfTheButton() {
        RuntimeEnvironment.setQualifiers("+h320dp")
        test.joined()
        start()
        // The list never answers.
        test.server.holdNext("/v1/devices")
        compose.tap(R.string.sync_devices)
        compose.waitForText(R.string.sync_reading_devices)

        val reading = compose.onNode(hasText(words(R.string.sync_reading_devices)), useUnmergedTree = true)
        reading.scrollToWhereItScrolls().assertIsDisplayed()

        val addDevice = compose.onNode(hasContentDescription(words(R.string.sync_add_a_device)) and hasClickAction()).fetchSemanticsNode().boundsInRoot
        val shown = reading.fetchSemanticsNode().boundsInRoot
        assertFalse("The words, $shown, are under Add a device, $addDevice", shown.overlaps(addDevice))
        assertTrue("The words, $shown, run below the screen's content, which ends where Add a device does, $addDevice", shown.bottom <= addDevice.bottom)
    }

    /**
     * Scrolls to the node, as a person would, when a part around it
     * scrolls. A state scrolls only while it is taller than its space, so
     * where it fits, the node stays where it is.
     */
    private fun SemanticsNodeInteraction.scrollToWhereItScrolls(): SemanticsNodeInteraction = apply {
        val around = generateSequence(fetchSemanticsNode().parent) { it.parent }
        if (around.any { SemanticsActions.ScrollBy in it.config }) performScrollTo()
    }

    @Test
    fun theDialogOfThisPhone() {
        toDevices()
        compose.tap("Pixel 9 Pro")
        compose.waitForText(R.string.sync_leave_the_server)
        captureWindows("DeviceThisPhone")
    }

    @Test
    fun theQuestionBeforeRemove() {
        toDevices()
        compose.tap(R.string.sync_unreadable_name)
        compose.tap(R.string.sync_remove)
        compose.waitForText(R.string.sync_remove_text)
        captureWindows("RemoveQuestion")
    }

    @Test
    fun aDeviceCode() {
        toDevices()
        compose.tapDescribed(words(R.string.sync_add_a_device))
        compose.tap(R.string.sync_show_the_code)
        compose.waitForText(R.string.sync_code_text, "15:10")
        captureWindows("DeviceCode")
    }

    /** A run found this phone stopped while Devices showed its list: a row's dialog offers only **Close**. */
    @Test
    fun theDialogOfADeviceOnceSyncStopped() {
        toDevices()
        test.store.update { it.copy(stage = Stage.STOPPED, stop = Stop.REMOVED) }
        compose.waitForIdle()
        compose.tap("Pixel 9 Pro")
        compose.waitForText(R.string.sync_close)
        captureWindows("DeviceStopped")
    }

    @Test
    fun theDialogOfAnotherDevice() {
        toDevices()
        compose.tap(R.string.sync_unreadable_name)
        compose.waitForText(R.string.sync_remove)
        captureWindows("DeviceOther")
    }

    @Test
    fun rename() {
        toDevices()
        compose.tap("Pixel 9 Pro")
        compose.tap(R.string.sync_rename)
        compose.waitForText(R.string.sync_name)
        captureWindows("Rename")
    }

    /** Rename after **Save** with no name: "Enter a name." under the field. */
    @Test
    fun renameWithALine() {
        toDevices()
        compose.tap("Pixel 9 Pro")
        compose.tap(R.string.sync_rename)
        compose.type("")
        compose.tap(R.string.sync_save)
        compose.waitFor(hasError(words(R.string.sync_enter_a_name)))
        captureWindows("RenameLine")
    }

    /** Rename after **Save** with a name of 41 characters. */
    @Test
    fun renameWithANameTooLong() {
        toDevices()
        compose.tap("Pixel 9 Pro")
        compose.tap(R.string.sync_rename)
        compose.type("Pixel 9 Pro of the kitchen, by the window")
        compose.tap(R.string.sync_save)
        compose.waitFor(hasError(words(R.string.sync_name_too_long)))
        captureWindows("RenameTooLong")
    }

    /** "Add a device" while the code is asked for. */
    @Test
    fun theCodeWhileItIsAskedFor() {
        toDevices()
        compose.tapDescribed(words(R.string.sync_add_a_device))
        test.server.holdNext("/v1/enrol-code")
        compose.tap(R.string.sync_show_the_code)
        compose.waitForText(R.string.sync_asking_the_server)
        captureWindows("DeviceCodeAsking")
    }

    @Test
    fun theQuestionBeforeLeave() {
        toDevices()
        compose.tap("Pixel 9 Pro")
        compose.tap(R.string.sync_leave_the_server)
        compose.waitForText(R.string.sync_leave_text)
        captureWindows("LeaveQuestion")
    }

    @Test
    fun theQuestionBeforeACode() {
        toDevices()
        compose.tapDescribed(words(R.string.sync_add_a_device))
        compose.waitForText(R.string.sync_add_text)
        captureWindows("AddQuestion")
    }

    @Test
    fun aCodeThatEnded() {
        toDevices()
        compose.tapDescribed(words(R.string.sync_add_a_device))
        compose.tap(R.string.sync_show_the_code)
        compose.waitForText(R.string.sync_code_text, "15:10")
        // Ten minutes later.
        test.clock.advanceBy(10 * 60_000)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMinutes(11))
        compose.waitForText(R.string.sync_code_ended)
        captureWindows("CodeEnded")
    }

    @Test
    fun aCodeThatCouldNotBeGot() {
        toDevices()
        compose.tapDescribed(words(R.string.sync_add_a_device))
        test.server.unreachable = true
        compose.tap(R.string.sync_show_the_code)
        compose.waitForText(R.string.sync_could_not_get_code)
        captureWindows("CodeFailed")
    }

    @Test
    fun leaveAnyway() {
        toDevices()
        compose.tap("Pixel 9 Pro")
        compose.tap(R.string.sync_leave_the_server)
        test.server.unreachable = true
        compose.tap(R.string.sync_leave)
        compose.waitForText(R.string.sync_leave_anyway_text)
        captureWindows("LeaveAnyway")
    }

    /** Leave anyway after a Remove of another device that got no answer either. */
    @Test
    fun leaveAnywayWithARemovalThatWaits() {
        toDevices()
        test.server.unreachable = true
        compose.tap(R.string.sync_unreadable_name)
        compose.tap(R.string.sync_remove)
        compose.tap(R.string.sync_remove)
        compose.waitForIdle()
        compose.tap("Pixel 9 Pro")
        compose.tap(R.string.sync_leave_the_server)
        compose.tap(R.string.sync_leave)
        compose.waitForText(R.string.sync_leave_anyway_text_removals)
        captureWindows("LeaveAnywayRemovals")
    }

    // Settings.

    private fun toSettings() {
        test.joined()
        start()
        compose.tap(R.string.sync_settings)
        compose.waitForText(R.string.sync_close_the_server)
    }

    @Test
    fun settings() {
        toSettings()
        compose.captureWholeScreen("Settings", config)
    }

    /** A close got no answer: its line under **Close the server**, with **Cancel**. */
    @Test
    fun settingsWhileACloseWaitsForTheServer() {
        test.joined()
        test.store.update { it.copy(closing = true) }
        start()
        compose.tap(R.string.sync_settings)
        compose.waitForText(R.string.sync_close_waits)
        compose.captureWholeScreen("SettingsCloseWaits", config)
    }

    @Test
    fun theQuestionBeforeCloseTheServer() {
        toSettings()
        compose.tap(R.string.sync_close_the_server)
        compose.waitForText(R.string.sync_close_text)
        captureWindows("CloseQuestion")
    }

    @Test
    fun theDialogOfAClose() {
        test.joined()
        test.store.update { it.copy(stage = Stage.STOPPED, stop = Stop.CLOSED, closing = true) }
        start()
        compose.waitForText(R.string.sync_closed_text)
        // The dialog shows from the stored state at once. Apps behind it draws its line only once Sync has found the data apps.
        compose.waitForText(R.string.sync_no_data_app)
        captureWindows("Closed")
    }

    @Test
    fun licences() {
        toSettings()
        compose.tap(DesignR.string.shk_licences)
        compose.waitFor(hasText(words(DesignR.string.shk_licences_intro, "Sync")))
        compose.captureWholeScreen("Licences", config)
    }

    /** The shortest licence, so that the whole notice fits in a few images. */
    @Test
    fun theNoticeOfOnePartOfLicences() {
        toSettings()
        compose.tap(DesignR.string.shk_licences)
        compose.tap(R.string.sync_part_bip39)
        compose.waitForText("Copyright (c) 2013-2016 Pavol Rusnak", substring = true)
        compose.captureWholeScreen("LicenceNotice", config)
    }

    /** The four configurations. */
    companion object {
        /** One test run per configuration. */
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun configs(): List<ScreenshotConfig> = ScreenshotConfig.all()
    }
}

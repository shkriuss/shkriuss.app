package app.shkriuss.sync

import android.app.Activity
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.os.Looper
import android.view.View
import android.view.WindowManager
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.isNotEnabled
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso
import app.shkriuss.core.crypto.AppName
import app.shkriuss.core.crypto.DeviceJoinRequest
import app.shkriuss.core.security.CourierApp
import app.shkriuss.core.security.SignDeviceAnswer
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
import app.shkriuss.core.testing.tapAsTalkBack
import app.shkriuss.core.testing.waitFor
import app.shkriuss.core.testing.words
import app.shkriuss.feature.sync.CourierAnswer
import app.shkriuss.feature.sync.R
import app.shkriuss.feature.sync.Stage
import app.shkriuss.feature.sync.Stop
import app.shkriuss.feature.sync.ui.SetupCodeClip
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import java.time.Duration
import java.util.concurrent.CountDownLatch
import kotlin.concurrent.thread
import kotlinx.coroutines.runBlocking
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowViewRootImpl
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import app.shkriuss.feature.sync.CodeKind
import app.shkriuss.feature.sync.DayWait
import androidx.compose.ui.semantics.getOrNull

/**
 * Sync's screens as the user meets them (docs/apps/sync/spec.md,
 * "Screens"): the join steps until the phone has joined, the three
 * destinations after, the code screens that block screenshots, the
 * buttons that ignore a tap through another app's window, Back, and **Join
 * again**.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = TestSyncApp::class)
class SyncScreensTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private var scenario: ActivityScenario<SyncActivity>? = null

    private val test get() = testApp.test

    @After
    fun closeTheScreen() {
        test.server.release()
        scenario?.close()
    }

    /** What TalkBack reads when it changes, once and politely. */
    private val polite = SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)

    /** A heading, which TalkBack can move between. */
    private val heading = SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)

    /** One item whose tap TalkBack reads as "Show details". */
    private val showsDetails = SemanticsMatcher("its action is Show details") {
        it.config.getOrNull(SemanticsActions.OnClick)?.label == words(R.string.sync_show_details)
    }

    /**
     * The window of the screen, or of a dialog, keeps what it shows from
     * accessibility services that are not accessibility tools, as the word
     * screens of core/security do: Android treats a window that ignores
     * covered taps as sensitive.
     */
    private fun View.hiddenFromOtherServices(): Boolean = isAccessibilityDataSensitive

    private fun start() {
        use24HourClock()
        test.startChecksDone()
        scenario = ActivityScenario.launch(SyncActivity::class.java)
        compose.waitForIdle()
    }

    private fun <T> onActivity(read: (Activity) -> T): T {
        var value: T? = null
        scenario!!.onActivity { value = read(it) }
        @Suppress("UNCHECKED_CAST")
        return value as T
    }

    private fun blocksScreenshots(): Boolean = onActivity { it.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0 }

    private fun ignoresCoveredTaps(): Boolean = onActivity { it.window.decorView.filterTouchesWhenObscured }

    private fun toStep3() {
        compose.tap(R.string.sync_join_a_server)
        compose.type("sync.example.workers.dev")
        compose.tap(R.string.sync_next)
        compose.waitForText(R.string.sync_setup_code_row)
    }

    @Test
    fun aPhoneThatHasNotJoinedSeesTheJoinStepsWithNoDestinations() {
        start()
        compose.waitForText(R.string.sync_join_intro)
        assertTrue(compose.onAllNodes(hasText(words(R.string.sync_devices))).fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun theSetupCodeStepBlocksScreenshotsAndCoveredTapsUntilItIsLeft() {
        start()
        toStep3()
        assertFalse(blocksScreenshots())
        compose.tap(R.string.sync_setup_code_row)
        compose.waitForText(R.string.sync_setup_code_save)
        assertTrue(blocksScreenshots())
        assertTrue(ignoresCoveredTaps())
        assertTrue("as the word screens of core/security", onActivity { it.window.decorView.hiddenFromOtherServices() })
        Espresso.pressBack()
        compose.waitForText(R.string.sync_setup_code_row)
        assertFalse(blocksScreenshots())
        assertFalse(ignoresCoveredTaps())
        assertFalse(onActivity { it.window.decorView.hiddenFromOtherServices() })
    }

    private fun clipboard() = testApp.getSystemService(ClipboardManager::class.java)

    private fun clipText(): String? = clipboard().primaryClip?.getItemAt(0)?.text?.toString()

    /**
     * Gives Sync's window the focus or takes it, as Android does when
     * another app comes in front and leaves. Android shows the clipboard
     * only to an app whose window has focus.
     */
    private fun windowFocus(focused: Boolean) {
        onActivity {
            val root = View::class.java.getMethod("getViewRootImpl").invoke(it.window.decorView)
            Shadow.extract<ShadowViewRootImpl>(root).callWindowFocusChanged(focused)
        }
        compose.waitForIdle()
    }

    private fun copyTheSetupCode(): String {
        start()
        toStep3()
        compose.tap(R.string.sync_setup_code_row)
        compose.waitForText(R.string.sync_setup_code_save)
        compose.onNode(hasContentDescription(words(R.string.sync_copy_setup_code)) and hasClickAction()).tapAsTalkBack()
        compose.waitForIdle()
        val code = test.store.now().setupCode!!
        assertEquals(code, clipText())
        return code
    }

    @Test
    fun aCopiedSetupCodeLeavesTheClipboardWhenTheUserComesBack() {
        val code = copyTheSetupCode()
        assertTrue(clipboard().primaryClipDescription!!.extras!!.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE))
        // The user pastes it into the dashboard and comes back to Sync.
        scenario!!.moveToState(Lifecycle.State.CREATED)
        windowFocus(false)
        scenario!!.moveToState(Lifecycle.State.RESUMED)
        compose.waitForIdle()
        assertEquals("not before Sync's window has focus", code, clipText())
        windowFocus(true)
        assertNull("taken back", clipText())
    }

    @Test
    fun aCopiedSetupCodeLeavesTheClipboardWhenTheUserComesBackFromAnAppBesideSync() {
        val code = copyTheSetupCode()
        // A split screen: the user pastes the code in the app beside Sync, which stays resumed.
        onActivity { it.onTopResumedActivityChanged(false) }
        windowFocus(false)
        assertEquals(code, clipText())
        onActivity { it.onTopResumedActivityChanged(true) }
        windowFocus(true)
        assertNull("taken back", clipText())
    }

    @Test
    fun aCopiedSetupCodeLeavesTheClipboardAfterARelaunchOnceTheUserHadLeft() {
        val code = copyTheSetupCode()
        // A split screen: the user goes to the app beside Sync, then the screen turns, which starts both apps again.
        onActivity { it.onTopResumedActivityChanged(false) }
        assertEquals(code, clipText())
        scenario!!.recreate()
        compose.waitForIdle()
        windowFocus(true)
        assertNull("the user comes back to Sync: taken back", clipText())
    }

    @Test
    fun aWindowOfTheSystemThatTakesTheFocusForAMomentLeavesTheCopiedCode() {
        val code = copyTheSetupCode()
        // Android's preview of what was copied, or the notification shade: Sync stays the app in front.
        windowFocus(false)
        windowFocus(true)
        assertEquals(code, clipText())
    }

    @Test
    fun aSetupCodeThatAnEarlierSyncCopiedLeavesTheClipboardAtTheNextStart() {
        // Android ended Sync while the user pasted the code: the new Sync has nothing of the copy but the clip itself.
        SetupCodeClip.put(testApp, words(R.string.sync_setup_code_clip), "ABCD2345EFGH")
        test.joined()
        start()
        compose.waitForText(R.string.sync_now)
        assertNull(clipText())
    }

    @Test
    fun aTurnOfTheScreenKeepsTheCopiedSetupCodeUntilTheStepIsLeft() {
        val code = copyTheSetupCode()
        scenario!!.recreate()
        compose.waitForText(R.string.sync_setup_code_save)
        assertEquals(code, clipText())
        Espresso.pressBack()
        compose.waitForText(R.string.sync_setup_code_row)
        assertNull(clipText())
    }

    @Test
    fun theSetupCodeStepLeavesTheClipOfAnotherAppAlone() {
        // The same label as Sync's clip, but not Sync's mark.
        clipboard().setPrimaryClip(ClipData.newPlainText(words(R.string.sync_setup_code_clip), "a line from another app"))
        start()
        toStep3()
        compose.tap(R.string.sync_setup_code_row)
        compose.waitForText(R.string.sync_setup_code_save)
        Espresso.pressBack()
        compose.waitForText(R.string.sync_setup_code_row)
        scenario!!.moveToState(Lifecycle.State.CREATED)
        scenario!!.moveToState(Lifecycle.State.RESUMED)
        compose.waitForIdle()
        assertEquals("a line from another app", clipText())
    }

    @Test
    fun theDeviceCodeStepBlocksScreenshotsAndCoveredTapsUntilItIsLeft() {
        start()
        toStep3()
        compose.tap(R.string.sync_code_from_device)
        compose.waitForText(R.string.sync_code)
        assertTrue(ignoresCoveredTaps())
        assertTrue("the typed code stays out of screenshots and the preview of recent apps", blocksScreenshots())
        Espresso.pressBack()
        compose.waitForText(R.string.sync_setup_code_row)
        assertFalse(blocksScreenshots())
        assertFalse(ignoresCoveredTaps())
    }

    @Test
    fun aCodeIsOneItemThatTalkBackReadsOneCharacterAtATime() {
        start()
        toStep3()
        test.store.update { it.copy(setupCode = "GC6S879PRXCTSHURB8LCY6UJLD") }
        compose.tap(R.string.sync_setup_code_row)
        compose.waitFor(hasContentDescription("G, C, 6, S, 8, 7, 9, P, R, X, C, T, S, H, U, R, B, 8, L, C, Y, 6, U, J, L, D"))
        assertTrue("no group is an item of its own", compose.onAllNodes(hasText("GC6S")).fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun theCodeOfAddADeviceIsOneItemToo() {
        test.joined()
        start()
        compose.tap(R.string.sync_devices)
        compose.waitForText("Pixel 9 Pro")
        compose.tapDescribed(words(R.string.sync_add_a_device))
        compose.tap(R.string.sync_show_the_code)
        compose.waitFor(hasContentDescription("A, B, C, D, 2, 3, 4, 5"))
        assertTrue(compose.onAllNodes(hasText("ABCD")).fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun theLinesOfStep6AreReadPolitely() {
        test.parts.apps = SigningApps(
            listOf(KeyApp("app.shkriuss.water", "Water", "b19d376f", keeps = false)),
            listOf(SilentApp("app.shkriuss.notes", "Notes")),
        )
        start()
        toStep3()
        test.store.update { it.copy(setupCode = "GC6S879PRXCTSHURB8LCY6UJLD") }
        compose.tap(R.string.sync_setup_code_row)
        compose.tap(R.string.sync_continue)
        compose.waitFor(hasText(words(R.string.sync_no_keeper)) and polite)
        compose.waitFor(hasText(words(R.string.sync_app_did_not_answer_join, "Notes")) and polite)
    }

    @Test
    fun step6WithNoAppThatHasKeysIsReadPolitely() {
        test.parts.apps = SigningApps(emptyList(), emptyList())
        start()
        toStep3()
        test.store.update { it.copy(setupCode = "GC6S879PRXCTSHURB8LCY6UJLD") }
        compose.tap(R.string.sync_setup_code_row)
        compose.tap(R.string.sync_continue)
        compose.waitFor(hasText(words(R.string.sync_no_app_with_keys)) and polite)
    }

    @Test
    fun aWrongSetupCodeIsReadPolitely() {
        test.parts.answer = { request -> SignDeviceAnswer.Signed(test.sign(request)) }
        test.server.refusals["/v1/enrol"] = 0x09
        start()
        toStep3()
        test.store.update { it.copy(setupCode = "GC6S879PRXCTSHURB8LCY6UJLD") }
        compose.tap(R.string.sync_setup_code_row)
        compose.tap(R.string.sync_continue)
        compose.tap(R.string.sync_continue_in, "Water")
        compose.waitFor(hasText(words(R.string.sync_check_setup_code)) and polite)
    }

    @Test
    @Config(qualifiers = SIDEWAYS_PHONE)
    fun onAPhoneHeldSidewaysStep6ScrollsToEachRefusalOfAnApp() {
        test.parts.apps = SigningApps(
            listOf("Water", "Reminders", "Budget", "Notes", "Tasks").map { KeyApp("app.shkriuss.${it.lowercase()}", it, "b19d376f", keeps = true) },
            emptyList(),
        )
        start()
        toStep3()
        compose.tap(R.string.sync_setup_code_row)
        compose.tap(R.string.sync_continue)
        val firstButton = hasText(words(R.string.sync_continue_in, "Water"))

        fun refused(line: String, answer: (DeviceJoinRequest) -> SignDeviceAnswer) {
            test.parts.answer = answer
            // Twice: the second line says the same as the first.
            repeat(2) {
                compose.waitFor(firstButton)
                compose.onNode(firstButton).performScrollTo()
                if (it == 1) compose.onNode(hasText(line)).assertIsNotDisplayed()
                compose.tap(R.string.sync_continue_in, "Water")
                compose.waitFor(hasText(line) and polite)
                compose.onNode(hasText(line)).assertIsDisplayed()
            }
        }
        refused(words(R.string.sync_not_keeper, "Water")) { SignDeviceAnswer.NotKeeper }
        refused(words(R.string.sync_update_both, "Water")) { SignDeviceAnswer.Update }
        // Signed for another server: step 7 does not take it, and step 6 opens anew with the line, then with the buttons above it.
        refused(words(R.string.sync_sign_refused, "Water")) { request ->
            SignDeviceAnswer.Signed(test.sign(DeviceJoinRequest.of(ByteArray(16) { 9 }, request.address, request.devicePublicKey)!!))
        }
    }

    @Test
    @Config(qualifiers = SIDEWAYS_PHONE)
    fun onAPhoneHeldSidewaysStep1ScrollsToTheLineThatItCouldNotSave() {
        test.startChecksDone()
        test.store.update { it.copy(deleteSetupCode = (1..4).map { number -> "https://old$number.example.workers.dev" }) }
        start()
        test.preferences.refuseWrites = true
        val lastDone = hasContentDescription(words(R.string.sync_done_for, "old4.example.workers.dev")) and hasClickAction()
        val line = hasText(words(R.string.sync_could_not_save))
        // Twice: the second line says the same as the first.
        repeat(2) {
            compose.waitFor(lastDone)
            compose.onNode(lastDone).performScrollTo()
            if (it == 1) compose.onNode(line).assertIsNotDisplayed()
            compose.onNode(lastDone).performClick()
            // The first line stays until the second shows, so only the scroll says that the second is there.
            compose.waitFor(line and polite)
            compose.waitUntil(5_000) { showsWhole(line) }
        }
    }

    /** True once no part of the item of [matcher] is outside the visible part of the screen. */
    private fun showsWhole(matcher: SemanticsMatcher): Boolean =
        compose.onNode(matcher).fetchSemanticsNode().run { boundsInRoot.height >= size.height }

    @Test
    fun backToStep1CancelsTheJoin() {
        start()
        toStep3()
        assertEquals(Stage.JOINING, test.store.now().stage)
        Espresso.pressBack()
        compose.waitForText(R.string.sync_server_address)
        Espresso.pressBack()
        compose.waitForText(R.string.sync_join_intro)
        compose.waitUntil(5_000) { test.store.now().stage == Stage.NOT_JOINED }
        assertNull(test.store.now().address)
    }

    @Test
    fun aJoinWithADeviceCodeEndsOnApps() {
        test.parts.answer = { request -> SignDeviceAnswer.Signed(test.sign(request)) }
        start()
        toStep3()
        compose.tap(R.string.sync_code_from_device)
        compose.type("abcd 2345")
        compose.tap(R.string.sync_next)
        compose.tap(R.string.sync_continue_in, "Water")
        compose.waitForText(R.string.sync_now)
        assertEquals(Stage.JOINED, test.store.now().stage)
        compose.waitForText(R.string.sync_not_synced)
    }

    @Test
    fun theDeviceCodeDialogBlocksScreenshotsWhileItShows() {
        test.joined()
        start()
        compose.tap(R.string.sync_devices)
        compose.waitForText("Pixel 9 Pro")
        compose.tapDescribed(words(R.string.sync_add_a_device))
        compose.tap(R.string.sync_show_the_code)
        compose.waitForText(R.string.sync_code_text, "15:10")
        // The code is drawn in the dialog's own window: that window blocks screenshots, as the screen's does under it.
        val screen = onActivity { it.window.decorView }
        val dialog = windows().single { it !== screen }
        assertTrue((dialog.layoutParams as WindowManager.LayoutParams).flags and WindowManager.LayoutParams.FLAG_SECURE != 0)
        assertTrue(dialog.filterTouchesWhenObscured)
        assertTrue(dialog.hiddenFromOtherServices())
        assertTrue(blocksScreenshots())
        compose.tap(R.string.sync_done)
        compose.waitUntil(5_000) { !blocksScreenshots() }
    }

    @Test
    fun theCodeOfAddADeviceGoesWhenThePhoneStops() {
        test.joined()
        start()
        compose.tap(R.string.sync_devices)
        compose.waitForText("Pixel 9 Pro")
        compose.tapDescribed(words(R.string.sync_add_a_device))
        compose.tap(R.string.sync_show_the_code)
        compose.waitForText(R.string.sync_code_text, "15:10")
        // A run finds the server closed while the code shows: the server voided the code.
        test.store.update { it.copy(stage = Stage.STOPPED, stop = Stop.CLOSED) }
        compose.waitForIdle()
        assertTrue(compose.onAllNodes(hasText(words(R.string.sync_code_text, "15:10"))).fetchSemanticsNodes().isEmpty())
        compose.waitUntil(5_000) { !blocksScreenshots() }
    }

    /** The root views of every window that shows now, the screen's and its dialogs'. */
    private fun windows(): List<View> {
        val global = Class.forName("android.view.WindowManagerGlobal")
        val instance = global.getMethod("getInstance").invoke(null)
        val views = global.getDeclaredField("mViews").apply { isAccessible = true }.get(instance)
        @Suppress("UNCHECKED_CAST")
        return (views as List<View>).toList()
    }

    @Test
    fun renameShowsTheNameTheServerHoldsAfterAStopDuringARename() {
        test.joined()
        // Sync stopped after the server took a new name, before it stored the name.
        test.store.update { it.copy(name = "Old name") }
        start()
        compose.tap(R.string.sync_devices)
        compose.waitForText("Pixel 9 Pro")
        compose.tap("Pixel 9 Pro")
        compose.tap(R.string.sync_rename)
        compose.onNode(hasSetTextAction() and hasText("Pixel 9 Pro")).assertExists()
        assertTrue(compose.onAllNodes(hasText("Old name")).fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun aDevicesDialogOffersOnlyCloseOnceSyncStopped() {
        test.joined()
        start()
        compose.tap(R.string.sync_devices)
        compose.waitForText("Pixel 9 Pro")
        // A run finds this phone removed while Devices shows the list it read.
        test.store.update { it.copy(stage = Stage.STOPPED, stop = Stop.REMOVED) }
        compose.waitForIdle()
        compose.tap("Pixel 9 Pro")
        compose.waitForText(R.string.sync_close)
        assertTrue(compose.onAllNodes(hasText(words(R.string.sync_rename))).fetchSemanticsNodes().isEmpty())
        assertTrue(compose.onAllNodes(hasText(words(R.string.sync_leave_the_server))).fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun theQuestionOfACloseGoesWhenThePhoneStops() {
        test.joined()
        start()
        compose.tap(R.string.sync_settings)
        compose.tap(R.string.sync_close_the_server)
        compose.waitForText(R.string.sync_close_text)
        // A run finds this phone removed while the question shows.
        test.store.update { it.copy(stage = Stage.STOPPED, stop = Stop.REMOVED) }
        compose.waitForIdle()
        assertTrue(compose.onAllNodes(hasText(words(R.string.sync_close_text))).fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun aCloseThatWaitsHasItsLineAndACancelThatTalkBackNames() {
        test.joined()
        start()
        compose.tap(R.string.sync_settings)
        compose.waitForText(R.string.sync_close_the_server)
        val line = hasText(words(R.string.sync_close_waits))
        val cancel = hasContentDescription(words(R.string.sync_cancel_closing)) and hasClickAction()
        compose.onNode(line).assertDoesNotExist()
        // A close got no answer.
        test.store.update { it.copy(closing = true) }
        compose.waitFor(line and polite)
        compose.waitFor(cancel)
        compose.onNode(cancel).performScrollTo().performClick()
        compose.waitUntil(5_000) { compose.onAllNodes(line).fetchSemanticsNodes().isEmpty() }
        assertFalse(test.store.now().closing)
        assertEquals(Stage.JOINED, test.store.now().stage)
        compose.waitForText(R.string.sync_close_the_server)
    }

    @Test
    fun theQuestionOfARemoveGoesWhenThePhoneStops() {
        test.joined()
        test.server.devices += ListedOnServer(SyncId(ByteArray(16) { 9 }), ByteArray(65), tbilisi("2026-10-02T12:00"), test.dayOf("2026-11-14"), ByteArray(60))
        start()
        compose.tap(R.string.sync_devices)
        compose.tap(R.string.sync_unreadable_name)
        compose.tap(R.string.sync_remove)
        compose.waitForText(R.string.sync_remove_text)
        // A run finds this phone removed while the question shows.
        test.store.update { it.copy(stage = Stage.STOPPED, stop = Stop.REMOVED) }
        compose.waitForIdle()
        assertTrue(compose.onAllNodes(hasText(words(R.string.sync_remove_text))).fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun renameGoesWhenThePhoneStops() {
        test.joined()
        start()
        compose.tap(R.string.sync_devices)
        compose.tap("Pixel 9 Pro")
        compose.tap(R.string.sync_rename)
        compose.onNode(hasSetTextAction()).assertExists()
        test.store.update { it.copy(stage = Stage.STOPPED, stop = Stop.REMOVED) }
        compose.waitForIdle()
        assertTrue(compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun theQuestionOfLeaveGoesWhenThePhoneStops() {
        test.joined()
        start()
        compose.tap(R.string.sync_devices)
        compose.tap("Pixel 9 Pro")
        compose.tap(R.string.sync_leave_the_server)
        compose.waitForText(R.string.sync_leave_text)
        test.store.update { it.copy(stage = Stage.STOPPED, stop = Stop.REMOVED) }
        compose.waitForIdle()
        assertTrue(compose.onAllNodes(hasText(words(R.string.sync_leave_text))).fetchSemanticsNodes().isEmpty())
        assertEquals("the server is not forgotten", Stage.STOPPED, test.store.now().stage)
    }

    @Test
    fun leaveAnywayGoesWhenThePhoneStops() {
        test.joined()
        start()
        compose.tap(R.string.sync_devices)
        compose.tap("Pixel 9 Pro")
        compose.tap(R.string.sync_leave_the_server)
        compose.waitForText(R.string.sync_leave_text)
        test.server.unreachable = true
        compose.tap(R.string.sync_leave)
        compose.waitForText(R.string.sync_leave_anyway_text)
        // A run finds this phone removed while "Leave anyway?" shows: Join again, on Apps, keeps the address.
        test.store.update { it.copy(stage = Stage.STOPPED, stop = Stop.REMOVED) }
        compose.waitForIdle()
        assertTrue(compose.onAllNodes(hasText(words(R.string.sync_leave_anyway_text))).fetchSemanticsNodes().isEmpty())
        assertEquals("the server is not forgotten", Stage.STOPPED, test.store.now().stage)
    }

    @Test
    fun theQuestionOfAddADeviceGoesWhenThePhoneStops() {
        test.joined()
        start()
        compose.tap(R.string.sync_devices)
        compose.waitForText("Pixel 9 Pro")
        compose.tapDescribed(words(R.string.sync_add_a_device))
        compose.waitForText(R.string.sync_add_text)
        test.store.update { it.copy(stage = Stage.STOPPED, stop = Stop.REMOVED) }
        compose.waitForIdle()
        assertTrue(compose.onAllNodes(hasText(words(R.string.sync_add_text))).fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun theQuestionOfACompareGoesWhenThePhoneStops() {
        test.joined()
        test.couriers.answers[CourierApp("app.shkriuss.water", "Water", AppName.of("water"))] = CourierAnswer.Done(
            SyncStatus(1, 1, true, true, null, 0, 0, null, ComparisonState.NONE, false, false, false, false, SendBlock.NONE, SyncCounts(0, 0, 0, 0, 0, 0, 0)),
        )
        start()
        compose.tap("Water")
        compose.tap(R.string.sync_compare_everything)
        compose.waitForText(R.string.sync_compare_text, "Water")
        test.store.update { it.copy(stage = Stage.STOPPED, stop = Stop.REMOVED) }
        compose.waitForIdle()
        assertTrue(compose.onAllNodes(hasText(words(R.string.sync_compare_text, "Water"))).fetchSemanticsNodes().isEmpty())
    }

    /** A snackbar that shows for a while: [text] still shows once the screen has had a second to settle. */
    private fun stillShows(text: String) {
        compose.waitForText(text)
        compose.mainClock.advanceTimeBy(1_000)
        compose.waitForIdle()
        assertTrue("still shows", compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty())
    }

    @Test
    fun appsShowsThatItCouldNotSaveUntilTheSnackbarGoes() {
        test.joined()
        test.store.update { it.copy(deleteSetupCode = listOf("https://sync.example.workers.dev")) }
        start()
        compose.waitForText(R.string.sync_setup_codes_section)
        test.preferences.refuseWrites = true
        compose.tap(R.string.sync_done)
        stillShows(words(R.string.sync_could_not_save))
    }

    @Test
    fun devicesShowsThatItCouldNotReachTheServerUntilTheSnackbarGoes() {
        test.joined()
        test.server.devices += ListedOnServer(SyncId(ByteArray(16) { 9 }), ByteArray(65), tbilisi("2026-10-02T12:00"), test.dayOf("2026-11-14"), ByteArray(60))
        start()
        compose.tap(R.string.sync_devices)
        compose.tap(R.string.sync_unreadable_name)
        compose.tap(R.string.sync_remove)
        compose.waitForText(R.string.sync_remove_text)
        test.server.unreachable = true
        compose.tap(R.string.sync_remove)
        stillShows(words(R.string.sync_could_not_reach_try_again))
    }

    @Test
    fun settingsShowsThatItCouldNotReachTheServerUntilTheSnackbarGoes() {
        test.joined()
        start()
        compose.tap(R.string.sync_settings)
        compose.tap(R.string.sync_close_the_server)
        compose.waitForText(R.string.sync_close_text)
        test.server.unreachable = true
        compose.onAllNodes(hasText(words(R.string.sync_close_the_server)) and hasClickAction()).onLast().performClick()
        stillShows(words(R.string.sync_could_not_reach_try_again))
    }

    @Test
    fun theQuestionsOfRemoveLeaveAndACodeIgnoreCoveredTaps() {
        test.joined()
        test.server.devices += ListedOnServer(SyncId(ByteArray(16) { 9 }), ByteArray(65), tbilisi("2026-10-02T12:00"), test.dayOf("2026-11-14"), ByteArray(60))
        start()
        compose.tap(R.string.sync_devices)
        compose.waitForText(R.string.sync_unreadable_name)
        val screen = onActivity { it.window.decorView }
        fun theDialogIgnoresCoveredTaps(name: String) {
            compose.waitForIdle()
            val dialogs = windows().filter { it !== screen }
            assertEquals(name, 1, dialogs.size)
            assertTrue(name, dialogs.single().filterTouchesWhenObscured)
            assertFalse("only the dialog", screen.filterTouchesWhenObscured)
            Espresso.pressBack()
            compose.waitForIdle()
        }

        compose.tap(R.string.sync_unreadable_name)
        compose.tap(R.string.sync_remove)
        compose.waitForText(R.string.sync_remove_text)
        theDialogIgnoresCoveredTaps("Remove")

        compose.tap("Pixel 9 Pro")
        compose.tap(R.string.sync_leave_the_server)
        compose.waitForText(R.string.sync_leave_text)
        theDialogIgnoresCoveredTaps("Leave")

        test.server.unreachable = true
        compose.tap("Pixel 9 Pro")
        compose.tap(R.string.sync_leave_the_server)
        compose.tap(R.string.sync_leave)
        compose.waitForText(R.string.sync_leave_anyway_text)
        theDialogIgnoresCoveredTaps("Leave anyway")

        compose.tapDescribed(words(R.string.sync_add_a_device))
        compose.waitForText(R.string.sync_add_text)
        theDialogIgnoresCoveredTaps("Show a code")
    }

    @Test
    fun aRunThatMovesFilesIsReadInWordsAndItsBarIsNoItem() {
        test.joined()
        val water = CourierApp("app.shkriuss.water", "Water", AppName.of("water"))
        test.couriers.answers[water] = CourierAnswer.Done(
            SyncStatus(1, 1, true, true, test.server.epoch, 0, 0, null, ComparisonState.NONE, false, false, false, false, SendBlock.NONE, SyncCounts(0, 0, 0, 0, 0, 0, 0)),
        )
        test.couriers.streams[water] = listOf(
            ListedStream(StreamWork.FETCH, "0b0b0b0b-0b0b-4b0b-8b0b-0b0b0b0b0b0b", ByteArray(32) { 7 }, 3_400_000, 1_200_000, 0),
        )
        start()
        compose.waitForText(R.string.sync_up_to_date)
        test.server.holdNext("/v1/files/fetch")
        thread(isDaemon = true) { runBlocking { test.services.run.run(asked = true) } }
        val spokenInWords = SemanticsMatcher("sizes in words") { node ->
            node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().any {
                it.contains("Fetching files, ") && !it.contains("MB") && it.contains("megabytes")
            }
        }
        compose.waitFor(showsDetails and spokenInWords)
        assertTrue(
            "the bar shows only what the row says",
            compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo), useUnmergedTree = true).fetchSemanticsNodes().isEmpty(),
        )
        // The row's dialog reads the sizes in words too.
        compose.tap("Water")
        compose.waitForText(words(R.string.sync_not_synced), substring = true)
        compose.waitFor(spokenInWords and !showsDetails)
    }

    @Test
    fun theQuestionOfACloseIgnoresCoveredTaps() {
        test.joined()
        start()
        compose.tap(R.string.sync_settings)
        compose.tap(R.string.sync_close_the_server)
        compose.waitForText(R.string.sync_close_text)
        val screen = onActivity { it.window.decorView }
        val dialogs = windows().filter { it !== screen }
        assertEquals(1, dialogs.size)
        assertTrue(dialogs.single().filterTouchesWhenObscured)
        assertFalse("only the dialog", screen.filterTouchesWhenObscured)
    }

    @Test
    fun shownTimesMoveWithTheTimeZoneWhileAppsShows() {
        test.joined()
        start()
        compose.waitForText(R.string.sync_synced, "today at 14:05")
        // A trip: the phone is in UTC now, and a minute passes with Apps in front.
        test.parts.zone = java.time.ZoneOffset.UTC
        test.clock.advanceBy(60_000)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMinutes(1))
        compose.waitForText(R.string.sync_synced, "today at 10:05")
    }

    @Test
    fun backFromDevicesGoesToApps() {
        test.joined()
        start()
        compose.tap(R.string.sync_devices)
        compose.waitForText("Pixel 9 Pro")
        Espresso.pressBack()
        compose.waitForText(R.string.sync_now)
    }

    @Test
    fun joinAgainForgetsTheServerAndFillsInItsAddress() {
        test.joined()
        test.store.update { it.copy(stage = Stage.STOPPED, stop = Stop.REMOVED) }
        start()
        compose.tap(R.string.sync_join_again)
        compose.waitForText(R.string.sync_join_intro)
        assertEquals(Stage.NOT_JOINED, test.store.now().stage)
        // Join a server waits until Join again has deleted the keys too.
        compose.waitFor(hasText(words(R.string.sync_join_a_server)) and isEnabled())
        compose.tap(R.string.sync_join_a_server)
        compose.waitForText("sync.example.workers.dev")
    }

    @Test
    fun whileJoinAgainDeletesTheKeysStep1WaitsAndBackDoesNothing() {
        test.joined()
        test.store.update { it.copy(stage = Stage.STOPPED, stop = Stop.REMOVED) }
        start()
        val hold = CountDownLatch(1)
        test.scheduler.holdCancel = hold
        try {
            compose.tap(R.string.sync_join_again)
            // The server's values are gone, so step 1 shows. The keys are not deleted yet: the step waits.
            compose.waitFor(hasText(words(R.string.sync_join_a_server)) and isNotEnabled())
            assertTrue("Sync takes the Back key, so it does not leave", onActivity { (it as androidx.activity.ComponentActivity).onBackPressedDispatcher.hasEnabledCallbacks() })
            Espresso.pressBackUnconditionally()
            compose.waitForIdle()
            assertEquals(Lifecycle.State.RESUMED, scenario!!.state)
        } finally {
            hold.countDown()
        }
        compose.waitFor(hasText(words(R.string.sync_join_a_server)) and isEnabled())
        compose.tap(R.string.sync_join_a_server)
        compose.waitForText("sync.example.workers.dev")
    }

    @Test
    fun aScreenOpenedAgainWhileJoinAgainDeletesTheKeysWaitsToo() {
        test.joined()
        test.store.update { it.copy(stage = Stage.STOPPED, stop = Stop.REMOVED) }
        start()
        val hold = CountDownLatch(1)
        test.scheduler.holdCancel = hold
        try {
            compose.tap(R.string.sync_join_again)
            compose.waitFor(hasText(words(R.string.sync_join_a_server)) and isNotEnabled())
            // Sync is closed and opened again while the keys are still deleted. Not with start(): it waits for the cancel.
            scenario!!.close()
            scenario = ActivityScenario.launch(SyncActivity::class.java)
            compose.waitFor(hasText(words(R.string.sync_join_a_server)) and isNotEnabled())
        } finally {
            hold.countDown()
        }
        compose.waitFor(hasText(words(R.string.sync_join_a_server)) and isEnabled())
        compose.tap(R.string.sync_join_a_server)
        compose.waitForText("sync.example.workers.dev")
    }

    @Test
    fun okReadsTheDialogOfAClose() {
        test.joined()
        test.store.update { it.copy(stage = Stage.STOPPED, stop = Stop.CLOSED, closing = true) }
        start()
        compose.tap(R.string.sync_ok)
        compose.waitUntil(5_000) { !test.store.now().closing }
        compose.waitForText(R.string.sync_problem_closed)
    }

    @Test
    fun theDialogOfAnAppThatFailsTheCheckOfItsCertificateOffersNoOpen() {
        test.joined()
        test.couriers.signedOtherwise = listOf(CourierApp("app.shkriuss.water", "Water", AppName.of("water")))
        start()
        compose.tap("Water")
        compose.waitForText(R.string.sync_update_both, "Water")
        compose.waitForText(R.string.sync_close)
        assertTrue(compose.onAllNodes(hasText(words(R.string.sync_open_app, "Water"))).fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun appsAsksADataAppOnceWhenItComesToTheFront() {
        test.joined()
        test.couriers.answers[CourierApp("app.shkriuss.water", "Water", AppName.of("water"))] = CourierAnswer.NoAnswer
        start()
        compose.waitUntil(5_000) { test.couriers.statusCalls.get() >= 1 }
        // A second pass would come right after the first one.
        val askedAgain = runCatching { compose.waitUntil(1_000) { test.couriers.statusCalls.get() > 1 } }.isSuccess
        assertFalse("asked once", askedAgain)
    }

    @Test
    fun appsAsksADataAppOnceAfterAJoin() {
        test.couriers.answers[CourierApp("app.shkriuss.water", "Water", AppName.of("water"))] = CourierAnswer.NoAnswer
        test.parts.answer = { request -> SignDeviceAnswer.Signed(test.sign(request)) }
        start()
        toStep3()
        compose.tap(R.string.sync_code_from_device)
        compose.type("abcd 2345")
        compose.tap(R.string.sync_next)
        compose.tap(R.string.sync_continue_in, "Water")
        compose.waitForText(R.string.sync_now)
        compose.waitUntil(5_000) { test.couriers.statusCalls.get() >= 1 }
        val askedAgain = runCatching { compose.waitUntil(1_000) { test.couriers.statusCalls.get() > 1 } }.isSuccess
        assertFalse("asked once", askedAgain)
    }

    @Test
    fun backDoesNothingWhileAStepWaitsForItsAnswer() {
        test.parts.answer = { request -> SignDeviceAnswer.Signed(test.sign(request)) }
        test.server.holdNext("/v1/enrol")
        start()
        toStep3()
        compose.tap(R.string.sync_code_from_device)
        compose.type("abcd 2345")
        compose.tap(R.string.sync_next)
        compose.tap(R.string.sync_continue_in, "Water")
        compose.waitForText(R.string.sync_joining_the_server)
        assertTrue("Sync takes the Back key, so it does not leave", onActivity { (it as androidx.activity.ComponentActivity).onBackPressedDispatcher.hasEnabledCallbacks() })
        Espresso.pressBackUnconditionally()
        compose.waitForIdle()
        assertEquals(Lifecycle.State.RESUMED, scenario!!.state)
        compose.waitForText(R.string.sync_joining_the_server)
        test.server.release()
        compose.waitForText(R.string.sync_now)
    }

    @Test
    fun theTitleOfEachStepAndEachSectionIsAHeading() {
        start()
        compose.waitFor(hasText(words(R.string.sync_app_name)) and heading)
        toStep3()
        compose.tap(R.string.sync_code_from_device)
        compose.waitFor(hasText(words(R.string.sync_device_code_title)) and heading)
        closeTheScreen()
        test.joined()
        start()
        compose.waitFor(hasText(words(R.string.sync_apps)) and heading)
        compose.tap(R.string.sync_settings)
        for (section in listOf(R.string.sync_section_network, R.string.sync_section_server, R.string.sync_section_about)) {
            compose.waitFor(hasText(words(section)) and heading)
        }
    }

    @Test
    fun aRowOfAppsAndOfDevicesIsOneItemWithShowDetails() {
        test.joined()
        test.couriers.answers[CourierApp("app.shkriuss.water", "Water", AppName.of("water"))] = CourierAnswer.NoAnswer
        test.server.devices += ListedOnServer(SyncId(ByteArray(16) { 9 }), ByteArray(65), tbilisi("2026-10-02T12:00"), test.dayOf("2026-11-14"), ByteArray(60))
        start()
        compose.waitFor(showsDetails and hasContentDescription(words(R.string.sync_app_did_not_answer, "Water"), substring = true))
        compose.tap(R.string.sync_devices)
        compose.waitFor(showsDetails and hasContentDescription("Pixel 9 Pro, this phone", substring = true))
        // The day last seen is read in full words, as the day added is, in the phone's language.
        val spoken = java.time.format.DateTimeFormatter.ofPattern(android.text.format.DateFormat.getBestDateTimePattern(java.util.Locale.getDefault(), "dMMMMy"))
        compose.waitFor(showsDetails and hasContentDescription("last seen " + spoken.format(java.time.LocalDate.of(2026, 11, 14)), substring = true))
    }

    @Test
    fun theDeviceLineIsReadPolitely() {
        test.joined()
        start()
        compose.waitFor(hasText(words(R.string.sync_synced, "today at 14:05")) and polite)
    }

    @Test
    fun step3AfterARestartAsksTheServerAndReadsItsLinePolitely() {
        test.startChecksDone()
        test.store.update {
            it.copy(stage = Stage.JOINING, address = test.server.address, serverId = test.server.serverId, joinedAt = test.clock.nowMillis, codeKind = CodeKind.SETUP_CODE)
        }
        start()
        compose.waitForText(R.string.sync_setup_code_save)
        test.server.unreachable = true
        Espresso.pressBack()
        compose.waitFor(hasText(words(R.string.sync_could_not_reach_address)) and polite)
        assertTrue("no rows until the server answers", compose.onAllNodes(hasText(words(R.string.sync_setup_code_row))).fetchSemanticsNodes().isEmpty())
        test.server.unreachable = false
        compose.tap(R.string.sync_try_again)
        compose.waitForText(R.string.sync_setup_code_row)
        compose.waitForText(R.string.sync_code_from_device)
    }

    @Test
    fun eachDoneNamesTheAddressOfItsLine() {
        test.startChecksDone()
        test.store.update { it.copy(deleteSetupCode = listOf("https://old.example.workers.dev", "https://older.example.workers.dev")) }
        start()
        compose.waitFor(hasContentDescription(words(R.string.sync_done_for, "old.example.workers.dev")) and hasClickAction())
        compose.waitFor(hasContentDescription(words(R.string.sync_done_for, "older.example.workers.dev")) and hasClickAction())
    }

    @Test
    fun devicesOffersTryAgainAfterAFirstReadThatFailed() {
        test.joined()
        start()
        test.server.unreachable = true
        compose.tap(R.string.sync_devices)
        compose.waitForText(R.string.sync_could_not_read_devices)
        test.server.unreachable = false
        compose.tap(R.string.sync_try_again)
        compose.waitForText("Pixel 9 Pro")
    }

    @Test
    fun eachProblemOffersItsButton() {
        val joined = test.joined()
        start()
        fun offers(button: Int?) {
            compose.waitForIdle()
            for (id in listOf(R.string.sync_join_another_server, R.string.sync_join_again, R.string.sync_try_again)) {
                val shown = compose.onAllNodes(hasText(words(id)) and hasClickAction()).fetchSemanticsNodes().isNotEmpty()
                assertEquals(words(id), id == button, shown)
            }
            // Devices is also a destination of the navigation: the button of a put-back is a second one.
            val devices = compose.onAllNodes(hasText(words(R.string.sync_devices)) and hasClickAction()).fetchSemanticsNodes().size
            assertEquals(if (button == R.string.sync_devices) 2 else 1, devices)
        }
        fun stopped(stop: Stop) = joined.copy(stage = Stage.STOPPED, stop = stop)
        val now = test.clock.nowMillis
        val cases = listOf(
            stopped(Stop.CLOSED) to R.string.sync_join_another_server,
            stopped(Stop.REMOVED) to R.string.sync_join_again,
            stopped(Stop.NOT_A_DEVICE) to R.string.sync_join_again,
            stopped(Stop.KEYS_GONE) to R.string.sync_join_again,
            stopped(Stop.UPDATE_SYNC) to R.string.sync_try_again,
            stopped(Stop.UPDATE_SERVER) to R.string.sync_try_again,
            joined.copy(clockOff = 7 * 60_000L) to R.string.sync_try_again,
            joined.copy(fault = true) to R.string.sync_try_again,
            joined.copy(dayWait = DayWait.EVERYTHING, dayWaitUntil = now + 60 * 60_000L) to null,
            joined.copy(full = true) to R.string.sync_try_again,
            joined.copy(failedRuns = 3) to R.string.sync_try_again,
            joined.copy(failedRuns = 3, certificateDates = true) to R.string.sync_try_again,
            joined.copy(putBack = true) to R.string.sync_devices,
        )
        for ((state, button) in cases) {
            test.store.update { state }
            offers(button)
        }
    }

    @Test
    fun todayAndYesterdayMoveAtMidnightWhileAppsShows() {
        test.joined()
        start()
        compose.waitForText(R.string.sync_synced, "today at 14:05")
        // From 15:00 to one minute after midnight, with Apps in front.
        test.clock.advanceBy(9 * 60 * 60_000L + 60_000L)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMinutes(1))
        compose.waitForText(R.string.sync_synced, words(R.string.sync_yesterday_at, "14:05"))
    }

    @Test
    fun openWaterOpensTheDataApp() {
        test.joined()
        test.couriers.answers[CourierApp("app.shkriuss.water", "Water", AppName.of("water"))] = CourierAnswer.NoAnswer
        start()
        compose.tap("Water")
        // The dialog closes at the tap, while the check of the app goes on off the main thread.
        compose.tap(R.string.sync_open_app, "Water")
        val opened = runCatching { compose.waitUntil(5_000) { test.parts.opened.isNotEmpty() } }.isSuccess
        assertTrue("Water opens", opened)
        assertEquals(listOf("app.shkriuss.water"), test.parts.opened)
    }
}

/** A phone held sideways, 360dp high. */
private const val SIDEWAYS_PHONE = "w800dp-h360dp-normal-long-notround-land-420dpi"

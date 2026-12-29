package app.shkriuss.core.security

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import app.shkriuss.core.crypto.AppLockState
import app.shkriuss.core.crypto.HardwareKeyKind
import app.shkriuss.core.crypto.SecurityLevel
import app.shkriuss.core.design.ShkTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The section "Recovery key" of the security screen, while the app has no
 * recovery key: after the text, the owner's sentence says that a key made
 * in another app of the suite is entered here, and names this screen's own
 * button (docs/apps/reminders/spec.md, "The recovery key").
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = TestHostApp::class)
@OptIn(SecurityScreenSamples::class)
class SecurityContentTest {
    private val compose = createAndroidComposeRule<ComponentActivity>()

    /** The plain activity is in no manifest, so it is added to Robolectric's package manager first. */
    private val plainActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(plainActivity).around(compose)

    private fun text(id: Int): String = compose.activity.getString(id)

    private fun securityScreen(recoveryKey: RecoveryKeyState) {
        compose.setContent {
            ShkTheme { SecurityContent(SecurityState(loaded = true, recoveryKey = recoveryKey), previewBuild = false, actions = SecurityActions()) }
        }
    }

    @Test
    fun withNoRecoveryKeyTheScreenSaysHowToUseAKeyOfAnotherAppWithItsOwnButtonName() {
        securityScreen(RecoveryKeyState.NONE)

        compose.onNodeWithText(text(R.string.sec_no_key)).assertExists()
        compose.onNodeWithText(text(R.string.sec_no_key_other_app)).assertExists()
        compose.onNodeWithText(text(R.string.sec_enter)).assertExists()
        assertTrue("the sentence names the button of this screen", text(R.string.sec_no_key_other_app).contains(text(R.string.sec_enter)))
    }

    private val water = KeeperApp("app.shkriuss.water", "Water", "0a0b0c0d")
    private val meals = KeeperApp("app.shkriuss.meals", "Meals", "01020304")

    private fun securityScreen(state: SecurityState, actions: SecurityActions) {
        compose.setContent { ShkTheme { SecurityContent(state, previewBuild = false, actions = actions) } }
    }

    private fun tap(label: String) {
        compose.onNode(hasText(label) and hasClickAction()).performScrollTo().performClick()
        compose.waitForIdle()
    }

    @Test
    fun withNoRecoveryKeyEachKeeperOffersItsKeysAndTheOwnersSentenceStays() {
        val asked = mutableListOf<KeeperApp>()
        securityScreen(SecurityState(loaded = true, keepers = listOf(water, meals)), SecurityActions(onGetKeys = { asked += it }))

        compose.onNodeWithText(text(R.string.sec_keepers_offer)).assertExists()
        compose.onNodeWithText(text(R.string.sec_no_key_other_app)).assertExists()
        // Two keepers of two different keys: each button names its key.
        tap(compose.activity.getString(R.string.sec_get_keys_from_with_key, "Meals", "01020304"))
        tap(compose.activity.getString(R.string.sec_get_keys_from_with_key, "Water", "0a0b0c0d"))
        assertEquals(listOf(meals, water), asked)
    }

    @Test
    fun anAppThatDoesNotKeepItsKeyNamesTheAppsThatDoAndOpensThem() {
        val opened = mutableListOf<KeeperApp>()
        val state = SecurityState(loaded = true, recoveryKey = RecoveryKeyState.SET_UP, keyId = "0a0b0c0d", kept = Kept.NOT_KEPT, keepers = listOf(water, meals))
        securityScreen(state, SecurityActions(onOpenKeeper = { opened += it }))

        compose.onNodeWithText(compose.activity.getString(R.string.sec_kept_in, "Water")).assertExists()
        compose.onNodeWithText(text(R.string.sec_not_kept)).assertDoesNotExist()
        tap(compose.activity.getString(R.string.sec_open_keeper, "Water"))
        assertEquals("only the keeper of this app's key", listOf(water), opened)
        compose.onNodeWithText(compose.activity.getString(R.string.sec_open_keeper, "Meals")).assertDoesNotExist()
        compose.onNodeWithText(text(R.string.sec_keep_here)).assertExists()
    }

    /** Other apps and old backups may need those words, and the app's own words replace them. */
    @Test
    fun anotherKeptKeyCanShowItsWordsAgainBesideTheWayToKeepTheAppsOwn() {
        var shows = 0
        var enters = 0
        var state by mutableStateOf(SecurityState(loaded = true, kept = Kept.NOT_KEPT, otherKey = OtherKeptKey.SHOWN))
        val actions = SecurityActions(onShow = { shows++ }, onEnter = { enters++ })
        compose.setContent { ShkTheme { SecurityContent(state, previewBuild = false, actions = actions) } }

        listOf(RecoveryKeyState.SET_UP to R.string.sec_keep_here, RecoveryKeyState.UNFINISHED to R.string.sec_finish).forEach { (recoveryKey, ownWords) ->
            state = state.copy(recoveryKey = recoveryKey, otherKey = OtherKeptKey.SHOWN)
            compose.waitForIdle()
            shows = 0
            enters = 0
            compose.onNodeWithText(text(R.string.sec_keeps_other)).assertExists()
            tap(text(R.string.sec_show_other))
            tap(text(ownWords))
            assertEquals("$recoveryKey", listOf(1, 1), listOf(shows, enters))

            state = state.copy(otherKey = OtherKeptKey.NONE)
            compose.waitForIdle()
            compose.onNodeWithText(text(R.string.sec_keeps_other)).assertDoesNotExist()
            compose.onNodeWithText(text(R.string.sec_show_other)).assertDoesNotExist()
        }
    }

    /** Until its words showed nothing takes its place, so the screen does not send the user to a way that would do nothing. */
    @Test
    fun anotherKeptKeyWhoseWordsDidNotShowYetIsShownFirst() {
        var state by mutableStateOf(
            SecurityState(loaded = true, kept = Kept.NOT_KEPT, otherKey = OtherKeptKey.NOT_SHOWN, keysAreMissing = true, appLock = AppLockState.ON),
        )
        compose.setContent { ShkTheme { SecurityContent(state, previewBuild = false, actions = SecurityActions()) } }
        val startsOverLater = text(R.string.sec_unfinished_app_lock)

        listOf(RecoveryKeyState.SET_UP, RecoveryKeyState.UNFINISHED).forEach { recoveryKey ->
            state = state.copy(recoveryKey = recoveryKey, otherKey = OtherKeptKey.NOT_SHOWN)
            compose.waitForIdle()
            compose.onNodeWithText(text(R.string.sec_keeps_other)).assertExists()
            compose.onNodeWithText(text(R.string.sec_show_other)).assertExists()
            compose.onNodeWithText(text(R.string.sec_keep_here)).assertDoesNotExist()
            compose.onNodeWithText(startsOverLater).assertDoesNotExist()

            state = state.copy(otherKey = OtherKeptKey.SHOWN)
            compose.waitForIdle()
            compose.onNodeWithText(startsOverLater).assertExists()
        }
    }

    @Test
    fun withNoKeeperOfItsKeyTheAppSaysThePaperIsTheOnlyCopy() {
        val state = SecurityState(loaded = true, recoveryKey = RecoveryKeyState.SET_UP, keyId = "0a0b0c0d", kept = Kept.NOT_KEPT, keepers = listOf(meals))
        securityScreen(state, SecurityActions())
        compose.onNodeWithText(text(R.string.sec_not_kept)).assertExists()
    }

    @Test
    fun whileTheKeptKeyCannotBeReadTheScreenDoesNotSayThatThePaperIsTheOnlyCopy() {
        var retries = 0
        val state = SecurityState(loaded = true, recoveryKey = RecoveryKeyState.SET_UP, keyId = "0a0b0c0d", kept = null)
        securityScreen(state, SecurityActions(onRetry = { retries++ }))

        compose.onNodeWithText(text(R.string.sec_kept_unsure)).assertExists()
        compose.onNodeWithText(text(R.string.sec_not_kept)).assertDoesNotExist()
        compose.onNodeWithText(text(R.string.sec_keep_here)).assertDoesNotExist()
        tap(text(R.string.sec_try_again))
        assertEquals(1, retries)
    }

    @Test
    fun whileTheKeptKeyCannotBeReadTheScreenStillNamesTheAppThatKeepsIt() {
        val opened = mutableListOf<KeeperApp>()
        var retries = 0
        val state = SecurityState(loaded = true, recoveryKey = RecoveryKeyState.SET_UP, keyId = "0a0b0c0d", kept = null, keepers = listOf(water, meals))
        securityScreen(state, SecurityActions(onOpenKeeper = { opened += it }, onRetry = { retries++ }))

        compose.onNodeWithText(text(R.string.sec_kept_unsure)).assertExists()
        compose.onNodeWithText(compose.activity.getString(R.string.sec_kept_in, "Water")).assertExists()
        tap(compose.activity.getString(R.string.sec_open_keeper, "Water"))
        assertEquals("only the keeper of this app's key", listOf(water), opened)
        compose.onNodeWithText(compose.activity.getString(R.string.sec_open_keeper, "Meals")).assertDoesNotExist()
        tap(text(R.string.sec_try_again))
        assertEquals(1, retries)
    }

    @Test
    fun anAppLockWhoseStateNobodyCanTellIsNotCalledOff() {
        securityScreen(SecurityState(loaded = true, recoveryKey = RecoveryKeyState.SET_UP, keyId = "0a0b0c0d", appLockUnsure = true), SecurityActions())

        compose.onNodeWithText(text(R.string.sec_security_lock_unsure)).assertExists()
        compose.onNodeWithText(text(R.string.sec_security_lock_off)).assertDoesNotExist()
    }

    @Test
    fun whileTheKeysCannotBeReadTheListDoesNotSayThatThereAreNone() {
        securityScreen(SecurityState(loaded = true, recoveryKey = RecoveryKeyState.SET_UP, keyId = "0a0b0c0d", keysUnsure = true), SecurityActions())

        compose.onNodeWithText(text(R.string.sec_keys_unsure)).assertExists()
        compose.onNodeWithText(text(R.string.sec_no_keys)).assertDoesNotExist()
    }

    @Test
    fun aListThatMayLackAKeySaysSoUnderTheKeysItHas() {
        val keys = listOf(KeyRow(HardwareKeyKind.BACKGROUND, SecurityLevel.TEE))
        securityScreen(SecurityState(loaded = true, recoveryKey = RecoveryKeyState.SET_UP, keyId = "0a0b0c0d", keys = keys, keysUnsure = true), SecurityActions())

        compose.onNodeWithText(text(R.string.sec_level_tee)).assertExists()
        compose.onNodeWithText(text(R.string.sec_keys_unsure)).assertExists()
    }

    @Test
    fun anAppWithNoKeysSaysSo() {
        securityScreen(SecurityState(loaded = true), SecurityActions())

        compose.onNodeWithText(text(R.string.sec_no_keys)).assertExists()
        compose.onNodeWithText(text(R.string.sec_keys_unsure)).assertDoesNotExist()
    }

    @Test
    fun aResetAppLockAndADamagedFileOfferTheKeysOfAKeeperOfTheSameKey() {
        val asked = mutableListOf<KeeperApp>()
        val state = SecurityState(
            loaded = true,
            recoveryKey = RecoveryKeyState.SET_UP,
            keyId = "0a0b0c0d",
            kept = Kept.NOT_KEPT,
            keepers = listOf(water, meals),
            needsRepair = true,
            appLock = AppLockState.RESET,
        )
        securityScreen(state, SecurityActions(onGetKeys = { asked += it }))
        compose.onAllNodes(hasText(compose.activity.getString(R.string.sec_get_keys_from, "Water"))).fetchSemanticsNodes().let {
            assertEquals("one in the repair section, one under the app lock", 2, it.size)
        }
        compose.onNodeWithText(compose.activity.getString(R.string.sec_get_keys_from, "Meals")).assertDoesNotExist()
    }

    @Test
    fun aDamagedRecordWhoseShortNameIsUnknownOffersEveryKeeper() {
        val asked = mutableListOf<KeeperApp>()
        val state = SecurityState(
            loaded = true,
            recoveryKey = RecoveryKeyState.SET_UP,
            keyId = null,
            kept = Kept.NOT_KEPT,
            keepers = listOf(water, meals),
            needsRepair = true,
        )
        securityScreen(state, SecurityActions(onGetKeys = { asked += it }))
        // ADR 0041, point 14: the app cannot tell its own key, so every keeper is offered.
        tap(compose.activity.getString(R.string.sec_get_keys_from_with_key, "Meals", "01020304"))
        tap(compose.activity.getString(R.string.sec_get_keys_from_with_key, "Water", "0a0b0c0d"))
        assertEquals(listOf(meals, water), asked)
    }

    @Test
    fun afterNotNowTheDoneScreenNamesTheAppThatKeepsTheKeyInsteadOfTheOnlyCopy() {
        compose.setContent { ShkTheme { EnterContent(FlowDone(Kept.NOT_KEPT, keptIn = listOf("Water")), false, EnterActions()) } }
        compose.onNodeWithText(compose.activity.getString(R.string.sec_kept_in, "Water")).assertExists()
        compose.onNodeWithText(text(R.string.sec_done_not_kept)).assertDoesNotExist()
    }

    @Test
    fun withNoOtherKeeperTheDoneScreenSaysThePaperIsTheOnlyCopy() {
        compose.setContent { ShkTheme { EnterContent(FlowDone(Kept.NOT_KEPT), false, EnterActions()) } }
        compose.onNodeWithText(text(R.string.sec_done_not_kept)).assertExists()
    }

    @Test
    fun theDoneScreenSaysWhenNobodyCanTellWhetherThePhoneKeepsTheKey() {
        compose.setContent { ShkTheme { EnterContent(FlowDone(kept = null), false, EnterActions()) } }
        compose.onNodeWithText(text(R.string.sec_done_unsure)).assertExists()
        compose.onNodeWithText(text(R.string.sec_done_kept)).assertDoesNotExist()
        compose.onNodeWithText(text(R.string.sec_done_not_kept)).assertDoesNotExist()
    }

    @Test
    fun aFlowThatCannotTellWhetherTheKeysAreStoredSaysToKeepThePaper() {
        compose.setContent { ShkTheme { CreateContent(FlowFailed(SecurityProblem.CANNOT_TELL), false, CreateActions()) } }
        compose.onNodeWithText(text(R.string.sec_unsure_title)).assertExists()
        compose.onNodeWithText(text(R.string.sec_problem_cannot_tell)).assertExists()
        compose.onNodeWithText(text(R.string.sec_failed_title)).assertDoesNotExist()
        assertTrue("Keep the paper" in text(R.string.sec_problem_cannot_tell))
    }

    @Test
    fun gettingTheKeysSaysWhenNobodyCanTellWhetherTheyAreStored() {
        compose.setContent { ShkTheme { GetKeysContent(GetKeysFailed(GetKeysProblem.CANNOT_TELL), "Water", false, GetKeysActions()) } }
        compose.onNodeWithText(text(R.string.sec_unsure_title)).assertExists()
        compose.onNodeWithText(text(R.string.sec_get_keys_cannot_tell)).assertExists()
        compose.onNodeWithText(text(R.string.sec_failed_title)).assertDoesNotExist()
    }

    @Test
    fun anotherAppThatKeepsTheKeyIsNamedAlsoWhenThisOneCannotTell() {
        compose.setContent { ShkTheme { EnterContent(FlowDone(kept = null, keptIn = listOf("Water")), false, EnterActions()) } }
        compose.onNodeWithText(compose.activity.getString(R.string.sec_kept_in, "Water")).assertExists()
        compose.onNodeWithText(text(R.string.sec_done_unsure)).assertDoesNotExist()
    }

    @Test
    fun afterASetupThatStoppedTheSentenceIsNotShown() {
        securityScreen(RecoveryKeyState.UNFINISHED)
        compose.onNodeWithText(text(R.string.sec_no_key_other_app)).assertDoesNotExist()
    }

    @Test
    fun inAnUnfinishedSetupNobodyStartsOverWhileTheKeptKeyCannotBeRead() {
        var retries = 0
        var enters = 0
        val state = SecurityState(loaded = true, recoveryKey = RecoveryKeyState.UNFINISHED, kept = null)
        securityScreen(state, SecurityActions(onRetry = { retries++ }, onEnter = { enters++ }))

        compose.onNodeWithText(text(R.string.sec_kept_unsure)).assertExists()
        compose.onNodeWithText(text(R.string.sec_start_over)).assertDoesNotExist()
        tap(text(R.string.sec_try_again))
        tap(text(R.string.sec_finish))
        assertEquals(1, retries)
        assertEquals("the words help all the same", 1, enters)
    }

    @Test
    fun aMissingKeyFileBesideADamagedOneAsksForTheWordsOnce() {
        var enters = 0
        val state = SecurityState(loaded = true, recoveryKey = RecoveryKeyState.SET_UP, needsRepair = true, keysAreMissing = true)
        securityScreen(state, SecurityActions(onEnter = { enters++ }))

        compose.onNodeWithText(text(R.string.sec_section_missing)).assertDoesNotExist()
        compose.onNodeWithText(text(R.string.sec_show_enter)).assertDoesNotExist()
        tap(text(R.string.sec_repair_button))
        assertEquals(1, enters)
    }

    @Test
    fun withARecoveryKeyTheSentenceIsNotShown() {
        securityScreen(RecoveryKeyState.SET_UP)
        compose.onNodeWithText(text(R.string.sec_no_key_other_app)).assertDoesNotExist()
    }

    /** In an unfinished setup, the damaged key of the files can be the one that the words give. */
    @Test
    fun nobodyIsToldThatNoWordsHelpWhileTheyMay() {
        var shown by mutableStateOf(SecurityState())
        compose.setContent { ShkTheme { SecurityContent(shown, previewBuild = false, actions = SecurityActions()) } }
        for (recoveryKey in listOf(RecoveryKeyState.UNFINISHED, RecoveryKeyState.SET_UP)) for (needsRepair in listOf(true, false)) {
            shown = SecurityState(loaded = true, recoveryKey = recoveryKey, needsRepair = needsRepair, filesCanBeGivenUp = true)
            compose.waitForIdle()
            val wordsMayHelp = recoveryKey == RecoveryKeyState.UNFINISHED && needsRepair
            compose.onAllNodes(hasText(text(R.string.sec_give_up_text_words))).assertCountEquals(if (wordsMayHelp) 1 else 0)
            compose.onAllNodes(hasText(text(R.string.sec_give_up_text))).assertCountEquals(if (wordsMayHelp) 0 else 1)
        }
    }
}

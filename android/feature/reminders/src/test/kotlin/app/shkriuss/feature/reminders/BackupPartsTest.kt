package app.shkriuss.feature.reminders

import android.app.Application
import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import app.shkriuss.core.design.ShkTheme
import app.shkriuss.core.security.AppLockLine
import app.shkriuss.core.security.KeysNow
import app.shkriuss.core.security.RecoveryKeyLine
import app.shkriuss.core.security.rememberRecoveryKeyFirstNeedState
import app.shkriuss.feature.reminders.ui.BackupAndSecuritySections
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode

/**
 * The sections "Backup" and "Security" of Settings before the keys were
 * read (docs/apps/reminders/spec.md, "As in Water"). What they show then
 * and what each row opens is in `RemindersBackupScreensTest` of `app/reminders`.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BackupPartsTest {
    private val compose = createAndroidComposeRule<ComponentActivity>()

    /** The plain activity of the test is in no manifest, so it is added to Robolectric's package manager first. */
    private val plainActivity = object : ExternalResource() {
        override fun before() {
            val app: Application = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(plainActivity).around(compose)

    @Test
    fun theSectionsShowNothingUntilTheKeysWereRead() {
        var keys by mutableStateOf<KeysNow?>(null)
        compose.setContent {
            ShkTheme { Column { BackupAndSecuritySections(keys, rememberRecoveryKeyFirstNeedState()) } }
        }
        compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text)).assertCountEquals(0)

        keys = KeysNow(RecoveryKeyLine.NOT_SET_UP, AppLockLine.OFF)

        listOf("Backup", "Make a backup", "Restore a backup", "Security", "Recovery key", "App lock").forEach {
            compose.onNode(hasText(it)).assertExists()
        }
    }
}

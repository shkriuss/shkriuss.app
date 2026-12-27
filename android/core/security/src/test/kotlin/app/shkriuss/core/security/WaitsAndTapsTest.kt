package app.shkriuss.core.security

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.editableText
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import app.shkriuss.core.testing.hasError
import app.shkriuss.core.testing.readsAs
import app.shkriuss.core.testing.row
import app.shkriuss.core.testing.rowMatcher
import app.shkriuss.core.testing.tap
import app.shkriuss.core.testing.waitFor
import app.shkriuss.core.testing.waitForGone
import app.shkriuss.core.testing.waitForText
import app.shkriuss.core.testing.words
import kotlin.concurrent.thread
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

/**
 * The waits and taps of `core/testing`, on which the screen tests of every
 * app rely, on sample items: what each one finds, and that it fails when
 * the thing is not there. It is here because `core/testing` itself has no
 * Compose.
 */
@RunWith(RobolectricTestRunner::class)
class WaitsAndTapsTest {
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

    /** The names of the items that were tapped, in order. */
    private val tapped = mutableListOf<String>()

    /** An item that can be tapped while it is [enabled], shows [text] and is labelled [label], when they are given. */
    @Composable
    private fun Item(name: String, text: String? = null, label: String? = null, enabled: Boolean = true) {
        Box(Modifier.size(48.dp).clickable(enabled = enabled) { tapped += name }.semantics { label?.let { contentDescription = it } }) {
            text?.let { BasicText(it) }
        }
    }

    /** A field that can be tapped, and in which [text] was typed. */
    @Composable
    private fun Field(text: String) {
        Box(Modifier.size(48.dp).clickable { tapped += "field" }.semantics { editableText = AnnotatedString(text) })
    }

    // Waits.

    @Test
    fun aWaitSeesWhatAnotherThreadBringsLater() {
        var shown by mutableStateOf(false)
        compose.setContent { BasicText(if (shown) "Loaded" else "Loading") }
        thread {
            Thread.sleep(200)
            shown = true
        }
        compose.waitForText("Loaded")
        compose.waitForGone(hasText("Loading"))
    }

    @Test
    fun aWaitForWhatNeverComesFails() {
        compose.setContent { BasicText("Loading") }
        assertThrows(ComposeTimeoutException::class.java) { compose.waitForText("Load") }
        compose.waitForText("Load", substring = true)
    }

    @Test
    fun aWaitForWhatNeverGoesFails() {
        compose.setContent { BasicText("Loading") }
        assertThrows(ComposeTimeoutException::class.java) { compose.waitForGone(hasText("Loading")) }
    }

    @Test
    fun aWaitFindsAPartOfAnItemOnlyInTheUnmergedTree() {
        compose.setContent { Box(Modifier.clickable { }) { BasicText("Part", Modifier.testTag("part")) } }
        compose.waitFor(hasTestTag("part"), useUnmergedTree = true)
        compose.onAllNodes(hasTestTag("part")).assertCountEquals(0)
    }

    // Taps.

    @Test
    fun aTapFindsAShownTextALabelAndTheWordsOfAString() {
        compose.setContent {
            Column {
                Item("text", text = "Add")
                Item("label", label = "More options")
                Item("string", text = words(R.string.sec_done))
            }
        }
        compose.tap("Add")
        compose.tap("More options")
        compose.tap(R.string.sec_done)
        compose.tap("More", substring = true)
        assertThrows(ComposeTimeoutException::class.java) { compose.tap("Ad") }
        assertEquals(listOf("text", "label", "string", "label"), tapped)
    }

    @Test
    fun aTapLeavesOutAFieldAndATextThatCannotBeTapped() {
        compose.setContent {
            Column {
                BasicText("Milk")
                Field("Milk")
                Item("row", text = "Milk")
            }
        }
        compose.tap("Milk")
        assertEquals(listOf("row"), tapped)
    }

    @Test
    fun aTapFailsWhenOnlyAFieldMatches() {
        compose.setContent { Field("Milk") }
        assertThrows(ComposeTimeoutException::class.java) { compose.tap(hasText("Milk")) }
        assertEquals(emptyList<String>(), tapped)
    }

    @Test
    fun aTapWaitsUntilTheItemIsEnabled() {
        var enabled by mutableStateOf(false)
        // Compose runs the action of a disabled item too, so the name says in which state it was tapped.
        compose.setContent { Item(if (enabled) "enabled" else "disabled", text = "Continue", enabled = enabled) }
        thread {
            Thread.sleep(200)
            enabled = true
        }
        compose.tap("Continue")
        assertEquals(listOf("enabled"), tapped)
    }

    @Test
    fun aTapFailsWhenTheItemStaysDisabled() {
        compose.setContent { Item("button", text = "Continue", enabled = false) }
        assertThrows(ComposeTimeoutException::class.java) { compose.tap("Continue") }
        assertEquals(emptyList<String>(), tapped)
    }

    @Test
    fun aTapFailsWhenTwoThingsMatch() {
        compose.setContent {
            Column {
                Item("first", text = "Milk")
                Item("second", label = "Milk")
            }
        }
        assertThrows(AssertionError::class.java) { compose.tap("Milk") }
        assertEquals(emptyList<String>(), tapped)
    }

    // What TalkBack reads.

    @Test
    fun aRowIsFoundByTheStartOfItsWordsAndOnlyIfItCanBeTapped() {
        compose.setContent {
            Column {
                Item("row", label = "Food, 12.00 GEL")
                Box(Modifier.size(48.dp).semantics { contentDescription = "Food, a heading" })
                Item("other", label = "Seafood, 3.00 GEL")
            }
        }
        compose.row("Food, ").assertExists()
        compose.tap(rowMatcher("Food, "))
        assertEquals(listOf("row"), tapped)
        compose.onAllNodes(rowMatcher("12.00")).assertCountEquals(0)
        compose.onAllNodes(readsAs("Food, a heading")).assertCountEquals(1)
        compose.onAllNodes(readsAs("Food")).assertCountEquals(0)
    }

    @Test
    fun anErrorIsFoundByItsExactWords() {
        compose.setContent { Box(Modifier.size(48.dp).semantics { error("Type a number") }) }
        compose.onAllNodes(hasError("Type a number")).assertCountEquals(1)
        compose.onAllNodes(hasError("Type")).assertCountEquals(0)
    }
}

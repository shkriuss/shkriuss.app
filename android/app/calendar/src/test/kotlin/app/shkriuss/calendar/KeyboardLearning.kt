package app.shkriuss.calendar

import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.performSemanticsAction
import app.shkriuss.core.testing.words
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue

/**
 * The field [label], once it has the focus, asks the keyboard not to learn
 * what is typed, and still lets it suggest
 * (docs/apps/calendar/spec.md, "As in the other apps").
 */
fun ComposeTestRule.assertTheKeyboardDoesNotLearn(label: Int) {
    val field = onNode(field(words(label)))
    field.performSemanticsAction(SemanticsActions.RequestFocus)
    field.assertIsFocused()
    waitForIdle()
    val info = EditorInfo()
    runOnUiThread { checkNotNull(rootViews().asReversed().firstNotNullOfOrNull(::textEditor)) { "No field has the focus" }.onCreateInputConnection(info) }
    assertTrue("${words(label)}: no learning", info.imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING != 0)
    assertEquals("${words(label)}: suggestions stay", 0, info.inputType and InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS)
}

/**
 * The root view of every window of the app. Android keeps them in
 * `WindowManagerGlobal`, which it does not show to apps, so the test reads
 * it by reflection.
 */
@Suppress("UNCHECKED_CAST")
private fun rootViews(): List<View> {
    val global = Class.forName("android.view.WindowManagerGlobal")
    val instance = global.getMethod("getInstance").invoke(null)
    return (global.getDeclaredField("mViews").apply { isAccessible = true }.get(instance) as List<View>).toList()
}

/** The view that takes the keyboard's input: a Compose view, once one of its fields has the focus. */
private fun textEditor(view: View): View? {
    if (view.onCheckIsTextEditor()) return view
    if (view is ViewGroup) {
        for (index in 0 until view.childCount) textEditor(view.getChildAt(index))?.let { return it }
    }
    return null
}

package app.shkriuss.catalog

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.performSemanticsAction

/**
 * A tap as TalkBack makes it, for the screenshot tests. A touch would
 * spread a ripple first: Robolectric paints each of its steps, 13 whole
 * windows for one tap, and no screenshot shows them. Tests that check
 * taps themselves, such as [CatalogScreenTest], touch the screen.
 */
fun SemanticsNodeInteraction.tapAsTalkBack(): SemanticsNodeInteraction = performSemanticsAction(SemanticsActions.OnClick)

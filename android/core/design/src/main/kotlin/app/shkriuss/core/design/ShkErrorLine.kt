package app.shkriuss.core.design

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics

/**
 * One line that says what went wrong, in the error colour: that a field
 * was refused, such as "Choose at least one day.", or that a save failed.
 * It stands under the field or above the button it is about, and the
 * screen shows it only while it is true.
 *
 * TalkBack announces it when it appears, once and politely. For the error
 * of a [ShkTextField], give the field its error text. For content that
 * could not be shown at all, use a [ShkErrorState].
 */
@Composable
fun ShkErrorLine(text: String, modifier: Modifier = Modifier) {
    ShkText(
        text = text,
        color = ShkTheme.colors.error,
        modifier = modifier.semantics { liveRegion = LiveRegionMode.Polite },
    )
}

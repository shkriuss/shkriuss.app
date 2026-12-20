package app.shkriuss.core.design

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo

/**
 * A circle that turns while something is on its way and no words fit
 * beside it, such as in the square of a photo that is being made. Where
 * there is room for words, use a [ShkLoadingState], which draws the same
 * circle with its text under it.
 *
 * [label] says what is on its way, such as "Adding a photo". TalkBack
 * reads it and "in progress" as one item, never "in progress" alone. It
 * is not a live region: when it appears, announce what is happening once
 * in words elsewhere on the screen.
 *
 * It is the accent colour on no track, and keeps Material 3's size, 40dp,
 * at every font size.
 */
@Composable
fun ShkProgressCircle(label: String, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier.clearAndSetSemantics {
            contentDescription = label
            progressBarRangeInfo = ProgressBarRangeInfo.Indeterminate
        },
    ) {
        CircularProgressIndicator(color = ShkTheme.colors.accent, trackColor = Color.Transparent)
    }
}

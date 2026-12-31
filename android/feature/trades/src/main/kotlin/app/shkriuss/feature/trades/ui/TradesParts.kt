package app.shkriuss.feature.trades.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import app.shkriuss.core.design.ShkCard
import app.shkriuss.core.design.ShkExtendedFloatingActionButton
import app.shkriuss.core.design.ShkSpacing
import app.shkriuss.core.design.ShkText
import app.shkriuss.core.design.ShkTextStyle
import app.shkriuss.core.design.ShkTheme
import app.shkriuss.feature.trades.R

/** What TalkBack reads for a row that a tap opens: [spoken] as one item, and what a tap does, [action], such as "Edit". */
internal fun Modifier.spokenRow(spoken: String, action: String, onClick: () -> Unit): Modifier =
    semantics { contentDescription = spoken }.actionName(action, onClick)

/** Names what a tap does, [onClick], for TalkBack: "Double-tap to edit" for the [action] "Edit". */
internal fun Modifier.actionName(action: String, onClick: () -> Unit): Modifier = semantics {
    onClick(label = action) {
        onClick()
        true
    }
}

/** A card of sums, of a trade or of a currency in Results: [title], and [lines] under it. TalkBack reads it as one item, [spoken]. */
@Composable
internal fun SumsCard(title: String, lines: List<String>, spoken: String) {
    ShkCard(
        modifier = Modifier
            .padding(top = ShkSpacing.Small)
            .clearAndSetSemantics { contentDescription = spoken },
    ) {
        ShkText(text = title, style = ShkTextStyle.Subtitle)
        lines.forEach { ShkText(text = it, color = ShkTheme.colors.textSecondary) }
    }
}

/** The floating button **New trade** or **Add a buy or sell**. [onHeight] gets its height, so the end of a list can scroll clear of it. */
@Composable
internal fun AddButton(@StringRes text: Int, onClick: () -> Unit, onHeight: (Int) -> Unit) {
    ShkExtendedFloatingActionButton(
        text = stringResource(text),
        icon = painterResource(R.drawable.trades_icon_add),
        onClick = onClick,
        modifier = Modifier.onSizeChanged { onHeight(it.height) },
    )
}

/** Room under the last row of a list, so it can scroll clear of the floating button. */
internal fun LazyListScope.roomForButton(height: Dp) {
    item(key = ROOM_FOR_BUTTON) { Spacer(Modifier.height(height)) }
}

/** The key of the room under the last row. No record has it as its `id`. */
private const val ROOM_FOR_BUTTON = "room-for-button"

package app.shkriuss.feature.repairs.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import app.shkriuss.core.design.ShkExtendedFloatingActionButton
import app.shkriuss.feature.repairs.R

/** What TalkBack reads for a row that a tap opens: [spoken] as one item, and what a tap does, [action], such as "Edit". */
internal fun Modifier.spokenRow(spoken: String, action: String, onClick: () -> Unit): Modifier = semantics {
    contentDescription = spoken
    onClick(label = action) {
        onClick()
        true
    }
}

/** The floating button **New thing** or **Add an entry**. [onHeight] gets its height, so the end of a list can scroll clear of it. */
@Composable
internal fun AddButton(@StringRes text: Int, onClick: () -> Unit, onHeight: (Int) -> Unit) {
    ShkExtendedFloatingActionButton(
        text = stringResource(text),
        icon = painterResource(R.drawable.repairs_icon_add),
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

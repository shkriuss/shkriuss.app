package app.shkriuss.feature.drive.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.LayoutDirection
import app.shkriuss.core.design.ShkEmptyState
import app.shkriuss.core.design.ShkErrorState
import app.shkriuss.core.design.ShkLoadingState
import app.shkriuss.core.design.ShkScreen
import app.shkriuss.core.design.ShkSnackbarHostState
import app.shkriuss.core.design.ShkStateAction
import app.shkriuss.core.design.ShkText
import app.shkriuss.core.design.ShkTopBar
import app.shkriuss.core.photos.files.FileState
import app.shkriuss.feature.drive.DriveItem
import app.shkriuss.feature.drive.FileKind
import app.shkriuss.feature.drive.FileScreen
import app.shkriuss.feature.drive.FileStateNow
import app.shkriuss.feature.drive.FileText
import app.shkriuss.feature.drive.Loading
import app.shkriuss.feature.drive.R
import app.shkriuss.feature.drive.TextPieces

/**
 * One file, or "Choose a file." beside the list while none is open
 * (docs/apps/drive/spec.md, "A file"): its name in the top bar, with the
 * menu of its row, and its text, or its icon, its kind and its size, with
 * **Save a copy**. [onBack] closes it, under 840dp.
 */
@Composable
internal fun FilePane(
    screen: FileScreen?,
    models: DriveModels,
    documents: DriveDocuments,
    format: DriveFormat,
    snackbar: ShkSnackbarHostState?,
    onBack: (() -> Unit)?,
) {
    if (screen == null) {
        ShkScreen(snackbarHostState = snackbar) { ShkEmptyState(title = stringResource(R.string.drive_choose_file), modifier = Modifier.weight(1f)) }
        return
    }
    // While the database cannot be read, the top bar keeps the name it showed.
    var name by remember { mutableStateOf("") }
    val file = screen.file
    if (file != null) name = file.name
    val state = file?.let { fileStateOf(it, models).value }
    val text = screen.text as? FileText.Shown
    // Here, so that the text is where it was when it is read again.
    val textPlace = rememberLazyListState()
    ShkScreen(
        topBar = {
            ShkTopBar(
                title = name,
                onBack = onBack,
                menuItems = file?.let { itemActions(it, canCopy = state?.canCopy == true, models, documents) }.orEmpty().map { it.asMenuItem() },
            )
        },
        snackbarHostState = snackbar,
    ) {
        when {
            screen.loading == Loading.FAILED -> ShkErrorState(title = stringResource(R.string.drive_could_not_open), modifier = Modifier.weight(1f))
            file == null -> Unit
            file.kind == FileKind.TEXT && screen.text == null && (state == null || state.state == FileState.READY) ->
                ShkLoadingState(text = stringResource(R.string.drive_opening), modifier = Modifier.weight(1f))
            text != null && text.pieces.count > 0 -> TextOfFile(text.pieces, textPlace, Modifier.weight(1f))
            else -> AboutFile(file, state, screen.text, documents, format, Modifier.weight(1f))
        }
    }
}

/** The lines of a text under each other, each in its own direction. They cannot be changed or selected. */
@Composable
private fun TextOfFile(text: TextPieces, place: LazyListState, modifier: Modifier) {
    LazyColumn(modifier.fillMaxWidth(), state = place) {
        items(text.count) { index ->
            val direction = if (text.isRightToLeft(index)) LayoutDirection.Rtl else LayoutDirection.Ltr
            CompositionLocalProvider(LocalLayoutDirection provides direction) { ShkText(text[index], Modifier.fillMaxWidth()) }
        }
    }
}

/** What Drive shows of a file that it does not show itself: its icon, name, kind and size, or why it cannot be opened, and **Save a copy**. */
@Composable
private fun AboutFile(file: DriveItem, state: FileStateNow?, text: FileText?, documents: DriveDocuments, format: DriveFormat, modifier: Modifier) {
    val line = format.openFileLine(file, state?.state)
    val why = when {
        format.cannotOpen(state?.state) != null -> null
        file.kind == FileKind.OTHER -> R.string.drive_cannot_open_kind
        text == FileText.TooLarge -> R.string.drive_too_large_to_show
        text == FileText.CannotShow -> R.string.drive_cannot_show
        else -> null
    }
    ShkEmptyState(
        title = file.name,
        body = if (why == null) line else stringResource(R.string.drive_two_lines, line, stringResource(why)),
        icon = painterResource(iconOf(file.kind)),
        action = if (state?.canCopy == true) ShkStateAction(stringResource(R.string.drive_save_copy)) { documents.saveCopy(file) } else null,
        modifier = modifier,
    )
}

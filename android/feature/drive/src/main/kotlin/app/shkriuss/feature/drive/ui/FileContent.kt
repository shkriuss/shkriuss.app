package app.shkriuss.feature.drive.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import app.shkriuss.core.design.ShkEmptyState
import app.shkriuss.core.design.ShkErrorState
import app.shkriuss.core.design.ShkScreen
import app.shkriuss.core.design.ShkSnackbarHostState
import app.shkriuss.core.design.ShkStateAction
import app.shkriuss.core.design.ShkTopBar
import app.shkriuss.feature.drive.DriveItem
import app.shkriuss.feature.drive.FileKind
import app.shkriuss.feature.drive.FileScreen
import app.shkriuss.feature.drive.FileStateNow
import app.shkriuss.feature.drive.Loading
import app.shkriuss.feature.drive.R

/**
 * One file, or "Choose a file." beside the list while none is open
 * (docs/apps/drive/spec.md, "A file"): its name in the top bar, with the
 * menu of its row, and its icon, its kind and its size, with **Save a
 * copy**. [onBack] closes it, under 840dp.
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
            file != null -> AboutFile(file, state, documents, format, Modifier.weight(1f))
        }
    }
}

/** What Drive shows of a file that it does not open: its icon, name, kind and size, or why it cannot be opened, and **Save a copy**. */
@Composable
private fun AboutFile(file: DriveItem, state: FileStateNow?, documents: DriveDocuments, format: DriveFormat, modifier: Modifier) {
    val line = format.openFileLine(file, state?.state)
    val isUnknown = file.kind == FileKind.OTHER && format.cannotOpen(state?.state) == null
    ShkEmptyState(
        title = file.name,
        body = if (isUnknown) stringResource(R.string.drive_two_lines, line, stringResource(R.string.drive_cannot_open_kind)) else line,
        icon = painterResource(iconOf(file.kind)),
        action = if (state?.canCopy == true) ShkStateAction(stringResource(R.string.drive_save_copy)) { documents.saveCopy(file) } else null,
        modifier = modifier,
    )
}

package app.shkriuss.feature.drive.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import app.shkriuss.core.design.ShkDialog
import app.shkriuss.core.design.ShkDialogAction
import app.shkriuss.core.design.ShkDivider
import app.shkriuss.core.design.ShkListItem
import app.shkriuss.core.design.ShkProgressBar
import app.shkriuss.core.design.ShkSpacing
import app.shkriuss.core.design.ShkText
import app.shkriuss.core.design.ShkTextButton
import app.shkriuss.core.design.ShkTextStyle
import app.shkriuss.core.design.ShkTheme
import app.shkriuss.core.photos.files.Adding
import app.shkriuss.core.photos.files.FileBeingAdded
import app.shkriuss.feature.drive.AddingViewModel
import app.shkriuss.feature.drive.R

/**
 * The line of adding, above the list in every folder
 * (docs/apps/drive/spec.md, "The line of adding"): "Adding 3 of 12", the
 * name, a bar once the picker gave the size, and **Stop**. Once it ended and
 * something has to be said, those words with **Show** and **Close**. It
 * takes at most two fifths of the window and scrolls then, so that the list
 * keeps the rest. One that [isInList] is the first thing in the list, scrolls
 * with the rows, and is as high as it is: in a low window, only while it
 * counts.
 *
 * TalkBack announces a new file, and not each step of the bar.
 */
@Composable
internal fun AddingLine(model: AddingViewModel, format: DriveFormat, isInList: Boolean) {
    val line = model.line.collectAsState().value ?: return
    val height = if (isInList) Modifier else Modifier.heightIn(max = shareOfWindow(LINE_SHARE)).verticalScroll(rememberScrollState())
    Column(Modifier.fillMaxWidth().then(height)) {
        val now = line.now
        if (line.interrupted > 0) Announced(format.interrupted(line.interrupted))
        if (now != null) BeingAdded(now, line.asked, format) else format.linesOf(line).forEach { Announced(it) }
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            if (now != null) {
                ShkTextButton(text = stringResource(R.string.drive_stop), onClick = model::stop)
            } else {
                if (line.notAdded.isNotEmpty()) ShkTextButton(text = stringResource(R.string.drive_show), onClick = model::showNotAdded)
                ShkTextButton(text = stringResource(R.string.drive_close), onClick = model::close)
            }
        }
        ShkDivider(Modifier.padding(bottom = ShkSpacing.Medium))
    }
}

/** A sentence that TalkBack announces when it comes. */
@Composable
private fun Announced(text: String) {
    ShkText(text, Modifier.fillMaxWidth().padding(top = ShkSpacing.Small).semantics { liveRegion = LiveRegionMode.Polite })
}

/** The file that is being added: its number, its name once the picker said it, and how much of it is written. */
@Composable
private fun ColumnScope.BeingAdded(file: FileBeingAdded, asked: Int, format: DriveFormat) {
    val words = format.adding(file.number, asked)
    ShkText(
        text = words,
        style = ShkTextStyle.Subtitle,
        modifier = Modifier.fillMaxWidth().padding(top = ShkSpacing.Small).semantics { liveRegion = LiveRegionMode.Polite },
    )
    if (file.name.isNotEmpty()) ShkText(file.name, color = ShkTheme.colors.textSecondary)
    val size = file.size ?: return
    val fraction = if (size == 0L) 1f else (file.written.toDouble() / size).toFloat().coerceIn(0f, 1f)
    ShkProgressBar(value = fraction, label = words, valueText = format.percent(fraction), modifier = Modifier.padding(top = ShkSpacing.Small))
}

/** The dialog of **Show**: each file that was not added, and why. */
@Composable
internal fun NotAddedDialog(model: AddingViewModel, format: DriveFormat) {
    val line by model.line.collectAsState()
    val isOpen by model.showsNotAdded.collectAsState()
    val files = line?.notAdded?.ifEmpty { null } ?: return
    if (!isOpen) return
    ShkDialog(
        title = format.notAdded(files.size),
        confirmAction = ShkDialogAction(text = stringResource(R.string.drive_ok), onClick = {}),
        onDismissRequest = model::hideNotAdded,
    ) {
        // There can be a thousand of them.
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = shareOfWindow(LIST_SHARE))) {
            items(files) { ShkListItem(headline = it.name, supportingText = format.addProblem(it.problem)) }
        }
    }
}

/** "Drive keeps an encrypted copy": once, before the first picker. Only **Continue**, which [onContinue] is, counts as shown. */
@Composable
internal fun OriginalsDialog(onContinue: () -> Unit, onClose: () -> Unit) {
    ShkDialog(
        title = stringResource(R.string.drive_originals_title),
        text = stringResource(R.string.drive_originals_text),
        confirmAction = ShkDialogAction(text = stringResource(R.string.drive_continue), onClick = onContinue),
        onDismissRequest = onClose,
    )
}

/** [share] of the height of the window. */
@Composable
internal fun shareOfWindow(share: Float): Dp = with(LocalDensity.current) { (LocalWindowInfo.current.containerSize.height * share).toDp() }

private const val LINE_SHARE = 0.4f
private const val LIST_SHARE = 0.5f

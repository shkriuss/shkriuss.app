package app.shkriuss.feature.repairs.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import app.shkriuss.core.design.ShkDialog
import app.shkriuss.core.design.ShkDialogAction
import app.shkriuss.core.design.ShkSpacing
import app.shkriuss.core.design.ShkText
import app.shkriuss.core.design.ShkTextButton
import app.shkriuss.core.design.ShkTheme
import app.shkriuss.core.notify.Notify
import app.shkriuss.core.notify.NotifyState
import app.shkriuss.feature.repairs.R
import app.shkriuss.feature.repairs.RemindersViewModel

/**
 * The line at the top of Things and Next while a next one is still to
 * remind and notifications cannot show (docs/apps/repairs/spec.md,
 * "Things", point 2), with its button: **Allow**, which starts the
 * question, or **Open settings**, which opens Android's page. TalkBack
 * reads the line, then the button, before the rows. Nothing otherwise.
 */
@Composable
internal fun NotificationLine(model: RemindersViewModel) {
    val silence by model.silence.collectAsState()
    val words = when (silence) {
        null, NotifyState.Ready -> return
        NotifyState.NotAsked -> R.string.repairs_line_not_asked
        NotifyState.Denied -> R.string.repairs_line_denied
        NotifyState.ChannelOff -> R.string.repairs_line_channel_off
    }
    val context = LocalContext.current
    Column(
        modifier = Modifier.fillMaxWidth().padding(bottom = ShkSpacing.Small),
        verticalArrangement = Arrangement.spacedBy(ShkSpacing.ExtraSmall),
    ) {
        ShkText(text = stringResource(words), color = ShkTheme.colors.textSecondary)
        if (silence == NotifyState.NotAsked) {
            ShkTextButton(text = stringResource(R.string.repairs_allow), onClick = model::ask)
        } else {
            ShkTextButton(text = stringResource(R.string.repairs_open_settings), onClick = { context.startActivity(model.settingsIntent()) })
        }
    }
}

/**
 * The question for notifications: a dialog that explains, with
 * **Continue** and **Not now**. **Continue** starts Android's own question
 * for `Notify.PERMISSION`, and the answer, yes or no, is passed on. It is
 * drawn once, over whatever shows: a Save of the form can start it from
 * any place.
 */
@Composable
internal fun NotificationQuestion(model: RemindersViewModel) {
    val isAsking by model.isAsking.collectAsState()
    val androidAsks = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { model.answered() }
    if (!isAsking) return
    ShkDialog(
        title = stringResource(R.string.repairs_question_title),
        text = stringResource(R.string.repairs_question_text),
        // Each button closes the dialog.
        confirmAction = ShkDialogAction(text = stringResource(R.string.repairs_continue), onClick = { androidAsks.launch(Notify.PERMISSION) }),
        dismissAction = ShkDialogAction(text = stringResource(R.string.repairs_not_now), onClick = {}),
        onDismissRequest = model::closeQuestion,
    )
}

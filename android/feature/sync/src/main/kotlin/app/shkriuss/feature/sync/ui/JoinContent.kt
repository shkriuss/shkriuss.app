package app.shkriuss.feature.sync.ui

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.PersistableBundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import app.shkriuss.core.crypto.DeviceJoinRequest
import app.shkriuss.core.design.ShkFilledButton
import app.shkriuss.core.design.ShkListItem
import app.shkriuss.core.design.ShkScreen
import app.shkriuss.core.design.ShkSectionHeader
import app.shkriuss.core.design.ShkSpacing
import app.shkriuss.core.design.ShkText
import app.shkriuss.core.design.ShkTextButton
import app.shkriuss.core.design.ShkTextField
import app.shkriuss.core.design.ShkTextStyle
import app.shkriuss.core.design.ShkTheme
import app.shkriuss.core.design.ShkTonalButton
import app.shkriuss.core.design.ShkTopBar
import app.shkriuss.feature.sync.AddressStep
import app.shkriuss.feature.sync.CodeKind
import app.shkriuss.feature.sync.JoinLine
import app.shkriuss.feature.sync.JoinScreen
import app.shkriuss.feature.sync.JoinStep
import app.shkriuss.feature.sync.JoinViewModel
import app.shkriuss.feature.sync.R
import app.shkriuss.feature.sync.ServerAddress

/**
 * The join steps (docs/apps/sync/spec.md, "The join steps"): one step at
 * a time, each with a top bar and Back to the step before. They take the
 * whole screen, with no destinations, until the phone has joined. [sign]
 * opens the data app that a step 6 button names, with the request to sign.
 */
@Composable
internal fun JoinContent(model: JoinViewModel, format: SyncFormat, sign: (DeviceJoinRequest) -> Unit) {
    val screen by model.state.collectAsState()
    // Back from step 1, and from step 7 while it waits, leaves the app.
    BackHandler(enabled = screen.backOffered) { model.back() }
    // After `0A` for an older key, the same data app is asked again, by itself.
    LaunchedEffect(screen.askAgain) {
        val app = screen.askAgain ?: return@LaunchedEffect
        model.askedAgain()
        model.sign(app)?.let(sign)
    }
    when (screen.step) {
        JoinStep.START -> StartStep(screen, model)
        JoinStep.ADDRESS -> AddressStepContent(screen, model, format)
        JoinStep.HOW -> HowStep(screen, model)
        JoinStep.DEVICE_CODE -> DeviceCodeStep(screen, model, format)
        JoinStep.SETUP_CODE -> SetupCodeStep(screen, model, format)
        JoinStep.ALLOW -> AllowStep(screen, model, format, sign)
        JoinStep.JOINING -> JoiningStep(screen, model, format)
        JoinStep.DELETE_SETUP_CODE -> DeleteSetupCodeStep(screen, model)
    }
}

/** The frame of a step: its title as a heading, Back when the step offers it, and its content in one column that scrolls. */
@Composable
private fun Step(title: String, onBack: (() -> Unit)?, content: @Composable () -> Unit) {
    ShkScreen(topBar = { ShkTopBar(title = title, onBack = onBack) }, scrollable = true) {
        content()
    }
}

@Composable
private fun StartStep(screen: JoinScreen, model: JoinViewModel) {
    Step(stringResource(R.string.sync_app_name), onBack = null) {
        ShkText(stringResource(R.string.sync_join_intro))
        ShkFilledButton(
            text = stringResource(R.string.sync_join_a_server),
            onClick = model::start,
            modifier = Modifier.padding(top = ShkSpacing.Medium),
        )
        line(screen.line)?.let { ErrorLine(it) }
        DeleteSetupCodeLines(screen.deleteSetupCode, model::setupCodeDeleted)
    }
}

@Composable
private fun AddressStepContent(screen: JoinScreen, model: JoinViewModel, format: SyncFormat) {
    Step(stringResource(R.string.sync_server_address), onBack = { model.back() }) {
        ShkTextField(
            value = screen.address,
            onValueChange = model::setAddress,
            label = stringResource(R.string.sync_server_address),
            supportingText = if (screen.line == null) stringResource(R.string.sync_server_address_hint) else null,
            errorText = joinLineText(screen.line, format),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next, autoCorrectEnabled = false),
            keyboardActions = KeyboardActions(onNext = { model.enterAddress() }),
            keyboardLearns = false,
        )
        if (screen.busy) BusyLine(stringResource(R.string.sync_asking_the_server))
        ShkFilledButton(
            text = stringResource(R.string.sync_next),
            onClick = model::enterAddress,
            modifier = Modifier.padding(top = ShkSpacing.Medium),
        )
    }
}

@Composable
private fun HowStep(screen: JoinScreen, model: JoinViewModel) {
    Step(stringResource(R.string.sync_how_to_add), onBack = { model.back() }) {
        if (screen.hasAccount) {
            ShkListItem(
                headline = stringResource(R.string.sync_code_from_device),
                supportingText = stringResource(R.string.sync_code_from_device_line),
                onClick = { model.choose(CodeKind.DEVICE_CODE) },
            )
        } else {
            ShkText(stringResource(R.string.sync_no_devices_yet), modifier = Modifier.padding(bottom = ShkSpacing.Small))
        }
        ShkListItem(
            headline = stringResource(R.string.sync_setup_code_row),
            supportingText = stringResource(R.string.sync_setup_code_row_line),
            onClick = { model.choose(CodeKind.SETUP_CODE) },
        )
        line(screen.line)?.let { ErrorLine(it) }
    }
}

@Composable
private fun DeviceCodeStep(screen: JoinScreen, model: JoinViewModel, format: SyncFormat) {
    IgnoreObscuredTaps()
    Step(stringResource(R.string.sync_code_from_device), onBack = { model.back() }) {
        ShkTextField(
            value = screen.code,
            onValueChange = model::setCode,
            label = stringResource(R.string.sync_code),
            errorText = joinLineText(screen.line, format),
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.Characters,
                keyboardType = KeyboardType.Ascii,
                imeAction = ImeAction.Next,
                autoCorrectEnabled = false,
            ),
            keyboardActions = KeyboardActions(onNext = { model.enterCode() }),
            keyboardLearns = false,
        )
        ShkFilledButton(
            text = stringResource(R.string.sync_next),
            onClick = model::enterCode,
            modifier = Modifier.padding(top = ShkSpacing.Medium),
        )
    }
}

@Composable
private fun SetupCodeStep(screen: JoinScreen, model: JoinViewModel, format: SyncFormat) {
    BlockScreenshots()
    IgnoreObscuredTaps()
    val context = LocalContext.current
    val label = stringResource(R.string.sync_setup_code_clip)
    val copyLabel = stringResource(R.string.sync_copy_setup_code)
    val copied = remember { CopiedCode() }
    TakeCopiedCodeBack(copied)
    Step(stringResource(R.string.sync_setup_code), onBack = { model.back() }) {
        val code = screen.setupCode
        if (code != null) {
            CodeGroups(code, format)
            ShkText(stringResource(R.string.sync_setup_code_save), modifier = Modifier.padding(top = ShkSpacing.Medium))
            ShkTonalButton(
                text = stringResource(R.string.sync_copy),
                onClick = { copied.at = copySensitive(context, label, code) },
                modifier = Modifier
                    .padding(top = ShkSpacing.Medium)
                    .semantics { contentDescription = copyLabel },
            )
        } else if (screen.busy) {
            BusyLine(stringResource(R.string.sync_making_the_code))
        }
        joinLineText(screen.line, format)?.let { ErrorLine(it) }
        if (screen.line == JoinLine.WrongSetupCode) ShkText(stringResource(R.string.sync_check_setup_code))
        if (screen.canTryAgain) ShkTextButton(stringResource(R.string.sync_try_again), onClick = model::tryAgain)
        ShkFilledButton(
            text = stringResource(R.string.sync_continue),
            onClick = model::continueWithSetupCode,
            enabled = code != null,
            modifier = Modifier.padding(top = ShkSpacing.Medium),
        )
    }
}

/**
 * Puts [code] on the clipboard, marked sensitive, so that Android does not
 * show it in its preview of what was copied. Gives the time Android set on
 * the clip, which names it later, or null if there is no clipboard.
 */
private fun copySensitive(context: Context, label: String, code: String): Long? {
    val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return null
    val clip = ClipData.newPlainText(label, code)
    clip.description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
    clipboard.setPrimaryClip(clip)
    return clipboard.primaryClipDescription?.timestamp
}

/** The setup code this step put on the clipboard: the time of its clip, until it is taken back. */
private class CopiedCode {
    var at: Long? = null
}

/**
 * Takes the setup code that **Copy** put on the clipboard off it again,
 * when the user comes back to Sync from pasting it, and when the step is
 * left: an app in front later cannot read a code that is still good. Only
 * Sync's own clip goes, named by its time; Sync reads no clip of another
 * app, so Android shows no notice of a paste.
 */
@Composable
private fun TakeCopiedCodeBack(copied: CopiedCode) {
    val activity = LocalActivity.current as? ComponentActivity ?: return
    DisposableEffect(activity) {
        val takeBack = {
            val at = copied.at
            val clipboard = activity.getSystemService(ClipboardManager::class.java)
            if (at != null && clipboard != null && clipboard.primaryClipDescription?.timestamp == at) clipboard.clearPrimaryClip()
            copied.at = null
        }
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) takeBack() }
        activity.lifecycle.addObserver(observer)
        onDispose {
            activity.lifecycle.removeObserver(observer)
            takeBack()
        }
    }
}

/**
 * A code in groups of four, large, with a gap after each group that is not
 * a character, so a copy by hand has no spaces. TalkBack reads it one
 * character at a time, without the gaps.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CodeGroups(code: String, format: SyncFormat, modifier: Modifier = Modifier) {
    val spoken = format.codeSpoken(code)
    FlowRow(
        modifier = modifier.clearAndSetSemantics { contentDescription = spoken },
        horizontalArrangement = Arrangement.spacedBy(ShkSpacing.Large),
        verticalArrangement = Arrangement.spacedBy(ShkSpacing.Small),
    ) {
        code.chunked(CODE_GROUP).forEach { group -> ShkText(group, style = ShkTextStyle.Headline) }
    }
}

private const val CODE_GROUP = 4

@Composable
private fun AllowStep(screen: JoinScreen, model: JoinViewModel, format: SyncFormat, sign: (DeviceJoinRequest) -> Unit) {
    Step(stringResource(R.string.sync_allow_title), onBack = { model.back() }) {
        ShkText(stringResource(R.string.sync_allow_intro))
        val apps = screen.apps
        if (apps != null && screen.canSign) {
            val keepers = apps.withKeys.filter { it.keeps }
            when {
                keepers.isNotEmpty() -> keepers.forEach { app ->
                    SignButton(stringResource(R.string.sync_continue_in, app.label), stringResource(R.string.sync_key_id, app.keyId)) {
                        model.sign(app.packageName)?.let(sign)
                    }
                }
                apps.withKeys.isNotEmpty() -> {
                    ShkText(stringResource(R.string.sync_no_keeper), modifier = Modifier.padding(top = ShkSpacing.Medium))
                    apps.withKeys.forEach { app ->
                        SignButton(stringResource(R.string.sync_enter_words_in, app.label), stringResource(R.string.sync_key_id, app.keyId)) {
                            model.sign(app.packageName)?.let(sign)
                        }
                    }
                }
                else -> ShkText(stringResource(R.string.sync_no_app_with_keys), modifier = Modifier.padding(top = ShkSpacing.Medium))
            }
            apps.silent.forEach { app ->
                ShkText(
                    stringResource(R.string.sync_app_did_not_answer_join, app.label),
                    color = ShkTheme.colors.textSecondary,
                    modifier = Modifier.padding(top = ShkSpacing.Medium),
                )
            }
        } else if (screen.busy) {
            BusyLine(stringResource(R.string.sync_making_the_key))
        }
        joinLineText(screen.line, format)?.let { ErrorLine(it) }
        if (screen.canTryAgain) ShkTextButton(stringResource(R.string.sync_try_again), onClick = model::tryAgain)
    }
}

/** A data app's button at step 6, with the short name of its recovery key under it. */
@Composable
private fun SignButton(text: String, keyLine: String, onClick: () -> Unit) {
    ShkFilledButton(text = text, onClick = onClick, modifier = Modifier.padding(top = ShkSpacing.Medium))
    ShkText(keyLine, color = ShkTheme.colors.textSecondary)
}

@Composable
private fun JoiningStep(screen: JoinScreen, model: JoinViewModel, format: SyncFormat) {
    Step(stringResource(R.string.sync_joining), onBack = if (screen.canGoBack) ({ model.back() }) else null) {
        if (screen.busy) BusyLine(stringResource(R.string.sync_joining_the_server))
        joinLineText(screen.line, format)?.let { ErrorLine(it) }
        if (screen.canTryAgain) {
            ShkFilledButton(
                text = stringResource(R.string.sync_try_again),
                onClick = model::tryAgain,
                modifier = Modifier.padding(top = ShkSpacing.Medium),
            )
        }
    }
}

@Composable
private fun DeleteSetupCodeStep(screen: JoinScreen, model: JoinViewModel) {
    Step(stringResource(R.string.sync_delete_setup_code_title), onBack = { model.back() }) {
        ShkText(stringResource(R.string.sync_joined_delete_setup_code))
        line(screen.line)?.let { ErrorLine(it) }
        ShkFilledButton(
            text = stringResource(R.string.sync_done),
            onClick = model::setupCodeDone,
            modifier = Modifier.padding(top = ShkSpacing.Medium),
        )
    }
}

/** A line that says the step is waiting for an answer, such as "Asking the server". */
@Composable
private fun BusyLine(text: String) {
    ShkText(text, color = ShkTheme.colors.textSecondary, modifier = Modifier.padding(top = ShkSpacing.Small))
}

/** A line that says what went wrong. */
@Composable
internal fun ErrorLine(text: String) {
    ShkText(text, color = ShkTheme.colors.error, modifier = Modifier.padding(top = ShkSpacing.Medium))
}

/** The lines to delete a setup code from a Worker, each with **Done**, under a section header. */
@Composable
internal fun DeleteSetupCodeLines(addresses: List<String>, onDone: (String) -> Unit) {
    if (addresses.isEmpty()) return
    ShkSectionHeader(stringResource(R.string.sync_setup_codes_section))
    addresses.forEach { address ->
        ShkText(stringResource(R.string.sync_delete_setup_code_line, ServerAddress.shown(address)))
        ShkTextButton(text = stringResource(R.string.sync_done), onClick = { onDone(address) })
    }
}

/** The text of a line that needs no format, such as "Sync could not save. Try again.". */
@Composable
private fun line(line: JoinLine?): String? = when (line) {
    JoinLine.NotSaved -> stringResource(R.string.sync_could_not_save)
    else -> null
}

/** The text of [line], in the words of the spec. */
@Composable
internal fun joinLineText(line: JoinLine?, format: SyncFormat): String? = when (line) {
    null -> null
    is JoinLine.OfAddress -> addressLine(line.step, format)
    JoinLine.EnterTheCode -> stringResource(R.string.sync_enter_the_code)
    JoinLine.WrongCode, JoinLine.WrongSetupCode -> stringResource(R.string.sync_code_wrong)
    JoinLine.TooManySetupCodes -> stringResource(R.string.sync_too_many_setup_codes)
    JoinLine.CouldNotMakeKey -> stringResource(R.string.sync_could_not_make_key)
    JoinLine.NotSaved -> stringResource(R.string.sync_could_not_save)
    is JoinLine.SignRefused -> stringResource(R.string.sync_sign_refused, line.app)
    is JoinLine.SignUpdate -> stringResource(R.string.sync_update_both, line.app)
    is JoinLine.NotKeeper -> stringResource(R.string.sync_not_keeper, line.app)
    is JoinLine.OtherAccount -> stringResource(R.string.sync_other_account, line.keyId)
    JoinLine.ServerRefused -> stringResource(R.string.sync_server_refused)
    JoinLine.CouldNotReach -> stringResource(R.string.sync_could_not_reach)
}

@Composable
private fun addressLine(step: AddressStep, format: SyncFormat): String? = when (step) {
    AddressStep.NotAnAddress -> stringResource(R.string.sync_not_an_address)
    AddressStep.Unreachable -> stringResource(R.string.sync_could_not_reach_address)
    AddressStep.Untrusted -> stringResource(R.string.sync_untrusted)
    AddressStep.NotASyncServer -> stringResource(R.string.sync_not_a_sync_server)
    AddressStep.UpdateSync -> stringResource(R.string.sync_update_sync)
    AddressStep.UpdateServer -> stringResource(R.string.sync_update_server)
    AddressStep.Closed -> stringResource(R.string.sync_server_closed_join)
    is AddressStep.ClockOff -> stringResource(R.string.sync_clock_off_join, format.clockOff(step.offset))
    AddressStep.NotSaved -> stringResource(R.string.sync_could_not_save)
    is AddressStep.Ready, AddressStep.Changed -> null
}

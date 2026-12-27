package app.shkriuss.feature.sync.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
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
    // Back from step 1 leaves the app. While a step's work goes, Back does nothing, and the step stays:
    // also step 1 while it waits for a cancel, as after Join again.
    BackHandler(enabled = screen.step != JoinStep.START || screen.busy) { model.back() }
    // After `0A` for an older key, the same data app is asked again, by itself.
    LaunchedEffect(screen.askAgain) {
        val app = screen.askAgain ?: return@LaunchedEffect
        model.askedAgain()
        model.sign(app)?.let(sign)
    }
    when (screen.step) {
        JoinStep.START -> StartStep(screen, model)
        JoinStep.ADDRESS -> AddressStepContent(screen, model, format)
        JoinStep.HOW -> HowStep(screen, model, format)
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
            // While Join again still forgets the server: step 1 opens anew once that ends.
            enabled = !screen.busy,
        )
        StepLine(screen, line(screen.line))
        DeleteSetupCodeLines(screen.deleteSetupCode, model::setupCodeDeleted)
    }
}

@Composable
private fun AddressStepContent(screen: JoinScreen, model: JoinViewModel, format: SyncFormat) {
    Step(stringResource(R.string.sync_server_address), onBack = if (screen.backOffered) ({ model.back() }) else null) {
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
private fun HowStep(screen: JoinScreen, model: JoinViewModel, format: SyncFormat) {
    Step(stringResource(R.string.sync_how_to_add), onBack = if (screen.backOffered) ({ model.back() }) else null) {
        // After Android ended Sync, the rows wait for `info` again.
        val hasAccount = screen.hasAccount
        if (hasAccount == null) {
            if (screen.busy) BusyLine(stringResource(R.string.sync_asking_the_server))
            StepLine(screen, joinLineText(screen.line, format))
            if (screen.canTryAgain) ShkTextButton(stringResource(R.string.sync_try_again), onClick = model::tryAgain)
            return@Step
        }
        if (hasAccount) {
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
        StepLine(screen, joinLineText(screen.line, format))
    }
}

@Composable
private fun DeviceCodeStep(screen: JoinScreen, model: JoinViewModel, format: SyncFormat) {
    // A code screen: the typed device code stays out of screenshots and the recent-apps preview (spec, Assumptions, 3).
    BlockScreenshots()
    IgnoreObscuredTaps()
    Step(stringResource(R.string.sync_device_code_title), onBack = if (screen.backOffered) ({ model.back() }) else null) {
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
    TakeSetupCodeBackWhenLeft()
    Step(stringResource(R.string.sync_setup_code), onBack = if (screen.backOffered) ({ model.back() }) else null) {
        val code = screen.setupCode
        if (code != null) {
            CodeGroups(code, format)
            ShkText(stringResource(R.string.sync_setup_code_save), modifier = Modifier.padding(top = ShkSpacing.Medium))
            ShkTonalButton(
                text = stringResource(R.string.sync_copy),
                onClick = { SetupCodeClip.put(context, label, code) },
                modifier = Modifier
                    .padding(top = ShkSpacing.Medium)
                    .semantics { contentDescription = copyLabel },
            )
        } else if (screen.busy) {
            BusyLine(stringResource(R.string.sync_making_the_code))
        }
        StepLine(screen, joinLineText(screen.line, format))
        if (screen.line == JoinLine.WrongSetupCode) NoteLine(stringResource(R.string.sync_check_setup_code), secondary = false, padded = false)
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
    Step(stringResource(R.string.sync_allow_title), onBack = if (screen.backOffered) ({ model.back() }) else null) {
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
                    NoteLine(stringResource(R.string.sync_no_keeper), secondary = false)
                    apps.withKeys.forEach { app ->
                        SignButton(stringResource(R.string.sync_enter_words_in, app.label), stringResource(R.string.sync_key_id, app.keyId)) {
                            model.sign(app.packageName)?.let(sign)
                        }
                    }
                }
                else -> NoteLine(stringResource(R.string.sync_no_app_with_keys), secondary = false)
            }
            apps.silent.forEach { app -> NoteLine(stringResource(R.string.sync_app_did_not_answer_join, app.label), secondary = true) }
        } else if (screen.busy) {
            BusyLine(stringResource(R.string.sync_making_the_key))
        }
        StepLine(screen, joinLineText(screen.line, format))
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
    Step(stringResource(R.string.sync_joining), onBack = if (screen.backOffered) ({ model.back() }) else null) {
        if (screen.busy) BusyLine(stringResource(R.string.sync_joining_the_server))
        StepLine(screen, joinLineText(screen.line, format))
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
    Step(stringResource(R.string.sync_delete_setup_code_title), onBack = if (screen.backOffered) ({ model.back() }) else null) {
        ShkText(stringResource(R.string.sync_joined_delete_setup_code))
        StepLine(screen, line(screen.line))
        ShkFilledButton(
            text = stringResource(R.string.sync_done),
            onClick = model::setupCodeDone,
            modifier = Modifier.padding(top = ShkSpacing.Medium),
        )
    }
}

/** A line that says the step is waiting for an answer, such as "Asking the server". TalkBack reads it once, politely. */
@Composable
private fun BusyLine(text: String) {
    ShkText(
        text,
        color = ShkTheme.colors.textSecondary,
        modifier = Modifier
            .padding(top = ShkSpacing.Small)
            .semantics { liveRegion = LiveRegionMode.Polite },
    )
}

/**
 * A line that says what the step found, such as that no app keeps the
 * recovery key, in the secondary colour when [secondary], with a gap above
 * it when [padded]. TalkBack reads it when it shows, once and politely
 * (docs/apps/sync/spec.md, "TalkBack", point 4), as it reads the line that
 * says the step waits.
 */
@Composable
private fun NoteLine(text: String, secondary: Boolean, padded: Boolean = true) {
    ShkText(
        text,
        color = if (secondary) ShkTheme.colors.textSecondary else Color.Unspecified,
        modifier = (if (padded) Modifier.padding(top = ShkSpacing.Medium) else Modifier).semantics { liveRegion = LiveRegionMode.Polite },
    )
}

/**
 * The line of a join step that says what went wrong, with its [text], if
 * it has one. The step scrolls to it each time one shows, and when the
 * buttons above it change: below the buttons of step 6, or above the setup
 * codes of step 1, it can be out of sight, as on a phone held sideways, and
 * a press then seems to do nothing.
 */
@Composable
private fun StepLine(screen: JoinScreen, text: String?) {
    if (text == null) return
    val place = remember { BringIntoViewRequester() }
    LaunchedEffect(screen.linesShown, screen.apps, screen.canSign) {
        // The line gets its place in the frame that first shows it.
        withFrameNanos {}
        place.bringIntoView()
    }
    ErrorLine(text, Modifier.bringIntoViewRequester(place))
}

/** A line that says what went wrong. TalkBack reads it when it shows, politely, as Water's lines. */
@Composable
internal fun ErrorLine(text: String, modifier: Modifier = Modifier) {
    ShkText(
        text,
        color = ShkTheme.colors.error,
        modifier = modifier
            .padding(top = ShkSpacing.Medium)
            .semantics { liveRegion = LiveRegionMode.Polite },
    )
}

/** The lines to delete a setup code from a Worker, each with **Done**, under a section header. */
@Composable
internal fun DeleteSetupCodeLines(addresses: List<String>, onDone: (String) -> Unit) {
    if (addresses.isEmpty()) return
    ShkSectionHeader(stringResource(R.string.sync_setup_codes_section))
    addresses.forEach { address ->
        val shown = ServerAddress.shown(address)
        ShkText(stringResource(R.string.sync_delete_setup_code_line, shown))
        // Each Done names its address for TalkBack: several can show.
        val doneLabel = stringResource(R.string.sync_done_for, shown)
        ShkTextButton(
            text = stringResource(R.string.sync_done),
            onClick = { onDone(address) },
            modifier = Modifier.semantics { contentDescription = doneLabel },
        )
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
    AddressStep.CertificateDates -> stringResource(R.string.sync_certificate_dates_join)
    AddressStep.NotASyncServer -> stringResource(R.string.sync_not_a_sync_server)
    AddressStep.UpdateSync -> stringResource(R.string.sync_update_sync)
    AddressStep.UpdateServer -> stringResource(R.string.sync_update_server)
    AddressStep.Closed -> stringResource(R.string.sync_server_closed_join)
    is AddressStep.ClockOff -> stringResource(R.string.sync_clock_off_join, format.clockOff(step.offset))
    AddressStep.NotSaved -> stringResource(R.string.sync_could_not_save)
    is AddressStep.Ready, AddressStep.Changed -> null
}

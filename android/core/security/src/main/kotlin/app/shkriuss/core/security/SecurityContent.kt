package app.shkriuss.core.security

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import app.shkriuss.core.crypto.AppLockState
import app.shkriuss.core.crypto.HardwareKeyKind
import app.shkriuss.core.crypto.SecurityLevel
import app.shkriuss.core.design.ShkCard
import app.shkriuss.core.design.ShkDialog
import app.shkriuss.core.design.ShkDialogAction
import app.shkriuss.core.design.ShkErrorState
import app.shkriuss.core.design.ShkFilledButton
import app.shkriuss.core.design.ShkListItem
import app.shkriuss.core.design.ShkLoadingState
import app.shkriuss.core.design.ShkScreen
import app.shkriuss.core.design.ShkSectionHeader
import app.shkriuss.core.design.ShkSpacing
import app.shkriuss.core.design.ShkStateAction
import app.shkriuss.core.design.ShkText
import app.shkriuss.core.design.ShkTextStyle
import app.shkriuss.core.design.ShkTheme
import app.shkriuss.core.design.ShkTonalButton
import app.shkriuss.core.design.ShkTopBar
import app.shkriuss.core.design.ShkWindowWidth

/** What the user can do on the security screen. Each one opens another screen or asks first. */
class SecurityActions(
    val onBack: () -> Unit = {},
    val onCreate: () -> Unit = {},
    val onEnter: () -> Unit = {},
    val onStartOverCreate: () -> Unit = {},
    val onStartOverEnter: () -> Unit = {},
    val onShow: () -> Unit = {},
    val onGiveUpFiles: () -> Unit = {},
    val onRetry: () -> Unit = {},
    val onAppLock: () -> Unit = {},
    /** Gets this app's keys from a keeper (ADR 0041). */
    val onGetKeys: (KeeperApp) -> Unit = {},
    /** Opens a keeper app. */
    val onOpenKeeper: (KeeperApp) -> Unit = {},
)

/**
 * The security screen: where the recovery key stands, whether this phone
 * keeps it, the screen lock, and each hardware key with where it lives
 * ("StrongBox and other hardware" in crypto-design.md).
 */
@SecurityScreenSamples
@Composable
fun SecurityContent(state: SecurityState, previewBuild: Boolean, actions: SecurityActions, modifier: Modifier = Modifier) {
    FlowScaffold(stringResource(R.string.sec_security_title), actions.onBack, previewBuild, modifier) {
        when {
            !state.loaded -> ShkLoadingState(stringResource(R.string.sec_loading))
            state.failed -> ShkErrorState(
                title = stringResource(R.string.sec_failed_title),
                body = stringResource(R.string.sec_failed),
                action = ShkStateAction(stringResource(R.string.sec_try_again), actions.onRetry),
            )
            else -> {
                RecoveryKeySection(state, actions)
                if (state.wordsRepair || state.filesCanBeGivenUp) RepairSection(state, actions)
                ShkSectionHeader(stringResource(R.string.sec_section_app_lock))
                Paragraph(
                    stringResource(
                        when {
                            state.appLockUnsure -> R.string.sec_security_lock_unsure
                            state.appLock == AppLockState.ON -> R.string.sec_security_lock_on
                            state.appLock == AppLockState.RESET -> R.string.sec_security_lock_reset
                            else -> R.string.sec_security_lock_off
                        },
                    ),
                )
                if (state.appLock == AppLockState.RESET && state.getKeysKeepers.isNotEmpty()) {
                    Paragraph(stringResource(R.string.sec_keepers_repair))
                    GetKeysButtons(state.getKeysKeepers, actions.onGetKeys)
                }
                Buttons {
                    ShkTonalButton(stringResource(R.string.sec_app_lock_button), actions.onAppLock)
                    // With key files missing too, the section on them has the button. In an unfinished setup, the first section has it.
                    val isOnlyReset = state.appLock == AppLockState.RESET && state.recoveryKey == RecoveryKeyState.SET_UP && !state.keysAreMissing
                    if (isOnlyReset) StartOverButton(state, actions)
                }
                ShkSectionHeader(stringResource(R.string.sec_section_screen_lock))
                Paragraph(stringResource(if (state.hasScreenLock) R.string.sec_screen_lock_on else R.string.sec_screen_lock_off))
                KeysSection(state)
            }
        }
    }
}

@Composable
private fun RecoveryKeySection(state: SecurityState, actions: SecurityActions) {
    ShkSectionHeader(stringResource(R.string.sec_section_recovery_key))
    when (state.recoveryKey) {
        RecoveryKeyState.NONE -> {
            Paragraph(stringResource(R.string.sec_no_key))
            if (state.keepers.isNotEmpty()) {
                Paragraph(stringResource(R.string.sec_keepers_offer))
                GetKeysButtons(state.keepers, actions.onGetKeys)
            }
            Paragraph(stringResource(R.string.sec_no_key_other_app))
            Buttons {
                ShkFilledButton(stringResource(R.string.sec_create), actions.onCreate)
                ShkTonalButton(stringResource(R.string.sec_enter), actions.onEnter)
            }
        }
        RecoveryKeyState.UNFINISHED -> {
            Paragraph(stringResource(R.string.sec_unfinished))
            // While the phone keeps the words, or may keep them, nobody needs to start over: they bring everything back.
            when {
                state.kept == Kept.KEPT -> Paragraph(stringResource(R.string.sec_words_kept_here))
                state.kept == null -> Paragraph(stringResource(R.string.sec_kept_unsure))
                // Beside a file that cannot be read, turning the app lock off would not lead there.
                state.keepsNoUnseenWords && !state.keysAreInAnotherApp && !state.canWriteUnreadableAgain && state.appLock == AppLockState.ON ->
                    Paragraph(stringResource(R.string.sec_unfinished_app_lock))
            }
            if (state.otherKey != OtherKeptKey.NONE) Paragraph(stringResource(R.string.sec_keeps_other))
            Buttons {
                ShkFilledButton(stringResource(R.string.sec_finish), actions.onEnter)
                if (state.otherKey != OtherKeptKey.NONE) ShkTonalButton(stringResource(R.string.sec_show_other), actions.onShow)
                when {
                    state.kept == Kept.KEPT -> ShkTonalButton(stringResource(R.string.sec_show), actions.onShow)
                    state.kept == null -> ShkTonalButton(stringResource(R.string.sec_try_again), actions.onRetry)
                    state.canStartOver -> StartOverButton(state, actions)
                }
            }
            if (state.keepers.isNotEmpty()) {
                Paragraph(stringResource(R.string.sec_keepers_repair))
                GetKeysButtons(state.keepers, actions.onGetKeys)
            }
        }
        RecoveryKeyState.SET_UP -> {
            val keyId = state.keyId
            Paragraph(if (keyId != null) stringResource(R.string.sec_set_up, keyId) else stringResource(R.string.sec_set_up_no_name))
            when (state.kept) {
                Kept.KEPT -> {
                    Paragraph(stringResource(R.string.sec_kept))
                    Buttons { ShkFilledButton(stringResource(R.string.sec_show), actions.onShow) }
                }
                Kept.NOT_KEPT -> {
                    val keepers = state.ownKeepers
                    if (keepers.isEmpty()) Paragraph(stringResource(R.string.sec_not_kept)) else KeptIn(keepers)
                    if (state.otherKey != OtherKeptKey.NONE) Paragraph(stringResource(R.string.sec_keeps_other))
                    Buttons {
                        if (state.otherKey != OtherKeptKey.NONE) ShkFilledButton(stringResource(R.string.sec_show_other), actions.onShow)
                        OpenKeeperButtons(keepers, actions.onOpenKeeper)
                        // Until the words of the other key showed, the app's own key cannot take its place.
                        if (state.otherKey != OtherKeptKey.NOT_SHOWN) ShkTonalButton(stringResource(R.string.sec_keep_here), actions.onEnter)
                    }
                }
                Kept.NO_SCREEN_LOCK -> Paragraph(stringResource(R.string.sec_not_kept_no_lock))
                null -> {
                    val keepers = state.ownKeepers
                    Paragraph(stringResource(R.string.sec_kept_unsure))
                    if (keepers.isNotEmpty()) KeptIn(keepers)
                    Buttons {
                        OpenKeeperButtons(keepers, actions.onOpenKeeper)
                        ShkTonalButton(stringResource(R.string.sec_try_again), actions.onRetry)
                    }
                }
            }
        }
    }
}

/** Names [keepers], the other apps that keep this app's recovery key. */
@Composable
private fun KeptIn(keepers: List<KeeperApp>) {
    Paragraph(stringResource(R.string.sec_kept_in, keepers.joinToString(", ") { it.label }))
}

/** One button for each of [keepers], which opens that app. */
@Composable
private fun OpenKeeperButtons(keepers: List<KeeperApp>, onOpen: (KeeperApp) -> Unit) {
    keepers.forEach { keeper -> ShkTonalButton(stringResource(R.string.sec_open_keeper, keeper.label), { onOpen(keeper) }) }
}

/** The key files that are damaged, missing or cannot be read, and what the user can do. */
@Composable
private fun RepairSection(state: SecurityState, actions: SecurityActions) {
    var asking by rememberSaveable { mutableStateOf(false) }
    ShkSectionHeader(
        stringResource(
            when {
                state.needsRepair || state.filesCanBeGivenUp -> R.string.sec_section_repair
                state.keysAreMissing -> R.string.sec_section_missing
                else -> R.string.sec_section_unreadable
            },
        ),
    )
    if (state.wordsRepair) WordsRepair(state, actions)
    if (state.filesCanBeGivenUp) {
        // Without a finished setup, the key of the files can be the one that the words give.
        val wordsMayHelp = state.needsRepair && state.recoveryKey == RecoveryKeyState.UNFINISHED
        Paragraph(stringResource(if (wordsMayHelp) R.string.sec_give_up_text_words else R.string.sec_give_up_text))
        Buttons { ShkTonalButton(stringResource(R.string.sec_give_up_button), { asking = true }) }
    }
    if (asking) {
        ShkDialog(
            title = stringResource(R.string.sec_give_up_title),
            text = stringResource(R.string.sec_give_up_warning),
            confirmAction = ShkDialogAction(
                text = stringResource(R.string.sec_give_up_confirm),
                onClick = {
                    asking = false
                    actions.onGiveUpFiles()
                },
                destructive = true,
            ),
            dismissAction = ShkDialogAction(stringResource(R.string.sec_cancel), { asking = false }),
            onDismissRequest = { asking = false },
            modifier = Modifier.shieldedLike(LocalView.current),
        )
    }
}

/** The ways that bring a key file back: the 24 words, or the keys from an app that keeps them. */
@Composable
private fun WordsRepair(state: SecurityState, actions: SecurityActions) {
    val isSetUp = state.recoveryKey == RecoveryKeyState.SET_UP
    // The same words bring back a missing file, and one that cannot be read, beside a damaged one.
    Paragraph(
        stringResource(
            when {
                state.needsRepair -> R.string.sec_repair
                state.keysAreMissing -> R.string.sec_missing
                else -> R.string.sec_unreadable
            },
        ),
    )
    // An unfinished setup says these two in its own section.
    if (isSetUp && state.kept == Kept.KEPT) Paragraph(stringResource(R.string.sec_words_kept_here))
    val startsOverOnceTheLockIsOff = isSetUp && !state.needsRepair && !state.canWriteUnreadableAgain &&
        state.keepsNoUnseenWords && !state.keysAreInAnotherApp
    if (startsOverOnceTheLockIsOff && state.appLock == AppLockState.ON) Paragraph(stringResource(R.string.sec_unfinished_app_lock))
    Buttons {
        when {
            state.needsRepair -> ShkFilledButton(stringResource(R.string.sec_repair_button), actions.onEnter)
            state.keysAreMissing -> ShkFilledButton(stringResource(R.string.sec_show_enter), actions.onEnter)
            else -> {
                // The file may be whole: nobody types 24 words before a second try.
                ShkFilledButton(stringResource(R.string.sec_try_again), actions.onRetry)
                ShkTonalButton(stringResource(R.string.sec_repair_button), actions.onEnter)
            }
        }
        if (isSetUp) StartOverButton(state, actions)
    }
    if (state.getKeysKeepers.isNotEmpty()) {
        Paragraph(stringResource(R.string.sec_keepers_repair))
        GetKeysButtons(state.getKeysKeepers, actions.onGetKeys)
    }
}

/**
 * The way on for a user who does not have the words: a new recovery key or
 * other words, after a warning. Nothing shows while the app does not offer
 * it ([SecurityState.canStartOver]).
 */
@Composable
private fun StartOverButton(state: SecurityState, actions: SecurityActions) {
    if (!state.canStartOver) return
    var asking by rememberSaveable { mutableStateOf(false) }
    ShkTonalButton(stringResource(R.string.sec_start_over), { asking = true })
    if (asking) StartOverDialog(state.startingOverLosesFiles, actions, onDismiss = { asking = false })
}

@Composable
private fun StartOverDialog(losesFiles: Boolean, actions: SecurityActions, onDismiss: () -> Unit) {
    ShkDialog(
        title = stringResource(R.string.sec_start_over_title),
        text = stringResource(if (losesFiles) R.string.sec_start_over_text_files else R.string.sec_start_over_text),
        confirmAction = ShkDialogAction(
            text = stringResource(R.string.sec_start_over_create),
            onClick = {
                onDismiss()
                actions.onStartOverCreate()
            },
            destructive = losesFiles,
        ),
        dismissAction = ShkDialogAction(stringResource(R.string.sec_cancel), onDismiss),
        onDismissRequest = onDismiss,
        modifier = Modifier.shieldedLike(LocalView.current),
        content = {
            ShkTonalButton(
                text = stringResource(R.string.sec_start_over_enter),
                onClick = {
                    onDismiss()
                    actions.onStartOverEnter()
                },
            )
        },
    )
}

@Composable
private fun KeysSection(state: SecurityState) {
    ShkSectionHeader(stringResource(R.string.sec_section_keys))
    Paragraph(stringResource(R.string.sec_keys_intro))
    if (state.keys.isNotEmpty()) {
        ShkCard {
            state.keys.forEach { key ->
                ShkListItem(headline = stringResource(nameOf(key.kind)), supportingText = stringResource(levelOf(key.level)))
            }
        }
    }
    if (state.keysUnsure) {
        Paragraph(stringResource(R.string.sec_keys_unsure))
    } else if (state.keys.isEmpty()) {
        Paragraph(stringResource(R.string.sec_no_keys))
    }
    if (state.softwareOnly) Paragraph(stringResource(R.string.sec_software_notice))
}

@StringRes
private fun nameOf(kind: HardwareKeyKind): Int = when (kind) {
    HardwareKeyKind.BACKGROUND -> R.string.sec_key_background
    HardwareKeyKind.UNLOCKED -> R.string.sec_key_unlocked
    HardwareKeyKind.LOCK -> R.string.sec_key_lock
    HardwareKeyKind.RECOVERY_GUARD -> R.string.sec_key_recovery_guard
}

@StringRes
private fun levelOf(level: SecurityLevel): Int = when (level) {
    SecurityLevel.STRONGBOX -> R.string.sec_level_strongbox
    SecurityLevel.TEE -> R.string.sec_level_tee
    SecurityLevel.SECURE_KIND_UNKNOWN -> R.string.sec_level_secure_unknown
    SecurityLevel.SOFTWARE -> R.string.sec_level_software
}

/**
 * Every screen of the module: the top bar with Back, the warning of a
 * preview build, and the content one item under the other. It scrolls.
 */
@Composable
internal fun FlowScaffold(
    title: String,
    onBack: () -> Unit,
    previewBuild: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    ShkScreen(modifier = modifier, scrollable = true, topBar = { ShkTopBar(title = title, onBack = onBack) }) {
        Column(verticalArrangement = Arrangement.spacedBy(ShkSpacing.Medium)) {
            if (previewBuild) {
                ShkCard(Modifier.fillMaxWidth()) {
                    ShkText(text = stringResource(R.string.sec_preview_warning), style = ShkTextStyle.Label)
                }
            }
            content()
        }
    }
}

/**
 * One paragraph of text. [error] draws it in the error colour. [announce]
 * makes TalkBack read it when it appears, for a line that answers what the
 * user just did (WCAG 2.2, success criterion 4.1.3).
 */
@Composable
internal fun Paragraph(text: String, error: Boolean = false, announce: Boolean = false) {
    ShkText(
        text = text,
        modifier = if (announce) Modifier.semantics { liveRegion = LiveRegionMode.Polite } else Modifier,
        color = if (error) ShkTheme.colors.error else ShkTheme.colors.text,
    )
}

/** Buttons, one under the other. */
@Composable
internal fun Buttons(content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(ShkSpacing.Small), content = content)
}

/**
 * The 24 words, numbered, in rows: four to a row in a wide window, two in
 * a narrow one, and one in a narrow window at a large font, so that a
 * number and its word never break apart. TalkBack reads them in order.
 * They are plain text, never selectable, so they cannot be copied.
 */
@Composable
internal fun WordsGrid(words: List<String>) {
    val columns = when {
        ShkWindowWidth.current != ShkWindowWidth.Compact -> 4
        LocalDensity.current.fontScale > LARGE_FONT -> 1
        else -> 2
    }
    ShkCard(Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(ShkSpacing.Small)) {
            words.chunked(columns).forEachIndexed { row, chunk ->
                Row(horizontalArrangement = Arrangement.spacedBy(ShkSpacing.Medium)) {
                    chunk.forEachIndexed { column, word ->
                        ShkText(
                            text = stringResource(R.string.sec_word_numbered, row * columns + column + 1, word),
                            style = ShkTextStyle.Subtitle,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
    }
}

/** Above this font scale, a narrow window shows one word to a row. */
private const val LARGE_FONT = 1.3f

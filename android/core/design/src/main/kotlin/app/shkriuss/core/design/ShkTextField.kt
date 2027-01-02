package app.shkriuss.core.design

import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.TextFieldColors
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.PlatformTextInputMethodRequest
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation

/**
 * A field to type text into, such as a name, an amount or a short note.
 * Use it whenever the user types. To choose from a few fixed options, use
 * radio buttons instead.
 *
 * [label] is required. It sits above the outlined box, always visible, and
 * TalkBack reads it with the field. It never moves into the border, so a
 * label that wraps at a large font size cannot cover the box or the text
 * above it. [supportingText] is an optional line of help under the box.
 *
 * Pass [errorText] to show that the value is wrong. The box, the label and
 * the line under it turn the error colour, and [errorText] replaces
 * [supportingText]. TalkBack announces it as the error, once.
 *
 * The field fills the width it is given. With [singleLine] it is one line
 * tall and scrolls sideways; otherwise it grows with the text. The label
 * and the line under it wrap. It is at least 48dp tall.
 *
 * [suffix] is optional: a short unit after the typed text, inside the box,
 * such as "ml". TalkBack reads [suffixDescription] for it, with the label,
 * such as "millilitres", or the suffix itself when there is none.
 *
 * With [keyboardLearns] false, the field asks the keyboard not to learn
 * what is typed ([NoLearningKeyboard]), for the user's own text, such as
 * the title of a reminder. The keyboard still suggests and corrects. A
 * keyboard can ignore the request.
 *
 * A field that gets the focus without a tap, such as the first one of a
 * form, has the cursor after its text, so that typing goes on there. A tap
 * puts it where the finger is.
 *
 * With [selectedAtStart], those characters of [value] are selected when
 * the field first shows, such as the name of a file without its ending, so
 * that typing replaces them. Give the field the focus too. An empty range,
 * as for a name without an ending, selects nothing. A later change of it
 * does nothing.
 */
@Composable
fun ShkTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    singleLine: Boolean = true,
    supportingText: String? = null,
    errorText: String? = null,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    suffix: String? = null,
    suffixDescription: String? = null,
    keyboardLearns: Boolean = true,
    selectedAtStart: IntRange? = null,
) {
    val field = @Composable {
        TextFieldInStyle(
            value = value,
            onValueChange = onValueChange,
            label = label,
            textStyle = ShkTextStyle.Body,
            modifier = modifier,
            enabled = enabled,
            singleLine = singleLine,
            supportingText = supportingText,
            errorText = errorText,
            keyboardOptions = keyboardOptions,
            keyboardActions = keyboardActions,
            suffix = suffix,
            suffixDescription = suffixDescription,
            selectedAtStart = selectedAtStart,
        )
    }
    if (keyboardLearns) field() else NoLearningKeyboard(field)
}

/**
 * Asks the keyboard of the field in [content] not to learn what is typed:
 * the flag `IME_FLAG_NO_PERSONALIZED_LEARNING`, on top of what Compose
 * tells the keyboard. Compose has no option for it. Suggestions and
 * corrections stay as the field's [KeyboardOptions] ask.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun NoLearningKeyboard(content: @Composable () -> Unit) {
    InterceptPlatformTextInput(
        interceptor = { request, nextHandler ->
            val withoutLearning = object : PlatformTextInputMethodRequest {
                override fun createInputConnection(outAttributes: EditorInfo): InputConnection {
                    val connection = request.createInputConnection(outAttributes)
                    outAttributes.imeOptions = outAttributes.imeOptions or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
                    return connection
                }
            }
            nextHandler.startInputMethod(withoutLearning)
        },
        content = content,
    )
}

/**
 * A [ShkTextField] whose typed text is in [textStyle] instead of the body
 * style, such as the large numbers of the hour and the minute in a
 * [ShkTimePicker]. Everything else is the same.
 */
@Composable
internal fun TextFieldInStyle(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    textStyle: ShkTextStyle,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    singleLine: Boolean = true,
    supportingText: String? = null,
    errorText: String? = null,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    suffix: String? = null,
    suffixDescription: String? = null,
    selectedAtStart: IntRange? = null,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val focused by interactionSource.collectIsFocusedAsState()
    val isError = errorText != null
    val colors = textFieldColors()
    val labelColor = when {
        !enabled -> colors.disabledLabelColor
        isError -> colors.errorLabelColor
        focused -> colors.focusedLabelColor
        else -> colors.unfocusedLabelColor
    }
    val textColor = if (enabled) colors.focusedTextColor else colors.disabledTextColor
    val lineUnder = errorText ?: supportingText

    CompositionLocalProvider(LocalTextSelectionColors provides colors.textSelectionColors) {
        FieldWithItsSelection(
            value = value,
            onValueChange = onValueChange,
            selectedAtStart = selectedAtStart,
            modifier = modifier
                .fillMaxWidth()
                // Merges the label and the line under the box into the field,
                // as Material 3 does for its own label, so TalkBack reads
                // them with the field and a tap on the label focuses it.
                .semantics(mergeDescendants = true) {
                    if (errorText != null) error(errorText)
                },
            enabled = enabled,
            textStyle = textStyle.textStyle.copy(color = textColor),
            keyboardOptions = keyboardOptions,
            keyboardActions = keyboardActions,
            singleLine = singleLine,
            interactionSource = interactionSource,
            cursorBrush = SolidColor(if (isError) colors.errorCursorColor else colors.cursorColor),
            decorationBox = { innerTextField ->
                Column {
                    // Inset as Material 3 insets its own label above a field.
                    ShkText(
                        text = label,
                        style = ShkTextStyle.Caption,
                        color = labelColor,
                        modifier = Modifier.padding(
                            start = ShkSpacing.ExtraSmall,
                            end = ShkSpacing.ExtraSmall,
                            bottom = ShkSpacing.ExtraSmall,
                        ),
                    )
                    // Material 3's box keeps its own width unless it is
                    // given a minimum, so it would be narrower than a long
                    // label. This makes it as wide as the field.
                    Box(Modifier.fillMaxWidth(), propagateMinConstraints = true) {
                        OutlinedTextFieldDefaults.DecorationBox(
                            value = value,
                            innerTextField = innerTextField,
                            enabled = enabled,
                            singleLine = singleLine,
                            visualTransformation = VisualTransformation.None,
                            interactionSource = interactionSource,
                            isError = isError,
                            supportingText = lineUnder?.let { text ->
                                { LineUnderField(text, isError) }
                            },
                            suffix = suffix?.let { shown ->
                                { Suffix(shown, suffixDescription ?: shown, textStyle, enabled) }
                            },
                            colors = colors,
                            container = {
                                OutlinedTextFieldDefaults.Container(
                                    enabled = enabled,
                                    isError = isError,
                                    interactionSource = interactionSource,
                                    colors = colors,
                                    shape = ShkShapes.Field,
                                )
                            },
                        )
                    }
                }
            },
        )
    }
}

/**
 * Compose's own text field, which takes a text and keeps the cursor to
 * itself, would place the cursor before the first letter until the user
 * moves it. So it is kept here instead, in the same way, only that a field
 * with the focus starts with it after the text, or with [selectedAtStart]
 * selected.
 */
@Composable
private fun FieldWithItsSelection(
    value: String,
    onValueChange: (String) -> Unit,
    selectedAtStart: IntRange?,
    modifier: Modifier,
    enabled: Boolean,
    textStyle: TextStyle,
    keyboardOptions: KeyboardOptions,
    keyboardActions: KeyboardActions,
    singleLine: Boolean,
    interactionSource: MutableInteractionSource,
    cursorBrush: Brush,
    decorationBox: @Composable (innerTextField: @Composable () -> Unit) -> Unit,
) {
    // What it was when the field first showed.
    val selected = remember { selectedAtStart?.takeUnless { it.isEmpty() }?.let { TextRange(it.first, it.last + 1) } }
    // Null until the user types or moves the cursor. Kept over a turn of
    // the phone only where the start would select the characters again.
    var selection by if (selected == null) {
        remember { mutableStateOf<TextRange?>(null) }
    } else {
        rememberSaveable(stateSaver = SELECTION_SAVER) { mutableStateOf<TextRange?>(selected) }
    }
    // What the keyboard is still composing.
    var composed by remember { mutableStateOf<TextRange?>(null) }
    // Two changes can come before the caller answers the first one.
    var reported by remember(value) { mutableStateOf(value) }
    // Not without the focus: the field would show the end of a long text.
    // Not after a tap either: a tap before the first letter changes nothing
    // for Compose, so it is not reported.
    val touch = remember { TouchOnField() }
    var startsAfterText by remember { mutableStateOf(false) }
    val atStart = if (startsAfterText) TextRange(value.length) else TextRange.Zero
    val text = remember(value) { neverTheSame(value) }
    val shown = TextFieldValue(text, selection ?: atStart, composed)
    // A range past the end of the text ends there, also once the caller
    // gives a longer one.
    SideEffect {
        if (selection != null) selection = shown.selection
        composed = shown.composition
    }
    BasicTextField(
        value = shown,
        onValueChange = { changed ->
            selection = changed.selection
            composed = changed.composition
            if (changed.text != reported) {
                reported = changed.text
                onValueChange(changed.text)
            }
        },
        modifier = modifier
            .onFocusChanged { startsAfterText = it.isFocused && !touch.isOn }
            .pointerInput(touch) { touch.follow(this) },
        enabled = enabled,
        textStyle = textStyle,
        keyboardOptions = keyboardOptions,
        keyboardActions = keyboardActions,
        singleLine = singleLine,
        interactionSource = interactionSource,
        cursorBrush = cursorBrush,
        decorationBox = decorationBox,
    )
}

/**
 * [value] for the field to draw, with a mark that nobody sees and that no
 * change from the keyboard has. Without it, Compose would not report a
 * change that brings back the very text it drew last, such as a letter that
 * is typed and deleted again before the next frame, and the letter would
 * stay.
 */
internal fun neverTheSame(value: String): AnnotatedString = buildAnnotatedString {
    append(value)
    addStringAnnotation(tag = DRAWN, annotation = "", start = 0, end = 0)
}

/** True for a text that comes from what was drawn ([neverTheSame]), such as after an arrow key, and not from the keyboard. */
internal fun AnnotatedString.isAsDrawn(): Boolean = hasStringAnnotations(tag = DRAWN, start = 0, end = length)

private const val DRAWN = "drawn"

/** Tells whether the field gets the focus from a tap on it. */
private class TouchOnField {
    var isOn = false
        private set

    /** A tap gives the focus when the finger lifts, between these two. */
    suspend fun follow(scope: PointerInputScope) = scope.awaitPointerEventScope {
        while (true) {
            if (awaitPointerEvent(PointerEventPass.Initial).isPressed()) isOn = true
            isOn = awaitPointerEvent(PointerEventPass.Final).isPressed()
        }
    }

    private fun PointerEvent.isPressed(): Boolean = changes.any { it.pressed }
}

/** Keeps where a selection starts and ends, and nothing of the text. */
private val SELECTION_SAVER: Saver<TextRange?, Any> = listSaver(
    save = { range -> range?.let { listOf(it.start, it.end) }.orEmpty() },
    restore = { TextRange(it[0], it[1]) },
)

/**
 * The unit after the typed text, such as "ml", in the style of the typed
 * text and the secondary text colour. TalkBack reads [description] in its
 * place, such as "millilitres".
 */
@Composable
private fun Suffix(text: String, description: String, textStyle: ShkTextStyle, enabled: Boolean) {
    val colors = ShkTheme.colors
    ShkText(
        text = text,
        style = textStyle,
        color = if (enabled) colors.textSecondary else colors.textSecondary.copy(alpha = DisabledContentAlpha),
        modifier = Modifier.clearAndSetSemantics { this.text = AnnotatedString(description) },
    )
}

/**
 * The help or error line under the box, in the caption style and the
 * colour Material 3 gives it. An error is hidden from TalkBack as text,
 * because the field already announces it as its error.
 */
@Composable
private fun LineUnderField(text: String, isError: Boolean) {
    ShkText(
        text = text,
        style = ShkTextStyle.Caption,
        modifier = if (isError) Modifier.clearAndSetSemantics {} else Modifier,
    )
}

/**
 * The colours of a text field. The text is `text`, the box `outline`, the
 * label and the line under the box `textSecondary`. A focused field draws
 * its box and label in the accent, a field in error in the error colour.
 * The disabled colours are Material 3's.
 */
@Composable
private fun textFieldColors(): TextFieldColors {
    val colors = ShkTheme.colors
    return OutlinedTextFieldDefaults.colors(
        focusedTextColor = colors.text,
        unfocusedTextColor = colors.text,
        errorTextColor = colors.text,
        cursorColor = colors.accent,
        errorCursorColor = colors.error,
        focusedBorderColor = colors.accent,
        unfocusedBorderColor = colors.outline,
        errorBorderColor = colors.error,
        focusedLabelColor = colors.accent,
        unfocusedLabelColor = colors.textSecondary,
        errorLabelColor = colors.error,
        focusedSupportingTextColor = colors.textSecondary,
        unfocusedSupportingTextColor = colors.textSecondary,
        errorSupportingTextColor = colors.error,
    )
}

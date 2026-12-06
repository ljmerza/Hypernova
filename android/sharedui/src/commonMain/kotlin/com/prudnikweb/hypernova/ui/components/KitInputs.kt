package com.prudnikweb.hypernova.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.prudnikweb.hypernova.ui.console.ConsoleField
import com.prudnikweb.hypernova.ui.console.ConsoleLook
import com.prudnikweb.hypernova.data.EnterKey
import com.prudnikweb.hypernova.data.EnterKeys
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.ui.theme.consoleCodeLook
import com.prudnikweb.hypernova.ui.platform.enterKey
import com.prudnikweb.hypernova.ui.platform.enterSetting
import com.prudnikweb.hypernova.ui.platform.stringResource

/**
 * A one-line text box in the kit's frame: a name, an address, a token. [label] over it, [help] under it ([error] in its
 * place, with a red outline), [placeholder] while it is empty, [glyph] as its lead. [secret] hides the words behind dots
 * with a password keyboard; [code] draws them in the code face. With [clearable], while there are words, a cross at the
 * end clears them; a screen reader hears it as [clearLabel] (else the app's "Close"). [onDone] answers the keyboard's
 * Done and its Go. [enabled] false makes it read-only and dimmed. [said] is what a screen reader calls the box.
 * [onValueChange] is called only when the text changes.
 */
@Composable
fun TextInput(
    value: String, onValueChange: (String) -> Unit, modifier: Modifier = Modifier, label: String? = null,
    placeholder: String = "", help: String? = null, error: String? = null, enabled: Boolean = true, secret: Boolean = false,
    code: Boolean = false, keyboard: KeyboardOptions = KeyboardOptions.Default, onDone: (() -> Unit)? = null,
    said: String? = label, glyph: Mark? = null, clearable: Boolean = false, clearLabel: String? = null,
) {
    val closeWord = stringResource(Str.dismiss)
    val done: (() -> Unit)? = onDone
    KitTextBox(
        value = value, onValueChange = onValueChange, modifier = modifier, label = label, placeholder = placeholder,
        help = help, error = error, enabled = enabled, code = code, singleLine = true, minLines = 1, maxLines = 1,
        keyboard = keyboard.copy(
            keyboardType = if (secret) KeyboardType.Password else keyboard.keyboardType,
            imeAction = if (done != null && keyboard.imeAction == ImeAction.Default) ImeAction.Done else keyboard.imeAction,
        ),
        actions = if (done != null) KeyboardActions(onDone = { done() }, onGo = { done() }) else KeyboardActions.Default,
        said = said,
        transform = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
        glyph = glyph,
        end = if (clearable && enabled && value.isNotEmpty()) {
            { CrossKey(clearLabel ?: closeWord) { onValueChange("") } }
        } else null,
    )
}

/**
 * A box of several lines in the kit's frame: a prompt, a description, JSON. It grows from [minLines] to [maxLines], then
 * scrolls inside. [label], [placeholder], [help], [error], [enabled], [code] and [said] as for [TextInput]. [commands]
 * marks a leading command ([ShortcutHighlight]). With [onSend] the box sends as a whole: with the Enter key setting on Send,
 * Enter (a hardware one, the keyboard's Send, or a soft keyboard's typed new line) calls it while [canSend], and a
 * hardware Shift+Enter puts a new line in. [onDone] answers Done where [keyboard] asks for it.
 */
@Composable
fun MultiLineInput(
    value: String, onValueChange: (String) -> Unit, modifier: Modifier = Modifier, label: String? = null,
    placeholder: String = "", help: String? = null, error: String? = null, enabled: Boolean = true, minLines: Int = 3,
    maxLines: Int = 8, code: Boolean = false, commands: Boolean = false, onSend: (() -> Unit)? = null, canSend: Boolean = true,
    keyboard: KeyboardOptions = KeyboardOptions.Default, said: String? = label, onDone: (() -> Unit)? = null,
) {
    val sends = onSend != null && enterSetting() == EnterKey.Send
    val done: (() -> Unit)? = onDone
    KitTextBox(
        value = value, onValueChange = onValueChange, modifier = modifier, label = label, placeholder = placeholder,
        help = help, error = error, enabled = enabled, code = code, singleLine = false,
        minLines = minLines.coerceAtLeast(1), maxLines = maxLines.coerceAtLeast(minLines.coerceAtLeast(1)),
        keyboard = if (sends) keyboard.copy(imeAction = ImeAction.Send) else keyboard,
        actions = if (done != null) KeyboardActions(onDone = { done() }) else KeyboardActions.Default,
        said = said,
        transform = if (commands) ShortcutHighlight else VisualTransformation.None,
        onSend = onSend, canSend = canSend,
    )
}

/**
 * A search box in the kit's frame: a lens as its lead, [placeholder] while empty, a keyboard with no capitals and no
 * autocorrect whose action is Search (calling [onSearch] when given). A cross at the end clears the words while there
 * are any; with [onClose] it is always there and closes the search instead. The cross is heard as [closeLabel] (else the
 * app's "Close"); the box as [label] (else [placeholder]). [label] is not drawn.
 */
@Composable
fun SearchInput(
    value: String, onValueChange: (String) -> Unit, placeholder: String, modifier: Modifier = Modifier,
    label: String? = null, onClose: (() -> Unit)? = null, closeLabel: String? = null, onSearch: (() -> Unit)? = null,
) {
    val crossWord = closeLabel ?: stringResource(Str.dismiss)
    val search: (() -> Unit)? = onSearch
    val close: (() -> Unit)? = onClose
    KitTextBox(
        value = value, onValueChange = onValueChange, modifier = modifier, label = null, placeholder = placeholder,
        help = null, error = null, enabled = true, code = false, singleLine = true, minLines = 1, maxLines = 1,
        keyboard = KeyboardOptions(
            capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, imeAction = ImeAction.Search,
        ),
        actions = if (search != null) KeyboardActions(onSearch = { search() }) else KeyboardActions.Default,
        said = label ?: placeholder,
        transform = VisualTransformation.None,
        glyph = Mark.Magnifier,
        end = when {
            close != null -> { { CrossKey(crossWord) { close() } } }
            value.isNotEmpty() -> { { CrossKey(crossWord) { onValueChange("") } } }
            else -> null
        },
    )
}

/**
 * A number in the kit's frame, in the code face, with a number pad: only digits go in (with [decimals] also the first
 * point, and a decimal pad); anything else typed or pasted is dropped. [label], [placeholder], [help], [error] and
 * [enabled] as for [TextInput]; [onDone] answers Done.
 */
@Composable
fun NumberInput(
    value: String, onValueChange: (String) -> Unit, modifier: Modifier = Modifier, label: String? = null,
    placeholder: String = "", help: String? = null, error: String? = null, enabled: Boolean = true, decimals: Boolean = false,
    onDone: (() -> Unit)? = null,
) {
    val done: (() -> Unit)? = onDone
    KitTextBox(
        value = value, onValueChange = onValueChange, modifier = modifier, label = label, placeholder = placeholder,
        help = help, error = error, enabled = enabled, code = true, singleLine = true, minLines = 1, maxLines = 1,
        keyboard = KeyboardOptions(
            keyboardType = if (decimals) KeyboardType.Decimal else KeyboardType.Number,
            imeAction = if (done != null) ImeAction.Done else ImeAction.Default,
        ),
        actions = if (done != null) KeyboardActions(onDone = { done() }) else KeyboardActions.Default,
        said = label,
        transform = VisualTransformation.None,
        only = { numberOnly(it, decimals) },
    )
}

/** [next] with every character but digits (and, with [decimals], the first point) taken out, its cursor kept in step. */
private fun numberOnly(next: TextFieldValue, decimals: Boolean): TextFieldValue {
    val text = next.text
    val kept = StringBuilder(text.length)
    val before = IntArray(text.length + 1)
    var point = false
    for (i in text.indices) {
        before[i] = kept.length
        val c = text[i]
        if (c in '0'..'9') kept.append(c)
        else if (decimals && c == '.' && !point) { kept.append(c); point = true }
    }
    before[text.length] = kept.length
    if (kept.length == text.length) return next
    val s = before[next.selection.start.coerceIn(0, text.length)]
    val e = before[next.selection.end.coerceIn(0, text.length)]
    return TextFieldValue(kept.toString(), TextRange(s, e))
}

/** The kit's text style: 13/19 (scaled with the look's text size) in the look's face, or the code face, in ink. */
private fun kitWords(look: ConsoleLook, code: Boolean): TextStyle = TextStyle(
    fontFamily = if (code) consoleCodeLook(look).mono else look.mono,
    fontWeight = FontWeight(400),
    fontSize = (13 * look.textScale).sp,
    lineHeight = (19 * look.textScale).sp,
    color = look.ink,
)

/**
 * Every kit box: a [ConsoleField] holding a [BasicTextField] that keeps its own text and cursor. [only] trims what is
 * typed before it is taken; [onSend] makes the box send by the Enter rules.
 */
@Composable
private fun KitTextBox(
    value: String, onValueChange: (String) -> Unit, modifier: Modifier, label: String?, placeholder: String,
    help: String?, error: String?, enabled: Boolean, code: Boolean, singleLine: Boolean, minLines: Int, maxLines: Int,
    keyboard: KeyboardOptions, actions: KeyboardActions, said: String?, transform: VisualTransformation,
    glyph: Mark? = null, end: (@Composable () -> Unit)? = null,
    onSend: (() -> Unit)? = null, canSend: Boolean = true, only: ((TextFieldValue) -> TextFieldValue)? = null,
) {
    val look = kitLook()
    val setting = enterSetting()
    val sendNow = rememberUpdatedState(onSend)
    val canSendNow = rememberUpdatedState(canSend)
    val sends = onSend != null && setting == EnterKey.Send
    val kept = remember { KitHeld(value) }
    val shown = kept.showing(value)
    SideEffect { kept.settle(shown) }
    var focused by remember { mutableStateOf(false) }
    val style = kitWords(look, code)
    val sendActions = if (sends) {
        KeyboardActions(
            onDone = actions.onDone, onGo = actions.onGo, onSearch = actions.onSearch, onNext = actions.onNext,
            onPrevious = actions.onPrevious,
            onSend = { if (canSendNow.value) sendNow.value?.invoke() },
        )
    } else actions

    ConsoleField(
        look = look,
        modifier = modifier,
        label = label,
        help = help,
        error = error,
        enabled = enabled,
        focused = focused && enabled,
        multiLine = !singleLine,
        lead = if (glyph != null) { { tint -> Emblem(glyph, size = 16.dp, color = tint) } } else null,
        end = end,
        field = {
            BasicTextField(
                value = shown,
                onValueChange = { typed ->
                    val next = only?.invoke(typed) ?: typed
                    kept.take(shown, next, sends, canSendNow.value, { sendNow.value?.invoke() }, onValueChange)
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .onFocusChanged { focused = it.isFocused }
                    .then(
                        if (onSend != null) {
                            Modifier.enterKey(setting, { canSendNow.value }, { sendNow.value?.invoke() }, { kept.shiftEnter = it })
                        } else Modifier,
                    )
                    .then(if (said != null) Modifier.semantics { contentDescription = said } else Modifier),
                readOnly = !enabled,
                textStyle = style,
                cursorBrush = SolidColor(look.live),
                singleLine = singleLine,
                minLines = minLines,
                maxLines = maxLines,
                keyboardOptions = keyboard,
                keyboardActions = sendActions,
                visualTransformation = transform,
                decorationBox = { inner ->
                    Box(contentAlignment = if (singleLine) Alignment.CenterStart else Alignment.TopStart) {
                        if (shown.text.isEmpty() && placeholder.isNotEmpty()) {
                            BasicText(AnnotatedString(placeholder), style = style.copy(color = look.dim), softWrap = true)
                        }
                        inner()
                    }
                },
            )
        },
    )
}

/**
 * What a kit box holds, with its cursor and composing text, kept between keystrokes; a value that differs came from
 * outside and is shown with the cursor at its end.
 */
private class KitHeld(initial: String) {
    var held by mutableStateOf(TextFieldValue(initial, TextRange(initial.length)))
    /** Set when a hardware Shift+Enter was just reported, so the new line it types goes in. */
    var shiftEnter = false

    fun showing(value: String): TextFieldValue =
        if (held.text == value) held else TextFieldValue(value, TextRange(value.length))

    fun settle(shown: TextFieldValue) {
        if (held !== shown) held = shown
    }

    /** As the older box's: a lone typed new line in a box that sends is Enter; other changes are kept and reported. */
    fun take(
        shown: TextFieldValue, next: TextFieldValue, sends: Boolean, canSend: Boolean,
        send: () -> Unit, changed: (String) -> Unit,
    ) {
        if (sends && !shiftEnter && EnterKeys.typedNewline(shown.text, next.text)) {
            if (canSend) send()
            return
        }
        if (next.text != shown.text) shiftEnter = false
        held = next
        if (next.text != shown.text) changed(next.text)
    }
}

/** The cross at a box's end: a 48dp target a screen reader hears as a button named [said]. */
@Composable
private fun CrossKey(said: String, onClick: () -> Unit) {
    val look = kitLook()
    Box(
        Modifier
            .size(48.dp)
            .clickable(remember { MutableInteractionSource() }, indication = null, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = said },
        contentAlignment = Alignment.Center,
    ) {
        Emblem(Mark.Close, size = 14.dp, color = look.dim)
    }
}

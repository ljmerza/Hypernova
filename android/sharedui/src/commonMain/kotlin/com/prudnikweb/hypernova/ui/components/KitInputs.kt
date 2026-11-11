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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.prudnikweb.hypernova.data.EnterKey
import com.prudnikweb.hypernova.data.EnterKeys
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.ui.console.ConsoleField
import com.prudnikweb.hypernova.ui.console.ConsoleLook
import com.prudnikweb.hypernova.ui.platform.enterKey
import com.prudnikweb.hypernova.ui.platform.enterSetting
import com.prudnikweb.hypernova.ui.platform.stringResource
import com.prudnikweb.hypernova.ui.theme.consoleCodeLook

/*
 * The kit's text boxes (docs/DESIGN.md, "The kit"; KitBoxes.kt has what the kit is): each a square box at least 48dp tall
 * (ConsoleField) with a label over it and a help line under it, which an error replaces, its outline red and 2dp wide. The
 * words are the Font setting's face, or JetBrains Mono with [code] (a path, a command, a key's name).
 */

/** One line of words: a name, an address, a token ([secret] hides it). [onDone] is the keyboard's Done. */
@Composable
fun TextInput(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    label: String? = null,
    placeholder: String = "",
    help: String? = null,
    error: String? = null,
    enabled: Boolean = true,
    secret: Boolean = false,
    code: Boolean = false,
    keyboard: KeyboardOptions = KeyboardOptions.Default,
    onDone: (() -> Unit)? = null,
    /** What TalkBack calls the box where no label is drawn (a heading over it already says it). */
    said: String? = label,
    /** A glyph before the words (a folder for a path). */
    glyph: Glyph? = null,
    /** A cross at the end while there are words, that clears them ([clearLabel] for TalkBack, Close unless said). */
    clearable: Boolean = false,
    clearLabel: String? = null,
) {
    val clear = clearLabel ?: stringResource(Str.close)
    KitTextBox(
        value, onValueChange, modifier, label, placeholder, help, error, enabled,
        singleLine = true, minLines = 1, maxLines = 1, code = code, secret = secret, keyboard = keyboard, onDone = onDone, said = said,
        lead = glyph?.let { g -> { tint -> Icon(g, size = 16.dp, color = tint, stroke = 1.4.dp) } },
        end = if (clearable && value.isNotEmpty()) ({ ClearKey(clear) { onValueChange("") } }) else null,
    )
}

/** The cross that clears a box (or closes a search): a 48dp target. */
@Composable
private fun ClearKey(label: String, onClick: () -> Unit) {
    val look = kitLook()
    Box(
        Modifier
            .size(48.dp)
            .clickable(remember { MutableInteractionSource() }, indication = null, role = Role.Button, onClickLabel = label, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) { Icon(Glyph.Cross, size = 12.dp, color = look.muted) }
}

/**
 * Several lines: a prompt, a description, JSON. It grows from [minLines] to [maxLines], then scrolls inside. [commands]: a
 * prompt for an agent, its leading `/command` or `!` marked. [onSend]: a box that sends as a whole; with Settings' Enter key on
 * Send, the keyboard's Enter is [onSend] while [canSend], and a hardware Shift+Enter is a new line.
 */
@Composable
fun MultiLineInput(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    label: String? = null,
    placeholder: String = "",
    help: String? = null,
    error: String? = null,
    enabled: Boolean = true,
    minLines: Int = 3,
    maxLines: Int = 8,
    code: Boolean = false,
    commands: Boolean = false,
    onSend: (() -> Unit)? = null,
    canSend: Boolean = true,
    keyboard: KeyboardOptions = KeyboardOptions.Default,
    /** What TalkBack calls the box where no label is drawn (a heading over it already says it). */
    said: String? = label,
    /** The keyboard's Done, where [keyboard] asks for it (a link pasted in, wrapping over lines). */
    onDone: (() -> Unit)? = null,
) {
    KitTextBox(
        value, onValueChange, modifier, label, placeholder, help, error, enabled,
        singleLine = false, minLines = minLines, maxLines = maxLines, code = code, commands = commands, onSend = onSend, canSend = canSend,
        keyboard = keyboard, said = said, onDone = onDone,
    )
}

/**
 * A search: a lens, [placeholder] (what TalkBack calls it, too), and a cross that clears the words while there are any. With
 * [onClose] the cross always shows and closes the search instead ([closeLabel] for TalkBack). [onSearch] is the keyboard's Search.
 */
@Composable
fun SearchInput(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    label: String? = null,
    onClose: (() -> Unit)? = null,
    closeLabel: String? = null,
    onSearch: (() -> Unit)? = null,
) {
    val clear = closeLabel ?: stringResource(Str.close)
    KitTextBox(
        value, onValueChange, modifier, label, placeholder, help = null, error = null, enabled = true,
        singleLine = true, minLines = 1, maxLines = 1,
        keyboard = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, imeAction = ImeAction.Search),
        onSearch = onSearch ?: {},
        said = label ?: placeholder,
        lead = { tint -> Icon(Glyph.Search, size = 16.dp, color = tint, stroke = 1.4.dp) },
        end = if (value.isNotEmpty() || onClose != null) {
            { ClearKey(clear) { if (onClose != null) onClose() else onValueChange("") } }
        } else null,
    )
}

/** A whole number (with [decimals], one with a point): only digits go in, the keyboard is the number pad. */
@Composable
fun NumberInput(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    label: String? = null,
    placeholder: String = "",
    help: String? = null,
    error: String? = null,
    enabled: Boolean = true,
    decimals: Boolean = false,
    onDone: (() -> Unit)? = null,
) {
    KitTextBox(
        value, { typed -> onValueChange(numberOnly(typed, decimals)) }, modifier, label, placeholder, help, error, enabled,
        singleLine = true, minLines = 1, maxLines = 1, code = true,
        keyboard = KeyboardOptions(keyboardType = if (decimals) KeyboardType.Decimal else KeyboardType.Number),
        onDone = onDone,
    )
}

/** What a number box keeps of what's typed: the digits, and with [decimals] the first point. */
internal fun numberOnly(typed: String, decimals: Boolean): String {
    var point = false
    return buildString {
        for (c in typed) {
            if (c.isDigit()) append(c)
            else if (decimals && c == '.' && !point) { point = true; append(c) }
        }
    }
}

/** The words in a text box: 13/19, as the message box's, in the look's face. */
private fun inputStyle(look: ConsoleLook): TextStyle =
    TextStyle(fontFamily = look.mono, fontSize = (13 * look.textScale).sp, lineHeight = (19 * look.textScale).sp, color = look.ink)

@Composable
private fun KitTextBox(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier,
    label: String?,
    placeholder: String,
    help: String?,
    error: String?,
    enabled: Boolean,
    singleLine: Boolean,
    minLines: Int,
    maxLines: Int,
    code: Boolean = false,
    secret: Boolean = false,
    keyboard: KeyboardOptions = KeyboardOptions.Default,
    onDone: (() -> Unit)? = null,
    commands: Boolean = false,
    onSend: (() -> Unit)? = null,
    canSend: Boolean = true,
    onSearch: (() -> Unit)? = null,
    said: String? = label,
    lead: (@Composable (tint: Color) -> Unit)? = null,
    end: (@Composable () -> Unit)? = null,
) {
    val base = kitLook()
    val look = if (code) consoleCodeLook(base) else base
    val style = inputStyle(look)
    val field = rememberFieldValue(value)
    var focused by remember { mutableStateOf(false) }
    val sends = onSend != null && enterSetting() == EnterKey.Send
    // A Shift+Enter let through to the field: its one new line goes in.
    val shiftEnter = remember { booleanArrayOf(false) }
    val canSendNow by rememberUpdatedState(canSend)
    val sendNow by rememberUpdatedState(onSend)
    ConsoleField(
        base,
        field = {
            BasicTextField(
                value = field.value,
                onValueChange = change@{
                    // A keyboard that types a new line for Enter instead of pressing Send: it's Enter.
                    if (sends && !shiftEnter[0] && EnterKeys.typedNewline(field.value.text, it.text)) {
                        if (canSend) onSend?.invoke()
                        return@change
                    }
                    shiftEnter[0] = false
                    field.value = it
                    if (it.text != value) onValueChange(it.text)
                },
                enabled = enabled,
                textStyle = style,
                cursorBrush = SolidColor(base.live),
                singleLine = singleLine,
                minLines = minLines,
                maxLines = maxLines,
                keyboardOptions = (if (secret) keyboard.copy(keyboardType = KeyboardType.Password) else keyboard)
                    .let { if (sends) it.copy(imeAction = ImeAction.Send) else it },
                visualTransformation = when {
                    secret -> PasswordVisualTransformation()
                    commands -> CommandHighlight
                    else -> VisualTransformation.None
                },
                keyboardActions = when {
                    sends -> KeyboardActions(onSend = { if (canSend) onSend?.invoke() })
                    onSearch != null -> KeyboardActions(onSearch = { onSearch() })
                    // Done, or Go where the keyboard asks for it (a path to go to).
                    onDone != null -> KeyboardActions(onDone = { onDone() }, onGo = { onDone() })
                    else -> KeyboardActions.Default
                },
                modifier = Modifier
                    .then(if (sends) Modifier.enterKey(EnterKey.Send, { canSendNow }, { sendNow?.invoke() }, { shiftEnter[0] = it }) else Modifier)
                    .fillMaxWidth()
                    .onFocusChanged { focused = it.isFocused }
                    .semantics { if (said != null) contentDescription = said },
                decorationBox = { inner ->
                    Box(Modifier.fillMaxWidth()) {
                        if (value.isEmpty() && placeholder.isNotEmpty()) BasicText(placeholder, style = style.copy(color = base.dim))
                        inner()
                    }
                },
            )
        },
        modifier = modifier.fillMaxWidth(),
        label = label,
        help = help,
        error = error,
        enabled = enabled,
        focused = focused,
        multiLine = !singleLine,
        lead = lead,
        end = end,
    )
}

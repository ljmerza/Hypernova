package com.prudnikweb.hypernova.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.ui.console.ConsoleCheck
import com.prudnikweb.hypernova.ui.console.body
import com.prudnikweb.hypernova.data.ShortcutCall
import com.prudnikweb.hypernova.data.EnterKey
import com.prudnikweb.hypernova.data.EnterKeys
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.ui.theme.CodeFont
import com.prudnikweb.hypernova.ui.theme.Lettering
import com.prudnikweb.hypernova.ui.platform.enterKey
import com.prudnikweb.hypernova.ui.platform.enterSetting
import com.prudnikweb.hypernova.ui.theme.restyle

/**
 * "Something is loading": a working activity mark, a gap, then [text] in the quiet body style, wrapping. A screen reader
 * reads the words.
 */
@Composable
fun BusyLine(text: String, modifier: Modifier = Modifier) {
    val look = kitLook()
    Row(modifier.semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically) {
        Orb(Liveliness.Busy)
        Spacer(Modifier.width(10.dp))
        BasicText(AnnotatedString(text), Modifier.weight(1f), style = look.body.copy(color = look.muted), softWrap = true)
    }
}

/**
 * How a prompt being typed is drawn: the command it starts with (as [ShortcutCall.nameRange] finds it) in the monospaced face and
 * the accent colour on a faint accent wash; the text and its offsets stay exactly as typed (the identity mapping). A
 * prompt with no leading command comes back as it is.
 */
object ShortcutHighlight : VisualTransformation {
    /** The style of the leading command: [CodeFont] in [Hue.highlight] on a tenth of [Hue.highlight]. */
    internal val Head: SpanStyle = SpanStyle(color = Hue.highlight, fontFamily = CodeFont, background = Hue.highlight.copy(alpha = 0.1f))

    /** Marks the leading command of [text], if it has one. */
    override fun filter(text: AnnotatedString): TransformedText {
        val lead = ShortcutCall.nameRange(text.text) ?: return TransformedText(text, OffsetMapping.Identity)
        val marked = AnnotatedString.Builder(text).apply { addStyle(Head, lead.first, lead.last + 1) }.toAnnotatedString()
        return TransformedText(marked, OffsetMapping.Identity)
    }
}

/**
 * The text box the older screens use: a square box at least 48dp tall, one line ([singleLine]) or several ([minLines]
 * to [maxLines]), keeping its own cursor while typing and showing a value set from outside with the cursor at its end.
 * [placeholder] shows while it is empty; [error] turns the outline red; [label] is what a screen reader calls it; [secret]
 * hides the words behind dots with a password keyboard; [commands] marks a leading command ([ShortcutHighlight]).
 * [onSend] (with the Enter key setting on Send) makes Enter send while [canSend]; otherwise [onDone] answers the
 * keyboard's Done. [keyboard] gives the rest of the keyboard's options. [mono] has no effect (the look has one face).
 * [onValueChange] is called only when the text changes.
 */
@Composable
fun EntryBox(
    value: String, onValueChange: (String) -> Unit, modifier: Modifier = Modifier, placeholder: String = "",
    singleLine: Boolean = true, minLines: Int = 1, maxLines: Int = if (singleLine) 1 else 8, mono: Boolean = false,
    secret: Boolean = false, error: Boolean = false, keyboard: KeyboardOptions = KeyboardOptions.Default, label: String? = null,
    onDone: (() -> Unit)? = null, commands: Boolean = false, onSend: (() -> Unit)? = null, canSend: Boolean = true,
) {
    val look = kitLook()
    val setting = enterSetting()
    val sendNow = rememberUpdatedState(onSend)
    val canSendNow = rememberUpdatedState(canSend)
    val sends = onSend != null && setting == EnterKey.Send
    val held = remember { TypedText(value) }
    val shown = held.showing(value)
    SideEffect { held.settle(shown) }

    val style = look.restyle(Lettering.main).copy(color = Hue.text)
    val transform = when {
        secret -> PasswordVisualTransformation()
        commands -> ShortcutHighlight
        else -> VisualTransformation.None
    }
    val options = keyboard.copy(
        keyboardType = if (secret) KeyboardType.Password else keyboard.keyboardType,
        imeAction = when {
            sends -> ImeAction.Send
            onDone != null && keyboard.imeAction == ImeAction.Default -> ImeAction.Done
            else -> keyboard.imeAction
        },
    )
    val actions = KeyboardActions(
        onSend = if (sends) { { if (canSendNow.value) sendNow.value?.invoke() } } else null,
        onDone = if (onDone != null) { { onDone() } } else null,
    )
    val outline = if (error) Hue.alarm.copy(alpha = 0.6f) else look.line
    BasicTextField(
        value = shown,
        onValueChange = { next ->
            held.take(shown, next, sends, canSendNow.value, { sendNow.value?.invoke() }, onValueChange)
        },
        modifier = modifier
            .fillMaxWidth()
            .then(
                if (onSend != null) {
                    Modifier.enterKey(setting, { canSendNow.value }, { sendNow.value?.invoke() }, { held.shiftEnter = it })
                } else Modifier,
            )
            .then(if (label != null) Modifier.semantics { contentDescription = label } else Modifier),
        textStyle = style,
        cursorBrush = SolidColor(Hue.highlight),
        singleLine = singleLine,
        minLines = if (singleLine) 1 else minLines,
        maxLines = if (singleLine) 1 else maxLines,
        keyboardOptions = options,
        keyboardActions = actions,
        visualTransformation = transform,
        decorationBox = { inner ->
            Box(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .background(look.panel)
                    .border(1.dp, outline)
                    .padding(horizontal = 12.dp, vertical = 12.dp),
                contentAlignment = if (singleLine) Alignment.CenterStart else Alignment.TopStart,
            ) {
                if (shown.text.isEmpty() && placeholder.isNotEmpty()) {
                    BasicText(AnnotatedString(placeholder), style = style.copy(color = Hue.textFaint), softWrap = true)
                }
                inner()
            }
        },
    )
}

/**
 * What a text box holds, with its cursor and any composing text, kept between keystrokes. A value that differs from
 * what it holds came from outside and is shown with the cursor at its end.
 */
private class TypedText(initial: String) {
    var held by mutableStateOf(TextFieldValue(initial, TextRange(initial.length)))
    /** Set when a hardware Shift+Enter was just reported, so the new line it types goes in. */
    var shiftEnter = false

    fun showing(value: String): TextFieldValue =
        if (held.text == value) held else TextFieldValue(value, TextRange(value.length))

    fun settle(shown: TextFieldValue) {
        if (held !== shown) held = shown
    }

    /**
     * Takes [next] from the text field over [shown]: a soft keyboard's lone typed new line, in a box that [sends], sends
     * (while [canSend]) and is dropped; anything else is kept, and [changed] hears of it when the text itself changed.
     */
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

/** A switch's mark alone: exactly [FlipSwitch]. */
@Composable
fun SwitchMark(checked: Boolean, modifier: Modifier = Modifier) {
    FlipSwitch(checked, modifier)
}

/** The mark of one of several, filled while [selected]. It takes no taps (its row does). [color] has no effect. */
@Composable
fun OptionDot(selected: Boolean, color: Color = Hue.highlight) {
    ConsoleCheck(selected, kitLook(), one = true)
}

/** A tick box's mark, ticked while [checked]. It takes no taps (its row does). [color] has no effect. */
@Composable
fun TickBox(checked: Boolean, color: Color = Hue.highlight) {
    ConsoleCheck(checked, kitLook())
}

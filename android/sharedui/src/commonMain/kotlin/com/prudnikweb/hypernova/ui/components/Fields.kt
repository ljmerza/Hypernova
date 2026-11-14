package com.prudnikweb.hypernova.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.neverEqualPolicy
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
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
import com.prudnikweb.hypernova.data.CommandRun
import com.prudnikweb.hypernova.data.EnterKey
import com.prudnikweb.hypernova.data.EnterKeys
import com.prudnikweb.hypernova.ui.theme.HN
import com.prudnikweb.hypernova.ui.theme.HText
import com.prudnikweb.hypernova.ui.theme.JetBrainsMono
import com.prudnikweb.hypernova.ui.theme.LocalConsole
import com.prudnikweb.hypernova.ui.theme.Motion
import com.prudnikweb.hypernova.ui.theme.Type
import com.prudnikweb.hypernova.ui.platform.enterKey
import com.prudnikweb.hypernova.ui.platform.enterSetting
import com.prudnikweb.hypernova.ui.theme.restyle

/** A quiet "something is loading" line: a live planet and [text]. */
@Composable
fun LoadingLine(text: String, modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Planet(Activity.Live)
        Spacer(Modifier.width(10.dp))
        HText(text, style = Type.small, color = HN.inkMuted)
    }
}

/**
 * A text field's whole value (text, cursor, composing text) kept for a `String` someone else owns: the cursor and
 * composing text stay put while typing, and the cursor goes to the end when the text is changed from outside.
 */
@Stable
class FieldValue(initial: TextFieldValue) {
    private var held: TextFieldValue = initial
    private val readers = mutableStateOf(Unit, neverEqualPolicy())

    /** The value now; reading it is a state read, and setting it tells its readers. */
    var value: TextFieldValue
        get() {
            readers.value
            return held
        }
        set(to) {
            held = to
            readers.value = Unit
        }

    /** Makes the held text [text] with the cursor at its end when it differs, without telling readers; else nothing. */
    fun sync(text: String) {
        if (held.text != text) held = TextFieldValue(text, TextRange(text.length))
    }
}

/** A [FieldValue] remembered for the composition, starting as [text] with the cursor at its end, synced to [text] each time. */
@Composable
fun rememberFieldValue(text: String): FieldValue {
    val field = remember { FieldValue(TextFieldValue(text, TextRange(text.length))) }
    field.sync(text)
    return field
}

/**
 * A prompt being typed, with the command it starts with marked as Claude Code reads it ([Lead]); the text and its
 * offsets stay as typed.
 */
object CommandHighlight : VisualTransformation {
    /** How a prompt's command is marked: mono, in the accent, on a faint accent wash. */
    internal val Lead: SpanStyle = SpanStyle(fontFamily = JetBrainsMono, color = HN.accent, background = HN.accent.copy(alpha = 0.1f))

    /** [text] with its leading command marked by [Lead], with the identity offset mapping. */
    override fun filter(text: AnnotatedString): TransformedText {
        val run = CommandRun.lead(text.text) ?: return TransformedText(text, OffsetMapping.Identity)
        val marked = AnnotatedString.Builder(text).apply { addStyle(Lead, run.first, run.last + 1) }.toAnnotatedString()
        return TransformedText(marked, OffsetMapping.Identity)
    }
}

/**
 * A single- or multi-line text input in the house style. With [onSend] and Settings' Enter key on Send, Enter sends
 * (when [canSend]); otherwise [onDone], when given, answers the keyboard's Done.
 */
@Composable
fun Field(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "",
    singleLine: Boolean = true,
    minLines: Int = 1,
    maxLines: Int = if (singleLine) 1 else 8,
    mono: Boolean = false,
    secret: Boolean = false,
    error: Boolean = false,
    keyboard: KeyboardOptions = KeyboardOptions.Default,
    label: String? = null,
    onDone: (() -> Unit)? = null,
    commands: Boolean = false,
    onSend: (() -> Unit)? = null,
    canSend: Boolean = true,
) {
    val look = LocalConsole.current
    val style = (
        when {
            look != null -> look.restyle(Type.body)
            mono -> Type.mono.copy(fontSize = Type.body.fontSize, lineHeight = Type.body.lineHeight)
            else -> Type.body
        }
        ).copy(color = HN.ink)
    val shape = if (look != null) RectangleShape else RoundedCornerShape(14.dp)
    val field = rememberFieldValue(value)
    val sends = onSend != null && enterSetting() == EnterKey.Send
    val latestSend by rememberUpdatedState(onSend)
    val latestCan by rememberUpdatedState(canSend)
    val shift = remember { BooleanArray(1) }

    val options = keyboard
        .let { if (secret) it.copy(keyboardType = KeyboardType.Password) else it }
        .let { if (sends) it.copy(imeAction = ImeAction.Send) else it }
    val actions = when {
        sends -> KeyboardActions(onSend = { if (latestCan) latestSend?.invoke() })
        onDone != null -> KeyboardActions(onDone = { onDone() })
        else -> KeyboardActions.Default
    }
    val shown = when {
        secret -> PasswordVisualTransformation()
        commands -> CommandHighlight
        else -> VisualTransformation.None
    }
    val enter = if (sends) {
        Modifier.enterKey(
            EnterKey.Send,
            canSend = { latestCan },
            onSend = { latestSend?.invoke() },
            shiftEnter = { shift[0] = it },
        )
    } else Modifier

    BasicTextField(
        value = field.value,
        onValueChange = { next ->
            if (sends && !shift[0] && EnterKeys.typedNewline(field.value.text, next.text)) {
                if (latestCan) latestSend?.invoke()
                return@BasicTextField
            }
            shift[0] = false
            field.value = next
            if (next.text != value) onValueChange(next.text)
        },
        modifier = modifier
            .then(enter)
            .fillMaxWidth()
            .semantics { if (label != null) contentDescription = label },
        textStyle = style,
        cursorBrush = SolidColor(HN.accent),
        singleLine = singleLine,
        minLines = minLines,
        maxLines = maxLines,
        keyboardOptions = options,
        keyboardActions = actions,
        visualTransformation = shown,
        decorationBox = { inner ->
            Box(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clip(shape)
                    .background(look?.panel ?: HN.bg800.copy(alpha = 0.6f))
                    .border(
                        1.dp,
                        when {
                            error -> HN.danger.copy(alpha = 0.6f)
                            look != null -> look.line
                            else -> HN.ink.copy(alpha = 0.1f)
                        },
                        shape,
                    )
                    .padding(horizontal = if (look != null) 12.dp else 14.dp, vertical = 13.dp),
                contentAlignment = if (singleLine) Alignment.CenterStart else Alignment.TopStart,
            ) {
                if (value.isEmpty() && placeholder.isNotEmpty()) {
                    HText(placeholder, style = style, color = HN.inkGhost, maxLines = maxLines)
                }
                inner()
            }
        },
    )
}

/** The same switch as [Toggle]: a glass track that washes in the accent when [checked], and a knob. */
@Composable
fun SwitchMark(checked: Boolean, modifier: Modifier = Modifier) = Toggle(checked, modifier)

/** A radio circle, filled with [color] when [selected]. */
@Composable
fun Radio(selected: Boolean, color: Color = HN.accent) {
    val look = LocalConsole.current
    if (look != null) {
        ConsoleCheck(selected, look, one = true)
        return
    }
    val fill by animateColorAsState(if (selected) color else HN.bg.copy(alpha = 0f), tween(Motion.FAST))
    Box(
        Modifier
            .size(18.dp)
            .clip(CircleShape)
            .border(1.dp, if (selected) color else HN.lineStrong, CircleShape)
            .padding(4.dp),
    ) {
        Box(Modifier.fillMaxSize().clip(CircleShape).background(fill))
    }
}

/** A checkbox: a rounded square that fills with [color] when [checked], with a drawn check. */
@Composable
fun CheckBox(checked: Boolean, color: Color = HN.accent) {
    val look = LocalConsole.current
    if (look != null) {
        ConsoleCheck(checked, look)
        return
    }
    val fill by animateColorAsState(if (checked) color else HN.bg.copy(alpha = 0f), tween(Motion.FAST))
    val corner = RoundedCornerShape(5.dp)
    Box(
        Modifier
            .size(18.dp)
            .clip(corner)
            .background(fill)
            .border(1.dp, if (checked) color else HN.lineStrong, corner),
        contentAlignment = Alignment.Center,
    ) {
        if (checked) Icon(Glyph.Check, size = 14.dp, color = HN.bg, stroke = 1.8.dp)
    }
}

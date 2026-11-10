package com.prudnikweb.hypernova.ui.providers

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.data.providers.BackendWords

/** The colours and text styles the pages draw with. Sizes come only from these styles. */
@Immutable
data class ProvidersLook(
    val ink: Color,
    val muted: Color,
    val faint: Color,
    val accent: Color,
    val warning: Color,
    val danger: Color,
    val rule: Color,
    val band: Color,
    val heading: TextStyle,
    val body: TextStyle,
    val small: TextStyle,
    val code: TextStyle,
    /** The screen's side margin, supplied by the host: everything that starts at a side of the screen sits this far in. */
    val side: Dp,
)

enum class AgentId { Claude, Codex }

/** The space between two things side by side (a field and its `Choose`, a button's touch area beyond its words). */
internal val Gap = 16.dp
/** The space between the words of things that wrap side by side in a row of buttons. */
internal val FlowGap = 32.dp
internal val RowVertical = 8.dp
internal val MinTouch = 48.dp

/** Wrapping text: soft wrap on, never cut off. */
@Composable
internal fun PageWords(text: String, style: TextStyle, color: Color, modifier: Modifier = Modifier) {
    BasicText(text = text, modifier = modifier, style = style.merge(TextStyle(color = color)), softWrap = true)
}

/** A line of words inside the page's side padding. */
@Composable
internal fun PageLine(text: String, style: TextStyle, color: Color, side: Dp, modifier: Modifier = Modifier) {
    PageWords(
        text,
        style,
        color,
        modifier.fillMaxWidth().padding(horizontal = side, vertical = 2.dp),
    )
}

/** One thin full-width line. */
@Composable
internal fun Rule(look: ProvidersLook, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(1.dp).background(look.rule))
}

@Composable
internal fun SectionHeading(text: String, look: ProvidersLook, modifier: Modifier = Modifier) {
    PageWords(
        text,
        look.heading,
        look.ink,
        modifier
            .fillMaxWidth()
            .padding(start = look.side, end = look.side, top = 20.dp, bottom = 4.dp)
            .semantics { heading() },
    )
}

internal val BandGap = 28.dp

/**
 * The header band that starts a block on the overview: an area filled with `band` across the width between
 * the side margins (`look.side` in from each side),
 * rounded by 10 dp, at least 44 dp tall, with 12 dp inside, holding the block's name in `heading`.
 * Anything given as [trailing] sits at the right of the name, inside the band. The name wraps,
 * so the band grows taller rather than cutting anything off.
 */
@Composable
internal fun HeaderBand(
    name: String,
    look: ProvidersLook,
    color: Color = look.ink,
    modifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier
            .fillMaxWidth()
            .padding(horizontal = look.side)
            .heightIn(min = BandMinHeight)
            .background(look.band, RoundedCornerShape(BandCorner))
            .padding(BandPadding),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PageWords(name, look.heading, color, Modifier.weight(1f).semantics { heading() })
        if (trailing != null) {
            Spacer(Modifier.width(12.dp))
            trailing()
        }
    }
}

internal val BandMinHeight = 44.dp
internal val BandCorner = 10.dp
internal val BandPadding = 12.dp

/**
 * Text in accent at small, 48 dp tall to touch, no background. [start] and [end] are the touch area beyond the
 * words: by default the side margin at the start (a button that starts at the side) and [Gap] at the end.
 */
@Composable
internal fun QuietButton(
    text: String,
    look: ProvidersLook,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    color: Color = look.accent,
    description: String? = null,
    start: Dp = look.side,
    end: Dp = Gap,
) {
    Box(
        modifier
            .heightIn(min = MinTouch)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .then(if (description != null) Modifier.semantics { contentDescription = description } else Modifier)
            .padding(start = start, end = end),
        contentAlignment = Alignment.CenterStart,
    ) {
        PageWords(text, look.small, if (enabled) color else look.faint)
    }
}

/** A tappable row with a title and a small line under it. */
@Composable
internal fun LinkRow(title: String, subtitle: String, look: ProvidersLook, onClick: () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .heightIn(min = MinTouch)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = look.side, vertical = RowVertical),
        verticalArrangement = Arrangement.Center,
    ) {
        PageWords(title, look.body, look.ink)
        PageWords(subtitle, look.small, look.muted)
    }
}

/** A drawn track and thumb, accent when on, faint when off. */
@Composable
internal fun SmallSwitch(on: Boolean, look: ProvidersLook, modifier: Modifier = Modifier) {
    val color = if (on) look.accent else look.faint
    Canvas(modifier.size(width = 36.dp, height = 20.dp)) {
        val h = size.height
        drawRoundRect(color = color.copy(alpha = color.alpha * 0.4f), cornerRadius = CornerRadius(h / 2, h / 2))
        val r = h / 2 - 2.dp.toPx()
        val cx = if (on) size.width - h / 2 else h / 2
        drawCircle(color = color, radius = r, center = Offset(cx, h / 2))
    }
}

/** A row with role Switch where the whole row toggles. Dimmed and disabled while [waiting]. */
@Composable
internal fun SwitchRow(
    title: String,
    description: String,
    on: Boolean,
    waiting: Boolean,
    look: ProvidersLook,
    onToggle: (Boolean) -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = MinTouch)
            .alpha(if (waiting) 0.6f else 1f)
            .toggleable(value = on, enabled = !waiting, role = Role.Switch, onValueChange = onToggle)
            .padding(horizontal = look.side, vertical = RowVertical),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            PageWords(title, look.body, look.ink)
            PageWords(description, look.small, look.muted)
        }
        Spacer(Modifier.width(12.dp))
        SmallSwitch(on, look)
    }
}

/** A command to run on the server, with a Copy button. Usable by the host on its other pages. */
@Composable
fun CommandToCopy(
    label: String,
    command: String,
    look: ProvidersLook,
    copy: (String) -> Unit,
    say: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        PageWords(label, look.small, look.muted, Modifier.padding(horizontal = look.side))
        SideFlowRow(look) {
            Box(Modifier.heightIn(min = MinTouch), contentAlignment = Alignment.CenterStart) {
                PageWords(command, look.code, look.ink)
            }
            QuietButton(
                BackendWords.copy,
                look,
                onClick = {
                    copy(command)
                    say(BackendWords.copied)
                },
                start = 0.dp,
                end = 0.dp,
            )
        }
    }
}

/**
 * Things side by side that wrap onto new lines, every line starting at the side margin, with [FlowGap] between
 * them. Buttons inside take `start = 0.dp, end = 0.dp`, so the gap between words is the same as it always was.
 */
@Composable
internal fun SideFlowRow(look: ProvidersLook, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    FlowRow(
        modifier.fillMaxWidth().padding(horizontal = look.side),
        horizontalArrangement = Arrangement.spacedBy(FlowGap),
        verticalArrangement = Arrangement.Center,
    ) {
        content()
    }
}

/** What kind of text a field holds. */
private const val MASK = '\u2022'

private fun mask(n: Int): String = MASK.toString().repeat(n)

/**
 * Applies an edit made to the dots shown for [key]: what stayed of the dots at either end keeps the key's
 * characters there, and whatever was typed or pasted in between replaces the middle. Line breaks are dropped.
 */
internal fun applyMaskedEdit(key: String, shownBefore: String, shownAfter: String): String {
    if (shownBefore == shownAfter) return key
    val maxCommon = minOf(shownBefore.length, shownAfter.length)
    var prefix = 0
    while (prefix < maxCommon && shownBefore[prefix] == shownAfter[prefix]) prefix++
    var suffix = 0
    while (suffix < maxCommon - prefix &&
        shownBefore[shownBefore.length - 1 - suffix] == shownAfter[shownAfter.length - 1 - suffix]
    ) suffix++
    val inserted = withoutLineBreaks(shownAfter.substring(prefix, shownAfter.length - suffix))
    val keptStart = key.take(prefix.coerceAtMost(key.length))
    val keptEnd = key.substring((key.length - suffix).coerceIn(keptStart.length, key.length))
    return keptStart + inserted + keptEnd
}

internal enum class FieldKind { Plain, Address, Key, Model }

/** Removes line breaks typed or pasted into a field. */
internal fun withoutLineBreaks(s: String): String = s.replace("\r\n", "").replace("\n", "").replace("\r", "")

/**
 * A text field: body text (code for an address, key or model id) over one thin line, rule or danger in error,
 * label above in small and muted (and the field's content description), placeholder in faint.
 */
@Composable
internal fun Field(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    look: ProvidersLook,
    kind: FieldKind,
    modifier: Modifier = Modifier,
    placeholder: String = "",
    errorText: String? = null,
    imeAction: ImeAction = ImeAction.Next,
    maxLength: Int? = null,
    labelExtra: String? = null,
    focusRequester: FocusRequester? = null,
    end: Dp = look.side,
) {
    val focus = LocalFocusManager.current
    val isKey = kind == FieldKind.Key
    val style = if (kind == FieldKind.Plain) look.body else look.code
    val requester = focusRequester ?: remember { FocusRequester() }
    val description = label.ifEmpty { placeholder }
    // The key field is only ever given dots, so the key itself never reaches the text field, its layout or its
    // semantics; each edit of the dots is applied to the real key, which only the editor state holds.
    val expected = if (isKey) mask(value.length) else value
    var edited by remember { mutableStateOf(TextFieldValue(expected, TextRange(expected.length))) }
    // What the field shows: the last edit with its selection, unless the value was changed from outside.
    val shown = if (edited.text == expected) edited else TextFieldValue(expected, TextRange(expected.length))
    Column(modifier.padding(start = look.side, end = end, top = RowVertical, bottom = RowVertical)) {
        if (label.isNotEmpty()) {
            Row {
                PageWords(label, look.small, look.muted)
                if (labelExtra != null) {
                    Spacer(Modifier.width(8.dp))
                    PageWords(labelExtra, look.small, look.muted)
                }
            }
        }
        Box(Modifier.fillMaxWidth()) {
            if (value.isEmpty() && placeholder.isNotEmpty()) {
                Box(Modifier.fillMaxWidth().heightIn(min = MinTouch), contentAlignment = Alignment.CenterStart) {
                    PageWords(placeholder, style, look.faint, Modifier.padding(vertical = 8.dp))
                }
            }
            Box(Modifier.fillMaxWidth()) {
                BasicTextField(
                    value = shown,
                    onValueChange = { next ->
                        val newText = if (isKey) {
                            val newKey = applyMaskedEdit(value, shown.text, next.text)
                            onValueChange(newKey)
                            mask(newKey.length)
                        } else {
                            var v = withoutLineBreaks(next.text)
                            if (maxLength != null && v.length > maxLength) v = v.take(maxLength)
                            onValueChange(v)
                            v
                        }
                        edited = if (newText == next.text) {
                            next
                        } else {
                            val n = newText.length
                            TextFieldValue(newText, TextRange(next.selection.start.coerceIn(0, n), next.selection.end.coerceIn(0, n)))
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = MinTouch)
                        .focusRequester(requester)
                        .semantics {
                            contentDescription = description
                            if (errorText != null) error(errorText)
                        },
                    textStyle = style.merge(TextStyle(color = look.ink)),
                    singleLine = isKey,
                    visualTransformation = if (isKey) PasswordVisualTransformation(MASK) else VisualTransformation.None,
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.None,
                        autoCorrectEnabled = false,
                        keyboardType = when (kind) {
                            FieldKind.Address -> KeyboardType.Uri
                            FieldKind.Key -> KeyboardType.Password
                            else -> KeyboardType.Text
                        },
                        imeAction = imeAction,
                    ),
                    keyboardActions = KeyboardActions(
                        onNext = { focus.moveFocus(FocusDirection.Next) },
                        onDone = { focus.clearFocus() },
                    ),
                    cursorBrush = SolidColor(look.accent),
                    decorationBox = { inner ->
                        Box(
                            Modifier.fillMaxWidth().heightIn(min = MinTouch).padding(vertical = 8.dp),
                            contentAlignment = Alignment.CenterStart,
                        ) { inner() }
                    },
                )
            }
        }
        Box(
            Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(if (errorText != null) look.danger else look.rule),
        )
    }
}

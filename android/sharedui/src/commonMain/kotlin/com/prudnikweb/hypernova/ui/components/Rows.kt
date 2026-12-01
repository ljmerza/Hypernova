package com.prudnikweb.hypernova.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.ui.console.ConsoleChoices
import com.prudnikweb.hypernova.ui.console.ConsoleFact
import com.prudnikweb.hypernova.ui.console.ConsoleRow
import com.prudnikweb.hypernova.ui.console.ConsoleSwitch
import com.prudnikweb.hypernova.ui.console.body
import com.prudnikweb.hypernova.ui.console.strong
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.ui.platform.stringResource

/**
 * The words over a text box, exactly as given (never put in capitals): quiet and small and bold, then, when [trail] is
 * given (a count or a limit such as `12/80`), that in the plain body style a small gap after them. Both wrap; there is a
 * little room under the label before the box it names.
 */
@Composable
fun EntryCaption(text: String, modifier: Modifier = Modifier, trail: String? = null) {
    val look = kitLook()
    LabelAndTrail(
        modifier = modifier.fillMaxWidth().padding(bottom = 6.dp),
        label = { BasicText(AnnotatedString(text), style = look.strong.copy(color = look.dim), softWrap = true) },
        trail = if (trail == null) null else {
            { BasicText(AnnotatedString(trail), style = look.body.copy(color = look.dim), softWrap = true) }
        },
    )
}

/**
 * The label's words and its trail on one line when they fit side by side, 8dp apart, the trail level with the label's
 * first line; otherwise the trail goes under the label. Each wraps its own words in the width it gets.
 */
@Composable
private fun LabelAndTrail(modifier: Modifier, label: @Composable () -> Unit, trail: (@Composable () -> Unit)?) {
    Layout(modifier = modifier, content = { label(); trail?.invoke() }) { ms, constraints ->
        val width = if (constraints.hasBoundedWidth) constraints.maxWidth else Constraints.Infinity
        val gap = 8.dp.roundToPx()
        val labelP = ms[0].measure(Constraints(maxWidth = width))
        val trailM = ms.getOrNull(1)
        if (trailM == null) {
            val w = if (constraints.hasBoundedWidth) constraints.maxWidth else labelP.width
            return@Layout layout(w, maxOf(labelP.height, constraints.minHeight)) { labelP.placeRelative(0, 0) }
        }
        val trailWide = trailM.maxIntrinsicWidth(Constraints.Infinity)
        val side = width == Constraints.Infinity || labelP.width + gap + trailWide <= width
        val trailP = trailM.measure(Constraints(maxWidth = if (side) trailWide else width))
        val w = if (constraints.hasBoundedWidth) constraints.maxWidth
        else if (side) labelP.width + gap + trailP.width else maxOf(labelP.width, trailP.width)
        if (side) {
            val h = maxOf(labelP.height, trailP.height, constraints.minHeight)
            layout(w, h) {
                labelP.placeRelative(0, 0)
                trailP.placeRelative(labelP.width + gap, 0)
            }
        } else {
            val h = maxOf(labelP.height + trailP.height, constraints.minHeight)
            layout(w, h) {
                labelP.placeRelative(0, 0)
                trailP.placeRelative(0, labelP.height)
            }
        }
    }
}

/** A switch's mark alone, on or off as [checked]; the row it sits in takes the tap. */
@Composable
fun FlipSwitch(checked: Boolean, modifier: Modifier = Modifier) {
    ConsoleSwitch(checked, kitLook(), modifier)
}

/**
 * A row that opens something (a page, a picker): [title] over [body] as its quiet line, [trailing] as its quiet value,
 * then [end] when given and a small chevron, in the full width it's given. [color] tones the row's words; the default
 * ([Hue.text]) means the look's own ink. One tap calls [onClick]; a screen reader hears one button with the row's words.
 */
@Composable
fun NavigatorRow(
    title: String, body: String?, onClick: () -> Unit, modifier: Modifier = Modifier, color: Color = Hue.text,
    trailing: String? = null, end: (@Composable () -> Unit)? = null,
) {
    val look = kitLook()
    ConsoleRow(
        title = title,
        look = look,
        modifier = modifier.fillMaxWidth(),
        detail = body,
        tone = if (color == Hue.text) look.ink else color,
        end = trailing,
        trail = { tint ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (end != null) {
                    Box(contentAlignment = Alignment.Center) { end() }
                    Spacer(Modifier.width(8.dp))
                }
                Emblem(Mark.Caret, size = 12.dp, color = tint)
            }
        },
        onClick = onClick,
    )
}

/**
 * A fact: [key] quiet at the start, a gap, then [value] in the rest of the width, on one line when it fits. A long value
 * wraps (it is never cut). [valueColor] tones the value; the default ([Hue.textMuted]) means the look's own ink.
 */
@Composable
fun DetailRow(key: String, value: String, modifier: Modifier = Modifier, valueColor: Color = Hue.textMuted) {
    val look = kitLook()
    ConsoleFact(key, value, look, modifier.fillMaxWidth(), tone = if (valueColor == Hue.textMuted) null else valueColor)
}

/**
 * A yes-or-no question, on screen only while [visible]: a [FrostedDialog] with [title], [body] as its line, [dismiss] (or
 * the app's "Cancel") as the quiet button calling [onDismiss], and [confirm] as the main button calling [onConfirm]. With
 * [danger] the main button and the card's outline are red. Dismissing the window (outside tap, Back, a pull down) calls
 * [onDismiss].
 */
@Composable
fun AffirmDialog(
    visible: Boolean, title: String, body: String, confirm: String, onConfirm: () -> Unit,
    onDismiss: () -> Unit, danger: Boolean = false, dismiss: String? = null,
) {
    if (!visible) return
    FrostedDialog(
        onDismiss = onDismiss,
        title = title,
        primary = SheetButton(confirm, onConfirm, if (danger) CapsuleKind.Risky else CapsuleKind.Main),
        line = body,
        secondary = SheetButton(dismiss ?: stringResource(Str.cancel), onDismiss, CapsuleKind.Faint),
        tint = if (danger) Hue.alarm else null,
    )
}

/**
 * A few short choices with one chosen, in the full width given: the chosen one is the option whose value equals [value]
 * (none when no option does); a tap calls [onChange] with that option's value; an option for which [enabled] is false is
 * shown as one that can't be chosen. Options wrap onto further lines rather than squeezing.
 */
@Composable
fun <T> SplitChoice(
    options: List<Pair<T, String>>, value: T, onChange: (T) -> Unit, modifier: Modifier = Modifier,
    enabled: (T) -> Boolean = { true },
) {
    ConsoleChoices(
        labels = options.map { it.second },
        selected = options.indexOfFirst { it.first == value },
        onSelect = { index -> options.getOrNull(index)?.let { onChange(it.first) } },
        look = kitLook(),
        modifier = modifier.fillMaxWidth(),
        enabled = { index -> options.getOrNull(index)?.let { enabled(it.first) } ?: false },
    )
}

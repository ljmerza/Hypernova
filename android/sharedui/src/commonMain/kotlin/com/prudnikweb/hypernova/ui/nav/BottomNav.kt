package com.prudnikweb.hypernova.ui.nav

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

@Immutable
data class NavLook(
    val active: Color,        // the selected label
    val idle: Color,          // the other labels
    val highlight: Color,     // the moving shape behind the selected item
    val label: TextStyle,
    val reducedMotion: Boolean,
)

/** Test tag on the moving highlight capsule. */
internal const val HighlightTag = "nebrio.nav.highlight"

internal val NavHeight = 52.dp
internal val HighlightHeight = 40.dp
internal val HighlightPadding = 20.dp
internal const val AnimationMillis = 240

/** Font scales tried, largest first, when a label doesn't fit its share. */
internal val ShrinkSteps = floatArrayOf(1f, 0.95f, 0.9f, 0.85f, 0.8f)

private val DefaultFontSize = 14.sp
private const val HighlightId = "highlight"

/** How a label is drawn inside its share. */
private data class LabelFit(val fontSize: TextUnit, val textWidthPx: Int, val maxTextWidthPx: Int)

/** Horizontal extent of the highlight, in px. */
private data class Span(val left: Float, val width: Float)

private fun lerp(a: Span, b: Span, t: Float) =
    Span(a.left + (b.left - a.left) * t, a.width + (b.width - a.width) * t)

/** Non-snapshot holder for the most recently displayed highlight span. */
private class LastShown { var span: Span? = null }

@Composable
fun BottomNav(
    labels: List<String>,
    selected: Int,
    onSelect: (Int) -> Unit,
    look: NavLook,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier.fillMaxWidth().height(NavHeight).selectableGroup()) {
        if (labels.isEmpty()) return@BoxWithConstraints

        val density = LocalDensity.current
        val fontResolver = LocalFontFamilyResolver.current
        val measurer = rememberTextMeasurer()
        val n = labels.size
        val padPx = with(density) { HighlightPadding.toPx() }
        val heightPx = if (constraints.hasBoundedHeight) constraints.maxHeight
        else with(density) { NavHeight.roundToPx() }
        val highlightHeightPx = min(with(density) { HighlightHeight.roundToPx() }, heightPx)

        val baseSize = look.label.fontSize.let { if (it == TextUnit.Unspecified) DefaultFontSize else it }
        val totalWidth = if (constraints.hasBoundedWidth) constraints.maxWidth else {
            // Unbounded (e.g. inside a horizontal scroller): give every item the widest natural share.
            val widest = labels.maxOf { naturalWidth(measurer, it, look.label.copy(fontSize = baseSize)) }
            (widest + ceil(2 * padPx).toInt()) * n
        }
        // Integer item edges so the shares tile the row exactly; widths differ by at most 1 px.
        val edges = remember(totalWidth, n) { IntArray(n + 1) { (it.toLong() * totalWidth / n).toInt() } }

        val fits = remember(labels, look.label, edges, density, fontResolver) {
            labels.mapIndexed { i, label ->
                fitLabel(measurer, label, look.label, baseSize, edges[i + 1] - edges[i], padPx)
            }
        }

        // ---- highlight target and animation ----
        val valid = selected in labels.indices
        val target: Span? = if (!valid) null else {
            val itemW = (edges[selected + 1] - edges[selected]).toFloat()
            val w = min(fits[selected].textWidthPx + 2 * padPx, itemW)
            Span(edges[selected] + (itemW - w) / 2f, w)
        }
        val last = remember { LastShown() }
        // Captured once per selection change: where the highlight was when the selection moved.
        val from = remember(selected) { last.span }
        val progress = remember(selected) {
            Animatable(if (from != null && target != null && !look.reducedMotion) 0f else 1f)
        }
        LaunchedEffect(progress) {
            if (progress.value < 1f) {
                progress.animateTo(1f, tween(AnimationMillis, easing = FastOutSlowInEasing))
            }
        }
        val shown: Span? = when {
            target == null -> null
            from == null || look.reducedMotion -> target
            else -> {
                val t = progress.value
                if (t >= 1f) target else lerp(from, target, t)
            }
        }
        last.span = shown

        Layout(
            content = {
                if (shown != null) {
                    Box(
                        Modifier
                            .layoutId(HighlightId)
                            .testTag(HighlightTag)
                            .background(look.highlight, RoundedCornerShape(percent = 50))
                    )
                }
                labels.forEachIndexed { i, label ->
                    NavItem(
                        label = label,
                        isSelected = i == selected,
                        onClick = { onSelect(i) },
                        look = look,
                        fit = fits[i],
                        modifier = Modifier.layoutId(i),
                    )
                }
            },
        ) { measurables, _ ->
            layout(totalWidth, heightPx) {
                measurables.forEach { m ->
                    when (val id = m.layoutId) {
                        HighlightId -> {
                            val s = shown ?: return@forEach
                            val left = s.left.roundToInt()
                            val right = (s.left + s.width).roundToInt()
                            m.measure(Constraints.fixed(max(0, right - left), highlightHeightPx))
                                .place(left, (heightPx - highlightHeightPx) / 2)
                        }
                        is Int -> {
                            val w = edges[id + 1] - edges[id]
                            m.measure(Constraints.fixed(w, heightPx)).place(edges[id], 0)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NavItem(
    label: String,
    isSelected: Boolean,
    onClick: () -> Unit,
    look: NavLook,
    fit: LabelFit,
    modifier: Modifier,
) {
    val targetColor = if (isSelected) look.active else look.idle
    val animated by animateColorAsState(targetColor, tween(AnimationMillis, easing = FastOutSlowInEasing))
    val color = if (look.reducedMotion) targetColor else animated
    Box(
        modifier.selectable(selected = isSelected, role = Role.Tab, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        BasicText(
            text = label,
            style = look.label.copy(fontSize = fit.fontSize, color = color),
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.layout { m, c ->
                val p = m.measure(c.copy(minWidth = 0, maxWidth = min(c.maxWidth, fit.maxTextWidthPx)))
                layout(p.width, p.height) { p.place(0, 0) }
            },
        )
    }
}

private fun naturalWidth(measurer: TextMeasurer, text: String, style: TextStyle): Int =
    measurer.measure(text, style, TextOverflow.Clip, softWrap = false, maxLines = 1).size.width

/**
 * Picks the largest step in [ShrinkSteps] at which [label] fits inside its share less the highlight's
 * padding. If even the smallest step doesn't fit, the smallest is used and the text ellipsises.
 */
private fun fitLabel(
    measurer: TextMeasurer,
    label: String,
    style: TextStyle,
    baseSize: TextUnit,
    itemWidthPx: Int,
    padPx: Float,
): LabelFit {
    val available = max(0, (itemWidthPx - 2 * padPx).toInt())
    var chosen = baseSize * ShrinkSteps.last()
    var width = -1
    for (step in ShrinkSteps) {
        val size = baseSize * step
        val w = naturalWidth(measurer, label, style.copy(fontSize = size))
        if (w <= available) { chosen = size; width = w; break }
    }
    if (width < 0) width = min(naturalWidth(measurer, label, style.copy(fontSize = chosen)), available)
    return LabelFit(chosen, width, available)
}

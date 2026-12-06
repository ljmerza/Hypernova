package com.prudnikweb.hypernova.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.ui.console.ConsoleLook
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.ui.theme.LocalMovement
import com.prudnikweb.hypernova.ui.theme.Easing
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.data.Strings
import com.prudnikweb.hypernova.data.UsageWindow
import com.prudnikweb.hypernova.ui.console.body
import com.prudnikweb.hypernova.ui.fx.durationWords
import com.prudnikweb.hypernova.ui.console.strong
import com.prudnikweb.hypernova.ui.platform.wordsNow
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** How tall a bar is laid out, how thick its fill and its track are drawn. */
private val BarBand = 6.dp
private val FillThickness = 4.dp
private val TrackThickness = 1.dp

/** Below this share nothing is filled: a sliver would read as a speck, not as spending. */
private const val SliverShare = 0.002f

/** Space between the head line's words, and between that line and the bar under it. */
private val WordGap = 8.dp
private val BarGap = 6.dp

/** The narrowest the head line's words may get beside the tag before the tag goes onto a line of its own. */
private val NarrowestWords = 72.dp

/** The whole percent of [UsageWindow.used], rounded down and kept within 0..100 (a hair of slack absorbs float noise). */
private fun wholePercent(p: UsageWindow): Int {
    val u = p.used
    if (u.isNaN()) return 0
    val raw = floor(u.toDouble() * 100.0 + 1e-4)
    return raw.coerceIn(0.0, 100.0).toInt()
}

private fun percentWords(p: UsageWindow): String = "${wholePercent(p)}%"

/**
 * The colour a usage window is drawn in: [Hue.alarm] once it's spent, [Hue.caution] from 80% used, else [Hue.highlight].
 */
fun gaugeColour(p: UsageWindow): Color = when {
    p.full -> Hue.alarm
    wholePercent(p) >= 80 -> Hue.caution
    else -> Hue.highlight
}

/**
 * The one sentence a screen reader hears for the usage window called [name] ("5-hour window"): how much is used (or that
 * the limit is reached) and when it resets, if known. [resetAt] is a day and time already in words ("Tuesday at 3:56 PM")
 * and is said as "resets on …"; without it the countdown to [UsageWindow.resetIn] is said as "resets in …".
 */
fun usageSaid(res: Strings, name: String, p: UsageWindow, resetAt: String? = null): String {
    val countdown = if (resetAt == null && p.resetIn >= 0) durationWords(res, p.resetIn) else null
    val percent = wholePercent(p)
    return if (p.full) when {
        resetAt != null -> res.getString(Str.allowance_spoken_maxed_at, name, resetAt)
        countdown != null -> res.getString(Str.allowance_spoken_maxed, name, countdown)
        else -> res.getString(Str.allowance_spoken_maxed_bare, name)
    } else when {
        resetAt != null -> res.getString(Str.usage_said_reset_at, name, percent, resetAt)
        countdown != null -> res.getString(Str.usage_said_reset, name, percent, countdown)
        else -> res.getString(Str.allowance_spoken_bare, name, percent)
    }
}

/** [usageSaid] in the app's words now, for a meter's spoken sentence built inside composition. */
@Composable
fun usageSaid(name: String, p: UsageWindow, resetAt: String? = null): String = usageSaid(wordsNow(), name, p, resetAt)

/**
 * Draws a usage bar in this scope's own size: a 1dp track across the whole width, centred on the height, and over its
 * start a thicker solid fill in [colour] as long as [used] (0..1) of the width. Square ends; nothing filled under about
 * 0.2%. The track is in the app's line colour ([Hue.rule]); [UsageBar] draws the same in its look's line colour.
 */
fun DrawScope.usageBar(used: Float, colour: Color) = drawUsageBand(used, colour, Hue.rule)

/** The bar's drawing, with the track's colour given; snapped to whole pixels so its edges stay crisp. */
private fun DrawScope.drawUsageBand(used: Float, colour: Color, track: Color) {
    val w = size.width
    val h = size.height
    if (w <= 0f || h <= 0f) return
    val trackH = max(1f, TrackThickness.toPx().roundToInt().toFloat()).coerceAtMost(h)
    val trackTop = floor((h - trackH) / 2f)
    drawRect(track, Offset(0f, trackTop), Size(w, trackH))
    val share = if (used.isNaN()) 0f else used.coerceIn(0f, 1f)
    if (share < SliverShare) return
    val fillH = max(1f, min(h, FillThickness.toPx()).roundToInt().toFloat()).coerceAtMost(h)
    val fillTop = floor((h - fillH) / 2f)
    val fillW = max(1f, (w * share).roundToInt().toFloat())
    drawRect(colour, Offset(0f, fillTop), Size(fillW, fillH))
}

/**
 * A thin bar showing how much of a usage window is spent, filling the width it's given: a track across it and a solid
 * fill in [colour] over its start. When [UsageWindow.used] changes the fill eases to its new length once (it jumps under
 * Reduce Motion); at rest it asks for no frames.
 */
@Composable
fun UsageBar(p: UsageWindow, colour: Color, modifier: Modifier = Modifier) {
    val target = if (p.used.isNaN()) 0f else p.used.coerceIn(0f, 1f)
    val reduced = LocalMovement.current.subdued
    val track = kitLook().line
    val shown = remember { Animatable(target) }
    LaunchedEffect(target, reduced) {
        if (reduced) shown.snapTo(target)
        else if (shown.value != target) shown.animateTo(target, tween(Easing.PART, easing = Easing.Swift))
    }
    Box(
        modifier
            .fillMaxWidth()
            .height(BarBand)
            .drawBehind { drawUsageBand(shown.value, colour, track) },
    )
}

/** Stands in for a missing tag in [HeadLine]'s contents. */
private val NoTag: @Composable () -> Unit = {}

/** The reset tag: the reload glyph then [words], quiet, kept whole on one line. */
@Composable
private fun ResetMark(words: String, look: ConsoleLook, modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Emblem(Mark.Refresh, size = 12.dp, color = look.dim)
        BasicText(words, style = look.body.copy(color = look.dim), softWrap = false, maxLines = 1, overflow = TextOverflow.Visible)
    }
}

/** The reset tag's words, or null when the reset isn't known. */
@Composable
private fun resetWords(p: UsageWindow, resetText: String?): String? =
    if (p.resetIn < 0) null else resetText ?: durationWords(wordsNow(), p.resetIn)

/**
 * Lays its children out as words do: each kept whole when it fits a line, the next going to a further line when the
 * line is full; one too wide for any line gets the whole width and wraps inside itself.
 */
@Composable
private fun WrapRow(modifier: Modifier = Modifier, gap: Dp = WordGap, content: @Composable () -> Unit) {
    Layout(content, modifier) { measurables, constraints ->
        val gapPx = gap.roundToPx()
        val maxW = constraints.maxWidth
        val placeables = measurables.map { it.measure(Constraints(maxWidth = maxW)) }
        val xs = IntArray(placeables.size)
        val ys = IntArray(placeables.size)
        var x = 0; var y = 0; var lineH = 0; var widest = 0
        val lineStart = ArrayList<Int>()
        placeables.forEachIndexed { i, pl ->
            if (x > 0 && x + pl.width > maxW) { y += lineH; x = 0; lineH = 0 }
            if (x == 0) lineStart += i
            xs[i] = x; ys[i] = y
            x += pl.width + gapPx
            lineH = max(lineH, pl.height)
            widest = max(widest, x - gapPx)
        }
        val height = y + lineH
        // Centre each item on its line's height.
        val lineHeights = IntArray(placeables.size)
        for (li in lineStart.indices) {
            val from = lineStart[li]
            val to = if (li + 1 < lineStart.size) lineStart[li + 1] else placeables.size
            var h = 0
            for (k in from until to) h = max(h, placeables[k].height)
            for (k in from until to) lineHeights[k] = h
        }
        val width = widest.coerceIn(constraints.minWidth, maxW)
        layout(width, max(height, constraints.minHeight)) {
            placeables.forEachIndexed { i, pl -> pl.place(xs[i], ys[i] + (lineHeights[i] - pl.height) / 2) }
        }
    }
}

/**
 * The meter's head line: [words] start it and [tag] keeps the end. The tag is measured first and whole; the words take
 * what's left and wrap. When so little is left that the words would be squeezed, the tag moves under them, still at
 * the end.
 */
@Composable
private fun HeadLine(words: @Composable () -> Unit, tag: (@Composable () -> Unit)?, modifier: Modifier = Modifier) {
    Layout(
        contents = listOf(words, tag ?: NoTag),
        modifier = modifier,
    ) { (wordsM, tagM), constraints ->
        val maxW = if (constraints.hasBoundedWidth) constraints.maxWidth else Int.MAX_VALUE
        val gap = WordGap.roundToPx()
        val tagP = tagM.firstOrNull()?.measure(Constraints(maxWidth = maxW))
        val tagW = tagP?.width ?: 0
        val beside = tagP == null || maxW == Int.MAX_VALUE || maxW - tagW - gap >= NarrowestWords.roundToPx()
        val wordsMax = if (tagP != null && beside && maxW != Int.MAX_VALUE) maxW - tagW - gap else maxW
        val wordsP = wordsM.first().measure(Constraints(maxWidth = wordsMax))
        val width = if (maxW != Int.MAX_VALUE) maxW else wordsP.width + (if (tagP != null) gap + tagW else 0)
        val height = if (tagP == null) wordsP.height
        else if (beside) max(wordsP.height, tagP.height)
        else wordsP.height + tagP.height
        layout(width, height) {
            wordsP.place(0, 0)
            if (tagP != null) {
                if (beside) tagP.place(width - tagW, 0) else tagP.place(width - tagW, wordsP.height)
            }
        }
    }
}

/**
 * A usage window's full meter, filling the width it's given: a line with the [model]'s chip (when given), [label] and the
 * percentage used, the reset tag at its end ([resetText], or a countdown, none when the reset isn't known), and the bar
 * under it. A screen reader hears it as one element saying [spoken].
 */
@Composable
fun UsageMeter(
    label: String,
    p: UsageWindow,
    spoken: String,
    modifier: Modifier = Modifier,
    resetText: String? = null,
    model: String? = null,
) {
    val look = kitLook()
    val reset = resetWords(p, resetText)
    Column(modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = spoken }) {
        HeadLine(
            words = {
                WrapRow {
                    if (model != null) LlmChip(model, compact = true)
                    BasicText(label, style = look.body.copy(color = look.dim))
                    BasicText(percentWords(p), style = look.strong.copy(color = if (p.full) look.stop else look.ink))
                }
            },
            tag = if (reset != null) ({ ResetMark(reset, look) }) else null,
        )
        Spacer(Modifier.height(BarGap))
        UsageBar(p, gaugeColour(p))
    }
}

/**
 * A usage window's meter on one short row, for a strip or a picker's row: [label], the percentage, a bar [barWidth] wide
 * (when [bar]) and the reset tag (when [reset] and the reset is known). Its words are heard as they are.
 */
@Composable
fun UsageMeterCompact(
    label: String,
    p: UsageWindow,
    modifier: Modifier = Modifier,
    barWidth: Dp = 40.dp,
    bar: Boolean = true,
    reset: Boolean = true,
    resetText: String? = null,
) {
    val look = kitLook()
    val percentColour = when {
        p.full -> look.stop
        wholePercent(p) >= 80 -> look.ask
        else -> look.muted
    }
    val tag = if (reset) resetWords(p, resetText) else null
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        BasicText(label, style = look.body.copy(color = look.dim))
        BasicText(percentWords(p), style = look.body.copy(color = percentColour), softWrap = false)
        if (bar) UsageBar(p, gaugeColour(p), Modifier.width(barWidth))
        if (tag != null) ResetMark(tag, look)
    }
}


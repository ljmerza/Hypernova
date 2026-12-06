package com.prudnikweb.hypernova.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import com.prudnikweb.hypernova.ui.console.ConsoleButton
import com.prudnikweb.hypernova.ui.console.ConsoleKey
import com.prudnikweb.hypernova.ui.console.ConsoleTag
import com.prudnikweb.hypernova.ui.console.body
import com.prudnikweb.hypernova.ui.console.heading
import com.prudnikweb.hypernova.ui.console.strong
import com.prudnikweb.hypernova.ui.console.tag
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.data.ReachState
import com.prudnikweb.hypernova.data.Issue
import com.prudnikweb.hypernova.ui.fx.LocalScene
import com.prudnikweb.hypernova.ui.theme.LocalMovement
import com.prudnikweb.hypernova.data.Computer
import com.prudnikweb.hypernova.data.Power
import com.prudnikweb.hypernova.ui.fx.Tempo
import com.prudnikweb.hypernova.data.Plural
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.ui.platform.pillPointer
import com.prudnikweb.hypernova.ui.platform.pluralStringResource
import com.prudnikweb.hypernova.ui.platform.rememberHaptics
import com.prudnikweb.hypernova.ui.platform.stringResource
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.min

// ---------------------------------------------------------------------------------------------------------------------
// 1. A section's heading line
// ---------------------------------------------------------------------------------------------------------------------

/** What something is doing, as the activity mark ([Orb]) and a heading line ([Ribbon]) show it. */
enum class Liveliness { Idle, Busy, Urgent }

/**
 * A line naming a part of a screen or a card: [label] as given (never put in capitals) in the look's strong style, in
 * the look's `ask` colour when [activity] is [Liveliness.Urgent] and its `muted` colour otherwise; then [after] (a small
 * figure such as a timer) a small gap after it, quiet; and at the row's end [trailContent] when given, else [trail] (a
 * count, an age), quiet. The row fills its width; a label too long for one line wraps onto further lines (never cut)
 * while the end stays at the end. An empty label draws nothing for itself. A screen reader hears the words as they are.
 *
 * [color], [bars], [line] and [thinking] belonged to the older look (its mark and rule) and have no effect.
 */
@Composable
fun Ribbon(
    label: String, modifier: Modifier = Modifier, trail: String? = null, activity: Liveliness = Liveliness.Idle,
    color: Color = if (activity == Liveliness.Urgent) Hue.caution else Hue.textMuted, after: String? = null, bars: Boolean = true,
    line: Boolean = true, thinking: Boolean = false, trailContent: (@Composable () -> Unit)? = null,
) {
    val look = kitLook()
    val labelStyle = look.strong.copy(color = if (activity == Liveliness.Urgent) look.ask else look.muted)
    val quiet = look.body.copy(color = look.dim)
    val labelPart: @Composable () -> Unit = {
        if (label.isNotEmpty()) BasicText(AnnotatedString(label), style = labelStyle, softWrap = true)
    }
    val afterPart: @Composable () -> Unit = {
        if (after != null) BasicText(AnnotatedString(after), style = quiet, softWrap = true)
    }
    val endPart: @Composable () -> Unit = {
        when {
            trailContent != null -> Box(contentAlignment = Alignment.CenterEnd) { trailContent() }
            trail != null -> BasicText(AnnotatedString(trail), style = quiet.copy(textAlign = TextAlign.End), softWrap = true)
        }
    }
    Layout(contents = listOf(labelPart, afterPart, endPart), modifier = modifier.fillMaxWidth()) { (labelMs, afterMs, endMs), c ->
        val afterGap = 6.dp.roundToPx()
        val endGap = 12.dp.roundToPx()
        val bounded = c.hasBoundedWidth
        val labelM = labelMs.firstOrNull()
        val afterM = afterMs.firstOrNull()
        val endM = endMs.firstOrNull()
        fun natural(m: Measurable?): Int = m?.maxIntrinsicWidth(Constraints.Infinity) ?: 0
        val width = if (bounded) c.maxWidth else {
            listOfNotNull(labelM, afterM, endM).sumOf { natural(it) } +
                (if (labelM != null && afterM != null) afterGap else 0) + (if (endM != null) endGap else 0)
        }.coerceAtLeast(c.minWidth)
        // The end keeps its own width when it fits beside the label (and `after`); when they don't all fit, it still
        // keeps up to half the row, and wraps beyond that.
        val besideEnd = natural(labelM) + natural(afterM) + (if (labelM != null && afterM != null) afterGap else 0)
        val endCap = max(width / 2, width - endGap - besideEnd)
        val endP = endM?.measure(Constraints(maxWidth = min(natural(endM), endCap)))
        val room = (width - (if (endP != null) endP.width + endGap else 0)).coerceAtLeast(0)
        // `after` is a small figure: its own width, but at most 40% of the room when a label shares it.
        val afterCap = if (labelM != null) ((room - afterGap) * 0.4f).toInt() else room
        val afterP = afterM?.measure(Constraints(maxWidth = min(natural(afterM), afterCap.coerceAtLeast(0))))
        val afterRoom = if (afterP != null && labelM != null) afterP.width + afterGap else 0
        val labelP = labelM?.measure(Constraints(maxWidth = (room - afterRoom).coerceAtLeast(0)))
        val height = maxOf(labelP?.height ?: 0, afterP?.height ?: 0, endP?.height ?: 0, c.minHeight)
        layout(width, height) {
            var x = 0
            if (labelP != null) {
                labelP.placeRelative(0, (height - labelP.height) / 2)
                x = labelP.width + afterGap
            }
            afterP?.placeRelative(x, (height - afterP.height) / 2)
            endP?.placeRelative(width - endP.width, (height - endP.height) / 2)
        }
    }
}

// ---------------------------------------------------------------------------------------------------------------------
// 2. The activity mark
// ---------------------------------------------------------------------------------------------------------------------

/** The working mark's turning speed, degrees a second: a turn in 3.6 s. */
private const val PLANET_SPIN = 100f

/** How long one of the needs-you mark's pulses takes, seconds. */
private const val PLANET_BEAT = 1.2f

/**
 * Where a turning mark has got to: its angle, kept between frames, stepped by the time between two clock reads (capped,
 * so a long pause doesn't fling it). Forgets the last read when the mark stops, so it starts again from where it was.
 */
private class TurnKeeper {
    var degrees = 0f
    private var last = Float.NaN

    fun advance(now: Float, speed: Float) {
        val dt = if (last.isNaN()) 0f else (now - last).coerceIn(0f, MAX_FRAME)
        last = now
        degrees = (degrees + speed * dt) % 360f
    }

    fun pause() {
        last = Float.NaN
    }
}

/** The longest time step between two frames a moving mark takes, seconds. */
private const val MAX_FRAME = 0.1f

/**
 * The activity mark, about 12dp square: what something is doing by its shape as well as its colour. [Liveliness.Idle] is
 * the idle mark (a hollow diamond) in `Hue.idle`, still; [Liveliness.Busy] the working mark in `Hue.highlight`, its arcs turning
 * slowly; [Liveliness.Urgent] the needs-you mark in `Hue.caution`, pulsing gently. A change eases (colour, shapes, the turning's
 * speed); under Reduce Motion nothing turns or pulses. Time comes from the ambient clock, read only while drawing and only
 * while the mark moves. No semantics.
 */
@Composable
fun Orb(activity: Liveliness, modifier: Modifier = Modifier) {
    val reduced = LocalMovement.current.subdued
    val clock = LocalScene.current
    val tone = animateColorAsState(
        when (activity) {
            Liveliness.Idle -> Hue.idle
            Liveliness.Busy -> Hue.highlight
            Liveliness.Urgent -> Hue.caution
        },
        tween(1000), label = "planetTone",
    )
    val rest = animateFloatAsState(if (activity == Liveliness.Idle) 1f else 0f, tween(600), label = "planetRest")
    val live = animateFloatAsState(if (activity == Liveliness.Busy) 1f else 0f, tween(600), label = "planetLive")
    val alert = animateFloatAsState(if (activity == Liveliness.Urgent) 1f else 0f, tween(600), label = "planetAlert")
    val spin = animateFloatAsState(
        if (activity == Liveliness.Busy && !reduced) PLANET_SPIN else 0f,
        if (reduced) snap() else tween(1400), label = "planetSpin",
    )
    val beat = animateFloatAsState(
        if (activity == Liveliness.Urgent && !reduced) 1f else 0f,
        if (reduced) snap() else tween(800), label = "planetBeat",
    )
    val turn = remember { TurnKeeper() }
    Canvas(modifier.size(12.dp).graphicsLayer()) {
        val speed = spin.value
        val beating = beat.value
        var pulse = 0f
        if (speed > 0f || beating > 0f) {
            val now = clock.elapsed(Tempo.Gentle)
            turn.advance(now, speed)
            if (beating > 0f) pulse = clock.throb(PLANET_BEAT, pace = Tempo.Gentle) * beating
        } else {
            turn.pause()
        }
        val unit = size.minDimension / 14f
        val c = tone.value
        if (rest.value > 0f) idleMark(center, unit, c, rest.value)
        if (live.value > 0f) workingMark(center, unit, c, turn.degrees, live.value)
        if (alert.value > 0f) needsYouMark(center, unit, c, alert.value * (1f - 0.35f * pulse))
    }
}

// ---------------------------------------------------------------------------------------------------------------------
// 3. A card
// ---------------------------------------------------------------------------------------------------------------------

/**
 * A card: a square box holding [content] in a column, in the look's `panel` fill (its `pressed` fill while a finger is
 * down on a card that takes taps) with a 1dp outline in the look's `line`, or in [edge] at about 55% when given (a card
 * that needs a look). No padding of its own: callers pad their content. [modifier] comes first.
 *
 * With [onClick] the whole card is one button, [onClickLabel] saying what a tap does; with [onLongClick] as well a long
 * press gives a long-press haptic and calls it, labelled [onLongClickLabel]. A long press without [onClick] is ignored;
 * without [onClick] the card takes no taps. [accent] only matters as [edge]'s default; [shape] has no effect (the card is
 * always square).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FrostedCard(
    modifier: Modifier = Modifier, accent: Color? = null, shape: Shape = RoundedCornerShape(16.dp),
    onClick: (() -> Unit)? = null, onClickLabel: String? = null, edge: Color? = accent, onLongClick: (() -> Unit)? = null,
    onLongClickLabel: String? = null, content: @Composable ColumnScope.() -> Unit,
) {
    val look = kitLook()
    val haptics = rememberHaptics()
    val source = remember { MutableInteractionSource() }
    val held by source.collectIsPressedAsState()
    val touch = if (onClick != null) {
        Modifier.combinedClickable(
            interactionSource = source,
            indication = null,
            onClickLabel = onClickLabel,
            role = Role.Button,
            onLongClickLabel = if (onLongClick != null) onLongClickLabel else null,
            onLongClick = onLongClick?.let { hold -> { haptics.longPress(); hold() } },
            hapticFeedbackEnabled = false,
            onClick = onClick,
        )
    } else Modifier
    Column(
        modifier = modifier
            .background(if (held && onClick != null) look.pressed else look.panel)
            .border(1.dp, edge?.copy(alpha = edge.alpha * 0.55f) ?: look.line)
            .then(touch),
        content = content,
    )
}

// ---------------------------------------------------------------------------------------------------------------------
// 4. A button
// ---------------------------------------------------------------------------------------------------------------------

/** What a [Capsule] is for, and so its tone: the main action, a plain one, a quiet one, a dangerous one. */
enum class CapsuleKind { Main, Neutral, Faint, Risky, Frosted }

/**
 * A button: the Console look's button with [text] as its words, wrapping when long. [kind] picks its tone:
 * [CapsuleKind.Main] filled in the look's `live`; [CapsuleKind.Risky] outlined in its `stop`; [CapsuleKind.Faint] outlined in
 * its `muted`; [CapsuleKind.Neutral] and [CapsuleKind.Frosted] outlined in its `ink`. Every press gives a light tick, then calls
 * [onClick]; with [onLongClick] a long press ticks and calls it, labelled [longClickLabel]. [leading] is drawn before the
 * words as the button's mark. With [enabled] false it draws as disabled, ignores taps and is reported disabled.
 *
 * [height] has no effect: the button keeps its own height, at least 48dp.
 */
@Composable
fun Capsule(
    text: String, onClick: () -> Unit, modifier: Modifier = Modifier, kind: CapsuleKind = CapsuleKind.Neutral,
    height: Dp = 44.dp, leading: Mark? = null, enabled: Boolean = true, onLongClick: (() -> Unit)? = null,
    longClickLabel: String? = null,
) {
    val look = kitLook()
    val haptics = rememberHaptics()
    val tone = when (kind) {
        CapsuleKind.Main -> look.live
        CapsuleKind.Risky -> look.stop
        CapsuleKind.Faint -> look.muted
        CapsuleKind.Neutral, CapsuleKind.Frosted -> look.ink
    }
    ConsoleButton(
        word = text,
        onClick = { haptics.tick(); onClick() },
        tone = tone,
        look = look,
        modifier = modifier,
        filled = kind == CapsuleKind.Main,
        enabled = enabled,
        onLongClick = onLongClick?.let { hold -> { haptics.tick(); hold() } },
        longClickLabel = longClickLabel,
        mark = leading?.let { glyph -> { tint -> Emblem(glyph, size = 13.dp, color = tint) } },
    )
}

// ---------------------------------------------------------------------------------------------------------------------
// 5. A state tag
// ---------------------------------------------------------------------------------------------------------------------

/**
 * A state as a short tag: [text] in capitals (whatever case it comes in), in [color], filled when [filled] and outlined
 * otherwise. A screen reader hears the words as drawn. [live], [hollow] and [glyph] belonged to the older look and have
 * no effect.
 */
@Composable
fun ConditionChip(
    text: String, color: Color, modifier: Modifier = Modifier, live: Boolean = false,
    filled: Boolean = false, hollow: Boolean = false, glyph: Mark? = null,
) {
    ConsoleTag(text.uppercase(), color, kitLook(), modifier, filled = filled)
}

// ---------------------------------------------------------------------------------------------------------------------
// 6. Boxes for small parts
// ---------------------------------------------------------------------------------------------------------------------

/**
 * The backdrop of a small box (a chip, a figure in a box), drawn behind what it's on without changing its size: a square
 * fill of `Hue.ground900` at about 90% with a 1dp outline a little stronger than `Hue.rule`. With [tint] the fill is washed
 * faintly with it and the outline is [tint] at about half strength. Not composable, so it takes its colours from `Hue`.
 * [glow], [glowX], [dense] and [radius] belonged to the older look and have no effect.
 */
internal fun Modifier.frostLayer(glow: Color?, glowX: Dp, dense: Boolean = false, tint: Color? = null, radius: Dp? = null): Modifier =
    drawBehind {
        drawRect(Hue.ground900.copy(alpha = 0.9f))
        if (tint != null) drawRect(tint.copy(alpha = tint.alpha * 0.1f))
        squareOutline(tint?.copy(alpha = tint.alpha * 0.5f) ?: lerp(Hue.rule, Hue.ruleStrong, 0.5f))
    }

/** A 1dp outline just inside this drawing's bounds. */
private fun DrawScope.squareOutline(color: Color) {
    val w = 1.dp.toPx()
    drawRect(color, Offset(w / 2f, w / 2f), Size(size.width - w, size.height - w), style = Stroke(w))
}

/**
 * The box of a choice (a mode, a day, a tile): off, the look's `panel` fill with a 1dp outline in the look's `line`; on,
 * the panel washed with [color] at about a tenth and a 1dp outline in [color] at about 60%. Square: [radius] has no
 * effect. It doesn't change the size of what it's on.
 */
@Composable
internal fun Modifier.frostChoice(on: Boolean, radius: Dp? = null, color: Color = Hue.highlight): Modifier {
    val look = kitLook()
    val panel = this.background(look.panel)
    return if (on) {
        panel.background(color.copy(alpha = color.alpha * 0.1f)).border(1.dp, color.copy(alpha = color.alpha * 0.6f))
    } else {
        panel.border(1.dp, look.line)
    }
}

// ---------------------------------------------------------------------------------------------------------------------
// 7. The link to the computer
// ---------------------------------------------------------------------------------------------------------------------

/** The widest the chip's words are drawn before they wrap. */
private val CHIP_WORDS = 160.dp

private fun reachTone(state: ReachState): Color = when (state) {
    ReachState.Open -> Hue.highlight
    ReachState.Opening -> Hue.textMuted
    ReachState.Reopening -> Hue.caution
    ReachState.Cut, ReachState.Unenrolled -> Hue.alarm
}

private fun stateWordKey(state: ReachState): Str = when (state) {
    ReachState.Open -> Str.tether_joined
    ReachState.Opening -> Str.tether_dialing
    ReachState.Reopening -> Str.tether_rejoining
    ReachState.Cut -> Str.tether_disconnected
    ReachState.Unenrolled -> Str.tether_unenrolled
}

/**
 * The words for a link that is down only because one side is out of date: offline with [problem] `ServerOutdated` or
 * `AppOutdated`. Null for any other problem, no problem, or any other state.
 */
private fun outdatedWordKey(state: ReachState, problem: Issue?): Str? = if (state != ReachState.Cut) null else when (problem) {
    Issue.ServerOutdated -> Str.gap_server_title
    Issue.AppOutdated -> Str.gap_app_title
    else -> null
}

/** The figure in the others-need-you badge: the count, `9+` above 9. */
private fun elsewhereFigure(count: Int): String = if (count > 9) "9+" else count.toString()

/**
 * The state of the link to one paired computer (or the worst of several): the moving mark [ComputerMoon] in the state's
 * colour; the computer's [name] when it isn't blank and the link is connected (or in any state when [named]), else the
 * state's word, wrapping rather than cut; while connected, the [battery] and the route's glyph (for [via], unless
 * [routeMark] is false); and a small amber badge counting the others that need the owner ([elsewhere]). It draws no
 * frame of its own. A screen reader hears one sentence for the whole chip ([said] replacing all but the others' count)
 * and nothing inside it. [glass] has no effect on the drawing.
 *
 * [problem] is why the link is down, as the caller knows it. Only while [state] is `Cut` and the problem is
 * `ServerOutdated` or `AppOutdated` does it matter: the state's word becomes "Update this server" or "Update the app"
 * (shown, and in the sentence), and the state's colour becomes `Hue.caution` for the mark and the words, since nothing is
 * broken; the mark keeps its offline shape. Any other problem, and every other state, draws and reads as without it.
 */
@Composable
fun ReachChip(
    state: ReachState, modifier: Modifier = Modifier, name: String? = null,
    battery: Power? = null, via: String? = null, named: Boolean = false, elsewhere: Int = 0, said: String? = null,
    glass: Boolean = true, routeMark: Boolean = true, problem: Issue? = null,
) {
    val look = kitLook()
    val connected = state == ReachState.Open
    val outdated = outdatedWordKey(state, problem)
    val stateTone = if (outdated != null) Hue.caution else reachTone(state)
    val tone = animateColorAsState(stateTone, tween(800), label = "linkTone")
    val stateWord = stringResource(outdated ?: stateWordKey(state))
    val shownName = name?.takeIf { it.isNotBlank() && (connected || named) }
    val quietWhileLinking = connected || state == ReachState.Opening
    val wordsTone = when {
        shownName != null -> if (quietWhileLinking) Hue.textMuted else stateTone
        state == ReachState.Opening -> Hue.textMuted
        else -> stateTone
    }
    val shownBattery = if (connected) battery else null
    val route = if (connected && via != null) laneWord(via) else null

    val base = when {
        shownName == null -> stateWord
        connected -> stringResource(Str.tether_joined_to, shownName)
        else -> stringResource(Str.link_said_named, shownName, stateWord)
    }
    val withBattery = when {
        shownBattery == null -> base
        shownBattery.plugged -> stringResource(Str.tether_spoken_topping, base, shownBattery.charge)
        else -> stringResource(Str.tether_spoken_power, base, shownBattery.charge)
    }
    val withRoute = if (route != null) stringResource(Str.tether_spoken_via, withBattery, route) else withBattery
    val core = said ?: withRoute
    val sentence = if (elsewhere > 0) {
        core + ". " + pluralStringResource(Plural.servers_elsewhere, elsewhere, elsewhere)
    } else core

    val wordsPart: @Composable () -> Unit = {
        BasicText(AnnotatedString(if (shownName != null) shownName else stateWord), style = look.body.copy(color = wordsTone), softWrap = true)
    }
    val factsPart: @Composable () -> Unit = {
        if (shownBattery != null) {
            val ink = when {
                shownBattery.nearlyEmpty -> Hue.alarm
                shownBattery.weak -> Hue.caution
                else -> Hue.textDim
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                PowerMark(shownBattery.charge, ink)
                Spacer(Modifier.width(4.dp))
                BasicText(AnnotatedString(stringResource(Str.tether_power, shownBattery.charge)), style = look.body.copy(color = ink))
                if (shownBattery.plugged) {
                    Spacer(Modifier.width(3.dp))
                    Spark(Hue.highlight.copy(alpha = 0.85f))
                }
            }
        }
        if (route != null && routeMark && via != null) Emblem(laneMark(via), size = 12.dp, color = Hue.textDim)
        if (elsewhere > 0) {
            Box(Modifier.background(Hue.caution).padding(horizontal = 4.dp), contentAlignment = Alignment.Center) {
                BasicText(AnnotatedString(elsewhereFigure(elsewhere)), style = look.tag.copy(color = Hue.ground950))
            }
        }
    }
    val moonPart: @Composable () -> Unit = { ComputerMoon(state, tone) }
    Layout(
        contents = listOf(moonPart, wordsPart, factsPart),
        modifier = modifier.clearAndSetSemantics { contentDescription = sentence },
    ) { (moonMs, wordsMs, factMs), c ->
        val moonGap = 6.dp.roundToPx()
        val gap = 8.dp.roundToPx()
        val moonP = moonMs.first().measure(Constraints())
        val factPs = factMs.map { it.measure(Constraints()) }
        val fixed = moonP.width + moonGap + factPs.sumOf { it.width + gap }
        // The words take the room left, at most a modest width, and no more; they wrap inside it.
        val wordsMax = min(CHIP_WORDS.roundToPx(), if (c.hasBoundedWidth) (c.maxWidth - fixed).coerceAtLeast(0) else Int.MAX_VALUE)
        val wordsP = wordsMs.first().measure(Constraints(maxWidth = wordsMax))
        val width = (fixed + wordsP.width).coerceIn(c.minWidth, if (c.hasBoundedWidth) max(c.maxWidth, c.minWidth) else Int.MAX_VALUE)
        val height = maxOf(moonP.height, wordsP.height, factPs.maxOfOrNull { it.height } ?: 0, c.minHeight)
        layout(width, height) {
            moonP.placeRelative(0, (height - moonP.height) / 2)
            var x = moonP.width + moonGap
            wordsP.placeRelative(x, (height - wordsP.height) / 2)
            x += wordsP.width
            factPs.forEach { p ->
                x += gap
                p.placeRelative(x, (height - p.height) / 2)
                x += p.width
            }
        }
    }
}

/** The word for a route to the computer: `Str.lane_nearby` for [Computer.OVER_LOCAL], `Str.lane_distant` for [Computer.OVER_REMOTE], else null. */
@Composable
fun laneWord(via: String): String? = when (via) {
    Computer.OVER_LOCAL -> stringResource(Str.lane_nearby)
    Computer.OVER_REMOTE -> stringResource(Str.lane_distant)
    else -> null
}

/** The glyph for a route to the computer: [Mark.Localnet] for [Computer.OVER_LOCAL], [Mark.World] for anything else. */
fun laneMark(via: String): Mark = if (via == Computer.OVER_LOCAL) Mark.Localnet else Mark.World

/**
 * A small battery in [color], about 15 by 8dp: an outlined body with a nub at its end, and an inner bar filled in
 * proportion to [percent] (kept within 0 to 100), never quite empty. No semantics.
 */
@Composable
fun PowerMark(percent: Int, color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier.size(15.dp, 8.dp)) {
        val line = 1.dp.toPx()
        val nub = 1.5.dp.toPx()
        val bodyW = size.width - nub
        drawRect(color, Offset(line / 2f, line / 2f), Size(bodyW - line, size.height - line), style = Stroke(line))
        val nubH = size.height * 0.45f
        drawRect(color, Offset(bodyW, (size.height - nubH) / 2f), Size(nub, nubH))
        val inset = line + 1.dp.toPx()
        val innerW = bodyW - 2f * inset
        val share = max(percent.coerceIn(0, 100) / 100f, 0.1f)
        drawRect(color, Offset(inset, inset), Size(innerW * share, size.height - 2f * inset))
    }
}

/** A small filled lightning bolt in [color], about 6 by 9dp: charging. No semantics. */
@Composable
fun Spark(color: Color) {
    Canvas(Modifier.size(6.dp, 9.dp)) {
        val w = size.width
        val h = size.height
        val bolt = Path().apply {
            moveTo(w * 0.62f, 0f)
            lineTo(0f, h * 0.56f)
            lineTo(w * 0.45f, h * 0.56f)
            lineTo(w * 0.36f, h)
            lineTo(w, h * 0.42f)
            lineTo(w * 0.55f, h * 0.42f)
            close()
        }
        drawPath(bolt, color)
    }
}

// ComputerMoon's motion. Angles are radians round the circle, measured the way the arcs are drawn; speeds radians a second.

private const val FULL_TURN = (2.0 * PI).toFloat()

/** Circling: one turn every 1.8 s. */
private const val MOON_CIRCLE = FULL_TURN / 1.8f

/** Spinning up: from rest to circling, evenly, in 0.6 s. */
private const val MOON_SPIN_UP = MOON_CIRCLE / 0.6f

/** Where the arcs rest before they ever turned. */
private const val MOON_START = 0.55f

/** The near side of the diamond, where the arcs may rest: kept a hair inside 0.2 to 2.95 rad. */
private const val CLOSE_FROM = 0.22f
private const val CLOSE_TO = 2.93f

/** The front, where a swing round ends. */
private const val MOON_FRONT = 0.45f

private fun wrapAngle(a: Float): Float {
    val r = a % FULL_TURN
    return if (r < 0f) r + FULL_TURN else r
}

/** The smooth step 0 → 1 with no slope at either end. */
private fun soften(s: Float): Float = s * s * (3f - 2f * s)

/** The integral of [soften] from 0 to [s]. */
private fun easeArea(s: Float): Float = s * s * s - s * s * s * s / 2f

/** One stretch of a glide: over [time] s the speed goes from [from] to [to] along [soften]. */
private class GlideLeg(val time: Float, val from: Float, val to: Float) {
    val distance: Float get() = time * (from + to) / 2f
    fun speedAt(t: Float): Float = from + (to - from) * soften((t / time).coerceIn(0f, 1f))
    fun distanceAt(t: Float): Float {
        val s = (t / time).coerceIn(0f, 1f)
        return time * (from * s + (to - from) * easeArea(s))
    }
}

/**
 * ComputerMoon's turning, as a pure stepper: [step] it with the time since the last frame (capped at [MAX_FRAME]) and whether
 * the link is looking for its server. Seeking, it speeds up evenly to [MOON_CIRCLE] in 0.6 s. When the search ends it
 * plans how to come to rest on the near side of the diamond ([CLOSE_FROM] to [CLOSE_TO]) along smooth legs, never faster
 * than it was turning (or circling), never backwards, never past its rest:
 * - "gentle": slowing from its speed to nothing in 0.5 to 1.2 s, landing on the near side;
 * - "firm": else slowing in 0.3 to 0.5 s to the near side's far end;
 * - "swing": else round to the front ([MOON_FRONT]) in about 1.7 s at most;
 * - "rest": nothing to do (it's already resting on the near side).
 */
private class MoonMotion(var angle: Float = MOON_START, var speed: Float = 0f) {
    var settled: Boolean = speed == 0f && wrapAngle(angle) in 0.2f..2.95f
    var kind: String = "rest"
    private var legs: List<GlideLeg>? = null
    private var gliding = 0f
    private var glideFrom = 0f
    private var glided = 0f

    fun step(dt: Float, seeking: Boolean) {
        val h = dt.coerceIn(0f, MAX_FRAME)
        if (seeking) {
            legs = null
            settled = false
            kind = "rest"
            val reach = if (speed < MOON_CIRCLE) min(h, (MOON_CIRCLE - speed) / MOON_SPIN_UP) else 0f
            val v1 = min(speed + MOON_SPIN_UP * reach, MOON_CIRCLE)
            angle = wrapAngle(angle + (speed + v1) / 2f * reach + v1 * (h - reach))
            speed = v1
            return
        }
        if (settled) return
        val plan = legs ?: plan().also { legs = it; gliding = 0f; glided = 0f; glideFrom = angle }
        if (plan.isEmpty()) {
            finish(angle)
            return
        }
        val total = plan.sumOf { it.time.toDouble() }.toFloat()
        gliding = min(gliding + h, total)
        var t = gliding
        var travelled = 0f
        var v = 0f
        for (leg in plan) {
            if (t >= leg.time) {
                travelled += leg.distance
                t -= leg.time
                v = leg.to
            } else {
                travelled += leg.distanceAt(t)
                v = leg.speedAt(t)
                t = -1f
                break
            }
        }
        // Rounding must never take it back, not even a hair: the way travelled only grows.
        glided = max(glided, travelled)
        if (gliding >= total) {
            finish(glideFrom + glided)
        } else {
            angle = wrapAngle(glideFrom + glided)
            speed = max(0f, v)
        }
    }

    private fun finish(at: Float) {
        angle = wrapAngle(at)
        speed = 0f
        settled = true
        legs = null
    }

    /** How to come to rest from here, as smooth legs; empty when it's already resting on the near side. */
    private fun plan(): List<GlideLeg> {
        val a = wrapAngle(angle)
        val w = speed
        if (w < 1e-4f) {
            if (a in 0.2f..2.95f) { kind = "rest"; return emptyList() }
            kind = "swing"
            return swing(wrapAngle(MOON_FRONT - a), 0f)
        }
        // Gentle: slowing smoothly from w to nothing over T covers w * T / 2; T in 0.5..1.2 s.
        val dMin = w * 0.25f
        val dMax = w * 0.6f
        val prefer = w * 0.4f
        var best = Float.NaN
        for (lap in 0..3) {
            val lo = max(CLOSE_FROM + lap * FULL_TURN - a, dMin)
            val hi = min(CLOSE_TO + lap * FULL_TURN - a, dMax)
            if (lo <= hi) {
                val d = prefer.coerceIn(lo, hi)
                if (best.isNaN() || kotlin.math.abs(d - prefer) < kotlin.math.abs(best - prefer)) best = d
            }
        }
        if (!best.isNaN()) {
            kind = "gentle"
            return listOf(GlideLeg(2f * best / w, w, 0f))
        }
        // Firm: to the near side's far end, in as little as 0.3 s.
        if (a <= CLOSE_TO) {
            val d = CLOSE_TO - a
            val t = 2f * d / w
            if (t in 0.3f..0.5f) {
                kind = "firm"
                return listOf(GlideLeg(t, w, 0f))
            }
        }
        kind = "swing"
        var d = wrapAngle(MOON_FRONT - a)
        if (d < 1e-3f) d += FULL_TURN
        return swing(d, w)
    }

    /** Round [d] to the front from speed [w]: in at most about 1.7 s, never faster than [w] or circling. */
    private fun swing(d: Float, w: Float): List<GlideLeg> {
        if (w > 1e-4f && d <= 1.35f * w) {
            val stop = 2f * d / w
            if (stop <= 1.2f) return listOf(GlideLeg(stop, w, 0f))
            // Keep turning at w, then slow over `slow` s, all within 1.65 s.
            val slow = min(1f, 2f * (1.65f - d / w)).coerceAtLeast(0.6f)
            val cruise = (d / w - slow / 2f).coerceAtLeast(0f)
            return listOf(GlideLeg(cruise, w, w), GlideLeg(slow, w, 0f))
        }
        // Too slow to get round in time: ease up (never past circling), keep turning, then slow to rest.
        val rise = 0.4f
        val slow = 0.6f
        val top = ((d - rise * w / 2f) / (rise / 2f + 0.65f + slow / 2f)).coerceIn(max(w, 1e-3f), max(w, MOON_CIRCLE))
        val cruise = ((d - rise * (w + top) / 2f - top * slow / 2f) / top).coerceAtLeast(0f)
        return listOf(GlideLeg(rise, w, top), GlideLeg(cruise, top, top), GlideLeg(slow, top, 0f))
    }
}

/** The last clock read of a moving mark, so each frame steps by the time since the one before. */
private class FrameStep {
    private var last = Float.NaN

    fun next(now: Float): Float {
        val dt = if (last.isNaN()) 0f else now - last
        last = now
        return dt
    }

    fun pause() {
        last = Float.NaN
    }
}

/**
 * The link's mark, about 20dp square, in [tone]'s colour (read while drawing): a solid diamond while linked, a hollow
 * one when unpaired, a hollow one struck through when offline (the strike drawing in). Looking for the server for more
 * than 400 ms, the working mark's arcs fade in round it and turn; when the search ends they fade out and come to rest on
 * the diamond's near side. Reads the ambient clock only while drawing and only while the arcs move; under Reduce Motion
 * they don't turn. No semantics.
 */
@Composable
internal fun ComputerMoon(state: ReachState, tone: State<Color>) {
    val reduced = LocalMovement.current.subdued
    val clock = LocalScene.current
    val looking = state == ReachState.Opening || state == ReachState.Reopening
    val linked = looking || state == ReachState.Open
    val seeking = remember { mutableStateOf(false) }
    LaunchedEffect(looking) {
        if (looking) {
            delay(400)
            seeking.value = true
        } else {
            seeking.value = false
        }
    }
    val solid = animateFloatAsState(if (linked) 1f else 0f, tween(700), label = "moonSolid")
    val struck = animateFloatAsState(
        if (state == ReachState.Cut) 1f else 0f,
        if (reduced) snap() else tween(900), label = "moonStrike",
    )
    val arcs = animateFloatAsState(if (seeking.value) 1f else 0f, tween(700), label = "moonArcs")
    val motion = remember { MoonMotion() }
    val frames = remember { FrameStep() }
    Canvas(Modifier.size(20.dp).graphicsLayer()) {
        val seek = seeking.value
        if (!reduced && (seek || !motion.settled)) {
            motion.step(frames.next(clock.elapsed(Tempo.Gentle)), seek)
        } else {
            frames.pause()
        }
        val c = tone.value
        val unit = size.minDimension / 14f
        val r = 3.3f * unit
        val fill = solid.value
        if (fill > 0f) diamond(center, r + unit / 2f, c, fill)
        if (fill < 1f) hollowDiamond(center, r, c, unit, 1f - fill)
        val strike = struck.value
        if (strike > 0f) {
            val reach = r * 0.9f
            val from = center.x - reach - unit
            clipRect(left = 0f, top = 0f, right = from + (2f * reach + 2f * unit) * strike, bottom = size.height) {
                strike(center, r, c, unit)
            }
        }
        val shown = arcs.value
        if (shown > 0f) workingArcs(center, 5.5f * unit, c, 1.15f * unit, motion.angle * 180f / PI.toFloat(), shown)
    }
}

// ---------------------------------------------------------------------------------------------------------------------
// 8. The logo and the way home
// ---------------------------------------------------------------------------------------------------------------------

/**
 * The logo, as large as fits in [size] square, in [color]: in `Hue.text` its arms' tips turn to `Hue.highlight`; in any other
 * colour it is all that colour. No semantics.
 */
@Composable
fun StarMark(modifier: Modifier = Modifier, size: Dp = 22.dp, color: Color = Hue.text) {
    val tip = if (color == Hue.text) Hue.highlight else color
    Canvas(modifier.size(size)) { logo(this.size.minDimension, color, tip) }
}

/**
 * The app's name drawn as its mark: `hypernova` in the look's `muted` colour then `/` in its `live` colour, in the look's
 * heading style. A screen reader hears the app's name and nothing else.
 */
@Composable
fun Logotype(modifier: Modifier = Modifier) {
    val look = kitLook()
    val appName = stringResource(Str.app_name)
    val words = buildAnnotatedString {
        withStyle(SpanStyle(color = look.muted)) { append("hypernova") }
        withStyle(SpanStyle(color = look.live)) { append("/") }
    }
    BasicText(words, modifier.clearAndSetSemantics { contentDescription = appName }, style = look.heading, softWrap = true)
}

/**
 * The logo in a top bar as the way back to the sessions list: a [target]-square touch area with the 22dp logo at its
 * start. A tap calls [onClick]; a screen reader hears a button described (and its click labelled) by
 * `Str.home_mark_label`. It can't take the keyboard's focus; a desktop pointer shows a hand over it. No haptic, no ripple.
 */
@Composable
fun HomeMark(onClick: () -> Unit, modifier: Modifier = Modifier, target: Dp = 48.dp) {
    val label = stringResource(Str.home_mark_label)
    val source = remember { MutableInteractionSource() }
    Box(
        modifier = modifier
            .size(target)
            .pillPointer(source, true)
            .focusProperties { canFocus = false }
            .clickable(interactionSource = source, indication = null, onClickLabel = label, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.CenterStart,
    ) {
        StarMark(size = 22.dp)
    }
}

// ---------------------------------------------------------------------------------------------------------------------
// 9. A rule and a round key
// ---------------------------------------------------------------------------------------------------------------------

/**
 * A 1dp rule, as wide as [modifier] makes it (the full width when it says nothing), in [color]; the default `Hue.rule`
 * draws as the look's `line`, a stronger line that reads over the chart. No semantics.
 */
@Composable
fun ThinRule(modifier: Modifier = Modifier, color: Color = Hue.rule) {
    val drawn = if (color == Hue.rule) kitLook().line else color
    Spacer(modifier.fillMaxWidth().height(1.dp).drawBehind { drawRect(drawn) })
}

/**
 * A key with a glyph alone: the Console look's key (48dp to the touch), [label] being what a screen reader hears and its
 * click's label, [glyph] drawn in the tint the key hands its mark, or in [color] when that is neither `Hue.text` nor
 * `Hue.textMuted` (a key in a state's colour). Calls [onClick]; no haptic.
 */
@Composable
fun MarkButton(glyph: Mark, label: String, onClick: () -> Unit, modifier: Modifier = Modifier, color: Color = Hue.text) {
    val own = color != Hue.text && color != Hue.textMuted
    ConsoleKey(label, onClick, kitLook(), modifier) { tint -> Emblem(glyph, size = 16.dp, color = if (own) color else tint) }
}

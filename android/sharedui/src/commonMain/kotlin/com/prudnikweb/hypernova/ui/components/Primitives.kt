// Modified by Leonardo Merza, 2026. See NOTICE.
package com.prudnikweb.hypernova.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import com.prudnikweb.hypernova.ui.console.ConsoleButton
import com.prudnikweb.hypernova.ui.console.ConsoleKey
import com.prudnikweb.hypernova.ui.console.ConsoleTag
import com.prudnikweb.hypernova.ui.console.body
import com.prudnikweb.hypernova.ui.console.strong
import com.prudnikweb.hypernova.ui.fx.LocalAmbient
import com.prudnikweb.hypernova.ui.fx.Pace
import com.prudnikweb.hypernova.ui.theme.HN
import com.prudnikweb.hypernova.ui.theme.HText
import com.prudnikweb.hypernova.data.LinkState
import com.prudnikweb.hypernova.ui.theme.LocalConsole
import com.prudnikweb.hypernova.ui.theme.LocalMotion
import com.prudnikweb.hypernova.data.Mac
import com.prudnikweb.hypernova.data.MacBattery
import com.prudnikweb.hypernova.ui.theme.Motion
import com.prudnikweb.hypernova.data.Plural
import com.prudnikweb.hypernova.ui.platform.SharedUi
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.ui.theme.Type
import com.prudnikweb.hypernova.ui.platform.blurredOutside
import com.prudnikweb.hypernova.ui.platform.pillFocusRing
import com.prudnikweb.hypernova.ui.platform.pillHovered
import com.prudnikweb.hypernova.ui.platform.pillPointer
import com.prudnikweb.hypernova.ui.platform.pluralStringResource
import com.prudnikweb.hypernova.ui.platform.rememberHaptics
import com.prudnikweb.hypernova.ui.platform.stringResource
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

// ─── Seam and Planet ────────────────────────────────────────────────────────

/** What a section (or a session) is doing, as its activity mark shows it: at rest, at work, or needing the owner. */
enum class Activity {
    /** Nothing happening: a hollow diamond, still. */
    Rest,

    /** At work: a diamond in two turning arcs. */
    Live,

    /** Needs the owner: a larger diamond in its brackets, pulsing. */
    Alert,
}

/**
 * A section's heading line: its activity mark ([Planet]), [label] in tracked capitals, a hairline filling the row, and
 * a trail at its end. In the Console look it is the label as given, [after], and the trail, with no mark or line.
 *
 * @param label the section's name (upper-cased in the older look; may be empty).
 * @param trail short words at the row's end (a count, an age); ignored when [trailContent] is given.
 * @param activity the state the mark shows; Alert also turns the label amber by default.
 * @param color the label's colour in the older look, eased when it changes.
 * @param after small words right after the label (a timer).
 * @param bars whether the activity mark is drawn (older look).
 * @param line whether the hairline fills the row (older look); otherwise empty space does.
 * @param thinking whether the label breathes as Claude's thinking label (older look).
 * @param trailContent something of the caller's own at the row's end, in place of [trail].
 */
@Composable
fun Seam(
    label: String,
    modifier: Modifier = Modifier,
    trail: String? = null,
    activity: Activity = Activity.Rest,
    color: Color = if (activity == Activity.Alert) HN.amber else HN.inkMuted,
    after: String? = null,
    bars: Boolean = true,
    line: Boolean = true,
    thinking: Boolean = false,
    trailContent: (@Composable () -> Unit)? = null,
) {
    val look = LocalConsole.current
    if (look != null) {
        Row(modifier, verticalAlignment = Alignment.CenterVertically) {
            if (label.isNotEmpty()) {
                HText(label, style = look.strong, color = if (activity == Activity.Alert) look.ask else look.muted)
            }
            if (after != null) {
                Spacer(Modifier.width(8.dp))
                HText(after, style = look.body, color = look.dim)
            }
            Spacer(Modifier.weight(1f))
            if (trailContent != null) {
                Spacer(Modifier.width(10.dp))
                trailContent()
            } else if (trail != null) {
                Spacer(Modifier.width(10.dp))
                HText(trail, style = look.body, color = look.dim)
            }
        }
        return
    }
    val eased by animateColorAsState(color, tween(900))
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        if (bars) {
            Planet(activity)
            Spacer(Modifier.width(10.dp))
        }
        if (thinking) {
            ThinkingText(label.uppercase(), live = true, style = Type.label)
        } else {
            HText(label.uppercase(), style = Type.label, color = eased, maxLines = 1)
        }
        if (after != null) {
            Spacer(Modifier.width(8.dp))
            HText(after, style = Type.monoSmall, color = HN.inkDim, maxLines = 1)
        }
        if (label.isNotEmpty() || after != null) Spacer(Modifier.width(10.dp))
        if (line) {
            Box(Modifier.weight(1f).height(1.dp).background(HN.line))
        } else {
            Spacer(Modifier.weight(1f))
        }
        if (trailContent != null) {
            Spacer(Modifier.width(10.dp))
            trailContent()
        } else if (trail != null) {
            Spacer(Modifier.width(10.dp))
            HText(
                trail,
                style = Type.label.copy(letterSpacing = Type.label.letterSpacing * 0.5f),
                color = HN.inkDim,
                maxLines = 1,
            )
        }
    }
}

/** A [Planet]'s turn, kept across frames: degrees round, and when it last drew (null: not turning). */
private class PrimPlanetTurn {
    var turn: Float = -60f
    var last: Float? = null
}

/**
 * The 12 dp activity mark: a hollow diamond at [Activity.Rest], a diamond in two arcs turning once every 3 s at
 * [Activity.Live], a larger diamond in its brackets pulsing gently at [Activity.Alert]. It eases between states and holds
 * still under Reduce Motion; it reads the clock only while drawing, and only while it moves.
 */
@Composable
fun Planet(activity: Activity, modifier: Modifier = Modifier) {
    val reduced = LocalMotion.current.reduced
    val clock = LocalAmbient.current
    val target = when (activity) {
        Activity.Rest -> HN.idle
        Activity.Live -> HN.accent
        Activity.Alert -> HN.amber
    }
    val colour = animateColorAsState(target, tween(1000))
    val speedTarget = if (activity == Activity.Live && !reduced) 1f else 0f
    val speed = animateFloatAsState(
        speedTarget,
        if (speedTarget == 1f) tween(700, easing = Motion.Expo) else tween(1400, easing = Motion.Expo),
    )
    val alert = animateFloatAsState(if (activity == Activity.Alert && !reduced) 1f else 0f, tween(700))
    val working = animateFloatAsState(if (activity == Activity.Live) 1f else 0f, tween(700))
    val asking = animateFloatAsState(if (activity == Activity.Alert) 1f else 0f, tween(700))
    val turn = remember { PrimPlanetTurn() }
    Canvas(modifier.graphicsLayer().size(12.dp)) {
        val v = speed.value
        val a = alert.value
        if (v > 0f || a > 0f) {
            val now = clock.seconds(Pace.Calm)
            val last = turn.last
            if (last != null) turn.turn += (now - last).coerceIn(0f, 0.2f) * v * 120f
            turn.last = now
        } else {
            turn.last = null
        }
        val pulse = if (a > 0f) 1f - a * 0.45f * (1f - clock.pulse(1.4f, pace = Pace.Calm)) else 1f
        val u = size.minDimension / 14f
        val c = colour.value
        val w = working.value
        val k = asking.value
        val rest = (1f - w - k).coerceIn(0f, 1f)
        if (rest > 0f) idleMark(center, u, c, alpha = rest)
        if (w > 0f) workingMark(center, u, c, turn.turn, alpha = w)
        if (k > 0f) needsYouMark(center, u, c, alpha = k * pulse)
    }
}

// ─── Cards ──────────────────────────────────────────────────────────────────

/** A card's light along its top edge: a horizontal line of ink brightest in the middle (shared with a table's card). */
internal val TopHighlight: Brush = Brush.horizontalGradient(listOf(Color.Transparent, HN.ink.copy(alpha = 0.25f), Color.Transparent))

private val PrimCardFill: Brush =
    Brush.verticalGradient(listOf(HN.bg800.copy(alpha = 0.84f), HN.bg900.copy(alpha = 0.78f), HN.bg900.copy(alpha = 0.86f)))

private val PrimCardFoot: Brush = Brush.horizontalGradient(listOf(Color.Transparent, HN.ink.copy(alpha = 0.12f), Color.Transparent))

/** The clicks a card takes, on its own [source]: a tap, and with it a long press with a haptic. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun primCardClicks(
    source: MutableInteractionSource,
    onClick: (() -> Unit)?,
    onClickLabel: String?,
    onLongClick: (() -> Unit)?,
    onLongClickLabel: String?,
): Modifier {
    val haptics = rememberHaptics()
    return when {
        onClick != null && onLongClick != null -> Modifier.combinedClickable(
            interactionSource = source,
            indication = null,
            onClickLabel = onClickLabel,
            role = Role.Button,
            onLongClickLabel = onLongClickLabel,
            onLongClick = {
                haptics.longPress()
                onLongClick()
            },
            onClick = onClick,
        )
        onClick != null -> Modifier.clickable(source, indication = null, onClickLabel = onClickLabel, role = Role.Button, onClick = onClick)
        else -> Modifier
    }
}

/**
 * A card of frosted glass (in the Console look a square box) holding [content] in a column.
 *
 * @param accent a colour for a card that needs a look: a thin edge of light down its start side.
 * @param shape the card's outline in the older look (the Console look is always square).
 * @param onClick called on a tap; without it the card takes no clicks.
 * @param onClickLabel what a screen reader says the tap does.
 * @param edge the start edge's colour; the same as [accent] unless given.
 * @param onLongClick called on a long press (with a haptic), only when [onClick] is given too.
 * @param onLongClickLabel what a screen reader says the long press does.
 */
@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    accent: Color? = null,
    shape: Shape = RoundedCornerShape(16.dp),
    onClick: (() -> Unit)? = null,
    onClickLabel: String? = null,
    edge: Color? = accent,
    onLongClick: (() -> Unit)? = null,
    onLongClickLabel: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val clicks = primCardClicks(source, onClick, onClickLabel, onLongClick, onLongClickLabel)
    val look = LocalConsole.current
    if (look != null) {
        Column(
            modifier
                .background(if (pressed) look.pressed else look.panel)
                .border(1.dp, edge?.copy(alpha = 0.55f) ?: look.line)
                .then(clicks),
            content = content,
        )
        return
    }
    val scale by animateFloatAsState(if (pressed) 0.985f else 1f, tween(Motion.FAST))
    Column(
        modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(shape)
            .background(PrimCardFill)
            .then(if (edge != null) Modifier.accentEdge(edge) else Modifier)
            .drawWithContent {
                drawContent()
                val s = 1.dp.toPx()
                drawLine(TopHighlight, Offset(0f, s / 2f), Offset(size.width, s / 2f), strokeWidth = s)
                drawLine(PrimCardFoot, Offset(0f, size.height - s / 2f), Offset(size.width, size.height - s / 2f), strokeWidth = s)
            }
            .border(1.dp, edge?.copy(alpha = 0.12f) ?: HN.ink.copy(alpha = 0.08f), shape)
            .then(clicks),
        content = content,
    )
}

/**
 * A card's thin accent in [color], drawn behind its content: a 2 dp line down its start edge, brightest in the middle
 * and fading toward the corners, with a soft glow beside it inside the card (mirrored in a right-to-left layout).
 */
internal fun Modifier.accentEdge(color: Color): Modifier = drawWithCache {
    val lw = 2.dp.toPx()
    val gw = 40.dp.toPx()
    val rtl = layoutDirection == LayoutDirection.Rtl
    val glowColour = color.copy(alpha = 0.09f)
    val glow = if (rtl) {
        Brush.horizontalGradient(listOf(Color.Transparent, glowColour), startX = size.width - gw, endX = size.width)
    } else {
        Brush.horizontalGradient(listOf(glowColour, Color.Transparent), startX = 0f, endX = gw)
    }
    val glowAt = if (rtl) Offset(size.width - gw, 0f) else Offset.Zero
    val lineBrush = Brush.verticalGradient(
        0f to color.copy(alpha = 0.15f),
        0.22f to color.copy(alpha = 0.85f),
        0.78f to color.copy(alpha = 0.85f),
        1f to color.copy(alpha = 0.15f),
    )
    val x = if (rtl) size.width - lw / 2f else lw / 2f
    onDrawBehind {
        drawRect(glow, topLeft = glowAt, size = Size(gw, size.height))
        drawLine(lineBrush, Offset(x, 0f), Offset(x, size.height), strokeWidth = lw)
    }
}

// ─── Pill ───────────────────────────────────────────────────────────────────

/** A [Pill]'s kind: the light inside its glass (or, in the Console look, its tone and fill). */
enum class PillKind {
    /** The main thing to do: accent words, washed and lit in the accent. */
    Primary,

    /** An ordinary choice: ink words in plain glass. */
    Outline,

    /** A quiet choice: muted words in thin glass. */
    Ghost,

    /** Something that can't be undone: danger words, washed in danger. */
    Danger,

    /** Ink words in glass that glows with the accent. */
    Glass,
}

/**
 * A capsule button: [text], with an optional [leading] glyph before it, and a light haptic tick on every press.
 *
 * @param kind which light the capsule holds.
 * @param height the capsule's drawn height in the older look; the touch target is at least the system's minimum.
 * @param enabled false draws it faded, ignores taps and reports it disabled.
 * @param onLongClick called after a tick on a long press, when given.
 * @param longClickLabel what a screen reader says the long press does.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Pill(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    kind: PillKind = PillKind.Outline,
    height: Dp = 44.dp,
    leading: Glyph? = null,
    enabled: Boolean = true,
    onLongClick: (() -> Unit)? = null,
    longClickLabel: String? = null,
) {
    val haptics = rememberHaptics()
    val look = LocalConsole.current
    if (look != null) {
        val (tone, filled) = when (kind) {
            PillKind.Primary -> look.live to true
            PillKind.Danger -> look.stop to false
            PillKind.Ghost -> look.muted to false
            PillKind.Outline, PillKind.Glass -> look.ink to false
        }
        ConsoleButton(
            text,
            {
                haptics.tick()
                onClick()
            },
            tone,
            look,
            modifier,
            filled = filled,
            enabled = enabled,
            onLongClick = if (onLongClick != null) {
                {
                    haptics.tick()
                    onLongClick()
                }
            } else null,
            longClickLabel = longClickLabel,
            mark = if (leading != null) {
                { tint -> Icon(leading, size = 13.dp, color = tint) }
            } else null,
        )
        return
    }
    val fg: Color
    val tint: Color?
    val glow: Color?
    val dense: Boolean
    when (kind) {
        PillKind.Primary -> { fg = HN.accent; tint = HN.accent; glow = HN.accent; dense = true }
        PillKind.Outline -> { fg = HN.ink; tint = null; glow = null; dense = true }
        PillKind.Ghost -> { fg = HN.inkMuted; tint = null; glow = null; dense = false }
        PillKind.Danger -> { fg = HN.danger; tint = HN.danger; glow = HN.danger; dense = true }
        PillKind.Glass -> { fg = HN.ink; tint = null; glow = HN.accent; dense = true }
    }
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val hovered = pillHovered(source)
    val drop by animateFloatAsState(if (pressed) 1f else 0f, tween(Motion.FAST))
    val pad = ((SharedUi.platform.input.minTouchTarget - height) / 2).coerceAtLeast(0.dp)
    val click = if (onLongClick == null) {
        Modifier.clickable(source, indication = null, enabled = enabled, role = Role.Button) {
            haptics.tick()
            onClick()
        }
    } else {
        Modifier.combinedClickable(
            interactionSource = source,
            indication = null,
            enabled = enabled,
            role = Role.Button,
            onLongClickLabel = longClickLabel,
            onLongClick = {
                haptics.tick()
                onLongClick()
            },
            onClick = {
                haptics.tick()
                onClick()
            },
        )
    }
    val shownGlow = if (hovered) fg else if (leading != null || kind == PillKind.Glass) glow else null
    Box(
        modifier
            .pillPointer(source, enabled)
            .then(click)
            .padding(vertical = pad),
        propagateMinConstraints = true,
    ) {
        Box(
            Modifier
                .graphicsLayer {
                    translationY = drop * 1.dp.toPx()
                    alpha = if (!enabled) 0.45f else if (pressed) 0.8f else 1f
                }
                .height(height)
                .clip(CircleShape)
                .frostedGlass(shownGlow, glowX = 27.dp, dense = dense, tint = tint)
                .then(pillFocusRing(source, CircleShape))
                .padding(horizontal = 20.dp),
            contentAlignment = Alignment.Center,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (leading != null) {
                    Icon(leading, size = 14.dp, color = if (kind == PillKind.Glass) HN.accent else fg)
                    Spacer(Modifier.width(8.dp))
                }
                HText(text, style = Type.small.copy(fontWeight = FontWeight(600)), color = fg, maxLines = 1)
            }
        }
    }
}

// ─── StatusChip and the glass ───────────────────────────────────────────────

/**
 * A state chip (WORKING, NEEDS YOU, 2 AGENTS…): [text] in tracked capitals after a mark for the state, in [color].
 *
 * @param live the mark's arcs turn (a session at work).
 * @param filled the one solid element on a screen (needs you): solid glass of [color], dark words.
 * @param hollow a state that's over (ended): a short rule for the mark.
 * @param glyph a glyph standing in the mark's place.
 */
@Composable
fun StatusChip(
    text: String,
    color: Color,
    modifier: Modifier = Modifier,
    live: Boolean = false,
    filled: Boolean = false,
    hollow: Boolean = false,
    glyph: Glyph? = null,
) {
    val look = LocalConsole.current
    if (look != null) {
        ConsoleTag(text.uppercase(), color, look, modifier, filled = filled)
        return
    }
    val lit = color != HN.inkDim && color != HN.inkMuted && color != HN.inkGhost
    Row(
        modifier
            .then(if (filled) Modifier.primFilledGlass(color) else Modifier.frostedGlass(if (lit) color else null, glowX = 11.dp))
            .heightIn(min = 22.dp)
            .padding(start = 6.dp, end = 10.dp, top = 3.dp, bottom = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (glyph != null) {
            Box(Modifier.size(10.dp), contentAlignment = Alignment.Center) {
                Icon(glyph, size = 10.dp, color = color, stroke = 1.2.dp)
            }
        } else {
            PrimStateLight(color, lit, live = live && !filled, filled = filled, hollow = hollow && !filled)
        }
        Spacer(Modifier.width(5.dp))
        HText(
            text.uppercase(),
            style = Type.label.copy(letterSpacing = Type.label.letterSpacing * 0.75f),
            color = if (filled) HN.bg else color,
            maxLines = 1,
        )
    }
}

/** A [StatusChip]'s 10 dp mark for its state. */
@Composable
private fun PrimStateLight(color: Color, lit: Boolean, live: Boolean, filled: Boolean, hollow: Boolean) {
    val on = animateFloatAsState(if (live) 1f else 0f, tween(600))
    val reduced = LocalMotion.current.reduced
    val clock = LocalAmbient.current
    Spacer(
        Modifier
            .graphicsLayer()
            .size(10.dp)
            .drawWithCache {
                val side = size.minDimension
                val u = side / 14f
                val halo = Brush.radialGradient(listOf(color.copy(alpha = 0.3f), color.copy(alpha = 0f)), center = Offset(size.width / 2f, size.height / 2f), radius = side / 2f)
                onDrawBehind {
                    val c = center
                    when {
                        filled -> needsYouMark(c, u, HN.bg)
                        hollow -> drawLine(
                            color,
                            Offset(c.x - 3.4f * u, c.y),
                            Offset(c.x + 3.4f * u, c.y),
                            strokeWidth = 1.3f * u,
                            cap = StrokeCap.Round,
                        )
                        else -> {
                            if (lit) drawCircle(halo, radius = side / 2f, center = c)
                            val o = on.value
                            if (o > 0f) {
                                val turn = if (reduced) -60f else -60f + clock.seconds(Pace.Calm) * 120f
                                workingArcs(c, 5.5f * u, color, 1.15f * u, turn, alpha = o)
                            }
                            if (lit) diamond(c, 2.6f * u, color) else idleMark(c, u, color)
                        }
                    }
                }
            },
    )
}

/**
 * Frosted glass for a small capsule, drawn behind: a body a little lighter than what's under it, a light along its top
 * edge that fades by the middle, and [glow], when given, as a soft light inside around [glowX] from the start edge.
 *
 * @param dense glass over the chart rather than on a card: a darker, denser body.
 * @param tint a button's meaning: washes the body faintly and lights the top edge in it.
 * @param radius the corners' radius; null makes a capsule.
 */
internal fun Modifier.frostedGlass(glow: Color?, glowX: Dp, dense: Boolean = false, tint: Color? = null, radius: Dp? = null): Modifier =
    primFrostedGlass({ glow }, glowX, dense, tint, radius)

/** [frostedGlass] with its glow read while the cache is built, so a `State` read there rebuilds it when it changes. */
private fun Modifier.primFrostedGlass(glow: () -> Color?, glowX: Dp, dense: Boolean, tint: Color?, radius: Dp?): Modifier =
    drawWithCache {
        val h = size.height
        val r = radius?.toPx() ?: (h / 2f)
        val sw = 1.dp.toPx()
        val gx = if (layoutDirection == LayoutDirection.Rtl) size.width - glowX.toPx() else glowX.toPx()
        val body = if (dense) {
            Brush.verticalGradient(listOf(lerp(HN.bg800, HN.ink, 0.07f).copy(alpha = 0.8f), HN.bg900.copy(alpha = 0.74f)))
        } else {
            Brush.verticalGradient(listOf(HN.ink.copy(alpha = 0.09f), HN.ink.copy(alpha = 0.04f)))
        }
        val g = glow()
        val light = if (g != null && g.alpha > 0.01f) {
            Brush.radialGradient(
                listOf(g.copy(alpha = (if (dense) 0.15f else 0.18f) * g.alpha), g.copy(alpha = 0.05f * g.alpha), Color.Transparent),
                center = Offset(gx, h / 2f),
                radius = h * 1.2f,
            )
        } else null
        val wash = tint?.let { Brush.verticalGradient(listOf(it.copy(alpha = 0.16f), it.copy(alpha = 0.06f))) }
        val e = tint ?: HN.ink
        val edge = Brush.verticalGradient(
            0f to e.copy(alpha = if (tint != null) 0.55f else 0.22f),
            0.5f to e.copy(alpha = 0f),
            1f to e.copy(alpha = 0.05f),
        )
        val corner = CornerRadius(r)
        onDrawBehind {
            drawRoundRect(body, cornerRadius = corner)
            if (wash != null) drawRoundRect(wash, cornerRadius = corner)
            if (light != null) drawRoundRect(light, cornerRadius = corner)
            drawRoundRect(
                edge,
                topLeft = Offset(sw / 2f, sw / 2f),
                size = Size(size.width - sw, h - sw),
                cornerRadius = CornerRadius(r - sw / 2f),
                style = Stroke(sw),
            )
        }
    }

/**
 * Glass for a choice (a mode chip, a day, a tile): neutral when not [on], washed and edge-lit in [color] when on.
 *
 * @param radius the corners' radius in the older look; null makes a capsule. The Console look is square.
 */
@Composable
internal fun Modifier.glassChoice(on: Boolean, radius: Dp? = null, color: Color = HN.accent): Modifier {
    val look = LocalConsole.current
    if (look != null) {
        return if (on) {
            background(color.copy(alpha = 0.1f).compositeOver(look.panel)).border(1.dp, color.copy(alpha = 0.6f))
        } else {
            background(look.panel).border(1.dp, look.line)
        }
    }
    return frostedGlass(null, glowX = 0.dp, dense = true, tint = if (on) color else null, radius = radius)
}

/** The one filled element: [color] glass lit from above, darker at its foot, with a soft glow round it. */
private fun Modifier.primFilledGlass(color: Color): Modifier = drawWithCache {
    val h = size.height
    val sw = 1.dp.toPx()
    val paint = Paint().apply {
        this.color = color.copy(alpha = 0.4f)
        blurredOutside(5.dp.toPx())
    }
    val body = Brush.verticalGradient(listOf(lerp(color, Color.White, 0.16f), color, lerp(color, Color.Black, 0.10f)))
    val edge = Brush.verticalGradient(
        0f to Color.White.copy(alpha = 0.45f),
        0.5f to Color.White.copy(alpha = 0f),
        1f to Color.Black.copy(alpha = 0.12f),
    )
    onDrawBehind {
        drawIntoCanvas { it.drawRoundRect(0f, 0f, size.width, h, h / 2f, h / 2f, paint) }
        drawRoundRect(body, cornerRadius = CornerRadius(h / 2f))
        drawRoundRect(
            edge,
            topLeft = Offset(sw / 2f, sw / 2f),
            size = Size(size.width - sw, h - sw),
            cornerRadius = CornerRadius(h / 2f - sw / 2f),
            style = Stroke(sw),
        )
    }
}

// ─── ConnectionChip ─────────────────────────────────────────────────────────

/**
 * The link to the server as a quiet capsule with its moving mark ([MacMoon]): linked, the computer's name (and a
 * laptop's battery); otherwise the state in a word. The route shows as a glyph at the end, and a count of sessions on
 * other computers that need the owner sits last. A screen reader hears it as one sentence.
 *
 * @param state the link's state.
 * @param name the paired computer's name, shown while connected (or always, when [named]).
 * @param battery the computer's battery, shown only while connected.
 * @param via the route ([Mac.VIA_LOCAL], [Mac.VIA_REMOTE] or another), shown only while connected.
 * @param named several computers are paired: the name shows in every state.
 * @param elsewhere how many sessions on other computers need the owner.
 * @param said what a screen reader hears for the link itself, in place of the chip's own sentence.
 * @param glass whether it draws its own capsule (false: its mark and words alone, the words wrapping).
 * @param routeMark whether the route's glyph shows.
 */
@Composable
fun ConnectionChip(
    state: LinkState,
    modifier: Modifier = Modifier,
    name: String? = null,
    battery: MacBattery? = null,
    via: String? = null,
    named: Boolean = false,
    elsewhere: Int = 0,
    said: String? = null,
    glass: Boolean = true,
    routeMark: Boolean = true,
) {
    val connected = state == LinkState.Connected
    val mac = if (name != null && name.isNotBlank() && (connected || named)) name else null
    val route = if (connected && via != null) routeWord(via) else null
    val word = stringResource(
        when (state) {
            LinkState.Connected -> Str.link_connected
            LinkState.Connecting -> Str.link_connecting
            LinkState.Reconnecting -> Str.link_reconnecting
            LinkState.Offline -> Str.link_offline
            LinkState.Unpaired -> Str.link_unpaired
        },
    )
    val power = if (connected) battery else null
    val base = when {
        mac == null -> word
        connected -> stringResource(Str.link_connected_to, mac)
        else -> stringResource(Str.link_said_named, mac, word)
    }
    val withPower = when {
        power == null -> base
        power.charging -> stringResource(Str.link_said_charging, base, power.percent)
        else -> stringResource(Str.link_said_battery, base, power.percent)
    }
    val withRoute = if (route != null) stringResource(Str.link_said_via, withPower, route) else withPower
    val linkSaid = said ?: withRoute
    val allSaid = if (elsewhere > 0) linkSaid + ". " + pluralStringResource(Plural.servers_elsewhere, elsewhere, elsewhere) else linkSaid
    val target = when (state) {
        LinkState.Connected -> HN.accent
        LinkState.Connecting -> HN.inkMuted
        LinkState.Reconnecting -> HN.amber
        LinkState.Offline, LinkState.Unpaired -> HN.danger
    }
    val tone = animateColorAsState(target, tween(800))
    val glow = animateColorAsState(if (target == HN.inkMuted || target == HN.inkDim) target.copy(alpha = 0f) else target, tween(800))
    val wordsColour = when {
        mac != null && connected -> HN.inkMuted
        mac != null -> if (state == LinkState.Connecting) HN.inkMuted else target
        connected -> HN.accent
        state == LinkState.Connecting -> HN.inkMuted
        else -> target
    }
    val framed = glass && LocalConsole.current == null
    Row(
        modifier
            .clearAndSetSemantics { contentDescription = allSaid }
            .then(
                if (framed) {
                    Modifier
                        .primFrostedGlass({ glow.value }, 15.dp, dense = true, tint = null, radius = null)
                        .heightIn(min = 30.dp)
                        .padding(start = 5.dp, end = 12.dp, top = 3.dp, bottom = 3.dp)
                } else Modifier,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MacMoon(state, tone)
        Spacer(Modifier.width(6.dp))
        HText(
            mac ?: word,
            style = Type.small,
            color = wordsColour,
            maxLines = if (glass) 1 else Int.MAX_VALUE,
            modifier = Modifier.weight(1f, fill = false).widthIn(max = 160.dp),
        )
        if (power != null) {
            val ink = when {
                power.critical -> HN.danger
                power.low -> HN.amber
                else -> HN.inkDim
            }
            Spacer(Modifier.width(7.dp))
            BatteryMark(power.percent, ink)
            Spacer(Modifier.width(4.dp))
            HText(stringResource(Str.link_battery, power.percent), style = Type.small, color = ink, maxLines = 1)
            if (power.charging) {
                Spacer(Modifier.width(3.dp))
                Bolt(HN.accent.copy(alpha = 0.85f))
            }
        }
        if (routeMark && route != null && via != null) {
            Spacer(Modifier.width(7.dp))
            Icon(routeGlyph(via), size = 12.dp, color = HN.inkDim, stroke = 1.2.dp)
        }
        if (elsewhere > 0) {
            Spacer(Modifier.width(7.dp))
            Box(
                Modifier
                    .heightIn(min = 16.dp)
                    .widthIn(min = 16.dp)
                    .clip(CircleShape)
                    .background(HN.amber)
                    .padding(horizontal = 4.dp),
                contentAlignment = Alignment.Center,
            ) {
                HText(if (elsewhere > 9) "9+" else elsewhere.toString(), style = Type.label, color = HN.bg, maxLines = 1)
            }
        }
    }
}

/** The route's word ("Local", "Remote") for [via], or null for a route without one. */
@Composable
fun routeWord(via: String): String? = when (via) {
    Mac.VIA_LOCAL -> stringResource(Str.route_local)
    Mac.VIA_REMOTE -> stringResource(Str.route_remote)
    else -> null
}

/** The route's glyph for [via]: the local network's for [Mac.VIA_LOCAL], the globe for anything else. */
fun routeGlyph(via: String): Glyph = if (via == Mac.VIA_LOCAL) Glyph.Lan else Glyph.Globe

/** A small battery, 15 × 8 dp, in [color], its charge [percent] full (kept within 0 and 100; never quite empty). */
@Composable
fun BatteryMark(percent: Int, color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier.size(width = 15.dp, height = 8.dp)) {
        val u = 1.dp.toPx()
        val body = size.width - 2f * u
        val h = size.height
        drawRoundRect(color, topLeft = Offset(0.5f * u, 0.5f * u), size = Size(body - u, h - u), cornerRadius = CornerRadius(1.6f * u), style = Stroke(u))
        drawRoundRect(color, topLeft = Offset(body, h * 0.32f), size = Size(1.4f * u, h * 0.36f), cornerRadius = CornerRadius(0.6f * u))
        val inner = body - 4f * u
        val w = max(inner * percent.coerceIn(0, 100) / 100f, u)
        drawRoundRect(color, topLeft = Offset(2f * u, 2f * u), size = Size(w, h - 4f * u), cornerRadius = CornerRadius(0.6f * u))
    }
}

/** A small filled lightning bolt in [color] (a battery charging), 6 × 9 dp. */
@Composable
fun Bolt(color: Color) {
    Canvas(Modifier.size(width = 6.dp, height = 9.dp)) {
        val w = size.width
        val h = size.height
        val path = Path().apply {
            moveTo(0.66f * w, 0f)
            lineTo(0.04f * w, 0.58f * h)
            lineTo(0.46f * w, 0.58f * h)
            lineTo(0.32f * w, h)
            lineTo(0.96f * w, 0.40f * h)
            lineTo(0.54f * w, 0.40f * h)
            close()
        }
        drawPath(path, color)
    }
}

/**
 * The link's 20 dp moving mark in [tone] (read while drawing): linked, a solid diamond; looking for the server, the
 * working mark's arcs turn round it (once the search has lasted 400 ms); offline, a hollow diamond struck through;
 * unpaired, a hollow one. A steady link reads no clock.
 */
@Composable
internal fun MacMoon(state: LinkState, tone: State<Color>) {
    val reduced = LocalMotion.current.reduced
    val clock = LocalAmbient.current
    val searching = state == LinkState.Connecting || state == LinkState.Reconnecting
    val waited by produceState(false, searching) {
        if (searching) {
            delay(400)
            value = true
        } else {
            value = false
        }
    }
    val seeking = searching && waited
    val arcs = animateFloatAsState(if (seeking) 1f else 0f, tween(700))
    val struck = animateFloatAsState(
        if (state == LinkState.Offline) 1f else 0f,
        if (reduced) tween(0) else tween(900, easing = Motion.Expo),
    )
    val hollow = animateFloatAsState(if (state == LinkState.Unpaired || state == LinkState.Offline) 1f else 0f, tween(700))
    val spin = remember { PrimMoonSpin() }
    val seekingNow = rememberUpdatedState(seeking)
    Spacer(
        Modifier
            .graphicsLayer()
            .size(20.dp)
            .drawWithCache {
                onDrawBehind {
                    val seekNow = seekingNow.value
                    if (reduced) {
                        spin.reset()
                    } else if (seekNow || spin.moving) {
                        val now = clock.seconds(Pace.Calm)
                        val last = spin.last
                        val dt = if (last == null) 0f else (now - last).coerceIn(0f, 0.1f)
                        spin.last = now
                        spin.step(seekNow, dt)
                        if (!seekNow && !spin.moving) spin.last = null
                    } else {
                        spin.last = null
                    }
                    val u = 1.dp.toPx()
                    val c = tone.value
                    val h = hollow.value
                    val s = struck.value
                    val a = arcs.value
                    if (h < 1f) diamond(center, 3.8f * u, c, alpha = 1f - h)
                    if (h > 0f) hollowDiamond(center, 3.8f * u, c, 1f * u, alpha = h)
                    if (s > 0f) strike(center, 3.8f * u, c, 1f * u, alpha = s)
                    if (a > 0f) workingArcs(center, 7.2f * u, c, 1.15f * u, spin.angle * 180f / PI.toFloat(), alpha = a)
                }
            },
    )
}

// ─── The moon's arcs' motion (pure) ─────────────────────────────────────────

private const val PRIM_TAU = (2.0 * PI).toFloat()

/** Where the arcs rest, in radians. */
private const val PRIM_REST = 0.55f

/** The near side: where a glide may come to rest (round the circle), clear of the diamond's tips. */
private const val PRIM_NEAR_FROM = 0.2f
private const val PRIM_NEAR_TO = 2.95f
private const val PRIM_INSET = 0.02f

/** Where a swing round to the front comes to rest. */
private const val PRIM_FRONT = 0.45f

/** One turn every 1.8 s, reached within 0.6 s. */
private const val PRIM_TOP_SPEED = PRIM_TAU / 1.8f
private const val PRIM_SPIN_UP = PRIM_TOP_SPEED / 0.6f

/**
 * The moon's arcs' angle and speed, stepped by time: spinning up evenly while seeking, then gliding to rest on the near
 * side along a planned curve whose speed carries on from where it was and falls smoothly to 0.
 */
private class PrimMoonSpin {
    /** The angle in radians. */
    var angle: Float = PRIM_REST
        private set

    /** The speed in radians a second (never negative). */
    var speed: Float = 0f
        private set

    /** The clock's seconds at the last step that read it; null while at rest. */
    var last: Float? = null

    private var glide: PrimGlide? = null

    /** Whether it is still moving (spinning or gliding). */
    val moving: Boolean get() = speed > 0f || glide != null

    /** How long the current glide lasts, in seconds (null: none). */
    val glideTime: Float? get() = glide?.time

    /** Back to rest at once (Reduce Motion). */
    fun reset() {
        angle = PRIM_REST
        speed = 0f
        glide = null
        last = null
    }

    /** Moves on by [dt] seconds, [seeking] or not. */
    fun step(seeking: Boolean, dt: Float) {
        if (seeking) {
            glide = null
            val v0 = speed
            val v1 = min(PRIM_TOP_SPEED, v0 + PRIM_SPIN_UP * dt)
            // The distance under the ramp, exact for an even spin-up that may reach the top speed partway.
            val tUp = if (v1 > v0) (v1 - v0) / PRIM_SPIN_UP else 0f
            val dist = (v0 + v1) / 2f * tUp + v1 * (dt - tUp)
            angle = primWrap(angle + dist)
            speed = v1
            return
        }
        if (glide == null) {
            if (speed <= 0f && primNear(angle)) return
            glide = primPlan(angle, max(speed, 0f))
        }
        val g = glide!!
        g.elapsed += dt
        if (g.elapsed >= g.time) {
            angle = primWrap(g.from + g.distance)
            speed = 0f
            glide = null
        } else {
            val x = g.elapsed / g.time
            angle = primWrap(g.from + g.distance * primShapeAt(g.shape, x))
            speed = g.distance / g.time * primShapeSpeed(g.shape, x)
        }
    }
}

/** A planned glide: from [from], [distance] further over [time] seconds, along [shape]. */
private class PrimGlide(val from: Float, val distance: Float, val time: Float, val shape: PrimShape) {
    var elapsed: Float = 0f
}

/**
 * A glide's shape over x in 0..1, normalised to cover 1: its speed starts at [start] (× distance / time) and ends at 0.
 * [power] above 0 is the falling family (1 − x)^n; else the cubic through the start speed.
 */
private class PrimShape(val start: Float, val power: Float)

private fun primShapeAt(s: PrimShape, x: Float): Float = if (s.power > 0f) {
    1f - (1f - x).pow(s.power + 1f)
} else {
    // Cubic Hermite from speed `start` to 0, covering 1.
    val a = 3f - 2f * s.start
    val b = s.start - 2f
    s.start * x + a * x * x + b * x * x * x
}

private fun primShapeSpeed(s: PrimShape, x: Float): Float = if (s.power > 0f) {
    (s.power + 1f) * (1f - x).pow(s.power)
} else {
    val a = 3f - 2f * s.start
    val b = s.start - 2f
    s.start + 2f * a * x + 3f * b * x * x
}

/** Whether [a] (taken round the circle) is on the near side, where the arcs may rest. */
private fun primNear(a: Float): Boolean = primWrap(a) in PRIM_NEAR_FROM..PRIM_NEAR_TO

private fun primWrap(a: Float): Float {
    var r = a % PRIM_TAU
    if (r < 0f) r += PRIM_TAU
    return r
}

/** The distances ahead of angle [at] that land on the near side, within [lo]..[hi]: the one nearest [want], or null. */
private fun primLanding(at: Float, lo: Float, hi: Float, want: Float): Float? {
    var best: Float? = null
    var k = 0
    while (true) {
        // A little inside the near side's bounds, so rounding can't land it on a bound's far side.
        val from = PRIM_NEAR_FROM + PRIM_INSET + k * PRIM_TAU - at
        val to = PRIM_NEAR_TO - PRIM_INSET + k * PRIM_TAU - at
        if (from > hi) break
        val a = max(from, lo)
        val b = min(to, hi)
        if (a <= b) {
            val d = want.coerceIn(a, b)
            if (best == null || kotlin.math.abs(d - want) < kotlin.math.abs(best - want)) best = d
        }
        k++
    }
    return best
}

/** Plans a glide to rest on the near side from [at] radians at [speed] radians a second (0 or more). */
private fun primPlan(at: Float, speed: Float): PrimGlide {
    val a = primWrap(at)
    // Gently: a falling speed (shape between linear-and-a-bit and quadratic), in 0.5 to 1.2 s.
    val gentle = primLanding(a, speed * 0.5f / 3f, speed * 1.2f * 2f / 3f, speed * 0.4f)
    if (gentle != null) {
        val time = (2f * gentle / speed).coerceIn(0.5f, 1.2f)
        return PrimGlide(a, gentle, time, primFalling(gentle, speed, time))
    }
    // A little harder, at the near side's far end, in as little as 0.3 s.
    val hard = primLanding(a, speed * 0.3f / 4f, speed * 0.5f / 2f, speed * 0.5f / 2f)
    if (hard != null && hard > 0f) {
        val time = (2f * hard / speed).coerceIn(0.3f, 0.5f)
        return PrimGlide(a, hard, time, primFalling(hard, speed, time))
    }
    // Past it: swing round to the front, never faster than it circled.
    var d = PRIM_FRONT - a
    while (d <= 0f) d += PRIM_TAU
    val time = primSwingTime(d, speed)
    val ratio = d / (speed * time)
    return PrimGlide(a, d, time, if (ratio >= 0.5f) PrimShape(speed * time / d, 0f) else primFalling(d, speed, time))
}

/** The shape for a glide of [d] in [time] from [speed], its speed falling all the way. */
private fun primFalling(d: Float, speed: Float, time: Float): PrimShape {
    val ratio = d / (speed * time)
    return if (ratio >= 0.5f) PrimShape(speed * time / d, 0f) else PrimShape(speed * time / d, 1f / ratio - 1f)
}

/** The shortest time at least 0.5 s for a swing of [d] from [speed] whose speed never passes the circling speed. */
private fun primSwingTime(d: Float, speed: Float): Float {
    // A hair over, so the start speed itself (equal to the cap, give or take rounding) passes.
    val cap = max(speed, PRIM_TOP_SPEED) * 1.0001f
    var lo = 0.5f
    if (primPeak(d, speed, lo) <= cap) return lo
    var hi = lo
    while (primPeak(d, speed, hi) > cap) hi *= 2f
    repeat(40) {
        val mid = (lo + hi) / 2f
        if (primPeak(d, speed, mid) > cap) lo = mid else hi = mid
    }
    // The cubic's speed must not turn negative: at most 3d / speed.
    return if (speed > 0f) min(hi, 3f * d / speed) else hi
}

/** The highest speed of the cubic glide of [d] in [time] from [speed]. */
private fun primPeak(d: Float, speed: Float, time: Float): Float {
    val s = PrimShape(speed * time / d, 0f)
    var top = speed
    for (i in 0..64) top = max(top, d / time * primShapeSpeed(s, i / 64f))
    return top
}

// ─── The logo, the wordmark, small parts ────────────────────────────────────

/**
 * The logo, as large as fits in [size] square, in [color]; in ink its arms' tips turn to the accent, in any other
 * colour (a state's) it is all one colour.
 */
@Composable
fun NovaMark(modifier: Modifier = Modifier, size: Dp = 22.dp, color: Color = HN.ink) {
    val tip = if (color == HN.ink) HN.accent else color
    Canvas(modifier.size(size)) { logo(this.size.minDimension, color, tip) }
}

/** The app's name drawn as its mark, "hypernova/", read to a screen reader as the app's name. */
@Composable
fun Wordmark(modifier: Modifier = Modifier) {
    val name = stringResource(Str.app_name)
    val text = buildAnnotatedString {
        withStyle(SpanStyle(color = HN.inkMuted)) { append("hypernova") }
        withStyle(SpanStyle(color = HN.accent)) { append("/") }
    }
    HText(text, modifier.semantics { contentDescription = name }, style = Type.wordmark)
}

/** A 1 dp rule in [color] (in the Console look, the look's line when [color] is the default [HN.line]). */
@Composable
fun Hairline(modifier: Modifier = Modifier, color: Color = HN.line) {
    val look = LocalConsole.current
    val fill = if (look != null && color == HN.line) look.line else color
    Box(modifier.height(1.dp).background(fill))
}

/**
 * The logo in a top bar as the way home (the sessions list, at its top): [target] square to the touch, the 22 dp logo
 * at its start. Tab skips it; a pointer and a screen reader reach it. No haptic.
 */
@Composable
fun HomeMark(onClick: () -> Unit, modifier: Modifier = Modifier, target: Dp = 48.dp) {
    val label = stringResource(Str.home_mark_label)
    val source = remember { MutableInteractionSource() }
    Box(
        modifier
            .size(target)
            .pillPointer(source, enabled = true)
            .focusProperties { canFocus = false }
            .clickable(source, indication = null, onClickLabel = label, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.CenterStart,
    ) {
        NovaMark(size = 22.dp)
    }
}

/**
 * A round icon button showing [glyph] in [color], read to a screen reader as [label]: a 40 dp glass circle in a 48 dp
 * touch target (in the Console look, the host's square key). No haptic.
 */
@Composable
fun GlyphButton(glyph: Glyph, label: String, onClick: () -> Unit, modifier: Modifier = Modifier, color: Color = HN.ink) {
    val look = LocalConsole.current
    if (look != null) {
        ConsoleKey(label, onClick, look, modifier) { tint ->
            Icon(glyph, size = 16.dp, color = if (color == HN.ink || color == HN.inkMuted) tint else color)
        }
        return
    }
    val source = remember { MutableInteractionSource() }
    Box(
        modifier
            .size(48.dp)
            .clickable(source, indication = null, onClickLabel = label, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(40.dp)
                .clip(CircleShape)
                .frostedGlass(null, glowX = 20.dp),
            contentAlignment = Alignment.Center,
        ) {
            Icon(glyph, size = 16.dp, color = color)
        }
    }
}

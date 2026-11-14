// Modified by Leonardo Merza, 2026. See NOTICE.
package com.prudnikweb.hypernova.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.ui.theme.HN
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** The app's small line glyphs. Each is drawn by [Icon]; a permission mode's is picked by [modeGlyph]. */
enum class Glyph {
    /** Done, chosen: a check mark. */
    Check,

    /** Close, remove: a cross. */
    Cross,

    /** Back: an arrow pointing left. */
    Back,

    /** Send: an arrow pointing up. */
    Send,

    /** Interrupt: a stop square in a ring. */
    Esc,

    /** Add: a plus. */
    Plus,

    /** Goes on, opens: a chevron pointing right. */
    Chevron,

    /** A folder. */
    Folder,

    /** A file: a page with its corner folded. */
    File,

    /** Over the internet: a globe. */
    Globe,

    /** Up: a taller arrow pointing up. */
    Up,

    /** Run: a play triangle. */
    Play,

    /** Again: a circling arrow. */
    Reload,

    /** A terminal: a window with ">_". */
    Terminal,

    /** A computer: a laptop. */
    Laptop,

    /** A keyboard. */
    Keyboard,

    /** Attach: a paperclip. */
    Clip,

    /** A picture. */
    Image,

    /** A camera. */
    Camera,

    /** Voice: a microphone on its stand. */
    Mic,

    /** A session's age, when or how long ago: a clock. */
    Clock,

    /** A session's cost: a banknote. */
    Note,

    /** A session's tokens: a hexagon, point up. */
    Token,

    /** How long something ran or took: a stopwatch. */
    Timer,

    /** Tool calls: a wrench. */
    Tool,

    /** On mains power: a plug. */
    Plug,

    /** On the computer's own network: Wi-Fi's fan. */
    Lan,

    /** The "ask first" permission mode: a shield. */
    Shield,

    /** The "auto" permission mode: a shield with a check. */
    ShieldCheck,

    /** The "bypass" permission mode: a shield struck out. */
    ShieldOff,

    /** The "allowed only" permission mode: a shield with a bar. */
    ShieldBar,

    /** The "accepting edits" permission mode: a pencil. */
    Pencil,

    /** The "plan" permission mode: a list. */
    Plan,

    /** Finding in a list: a lens on a handle. */
    Search,

    /** A key (a provider's key was refused). */
    Key,

    /** The computer can't be reached: a chain's two links, apart. */
    Unlink,

    /** Someone's account: a person. */
    Person,

    /** Narrowing a list: three lines, each shorter. */
    Filter,

    /** Ordering a list: an arrow down beside an arrow up. */
    Sort,

    /** How much of a limit is used: a dial and its needle. */
    Usage,
}

/**
 * Draws [glyph] in [color] with lines [stroke] wide, in a square [size] on a side placed with [modifier] (applied first,
 * so a caller's rotation, padding or offset applies to the whole square). It adds no semantics, background or clipping.
 */
@Composable
fun Icon(glyph: Glyph, modifier: Modifier = Modifier, size: Dp = 14.dp, color: Color = HN.ink, stroke: Dp = 1.5.dp) {
    Canvas(modifier.size(size)) {
        val ink = GlyphInk(this, color, stroke.toPx())
        for (step in glyphSteps(glyph)) ink.draw(step)
    }
}

/** A permission mode's glyph, by the mode's id; [Glyph.Shield] for "default", "read-only" and anything unknown. */
fun modeGlyph(mode: String): Glyph = when (mode) {
    "acceptEdits", "workspace-write" -> Glyph.Pencil
    "plan" -> Glyph.Plan
    "auto" -> Glyph.ShieldCheck
    "bypassPermissions" -> Glyph.ShieldOff
    "dontAsk" -> Glyph.ShieldBar
    else -> Glyph.Shield
}

// ---- A glyph as data: a list of steps, each one draw call (or a turned group of them). ----
// Coordinates are fractions of the canvas: x of its width, y of its height; radii and corners of its width.

private sealed interface GlyphStep {
    /** A straight stroke from (x1, y1) to (x2, y2). */
    class Seg(val x1: Float, val y1: Float, val x2: Float, val y2: Float) : GlyphStep

    /** A path through the points (x0, y0, x1, y1, …), closed when [closed]. */
    class Poly(val closed: Boolean, val xy: FloatArray) : GlyphStep

    /** An outlined circle of radius [r]·W. */
    class Ring(val cx: Float, val cy: Float, val r: Float) : GlyphStep

    /** A filled circle of radius [k]·s (s the stroke's width in pixels). */
    class Spot(val cx: Float, val cy: Float, val k: Float) : GlyphStep

    /** An outlined rounded rectangle, corner [c]·W. */
    class Frame(val x: Float, val y: Float, val w: Float, val h: Float, val c: Float) : GlyphStep

    /** An outlined oval in the given box. */
    class Ellipse(val x: Float, val y: Float, val w: Float, val h: Float) : GlyphStep

    /** An outlined arc of the oval in the given box, from [start] sweeping [sweep] degrees. */
    class Bow(val x: Float, val y: Float, val w: Float, val h: Float, val start: Float, val sweep: Float) : GlyphStep

    /** A filled, square-cornered rectangle. */
    class Block(val x: Float, val y: Float, val w: Float, val h: Float) : GlyphStep

    /** [steps] drawn turned [degrees] about (px, py). */
    class Turn(val degrees: Float, val px: Float, val py: Float, val steps: List<GlyphStep>) : GlyphStep

    /** A path too irregular for [Poly], built from the canvas size and drawn with the stroke. */
    class Custom(val build: (w: Float, h: Float) -> Path) : GlyphStep
}

private fun seg(x1: Float, y1: Float, x2: Float, y2: Float) = GlyphStep.Seg(x1, y1, x2, y2)
private fun polyOpen(vararg xy: Float) = GlyphStep.Poly(false, xy)
private fun polyClosed(vararg xy: Float) = GlyphStep.Poly(true, xy)
private fun ring(cx: Float, cy: Float, r: Float) = GlyphStep.Ring(cx, cy, r)
private fun spot(cx: Float, cy: Float, k: Float) = GlyphStep.Spot(cx, cy, k)
private fun roundBox(x: Float, y: Float, w: Float, h: Float, c: Float) = GlyphStep.Frame(x, y, w, h, c)
private fun bow(x: Float, y: Float, w: Float, h: Float, start: Float, sweep: Float) = GlyphStep.Bow(x, y, w, h, start, sweep)

/** Draws steps on one canvas, in one colour, with one stroke width. */
private class GlyphInk(val scope: DrawScope, val color: Color, val s: Float) {
    private val w = scope.size.width
    private val h = scope.size.height
    private val stroke = Stroke(width = s, cap = StrokeCap.Round, join = StrokeJoin.Round)

    private fun at(x: Float, y: Float) = Offset(x * w, y * h)
    private fun box(x: Float, y: Float) = Size(x * w, y * h)

    fun draw(step: GlyphStep) {
        with(scope) {
            when (step) {
                is GlyphStep.Seg -> drawLine(color, at(step.x1, step.y1), at(step.x2, step.y2), strokeWidth = s, cap = StrokeCap.Round)
                is GlyphStep.Poly -> {
                    val p = Path()
                    val xy = step.xy
                    p.moveTo(xy[0] * w, xy[1] * h)
                    var i = 2
                    while (i < xy.size) {
                        p.lineTo(xy[i] * w, xy[i + 1] * h)
                        i += 2
                    }
                    if (step.closed) p.close()
                    drawPath(p, color, style = stroke)
                }
                is GlyphStep.Ring -> drawCircle(color, radius = step.r * w, center = at(step.cx, step.cy), style = stroke)
                is GlyphStep.Spot -> drawCircle(color, radius = step.k * s, center = at(step.cx, step.cy))
                is GlyphStep.Frame -> drawRoundRect(
                    color, topLeft = at(step.x, step.y), size = box(step.w, step.h),
                    cornerRadius = CornerRadius(step.c * w), style = stroke,
                )
                is GlyphStep.Ellipse -> drawOval(color, topLeft = at(step.x, step.y), size = box(step.w, step.h), style = stroke)
                is GlyphStep.Bow -> drawArc(
                    color, startAngle = step.start, sweepAngle = step.sweep, useCenter = false,
                    topLeft = at(step.x, step.y), size = box(step.w, step.h), style = stroke,
                )
                is GlyphStep.Block -> drawRect(color, topLeft = at(step.x, step.y), size = box(step.w, step.h))
                is GlyphStep.Turn -> rotate(step.degrees, at(step.px, step.py)) { for (inner in step.steps) draw(inner) }
                is GlyphStep.Custom -> drawPath(step.build(w, h), color, style = stroke)
            }
        }
    }
}

// ---- The irregular paths. ----

private val shieldOutline = GlyphStep.Custom { w, h ->
    Path().apply {
        moveTo(0.50f * w, 0.10f * h)
        lineTo(0.84f * w, 0.22f * h)
        lineTo(0.84f * w, 0.48f * h)
        cubicTo(0.84f * w, 0.70f * h, 0.68f * w, 0.84f * h, 0.50f * w, 0.92f * h)
        cubicTo(0.32f * w, 0.84f * h, 0.16f * w, 0.70f * h, 0.16f * w, 0.48f * h)
        lineTo(0.16f * w, 0.22f * h)
        close()
    }
}

private val clipPath = GlyphStep.Custom { w, h ->
    fun r(l: Float, t: Float, rr: Float, b: Float) = Rect(l * w, t * h, rr * w, b * h)
    Path().apply {
        moveTo(0.56f * w, 0.36f * h)
        lineTo(0.56f * w, 0.66f * h)
        arcTo(r(0.38f, 0.57f, 0.56f, 0.75f), 0f, 180f, false)
        lineTo(0.38f * w, 0.26f * h)
        arcTo(r(0.38f, 0.12f, 0.66f, 0.40f), 180f, 180f, false)
        lineTo(0.66f * w, 0.70f * h)
        arcTo(r(0.28f, 0.51f, 0.66f, 0.89f), 0f, 180f, false)
        lineTo(0.28f * w, 0.40f * h)
    }
}

private val plugCord = GlyphStep.Custom { w, h ->
    Path().apply {
        moveTo(0.50f * w, 0.62f * h)
        lineTo(0.50f * w, 0.74f * h)
        quadraticTo(0.50f * w, 0.88f * h, 0.66f * w, 0.88f * h)
    }
}

private val hexagon: GlyphStep.Poly = run {
    val xy = FloatArray(12)
    val angles = intArrayOf(-90, -30, 30, 90, 150, 210)
    for ((i, a) in angles.withIndex()) {
        val rad = a * (PI / 180.0)
        xy[i * 2] = 0.5f + 0.4f * cos(rad).toFloat()
        xy[i * 2 + 1] = 0.5f + 0.4f * sin(rad).toFloat()
    }
    GlyphStep.Poly(true, xy)
}

private val lanFan: List<GlyphStep> = buildList {
    for (r in floatArrayOf(0.18f, 0.32f, 0.46f)) add(bow(0.5f - r, 0.8f - r, 2 * r, 2 * r, -135f, 90f))
    add(spot(0.50f, 0.80f, 0.8f))
}

private val planList: List<GlyphStep> = buildList {
    for (y in floatArrayOf(0.28f, 0.50f, 0.72f)) {
        add(spot(0.20f, y, 0.7f))
        add(seg(0.38f, y, 0.86f, y))
    }
}

// ---- Every glyph's steps, in drawing order. ----

private val glyphTable: Map<Glyph, List<GlyphStep>> = mapOf(
    Glyph.Check to listOf(polyOpen(0.18f, 0.54f, 0.42f, 0.76f, 0.84f, 0.28f)),
    Glyph.Cross to listOf(seg(0.24f, 0.24f, 0.76f, 0.76f), seg(0.76f, 0.24f, 0.24f, 0.76f)),
    Glyph.Back to listOf(seg(0.16f, 0.50f, 0.84f, 0.50f), polyOpen(0.44f, 0.20f, 0.16f, 0.50f, 0.44f, 0.80f)),
    Glyph.Send to listOf(seg(0.50f, 0.84f, 0.50f, 0.16f), polyOpen(0.20f, 0.44f, 0.50f, 0.16f, 0.80f, 0.44f)),
    Glyph.Esc to listOf(ring(0.50f, 0.50f, 0.38f), GlyphStep.Block(0.38f, 0.38f, 0.24f, 0.24f)),
    Glyph.Plus to listOf(seg(0.50f, 0.20f, 0.50f, 0.80f), seg(0.20f, 0.50f, 0.80f, 0.50f)),
    Glyph.Chevron to listOf(polyOpen(0.36f, 0.22f, 0.66f, 0.50f, 0.36f, 0.78f)),
    Glyph.Folder to listOf(polyClosed(0.12f, 0.26f, 0.40f, 0.26f, 0.50f, 0.36f, 0.88f, 0.36f, 0.88f, 0.78f, 0.12f, 0.78f)),
    Glyph.File to listOf(
        polyClosed(0.24f, 0.12f, 0.58f, 0.12f, 0.78f, 0.32f, 0.78f, 0.88f, 0.24f, 0.88f),
        polyOpen(0.58f, 0.12f, 0.58f, 0.32f, 0.78f, 0.32f),
    ),
    Glyph.Globe to listOf(
        ring(0.50f, 0.50f, 0.38f),
        GlyphStep.Ellipse(0.34f, 0.12f, 0.32f, 0.76f),
        seg(0.12f, 0.50f, 0.88f, 0.50f),
    ),
    Glyph.Up to listOf(seg(0.50f, 0.84f, 0.50f, 0.20f), polyOpen(0.24f, 0.44f, 0.50f, 0.18f, 0.76f, 0.44f)),
    Glyph.Play to listOf(polyClosed(0.30f, 0.20f, 0.80f, 0.50f, 0.30f, 0.80f)),
    Glyph.Reload to listOf(bow(0.18f, 0.18f, 0.64f, 0.64f, -60f, 300f), polyOpen(0.62f, 0.12f, 0.70f, 0.25f, 0.56f, 0.31f)),
    Glyph.Terminal to listOf(
        roundBox(0.10f, 0.18f, 0.80f, 0.64f, 0.10f),
        polyOpen(0.26f, 0.38f, 0.40f, 0.50f, 0.26f, 0.62f),
        seg(0.48f, 0.64f, 0.70f, 0.64f),
    ),
    Glyph.Laptop to listOf(roundBox(0.20f, 0.22f, 0.60f, 0.42f, 0.06f), seg(0.08f, 0.78f, 0.92f, 0.78f)),
    Glyph.Keyboard to listOf(
        roundBox(0.10f, 0.26f, 0.80f, 0.50f, 0.08f),
        spot(0.28f, 0.42f, 0.55f), spot(0.44f, 0.42f, 0.55f), spot(0.60f, 0.42f, 0.55f), spot(0.74f, 0.42f, 0.55f),
        seg(0.32f, 0.60f, 0.68f, 0.60f),
    ),
    Glyph.Clip to listOf(GlyphStep.Turn(42f, 0.47f, 0.50f, listOf(clipPath))),
    Glyph.Image to listOf(
        roundBox(0.12f, 0.20f, 0.76f, 0.60f, 0.08f),
        ring(0.35f, 0.40f, 0.06f),
        polyOpen(0.14f, 0.72f, 0.40f, 0.52f, 0.56f, 0.64f, 0.68f, 0.55f, 0.86f, 0.70f),
    ),
    Glyph.Camera to listOf(
        polyClosed(0.10f, 0.34f, 0.34f, 0.34f, 0.41f, 0.22f, 0.59f, 0.22f, 0.66f, 0.34f, 0.90f, 0.34f, 0.90f, 0.80f, 0.10f, 0.80f),
        ring(0.50f, 0.56f, 0.14f),
    ),
    Glyph.Mic to listOf(
        roundBox(0.36f, 0.08f, 0.28f, 0.50f, 0.14f),
        bow(0.21f, 0.30f, 0.58f, 0.46f, 0f, 180f),
        seg(0.50f, 0.76f, 0.50f, 0.90f),
        seg(0.34f, 0.90f, 0.66f, 0.90f),
    ),
    Glyph.Clock to listOf(ring(0.50f, 0.50f, 0.38f), seg(0.50f, 0.50f, 0.50f, 0.27f), seg(0.50f, 0.50f, 0.66f, 0.58f)),
    Glyph.Note to listOf(roundBox(0.10f, 0.26f, 0.80f, 0.48f, 0.08f), ring(0.50f, 0.50f, 0.11f)),
    Glyph.Token to listOf(hexagon),
    Glyph.Timer to listOf(
        ring(0.50f, 0.56f, 0.34f),
        seg(0.50f, 0.22f, 0.50f, 0.10f),
        seg(0.40f, 0.10f, 0.60f, 0.10f),
        seg(0.79f, 0.27f, 0.86f, 0.20f),
        seg(0.50f, 0.56f, 0.62f, 0.42f),
    ),
    Glyph.Tool to listOf(bow(0.46f, 0.14f, 0.40f, 0.40f, -15f, 300f), seg(0.52f, 0.48f, 0.18f, 0.82f)),
    Glyph.Plug to listOf(
        roundBox(0.30f, 0.36f, 0.40f, 0.26f, 0.06f),
        seg(0.42f, 0.36f, 0.42f, 0.14f),
        seg(0.58f, 0.36f, 0.58f, 0.14f),
        plugCord,
    ),
    Glyph.Lan to lanFan,
    Glyph.Shield to listOf(shieldOutline),
    Glyph.ShieldCheck to listOf(shieldOutline, polyOpen(0.34f, 0.50f, 0.46f, 0.62f, 0.67f, 0.38f)),
    Glyph.ShieldOff to listOf(shieldOutline, seg(0.10f, 0.90f, 0.90f, 0.10f)),
    Glyph.ShieldBar to listOf(shieldOutline, seg(0.35f, 0.50f, 0.65f, 0.50f)),
    Glyph.Pencil to listOf(
        polyClosed(0.16f, 0.84f, 0.22f, 0.62f, 0.66f, 0.18f, 0.82f, 0.34f, 0.38f, 0.78f),
        seg(0.56f, 0.28f, 0.72f, 0.44f),
    ),
    Glyph.Plan to planList,
    Glyph.Search to listOf(ring(0.43f, 0.43f, 0.27f), seg(0.63f, 0.63f, 0.84f, 0.84f)),
    Glyph.Key to listOf(
        ring(0.30f, 0.50f, 0.18f),
        seg(0.48f, 0.50f, 0.88f, 0.50f),
        seg(0.74f, 0.50f, 0.74f, 0.66f),
        seg(0.86f, 0.50f, 0.86f, 0.62f),
    ),
    Glyph.Unlink to listOf(
        GlyphStep.Turn(
            -45f, 0.50f, 0.50f,
            listOf(roundBox(0.06f, 0.36f, 0.34f, 0.28f, 0.14f), roundBox(0.60f, 0.36f, 0.34f, 0.28f, 0.14f)),
        ),
        seg(0.50f, 0.14f, 0.50f, 0.26f),
        seg(0.50f, 0.74f, 0.50f, 0.86f),
    ),
    Glyph.Person to listOf(ring(0.50f, 0.34f, 0.17f), bow(0.20f, 0.62f, 0.60f, 0.50f, 180f, 180f)),
    Glyph.Filter to listOf(
        seg(0.16f, 0.30f, 0.84f, 0.30f),
        seg(0.30f, 0.50f, 0.70f, 0.50f),
        seg(0.43f, 0.70f, 0.57f, 0.70f),
    ),
    Glyph.Sort to listOf(
        seg(0.34f, 0.18f, 0.34f, 0.82f),
        polyOpen(0.18f, 0.64f, 0.34f, 0.82f, 0.50f, 0.64f),
        seg(0.66f, 0.82f, 0.66f, 0.18f),
        polyOpen(0.50f, 0.36f, 0.66f, 0.18f, 0.82f, 0.36f),
    ),
    Glyph.Usage to listOf(bow(0.10f, 0.24f, 0.80f, 0.80f, 180f, 180f), seg(0.50f, 0.64f, 0.70f, 0.36f)),
)

private fun glyphSteps(glyph: Glyph): List<GlyphStep> = glyphTable.getValue(glyph)

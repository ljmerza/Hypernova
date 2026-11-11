package com.prudnikweb.hypernova.ui.voice

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableLongState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.changedToDownIgnoreConsumed
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import com.prudnikweb.hypernova.data.voice.BoxVoice
import com.prudnikweb.hypernova.data.voice.Hearing
import com.prudnikweb.hypernova.data.voice.HearingPhase
import com.prudnikweb.hypernova.data.voice.KeyInput
import com.prudnikweb.hypernova.data.voice.TalkLimits
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private const val READING_MS = 50L
private const val READINGS = 48 // 2.4 s of readings
private const val RISE_MS = 40f
private const val FALL_MS = 220f
private const val STEP_MS = 250L // reduced motion: four steps a second
private const val BLINK_MS = 530L
private val BUTTONS_GAP = 12.dp // under the words, and between the buttons

/** What the panel keeps between compositions, without being state itself. */
private class PanelMemo {
    var hearing: Hearing? = null
    var words: HearingPhase.Capturing? = null
}

/** The loudness over time, advanced by the frame clock and read by drawing. */
private class LevelTrace {
    val readings = FloatArray(READINGS)
    var count = 0
    var newest = -1 // index of the newest reading in the ring
    var smooth = 0f
    var lastFrame = -1L
    var sinceReading = 0L
    var stepped = 0f
    var lastStep = Long.MIN_VALUE

    fun advance(frameMs: Long, loudness: Float, reduced: Boolean) {
        val target = loudness.coerceIn(0f, 1f)
        if (lastStep == Long.MIN_VALUE || frameMs - lastStep >= STEP_MS) {
            stepped = target
            lastStep = frameMs
        }
        if (reduced) return
        if (lastFrame < 0) {
            lastFrame = frameMs
            return
        }
        val dt = (frameMs - lastFrame).coerceIn(0L, 1_000L)
        lastFrame = frameMs
        val tau = if (target > smooth) RISE_MS else FALL_MS
        smooth += (target - smooth) * (1f - exp(-dt / tau))
        sinceReading += dt
        while (sinceReading >= READING_MS) {
            sinceReading -= READING_MS
            newest = (newest + 1) % READINGS
            readings[newest] = smooth
            if (count < READINGS) count++
        }
    }

    /** The reading [age] steps old (0 is the newest). */
    fun at(age: Int): Float = readings[((newest - age) % READINGS + READINGS) % READINGS]

    val drift: Float get() = sinceReading / READING_MS.toFloat()
}

@Composable
fun TalkPanel(
    voice: BoxVoice,
    look: TalkLook,
    modifier: Modifier = Modifier,
    maxLines: Int = 5,
    tight: Boolean = false,
    solid: Boolean = false,
) {
    val memo = remember { PanelMemo() }
    voice.hearing?.let { memo.hearing = it }
    when (val phase = voice.hearingPhase) {
        HearingPhase.Warming -> memo.words = null
        is HearingPhase.Capturing -> memo.words = phase
        else -> Unit
    }
    val shownHearing = memo.hearing
    val words = memo.words
    val about = voice.aboutToDrop
    val tone = if (about) look.danger else look.accent
    val shape = look.corners(24.dp)
    val running = voice.micOpen && voice.hearing != null

    val trace = remember { LevelTrace() }
    val reduced = look.reducedMotion
    val frame = rememberDrawClock(running) { t -> trace.advance(t, voice.hearing?.loudness() ?: 0f, reduced) }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .clearAndSetSemantics { hideFromAccessibility() }
            .clip(shape)
            .background(if (solid) look.panelSolid else look.panel, shape)
            .border(1.dp, look.line, shape)
            .swallowBackgroundTouches()
            .padding(start = 10.dp, end = 16.dp, top = if (tight) 8.dp else 12.dp, bottom = if (tight) 8.dp else 12.dp),
    ) {
        Column {
            Row(
                verticalAlignment = Alignment.Top,
                // In `tight`, the words give way so the buttons below stay whole.
                modifier = if (tight) Modifier.weight(1f, fill = false) else Modifier,
            ) {
                LoudnessMark(voice, tone, look.reducedMotion, trace, frame)
                Spacer(Modifier.width(6.dp))
                Column(Modifier.weight(1f)) {
                    Row(
                        modifier = Modifier.fillMaxWidth().height(24.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val status = when {
                            about -> TalkWords.RELEASE_TO_DISCARD
                            voice.openMic -> TalkWords.MIC_OPEN
                            else -> TalkWords.HEARING_YOU
                        }
                        BasicText(status, style = look.label.copy(color = tone), maxLines = 1)
                        Spacer(Modifier.width(10.dp))
                        LevelStrip(look, tone, trace, frame, Modifier.weight(1f).height(20.dp))
                        Spacer(Modifier.width(10.dp))
                        Timer(voice, shownHearing, running, look)
                    }
                    Spacer(Modifier.height(4.dp))
                    HeardWords(words, about, look, maxLines, tight, frame)
                    if (!voice.openMic && !tight && !about) {
                        Spacer(Modifier.height(4.dp))
                        BasicText(
                            TalkWords.DRAG_OFF,
                            style = look.label.copy(color = look.faint, textAlign = TextAlign.End),
                            modifier = Modifier.fillMaxWidth(),
                            maxLines = 1,
                        )
                    }
                }
            }
            if (voice.openMic) {
                Spacer(Modifier.height(BUTTONS_GAP))
                PanelButtons(voice, look)
            }
        }
    }
}

/**
 * Keeps touches on the panel's background from reaching anything behind or around it, without
 * getting in the way of the buttons inside it.
 *
 * A press that no child claimed (its down arrives here unconsumed) belongs to the panel, and every
 * change of that pointer is consumed until it lifts. A press a child claimed (a button consumed its
 * down) is left to that child: its moves are not consumed, because a tap detector treats a consumed
 * move as someone else taking the gesture and cancels the press. Only the lift is consumed, after
 * the child has seen it, so nothing further out acts on it.
 */
private fun Modifier.swallowBackgroundTouches(): Modifier = pointerInput(Unit) {
    awaitPointerEventScope {
        val ours = HashSet<PointerId>()
        while (true) {
            val event = awaitPointerEvent()
            for (change in event.changes) {
                if (change.changedToDownIgnoreConsumed()) {
                    if (change.isConsumed) ours.remove(change.id) else ours.add(change.id)
                }
                if (change.id in ours || change.changedToUpIgnoreConsumed()) change.consume()
                if (!change.pressed) ours.remove(change.id)
            }
        }
    }
}

@Composable
private fun LoudnessMark(
    voice: BoxVoice,
    tone: Color,
    reduced: Boolean,
    trace: LevelTrace,
    frame: MutableLongState,
) {
    Canvas(Modifier.size(48.dp)) {
        frame.longValue
        val core = 8.dp.toPx()
        if (reduced) {
            drawCircle(tone, radius = core)
            drawCircle(
                tone.copy(alpha = 0.2f + 0.6f * trace.stepped),
                radius = 13.dp.toPx(),
                style = Stroke(2.dp.toPx()),
            )
        } else {
            val loud = (voice.hearing?.loudness() ?: 0f).coerceIn(0f, 1f)
            drawCircle(tone, radius = core)
            drawCircle(
                tone.copy(alpha = 0.25f + 0.6f * loud),
                radius = 10.dp.toPx() + 5.dp.toPx() * loud,
                style = Stroke(2.dp.toPx()),
            )
        }
    }
}

@Composable
private fun LevelStrip(look: TalkLook, tone: Color, trace: LevelTrace, frame: MutableLongState, modifier: Modifier) {
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    Canvas(modifier) {
        frame.longValue
        val w = size.width
        val h = size.height
        val cy = h / 2f
        drawLine(look.line, Offset(0f, cy), Offset(w, cy), strokeWidth = 1.dp.toPx())
        val spacing = w / READINGS
        val stroke = min(2.5.dp.toPx(), spacing * 0.7f)
        val dot = 1.2.dp.toPx()
        fun mark(age: Int, value: Float, drift: Float, alpha: Float) {
            var x = w - (age + drift) * spacing - spacing / 2f
            if (x < 0f) return
            if (rtl) x = w - x
            val half = value.coerceIn(0f, 1f) * (h / 2f)
            if (half < dot) {
                drawCircle(tone.copy(alpha = alpha), radius = dot, center = Offset(x, cy))
            } else {
                drawLine(
                    tone.copy(alpha = alpha),
                    Offset(x, cy - half),
                    Offset(x, cy + half),
                    strokeWidth = stroke,
                    cap = StrokeCap.Round,
                )
            }
        }
        if (look.reducedMotion) {
            for (age in 0 until READINGS) mark(age, trace.stepped, 0f, 0.8f)
        } else {
            val drift = trace.drift
            for (age in 0 until trace.count) {
                mark(age, trace.at(age), drift, 1f - 0.85f * age / READINGS)
            }
        }
    }
}

@Composable
private fun Timer(voice: BoxVoice, hearing: Hearing?, running: Boolean, look: TalkLook) {
    val started = hearing?.startedAtMs ?: return
    var now by remember(hearing) { mutableLongStateOf(voice.nowMs()) }
    LaunchedEffect(hearing, running) {
        if (!running) return@LaunchedEffect
        while (true) {
            now = voice.nowMs()
            val elapsed = (now - started).coerceAtLeast(0L)
            delay(1_000L - elapsed % 1_000L)
        }
    }
    val elapsed = (now - started).coerceAtLeast(0L)
    val figure = look.figure.copy(fontFeatureSettings = "tnum")
    if (elapsed >= TalkLimits.COUNTDOWN_FROM_MS) {
        val left = (TalkLimits.LIMIT_MS - elapsed).coerceAtLeast(0L)
        // Round up, so the count reads 0:00 only at the limit itself.
        val shown = ((left + 999L) / 1_000L) * 1_000L
        BasicText(TalkWords.toGo(TalkWords.clock(shown)), style = figure.copy(color = look.warn), maxLines = 1)
    } else {
        BasicText(TalkWords.clock(elapsed), style = figure.copy(color = look.soft), maxLines = 1)
    }
}

@Composable
private fun ColumnScope.HeardWords(
    words: HearingPhase.Capturing?,
    about: Boolean,
    look: TalkLook,
    maxLines: Int,
    tight: Boolean,
    frame: MutableLongState,
) {
    val firm = words?.firm?.trim().orEmpty()
    val tentative = words?.tentative?.trim().orEmpty()
    val area = if (tight) Modifier.weight(1f, fill = false) else Modifier
    if (firm.isEmpty() && tentative.isEmpty()) {
        BasicText(TalkWords.GO_AHEAD, style = look.body.copy(color = look.soft), modifier = area, maxLines = 1)
        return
    }
    val text = buildAnnotatedString {
        withStyle(SpanStyle(color = if (about) look.soft else look.ink)) { append(firm) }
        if (firm.isNotEmpty() && tentative.isNotEmpty()) append(" ")
        withStyle(SpanStyle(color = if (about) look.faint else look.soft)) { append(tentative) }
    }
    NewestLines(
        text = text,
        style = look.body,
        maxLines = maxLines,
        caret = if (about) null else look.accent,
        blink = !look.reducedMotion,
        frame = frame,
        modifier = area,
    )
}

/** Text that shows at most [maxLines] lines, keeping the newest ones and fading the clipped top. */
@Composable
private fun NewestLines(
    text: AnnotatedString,
    style: TextStyle,
    maxLines: Int,
    caret: Color?,
    blink: Boolean,
    frame: MutableLongState,
    modifier: Modifier,
) {
    val layoutHolder = remember { arrayOfNulls<TextLayoutResult>(1) }
    val clipped = remember { BooleanArray(1) }
    BasicText(
        text = text,
        style = style,
        onTextLayout = { layoutHolder[0] = it },
        modifier = modifier
            .fillMaxWidth()
            .clipToBounds()
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithContent {
                drawContent()
                if (clipped[0]) {
                    val fade = 24.dp.toPx()
                    drawRect(
                        brush = Brush.verticalGradient(0f to Color.Transparent, 1f to Color.Black, startY = 0f, endY = fade),
                        size = Size(size.width, min(fade, size.height)),
                        blendMode = BlendMode.DstIn,
                    )
                }
            }
            .layout { measurable, constraints ->
                val placeable = measurable.measure(constraints.copy(minHeight = 0, maxHeight = Constraints.Infinity))
                val laid = layoutHolder[0]
                var visible = placeable.height
                if (laid != null && laid.lineCount > maxLines && maxLines > 0) {
                    visible = (laid.getLineBottom(laid.lineCount - 1) - laid.getLineTop(laid.lineCount - maxLines))
                        .roundToInt()
                }
                if (constraints.hasBoundedHeight) visible = min(visible, constraints.maxHeight)
                visible = max(visible, constraints.minHeight)
                clipped[0] = visible < placeable.height
                layout(placeable.width, visible) { placeable.place(0, visible - placeable.height) }
            }
            .drawWithContent {
                drawContent()
                val laid = layoutHolder[0] ?: return@drawWithContent
                if (caret == null) return@drawWithContent
                val on = !blink || (frame.longValue / BLINK_MS) % 2L == 0L
                if (!on) return@drawWithContent
                val rect = laid.getCursorRect(laid.layoutInput.text.length)
                drawRect(caret, topLeft = Offset(rect.left, rect.top), size = Size(2.dp.toPx(), rect.height))
            },
    )
}

/**
 * The way out while the microphone is open with no finger on the key: `Discard`, `Edit`, and
 * `Send it` when the box sends. They share the panel's inner width equally, are all as tall as the
 * tallest (at least 48 dp), and their labels wrap rather than being cut short. The last is accented.
 */
@Composable
private fun PanelButtons(voice: BoxVoice, look: TalkLook) {
    val keyboard = LocalSoftwareKeyboardController.current
    val sends = voice.boxSends
    Row(
        modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min),
        horizontalArrangement = Arrangement.spacedBy(BUTTONS_GAP),
    ) {
        val quiet = Modifier.weight(1f).fillMaxHeight()
        PanelButton(
            label = TalkWords.DISCARD,
            textColor = look.soft,
            fill = Color.Transparent,
            outline = look.line,
            style = look.label,
            shape = look.corners(22.dp),
            modifier = quiet,
        ) { voice.input(KeyInput.Drop) }
        PanelButton(
            label = TalkWords.EDIT,
            textColor = if (sends) look.ink else look.accent,
            fill = if (sends) Color.Transparent else look.accent.copy(alpha = 0.16f),
            outline = if (sends) look.line else look.accent,
            style = look.label,
            shape = look.corners(22.dp),
            modifier = quiet,
        ) { voice.editWhenLanded() }
        if (sends) {
            PanelButton(
                label = TalkWords.SEND_IT,
                textColor = look.accent,
                fill = look.accent.copy(alpha = 0.16f),
                outline = look.accent,
                style = look.label,
                shape = look.corners(22.dp),
                modifier = quiet,
            ) {
                keyboard?.hide()
                voice.endAndSend()
            }
        }
    }
}

@Composable
private fun PanelButton(
    label: String,
    textColor: Color,
    fill: Color,
    outline: Color,
    style: TextStyle,
    shape: Shape,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    Box(
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(shape)
            .background(fill, shape)
            .border(1.dp, outline, shape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        // No maxLines and no ellipsis: at any width or text size, every word is shown.
        // The full inner width, so a centred line is laid out and drawn within the text's own bounds.
        BasicText(label, style = style.copy(color = textColor, textAlign = TextAlign.Center), modifier = Modifier.fillMaxWidth())
    }
}

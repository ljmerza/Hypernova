// Modified by Leonardo Merza, 2026. See NOTICE.
package com.prudnikweb.hypernova.ui.chat

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import java.util.Locale
import kotlinx.coroutines.delay
import com.prudnikweb.hypernova.data.Blocked
import com.prudnikweb.hypernova.ui.components.Button
import com.prudnikweb.hypernova.data.CommandOutput
import com.prudnikweb.hypernova.data.DiffLine
import com.prudnikweb.hypernova.ui.components.EclipseMark
import com.prudnikweb.hypernova.ui.components.FitRow
import com.prudnikweb.hypernova.ui.components.Glyph
import com.prudnikweb.hypernova.ui.components.GlyphFigure
import com.prudnikweb.hypernova.ui.theme.HN
import com.prudnikweb.hypernova.ui.theme.HText
import com.prudnikweb.hypernova.ui.components.Icon
import com.prudnikweb.hypernova.data.Item
import com.prudnikweb.hypernova.ui.theme.JetBrainsMono
import com.prudnikweb.hypernova.ui.fx.LocalAmbient
import com.prudnikweb.hypernova.ui.theme.LocalMotion
import com.prudnikweb.hypernova.ui.theme.Motion
import com.prudnikweb.hypernova.ui.components.NoPart
import com.prudnikweb.hypernova.data.Plural
import com.prudnikweb.hypernova.ui.components.Seam
import com.prudnikweb.hypernova.ui.components.SeamWords
import com.prudnikweb.hypernova.ui.platform.SelectableOutput
import com.prudnikweb.hypernova.ui.components.Stamp
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.data.Strings
import com.prudnikweb.hypernova.ui.components.ThinkingText
import com.prudnikweb.hypernova.data.Tone
import com.prudnikweb.hypernova.ui.theme.Type
import com.prudnikweb.hypernova.ui.components.fitPart
import com.prudnikweb.hypernova.ui.platform.wordsNow
import com.prudnikweb.hypernova.ui.components.Activity as Act

/** Whether a long-press on a message selects its text (the host's messages read it). Default true. */
val LocalSelectableText: ProvidableCompositionLocal<Boolean> = staticCompositionLocalOf { true }

// ─── Shared helpers (both files) ────────────────────────────────────────────

/** A plain tap with no ripple: its own interaction source, no indication. Put it on a chain of its own. */
@Composable
internal fun txTap(label: String?, role: Role? = Role.Button, onClick: () -> Unit): Modifier {
    val source = remember { MutableInteractionSource() }
    return Modifier.clickable(interactionSource = source, indication = null, onClickLabel = label, role = role, onClick = onClick)
}

/** The terminal cursor: a 6 × 12 dp block in the accent, 2 dp after what precedes it, blinking on the host's clock. */
@Composable
internal fun TxCursor() {
    val ambient = LocalAmbient.current
    val reduced = LocalMotion.current.reduced
    Box(
        Modifier
            .padding(start = 2.dp)
            .size(width = 6.dp, height = 12.dp)
            .testTag(CURSOR_TAG)
            .graphicsLayer { alpha = if (reduced || ambient.blink(1.06f)) 1f else 0f }
            .background(HN.accent),
    )
}

private const val CURSOR_TAG = "tx-cursor"

/** An elapsed time in the host's words: "1.5s" under a minute, "2m 5s" from one; always Locale.ROOT. */
private fun elapsedWords(res: Strings, ms: Long): String {
    val safe = if (ms < 0) 0L else ms
    return if (safe < 60_000L) {
        String.format(Locale.ROOT, res.text(Str.elapsed_secs), safe / 1000f)
    } else {
        val s = safe / 1000L
        String.format(Locale.ROOT, res.text(Str.elapsed_min_secs), s / 60L, s % 60L)
    }
}

// ─── Private helpers ────────────────────────────────────────────────────────

private fun Modifier.fadeTop(): Modifier = this
    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
    .drawWithContent {
        drawContent()
        drawRect(
            brush = Brush.verticalGradient(0f to Color.Transparent, 0.35f to Color.Black, 1f to Color.Black),
            blendMode = BlendMode.DstIn,
        )
    }

private fun toneColor(tone: Tone): Color = when (tone) {
    Tone.Info -> HN.inkMuted
    Tone.Warn -> HN.amber
    Tone.Error -> HN.danger
}

/** Drops the backticks around marked names and draws them brighter; an unclosed backtick stays with what follows. */
private fun marked(text: String, tone: Tone): AnnotatedString {
    val base = toneColor(tone)
    val bright = if (tone == Tone.Info) HN.ink else base
    return buildAnnotatedString {
        var i = 0
        while (i < text.length) {
            val open = text.indexOf('`', i)
            if (open < 0) { append(text.substring(i)); break }
            val close = text.indexOf('`', open + 1)
            if (close < 0) { append(text.substring(i)); break }
            append(text.substring(i, open))
            withStyle(SpanStyle(color = bright)) { append(text.substring(open + 1, close)) }
            i = close + 1
        }
    }
}

private fun splitLines(text: String): List<String> = text.removeSuffix("\n").lines()

private const val OUT_LINES = 5
private const val TERM_LINES = 7
private const val TERM_COMMAND_LINES = 4
private const val DIFF_LINES = 8

// ─── Outputs ────────────────────────────────────────────────────────────────

@Composable
internal fun Outputs(output: List<CommandOutput>, tail: Boolean) {
    Column(Modifier.fillMaxWidth()) {
        for (o in output) {
            androidx.compose.runtime.key(o.key) {
                Spacer(Modifier.height(4.dp))
                CommandOutputRow(o.key, o.text, o.tone, tail = tail)
            }
        }
    }
}

@Composable
fun CommandOutputRow(key: String, text: String, tone: Tone, modifier: Modifier = Modifier, tail: Boolean = false) {
    val res = wordsNow()
    val color = toneColor(tone)
    var open by rememberSaveable(key) { mutableStateOf(false) }
    var width by remember { mutableIntStateOf(0) }
    val measurer = rememberTextMeasurer()
    val annotated = remember(text, tone, tail) { if (tail) AnnotatedString(text) else marked(text, tone) }
    val lines = remember(text) { splitLines(text) }
    val style = Type.monoSmall.copy(color = color)
    val cut = remember(annotated, lines, tail, width, measurer) {
        if (tail) {
            lines.size > OUT_LINES || (width > 0 && lines.takeLast(OUT_LINES).any {
                measurer.measure(it, style, overflow = TextOverflow.Ellipsis, maxLines = 1, constraints = Constraints(maxWidth = width)).hasVisualOverflow
            })
        } else {
            width > 0 && measurer.measure(annotated, style, overflow = TextOverflow.Ellipsis, maxLines = OUT_LINES, constraints = Constraints(maxWidth = width)).hasVisualOverflow
        }
    }
    val canOpen = cut || open
    val label = if (open) res.getString(Str.collapse) else res.getString(Str.show_all)
    val tap = txTap(label) { open = !open }
    Row(
        modifier
            .fillMaxWidth()
            .animateContentSize(tween(Motion.REVEAL, easing = Motion.Expo))
            .then(if (canOpen) tap else Modifier)
            .padding(start = 2.dp),
    ) {
        HText("└", Modifier.clearAndSetSemantics {}, style = Type.monoSmall, color = HN.inkGhost)
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f).onSizeChanged { width = it.width }) {
            when {
                open -> HText(annotated, style = Type.monoSmall, color = color)
                tail -> {
                    val shown = lines.takeLast(OUT_LINES)
                    Column(Modifier.fillMaxWidth().then(if (lines.size > OUT_LINES) Modifier.fadeTop() else Modifier)) {
                        for (l in shown) HText(l, style = Type.monoSmall, color = color, maxLines = 1)
                    }
                }
                else -> HText(annotated, style = Type.monoSmall, color = color, maxLines = OUT_LINES)
            }
            if (canOpen) {
                Spacer(Modifier.height(2.dp))
                HText(label, Modifier.clearAndSetSemantics {}, style = Type.monoSmall, color = HN.inkDim)
            }
        }
    }
}

// ─── Preview buttons ────────────────────────────────────────────────────────

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PreviewPills(ports: List<Int>, onPreview: (Int) -> Unit) {
    if (ports.isEmpty()) return
    val res = wordsNow()
    Column {
        Spacer(Modifier.height(10.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            for (port in ports) {
                Button(res.getString(Str.open_preview_port, port), onClick = { onPreview(port) }, glyph = Glyph.Globe)
            }
        }
    }
}

// ─── Thinking ───────────────────────────────────────────────────────────────

@Composable
fun ThinkingRow(item: Item.Thinking, modifier: Modifier = Modifier) {
    val res = wordsNow()
    val text = when {
        item.ongoing -> res.getString(Str.thinking)
        item.tookMs != null -> {
            val s = (item.tookMs ?: 0L).coerceAtLeast(0L) / 1000L
            res.getString(Str.thought_for, if (s < 60) res.getString(Str.clock_secs, s) else res.getString(Str.elapsed_min_secs, s / 60, s % 60))
        }
        item.chars > 0 -> res.getString(Str.thought_chars, String.format(Locale.ROOT, "%,d", item.chars))
        else -> res.getString(Str.thinking)
    }
    Row(modifier.padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Glyph.Chevron, size = 10.dp, color = HN.inkGhost)
        Spacer(Modifier.width(8.dp))
        ThinkingText(text, live = item.ongoing, style = Type.small)
    }
}

// ─── End of a turn ──────────────────────────────────────────────────────────

@Composable
fun ResultRow(item: Item.Result, modifier: Modifier = Modifier) {
    val res = wordsNow()
    val color = if (item.ok) HN.accentDim else HN.danger
    val head = res.getString(if (item.ok) Str.result_done else Str.result_failed)
    val turns = item.turns?.let { res.getQuantityString(Plural.turns, it, it) }
    val took = item.durationMs?.let { elapsedWords(res, it) }
    val cost = item.costUsd?.takeIf { it >= 0.005 }?.let { String.format(Locale.ROOT, res.text(Str.cost), it) }
    val figures = listOfNotNull(
        turns,
        took?.let { res.getString(Str.result_took, it) },
        cost?.let { res.getString(Str.result_cost, it) },
    )
    val said = if (figures.isEmpty()) head else res.getString(Str.result_said, head, figures.joinToString(", "))
    Column(modifier.padding(vertical = 2.dp)) {
        Row(Modifier.clearAndSetSemantics { contentDescription = said }, verticalAlignment = Alignment.CenterVertically) {
            Icon(if (item.ok) Glyph.Check else Glyph.Cross, size = 12.dp, color = color)
            Spacer(Modifier.width(8.dp))
            HText(head.uppercase(), style = Type.label, color = color)
            Spacer(Modifier.width(12.dp))
            FitRow(
                parts = listOf(
                    if (turns != null) fitPart({ HText(turns, style = Type.monoSmall, color = HN.inkDim, maxLines = 1) }) else NoPart,
                    if (took != null) fitPart({ GlyphFigure(Glyph.Timer, took, color = HN.inkDim) }) else NoPart,
                    if (cost != null) fitPart({ GlyphFigure(Glyph.Note, cost, color = HN.inkDim) }) else NoPart,
                ),
                giveWay = intArrayOf(0, 1),
                modifier = Modifier.weight(1f, fill = false),
                gap = 12.dp,
            )
        }
        val error = item.error
        if (!item.ok && !error.isNullOrBlank()) {
            Spacer(Modifier.height(4.dp))
            HText(error, Modifier.padding(start = 20.dp), style = Type.small, color = HN.danger.copy(alpha = 0.85f))
        }
    }
}

// ─── Notices ────────────────────────────────────────────────────────────────

@Composable
fun NoticeRow(item: Item.Notice, modifier: Modifier = Modifier) {
    val blocker = item.blocker
    if (blocker != null) {
        val color = if (blocker == Blocked.LIMIT || blocker == Blocked.MODEL) HN.inkMuted else HN.amber
        val sep = item.text.indexOf(" · ")
        val head = (if (sep >= 0) item.text.substring(0, sep) else item.text).trim()
        val rest = if (sep >= 0) item.text.substring(sep + 3).trim() else ""
        val text = buildAnnotatedString {
            append(head)
            if (rest.isNotEmpty()) {
                append("  ")
                withStyle(SpanStyle(fontFamily = JetBrainsMono, fontSize = Type.monoSmall.fontSize, color = HN.inkDim)) { append(rest) }
            }
        }
        Row(modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            EclipseMark(color)
            Spacer(Modifier.width(10.dp))
            HText(text, style = Type.small, color = color)
        }
    } else {
        val color = toneColor(item.tone)
        val shape = RoundedCornerShape(12.dp)
        Row(
            modifier
                .fillMaxWidth()
                .clip(shape)
                .background(color.copy(alpha = 0.06f))
                .border(1.dp, color.copy(alpha = 0.25f), shape)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(width = 3.dp, height = 14.dp).clip(RoundedCornerShape(2.dp)).background(color))
            Spacer(Modifier.width(10.dp))
            HText(item.text, style = Type.small, color = if (item.tone == Tone.Info) HN.inkMuted else color)
        }
    }
}

// ─── The terminal card ──────────────────────────────────────────────────────

private fun lineColor(line: String): Color {
    val lower = line.lowercase()
    return when {
        "error" in lower || "FAILED" in line || line.startsWith("e: ") -> HN.danger
        line.startsWith("w: ") || "warning" in lower -> HN.amber
        "SUCCESS" in line || line.startsWith("✓") -> HN.accent
        else -> HN.inkMuted
    }
}

@Composable
fun MiniTerminal(item: Item.Terminal, modifier: Modifier = Modifier, onPreview: (Int) -> Unit = {}) {
    val res = wordsNow()
    val running = item.running
    val code = item.exitCode
    val failed = code != null && code != 0
    val stopped = !running && (item.stopped || code == null)
    var open by rememberSaveable(item.key) { mutableStateOf(false) }
    val canOpen = item.lines.size > TERM_LINES
    val startedAt = item.startedAt

    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(running, startedAt) {
        while (running && startedAt != null) {
            now = System.currentTimeMillis()
            delay(250)
        }
    }
    val ms = if (running && startedAt != null) (now - startedAt).coerceAtLeast(0L) else item.elapsedMs
    val time = elapsedWords(res, ms)

    val edge by animateColorAsState(
        when {
            running -> HN.accent.copy(alpha = 0.28f)
            failed -> HN.danger.copy(alpha = 0.35f)
            else -> HN.ink.copy(alpha = 0.08f)
        },
        tween(Motion.SECTION),
    )
    val shape = RoundedCornerShape(14.dp)
    val tap = txTap(null) { open = !open }
    Column(modifier) {
        Column(
            Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(HN.bg950.copy(alpha = 0.86f))
                .then(if (running) Modifier.background(Brush.verticalGradient(listOf(HN.accent.copy(alpha = 0.06f), Color.Transparent))) else Modifier)
                .border(1.dp, edge, shape)
                .then(if (canOpen) tap else Modifier)
                .then(if (running) Modifier else Modifier.animateContentSize(tween(Motion.REVEAL, easing = Motion.Expo)))
                .padding(horizontal = 14.dp, vertical = 12.dp),
        ) {
            Seam(
                label = res.getString(Str.bash),
                activity = if (running) Act.Live else Act.Rest,
                color = if (running) HN.accent else HN.inkMuted,
                trailContent = {
                    if (stopped) {
                        SeamWords(res.getString(Str.tool_stopped))
                    } else {
                        val said = res.getString(if (running) Str.running_for else Str.ran_for, time)
                        Stamp(Glyph.Timer, time, Modifier.clearAndSetSemantics { contentDescription = said })
                    }
                },
            )
            Spacer(Modifier.height(10.dp))
            SelectableOutput {
                HText(
                    buildAnnotatedString {
                        withStyle(SpanStyle(color = HN.accent)) { append("$ ") }
                        withStyle(SpanStyle(color = HN.ink)) { append(item.command) }
                    },
                    style = Type.mono,
                    color = HN.ink,
                    maxLines = if (open) Int.MAX_VALUE else TERM_COMMAND_LINES,
                )
            }
            if (item.lines.isNotEmpty() || running) {
                Spacer(Modifier.height(6.dp))
                val shown = if (open) item.lines else item.lines.takeLast(TERM_LINES)
                SelectableOutput {
                    Column(Modifier.fillMaxWidth().then(if (!open && canOpen) Modifier.fadeTop() else Modifier)) {
                        if (shown.isEmpty()) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                HText("", style = Type.monoSmall, color = HN.inkMuted, maxLines = 1)
                                TxCursor()
                            }
                        } else {
                            shown.forEachIndexed { i, line ->
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    HText(line, Modifier.weight(1f, fill = false), style = Type.monoSmall, color = lineColor(line), maxLines = 1)
                                    if (running && i == shown.lastIndex) TxCursor()
                                }
                            }
                        }
                    }
                }
            }
            if (!running && code != null) {
                val c = if (failed) HN.danger else HN.accent
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Icon(if (failed) Glyph.Cross else Glyph.Check, size = 12.dp, color = c)
                    Spacer(Modifier.width(6.dp))
                    HText(res.getString(Str.exit_code, code), style = Type.monoSmall, color = c)
                    if (canOpen) {
                        Spacer(Modifier.weight(1f))
                        HText(
                            if (open) res.getString(Str.collapse) else res.getQuantityString(Plural.lines, item.lines.size, item.lines.size),
                            style = Type.monoSmall,
                            color = HN.inkDim,
                        )
                    }
                }
            }
        }
        PreviewPills(item.ports, onPreview)
    }
}

// ─── The diff card ──────────────────────────────────────────────────────────

@Composable
fun DiffCard(item: Item.Diff, modifier: Modifier = Modifier, onOpen: ((String) -> Unit)? = null, onPreviewFile: ((String) -> Unit)? = null) {
    val res = wordsNow()
    val path = item.path
    var open by rememberSaveable(item.key) { mutableStateOf(false) }
    val long = item.lines.size > DIFF_LINES
    val shape = RoundedCornerShape(14.dp)
    val cardTap = txTap(null) { if (path != null) onOpen?.invoke(path) }
    val toggleTap = txTap(null) { open = !open }
    Column(modifier) {
        Column(
            Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(HN.bg950.copy(alpha = 0.78f))
                .border(1.dp, HN.ink.copy(alpha = 0.08f), shape)
                .then(if (path != null && onOpen != null) cardTap else Modifier)
                .padding(vertical = 12.dp),
        ) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                HText((item.verb ?: res.getString(Str.edit)).uppercase(), style = Type.label, color = HN.inkDim)
                Spacer(Modifier.width(10.dp))
                HText(item.file, Modifier.weight(1f), style = Type.monoSmall, color = HN.ink, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                Spacer(Modifier.width(10.dp))
                HText("+${item.added}", style = Type.monoSmall, color = HN.accent)
                Spacer(Modifier.width(6.dp))
                HText("−${item.removed}", style = Type.monoSmall, color = HN.danger)
            }
            Spacer(Modifier.height(10.dp))
            DiffLines(if (long && !open) item.lines.take(DIFF_LINES) else item.lines)
            if (long) {
                Spacer(Modifier.height(6.dp))
                Box(toggleTap.padding(horizontal = 14.dp, vertical = 4.dp)) {
                    val hidden = item.lines.size - DIFF_LINES
                    HText(
                        if (open) res.getString(Str.collapse) else res.getQuantityString(Plural.more_lines, hidden, hidden),
                        style = Type.monoSmall,
                        color = HN.accentDim,
                        maxLines = 1,
                    )
                }
            }
        }
        if (path != null && onPreviewFile != null && isWebPage(path)) {
            Spacer(Modifier.height(10.dp))
            Button(res.getString(Str.open_preview), onClick = { onPreviewFile(path) }, glyph = Glyph.Globe)
        }
    }
}

@Composable
internal fun DiffLines(lines: List<DiffLine>, side: Dp = 14.dp, wrap: Int = 1) {
    val res = wordsNow()
    Column {
        for (line in lines) {
            when (line.kind) {
                '~' -> HText("⋯", Modifier.padding(horizontal = side, vertical = 2.dp), style = Type.monoSmall, color = HN.inkGhost)
                '…' -> {
                    val n = line.text.trim().toIntOrNull() ?: 0
                    HText(
                        res.getQuantityString(Plural.more_lines, n, n),
                        Modifier.padding(horizontal = side, vertical = 4.dp),
                        style = Type.monoSmall,
                        color = HN.inkDim,
                    )
                }
                else -> {
                    val (fill, mark, color) = when (line.kind) {
                        '+' -> Triple(HN.accent.copy(alpha = 0.07f), "+", HN.accentBright)
                        '-' -> Triple(HN.danger.copy(alpha = 0.07f), "−", HN.danger.copy(alpha = 0.9f))
                        else -> Triple(Color.Transparent, " ", HN.inkDim)
                    }
                    Row(Modifier.fillMaxWidth().background(fill).padding(horizontal = side, vertical = 1.dp)) {
                        HText(mark, style = Type.monoSmall, color = color)
                        Spacer(Modifier.width(8.dp))
                        HText(line.text, style = Type.monoSmall, color = color, maxLines = wrap.coerceAtLeast(1))
                    }
                }
            }
        }
    }
}

fun isWebPage(path: String): Boolean {
    val p = path.lowercase()
    return p.endsWith(".html") || p.endsWith(".htm")
}

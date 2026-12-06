package com.prudnikweb.hypernova.ui.chat

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import com.prudnikweb.hypernova.ui.console.ConsoleLook
import com.prudnikweb.hypernova.ui.console.body
import com.prudnikweb.hypernova.ui.console.strong
import com.prudnikweb.hypernova.ui.components.Liveliness
import com.prudnikweb.hypernova.data.HoldUp
import com.prudnikweb.hypernova.ui.components.Button
import com.prudnikweb.hypernova.ui.components.ButtonKind
import com.prudnikweb.hypernova.data.ShortcutPrintout
import com.prudnikweb.hypernova.data.PatchLine
import com.prudnikweb.hypernova.ui.components.ShadowMark
import com.prudnikweb.hypernova.ui.components.Mark
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.ui.components.Emblem
import com.prudnikweb.hypernova.data.Post
import com.prudnikweb.hypernova.ui.fx.LocalScene
import com.prudnikweb.hypernova.ui.theme.LocalMovement
import com.prudnikweb.hypernova.ui.theme.Easing
import com.prudnikweb.hypernova.ui.components.Orb
import com.prudnikweb.hypernova.data.Plural
import com.prudnikweb.hypernova.ui.platform.SelectableOutput
import com.prudnikweb.hypernova.ui.components.Imprint
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.data.Strings
import com.prudnikweb.hypernova.ui.components.PonderText
import com.prudnikweb.hypernova.data.Mood
import com.prudnikweb.hypernova.ui.theme.consoleCodeLook
import com.prudnikweb.hypernova.ui.components.kitLook
import com.prudnikweb.hypernova.ui.platform.pluralStringResource
import com.prudnikweb.hypernova.ui.platform.stringResource
import com.prudnikweb.hypernova.ui.platform.wordsNow
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Whether a long press on a message's text selects it. The host provides false where a long press opens the message's
 * menu instead; unless provided it's true. Read by [MiniTty] for its command and output.
 */
val LocalCopyableText: ProvidableCompositionLocal<Boolean> = staticCompositionLocalOf { true }

// ---- Shared bits (private) ----

/** How many lines a printed output shows while folded. */
private const val TR_OUTPUT_FOLD = 5

/** How many printed lines a terminal card shows while folded. */
private const val TR_TERMINAL_FOLD = 7

/** How many lines of a command a terminal card shows while folded. */
private const val TR_COMMAND_FOLD = 4

/** How many lines of a change show while folded. */
private const val TR_DIFF_FOLD = 8

/** The test tag of the running block cursor. */
private const val TR_CURSOR_TAG = "chat-cursor"

/** The code face, small: printed output, a diff's lines. */
private fun ConsoleLook.trSmallCode(): TextStyle =
    consoleCodeLook(this).body.copy(fontSize = (11 * textScale).sp, lineHeight = (15 * textScale).sp)

/** The code face at the body size: a command, a file's name. */
private fun ConsoleLook.trCode(): TextStyle = consoleCodeLook(this).body

/** A tone's colour: plain words quiet, a warning `ask`, an error `stop`. */
private fun trToneColour(tone: Mood, look: ConsoleLook): Color = when (tone) {
    Mood.Plain -> look.muted
    Mood.Alert -> look.ask
    Mood.Broke -> look.stop
}

/** A turn's or a command's running time: one decimal of seconds under a minute, else minutes and seconds. */
private fun trElapsed(res: Strings, ms: Long): String {
    val safe = ms.coerceAtLeast(0)
    return if (safe < 60_000) res.getString(Str.passed_secs, safe / 1000.0)
    else res.getString(Str.passed_min_secs, safe / 60_000, (safe / 1000) % 60)
}

/** A whole-second time: seconds under a minute, else minutes and seconds. */
private fun trWholeTime(res: Strings, ms: Long): String {
    val s = ms.coerceAtLeast(0) / 1000
    return if (s < 60) res.getString(Str.watch_secs, s) else res.getString(Str.passed_min_secs, s / 60, s % 60)
}

/** [text]'s lines, a single trailing line break not counting as a line. */
private fun trLinesOf(text: String): List<String> {
    val body = when {
        text.endsWith("\r\n") -> text.dropLast(2)
        text.endsWith("\n") -> text.dropLast(1)
        else -> text
    }
    return body.split('\n')
}

/** [text] with each `name` between backticks drawn without them in [bright]; an unclosed backtick stays as it is. */
private fun trBackticks(text: String, bright: Color): AnnotatedString = buildAnnotatedString {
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

/** A printed line's colour, from what it says. */
private fun trTerminalLineColour(line: String, look: ConsoleLook): Color = when {
    line.contains("error", ignoreCase = true) || line.contains("FAILED") || line.startsWith("e: ") -> look.stop
    line.startsWith("w: ") || line.contains("warning", ignoreCase = true) -> look.ask
    line.contains("SUCCESS") || line.startsWith("✓") -> look.live
    else -> look.muted
}

/** The height of one line of [style], so a mark can sit level with a first line. */
@Composable
private fun trLineHeight(style: TextStyle): Dp = with(LocalDensity.current) { style.lineHeight.toDp() }

/** Fades the top of what it draws out, so a tail reads as continuing above. */
private fun Modifier.trFadeTop(on: Boolean): Modifier = if (!on) this else this
    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
    .drawWithContent {
        drawContent()
        val fade = 18.dp.toPx().coerceAtMost(size.height / 2f)
        drawRect(
            Brush.verticalGradient(listOf(Color.Black, Color.Transparent), startY = 0f, endY = fade),
            size = Size(size.width, fade), blendMode = BlendMode.DstOut,
        )
    }

/** The height change of a fold, as the app moves (still under Reduce Motion). */
@Composable
private fun Modifier.trFoldMotion(): Modifier =
    if (LocalMovement.current.subdued) this.animateContentSize(snap())
    else this.animateContentSize(tween(Easing.UNVEIL, easing = Easing.Swift))

/** The time now, refreshed every [everyMs] while [live]. */
@Composable
private fun trNow(live: Boolean, everyMs: Long): Long {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    if (live) {
        LaunchedEffect(everyMs) {
            while (true) {
                now = System.currentTimeMillis()
                delay(everyMs)
            }
        }
    }
    return now
}

/** A terminal's block cursor in `live`, blinking with the app's clock (read only while drawing), steady under Reduce Motion. */
@Composable
private fun TrBlockCursor(look: ConsoleLook, modifier: Modifier = Modifier) {
    val clock = LocalScene.current
    val still = LocalMovement.current.subdued
    Box(
        modifier
            .testTag(TR_CURSOR_TAG)
            .size(6.dp, 12.dp)
            .drawBehind { if (still || clock.flicker(1.0f)) drawRect(look.live) },
    )
}

/** A tap target with no ripple. */
@Composable
private fun Modifier.trTap(label: String?, onClick: () -> Unit): Modifier = this.clickable(
    interactionSource = remember { MutableInteractionSource() },
    indication = null,
    onClickLabel = label,
    role = Role.Button,
    onClick = onClick,
)

// ---- Printed output ----

/**
 * What a command printed, line by line: each [ShortcutPrintout] as a [ShortcutOutputRow] keyed by its key, with a little room
 * above each, the full width. With [tail] the lines are a stream's last lines and fold to their ends.
 */
@Composable
internal fun Emitted(output: List<ShortcutPrintout>, tail: Boolean) {
    Column(Modifier.fillMaxWidth()) {
        output.forEach { line ->
            key(line.rowId) {
                ShortcutOutputRow(line.rowId, line.content, line.mood, Modifier.padding(top = 2.dp), tail = tail)
            }
        }
    }
}

/**
 * One piece of what a command printed, under its command: a quiet `└`, then [text] in the code face, small, in [tone]'s
 * colour. Names between backticks are drawn brighter without them (not with [tail]). A long text folds to its first five
 * lines (its last five with [tail], fading at the top) and the whole row unfolds and folds it; the open state is kept per
 * [key] across a configuration change.
 */
@Composable
fun ShortcutOutputRow(key: String, text: String, tone: Mood, modifier: Modifier = Modifier, tail: Boolean = false) {
    val look = kitLook()
    val colour = trToneColour(tone, look)
    val bright = if (tone == Mood.Plain) look.ink else colour
    val all = remember(text) { trLinesOf(text) }
    var open by rememberSaveable(key) { mutableStateOf(false) }
    var visual by remember(text) { mutableIntStateOf(0) }
    val moreLines = all.size > TR_OUTPUT_FOLD
    val shown = when {
        open || !moreLines -> all
        tail -> all.takeLast(TR_OUTPUT_FOLD)
        else -> all.take(TR_OUTPUT_FOLD)
    }.joinToString("\n")
    val words = if (tail) AnnotatedString(shown) else trBackticks(shown, bright)
    val foldable = moreLines || visual > TR_OUTPUT_FOLD
    val folded = foldable && !open
    val laid = remember { arrayOfNulls<TextLayoutResult>(1) }
    val style = look.trSmallCode()
    val showAll = stringResource(Str.display_all)
    val collapse = stringResource(Str.shrink)
    val toggle = if (foldable) Modifier.trTap(if (open) collapse else showAll) { open = !open }
    else Modifier.semantics(mergeDescendants = true) {}

    Row(modifier.fillMaxWidth().trFoldMotion().then(toggle)) {
        BasicText("└", Modifier.clearAndSetSemantics {}.padding(end = 6.dp), style = style.copy(color = look.dim))
        Column(Modifier.weight(1f)) {
            BasicText(
                words,
                Modifier
                    .fillMaxWidth()
                    .trFadeTop(tail && folded)
                    .clipToBounds()
                    .layout { measurable, constraints ->
                        val placeable = measurable.measure(constraints.copy(maxHeight = Constraints.Infinity))
                        val result = laid[0]
                        val height = if (!open && result != null && result.lineCount > TR_OUTPUT_FOLD) {
                            if (tail) placeable.height - result.getLineTop(result.lineCount - TR_OUTPUT_FOLD).roundToInt()
                            else result.getLineBottom(TR_OUTPUT_FOLD - 1).roundToInt()
                        } else placeable.height
                        layout(placeable.width, height) { placeable.place(0, if (tail) height - placeable.height else 0) }
                    },
                style = style.copy(color = colour),
                softWrap = true,
                onTextLayout = { result ->
                    laid[0] = result
                    if (visual != result.lineCount) visual = result.lineCount
                },
            )
            if (foldable) {
                BasicText(
                    if (open) collapse else showAll,
                    Modifier.clearAndSetSemantics {}.padding(top = 2.dp),
                    style = style.copy(color = look.dim),
                )
            }
        }
    }
}

// ---- Preview buttons ----

/**
 * Buttons that open a development server's preview: nothing for no [ports]; otherwise, after a gap, one kit button per
 * port (a globe and "Open preview on :port") calling [onPreview] with it, in a row that wraps.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PreviewCapsules(ports: List<Int>, onPreview: (Int) -> Unit) {
    if (ports.isEmpty()) return
    Column(Modifier.fillMaxWidth()) {
        Spacer(Modifier.height(8.dp))
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ports.forEach { port ->
                key(port) {
                    Button(
                        text = stringResource(Str.view_peek_port, port),
                        onClick = { onPreview(port) },
                        kind = ButtonKind.Outline,
                        glyph = Mark.World,
                    )
                }
            }
        }
    }
}

// ---- Thinking ----

/**
 * The agent thinking, as a quiet line: a small chevron, then "Thinking" while it goes on, how long it took once done, or
 * how much it thought, through [PonderText] (breathing while live). The words wrap.
 */
@Composable
fun PonderRow(item: Post.Musing, modifier: Modifier = Modifier) {
    val look = kitLook()
    val res = wordsNow()
    val words = when {
        item.stillGoing -> res.getString(Str.musing)
        item.spentMs != null -> res.getString(Str.mused_for, trWholeTime(res, item.spentMs))
        item.letterCount > 0 -> res.getString(Str.mused_chars, String.format(Locale.ROOT, "%,d", item.letterCount))
        else -> res.getString(Str.musing)
    }
    val style = look.body
    Row(modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.Top) {
        Box(Modifier.height(trLineHeight(style)), contentAlignment = Alignment.Center) {
            Emblem(Mark.Caret, size = 10.dp, color = look.dim)
        }
        Spacer(Modifier.width(8.dp))
        PonderText(words, live = item.stillGoing, modifier = Modifier.weight(1f), style = style, maxLines = Int.MAX_VALUE)
    }
}

// ---- The end of a turn ----

/**
 * How a turn ended: a tick and "Done" in `live` or a cross and the failure in `stop`, then its quiet figures (turns, time,
 * cost from half a cent) beside it or on the next line, and a failed turn's error under it. A screen reader hears the line
 * as one sentence and the error on its own.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun OutcomeRow(item: Post.RoundEnd, modifier: Modifier = Modifier) {
    val look = kitLook()
    val res = wordsNow()
    val colour = if (item.success) look.live else look.stop
    val head = res.getString(if (item.success) Str.outcome_complete else Str.outcome_broke)
    val turns = item.rounds?.let { res.getQuantityString(Plural.rounds, it, it) }
    val time = item.tookMs?.let { trElapsed(res, it) }
    val cost = item.dollars?.takeIf { it >= 0.005 }?.let { res.getString(Str.spend, it) }
    val heard = listOfNotNull(
        turns,
        time?.let { res.getString(Str.outcome_took, it) },
        cost?.let { res.getString(Str.outcome_spend, it) },
    )
    val sentence = if (heard.isEmpty()) head else res.getString(Str.outcome_spoken, head, heard.joinToString(", "))
    Column(modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        FlowRow(
            Modifier.fillMaxWidth().semantics(mergeDescendants = true) { contentDescription = sentence },
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Emblem(
                    if (item.success) Mark.Tick else Mark.Close,
                    size = 12.dp,
                    color = if (item.success) look.live.copy(alpha = look.live.alpha * 0.67f) else look.stop,
                )
                Spacer(Modifier.width(6.dp))
                BasicText(head, style = look.strong.copy(color = colour), softWrap = true)
            }
            if (turns != null) Imprint(null, turns, color = look.dim)
            if (time != null) Imprint(Mark.Hourglass, time, color = look.dim)
            if (cost != null) Imprint(Mark.Memo, cost, color = look.dim)
        }
        val error = item.trouble
        if (!item.success && !error.isNullOrBlank()) {
            Spacer(Modifier.height(4.dp))
            BasicText(error, Modifier.fillMaxWidth(), style = look.body.copy(color = look.stop), softWrap = true)
        }
    }
}

// ---- Notices ----

/**
 * A notice in the chat. A blocker (the session can't go on) is an eclipse mark and its words, quiet when it only waits
 * (a usage or model limit) and in `ask` otherwise, with what follows " · " after a gap in the code face. Any other notice is
 * a square box washed faintly in its tone, with a short bar in the tone and the words after it.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AlertRow(item: Post.Alert, modifier: Modifier = Modifier) {
    val look = kitLook()
    val style = look.body
    val blocker = item.holdup
    if (blocker != null) {
        val colour = if (blocker == HoldUp.CAP || blocker == HoldUp.LLM) look.muted else look.ask
        val cut = item.content.indexOf(" · ")
        val head = if (cut >= 0) item.content.substring(0, cut).trim() else item.content
        val rest = if (cut >= 0) item.content.substring(cut + 3).trim() else ""
        Row(
            modifier.fillMaxWidth().padding(vertical = 6.dp).semantics(mergeDescendants = true) {},
            verticalAlignment = Alignment.Top,
        ) {
            Box(Modifier.height(trLineHeight(style)), contentAlignment = Alignment.Center) { ShadowMark(colour) }
            Spacer(Modifier.width(8.dp))
            FlowRow(
                Modifier.weight(1f),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                BasicText(head, Modifier.alignByBaseline(), style = style.copy(color = colour), softWrap = true)
                if (rest.isNotEmpty()) {
                    BasicText(rest, Modifier.alignByBaseline(), style = look.trSmallCode().copy(color = look.dim), softWrap = true)
                }
            }
        }
        return
    }
    val haltedBy = item.haltedBy
    if (haltedBy != null) {
        TrStoppedLine(trStoppedWords(haltedBy, item.content), look, modifier)
        return
    }
    val colour = trToneColour(item.mood, look)
    Row(
        modifier
            .fillMaxWidth()
            .background(colour.copy(alpha = colour.alpha * 0.07f))
            .border(1.dp, colour.copy(alpha = colour.alpha * 0.25f))
            .padding(horizontal = 12.dp, vertical = 10.dp)
            .semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.Top,
    ) {
        Box(Modifier.height(trLineHeight(style)), contentAlignment = Alignment.Center) {
            Box(Modifier.size(width = 3.dp, height = 12.dp).background(colour))
        }
        Spacer(Modifier.width(10.dp))
        BasicText(item.content, Modifier.weight(1f), style = style.copy(color = colour), softWrap = true)
    }
}

/** A stopped turn's words by the server's word for who stopped it; a word this app doesn't know keeps the notice's own [content]. */
@Composable
private fun trStoppedWords(haltedBy: String, content: String): String = when (haltedBy) {
    "person" -> stringResource(Str.turn_stopped_by_you)
    "other_chat" -> stringResource(Str.turn_stopped_by_session)
    "claude_code" -> stringResource(Str.turn_stopped_by_claude)
    "unclear" -> stringResource(Str.turn_stopped)
    else -> content
}

/**
 * A stopped turn's line: one quiet line, no box. A small filled square (the stop mark) in `dim`, in the same 12dp slot and on
 * the first line as the blocker's mark, then [words] in the body style in `dim`, wrapping. One node, heard as its words.
 */
@Composable
private fun TrStoppedLine(words: String, look: ConsoleLook, modifier: Modifier) {
    val style = look.body
    Row(
        modifier.fillMaxWidth().padding(vertical = 6.dp).semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.Top,
    ) {
        Box(Modifier.height(trLineHeight(style)), contentAlignment = Alignment.Center) {
            Box(Modifier.size(12.dp), contentAlignment = Alignment.Center) {
                Box(Modifier.size(8.dp).background(look.dim))
            }
        }
        Spacer(Modifier.width(8.dp))
        BasicText(words, Modifier.weight(1f), style = style.copy(color = look.dim), softWrap = true)
    }
}

// ---- A command's terminal card ----

/**
 * A command the agent ran, drawn as a small terminal: its state and time, `$ command`, what it printed (its last seven
 * lines while folded, a blinking cursor while it runs) and how it ended. A long one folds and a tap on the card unfolds it,
 * kept per [Post.Shell.rowId]. Its preview buttons, calling [onPreview], sit under it.
 */
@Composable
fun MiniTty(item: Post.Shell, modifier: Modifier = Modifier, onPreview: (Int) -> Unit = {}) {
    val look = kitLook()
    val res = wordsNow()
    val running = item.inFlight
    val stopped = item.halted || (!running && item.exitStatus == null)
    val failed = !running && item.exitStatus != null && item.exitStatus != 0
    var open by rememberSaveable(item.rowId) { mutableStateOf(false) }
    val commandLines = remember(item.invocation) { item.invocation.split('\n') }
    val longOutput = item.textRows.size > TR_TERMINAL_FOLD
    val longCommand = commandLines.size > TR_COMMAND_FOLD
    val foldable = longOutput || longCommand
    val outline by animateColorAsState(
        when {
            running -> look.live.copy(alpha = look.live.alpha * 0.4f)
            failed -> look.stop.copy(alpha = look.stop.alpha * 0.4f)
            else -> look.line
        },
        tween(Easing.PART, easing = Easing.Swift),
        label = "terminal outline",
    )
    val counting = running && item.launchTime != null
    val now = trNow(counting, 250)
    val ms = if (counting) (now - item.launchTime).coerceAtLeast(0) else item.tookMs
    val time = trElapsed(res, ms)
    val showAll = stringResource(Str.display_all)
    val collapse = stringResource(Str.shrink)
    val tap = if (foldable) Modifier.trTap(if (open) collapse else showAll) { open = !open } else Modifier
    val wash = if (running) {
        Modifier.background(Brush.verticalGradient(listOf(look.live.copy(alpha = look.live.alpha * 0.07f), Color.Transparent)))
    } else Modifier
    val code = look.trCode()
    val small = look.trSmallCode()

    Column(modifier.fillMaxWidth()) {
        Column(
            Modifier
                .fillMaxWidth()
                .then(if (!running) Modifier.trFoldMotion() else Modifier)
                .background(look.ground.copy(alpha = 0.94f))
                .then(wash)
                .border(1.dp, outline)
                .then(tap)
                .padding(horizontal = 12.dp, vertical = 10.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Orb(if (running) Liveliness.Busy else Liveliness.Idle)
                Spacer(Modifier.width(8.dp))
                BasicText(
                    stringResource(Str.shell_tool),
                    Modifier.weight(1f),
                    style = look.strong.copy(color = if (running) look.live else look.muted),
                    softWrap = true,
                )
                Spacer(Modifier.width(8.dp))
                if (stopped) {
                    BasicText(stringResource(Str.action_halted), style = look.body.copy(color = look.dim))
                } else {
                    val heard = res.getString(if (running) Str.live_for else Str.took_span, time)
                    Imprint(Mark.Hourglass, time, Modifier.clearAndSetSemantics { contentDescription = heard }, color = look.dim)
                }
            }
            Spacer(Modifier.height(8.dp))
            val body: @Composable () -> Unit = {
                Column(Modifier.fillMaxWidth()) {
                    val command = if (longCommand && !open) commandLines.take(TR_COMMAND_FOLD) else commandLines
                    BasicText(
                        buildAnnotatedString {
                            withStyle(SpanStyle(color = look.live)) { append("$ ") }
                            append(command.joinToString("\n"))
                        },
                        Modifier.fillMaxWidth(),
                        style = code.copy(color = look.ink),
                        softWrap = true,
                    )
                    if (item.textRows.isNotEmpty() || running) {
                        val shown = if (longOutput && !open) item.textRows.takeLast(TR_TERMINAL_FOLD) else item.textRows
                        Column(
                            Modifier.fillMaxWidth().padding(top = 6.dp).trFadeTop(longOutput && !open),
                            verticalArrangement = Arrangement.spacedBy(1.dp),
                        ) {
                            shown.forEachIndexed { i, line ->
                                val lineStyle = small.copy(color = trTerminalLineColour(line, look))
                                if (running && i == shown.lastIndex) {
                                    Row(verticalAlignment = Alignment.Bottom) {
                                        BasicText(line, Modifier.weight(1f, fill = false), style = lineStyle, softWrap = true)
                                        Spacer(Modifier.width(3.dp))
                                        TrBlockCursor(look, Modifier.padding(bottom = 2.dp))
                                    }
                                } else {
                                    BasicText(line, Modifier.fillMaxWidth(), style = lineStyle, softWrap = true)
                                }
                            }
                            if (shown.isEmpty() && running) TrBlockCursor(look)
                        }
                    }
                }
            }
            if (LocalCopyableText.current) SelectableOutput(body) else body()
            val exit = item.exitStatus
            if (!running && exit != null) {
                Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    val ok = exit == 0
                    val tone = if (ok) look.live else look.stop
                    Emblem(if (ok) Mark.Tick else Mark.Close, size = 12.dp, color = tone)
                    Spacer(Modifier.width(6.dp))
                    BasicText(res.getString(Str.quit_status, exit), Modifier.weight(1f), style = look.body.copy(color = tone))
                    if (longOutput) {
                        Spacer(Modifier.width(8.dp))
                        BasicText(
                            if (open) collapse else pluralStringResource(Plural.notes, item.textRows.size, item.textRows.size),
                            style = look.body.copy(color = look.dim),
                        )
                    }
                }
            }
        }
        PreviewCapsules(item.servesOn, onPreview)
    }
}

// ---- A file's change ----

/**
 * A change to a file: its verb, its name (wrapping) and the counts added and removed, then its lines through [PatchLines],
 * folded to the first eight with a line that unfolds and folds them (kept per [Post.Patch.rowId]). A tap elsewhere on the card
 * calls [onOpen] with the path when both are given. A web page gets a button under the card calling [onPreviewFile].
 */
@Composable
fun PatchCard(
    item: Post.Patch,
    modifier: Modifier = Modifier,
    onOpen: ((String) -> Unit)? = null,
    onPreviewFile: ((String) -> Unit)? = null,
) {
    val look = kitLook()
    val code = look.trCode()
    var open by rememberSaveable(item.rowId) { mutableStateOf(false) }
    val more = item.textRows.size > TR_DIFF_FOLD
    val shown = if (open || !more) item.textRows else item.textRows.take(TR_DIFF_FOLD)
    val path = item.location
    val tap = if (path != null && onOpen != null) Modifier.trTap(null) { onOpen(path) } else Modifier
    Column(modifier.fillMaxWidth()) {
        Column(
            Modifier
                .fillMaxWidth()
                .trFoldMotion()
                .background(look.ground)
                .border(1.dp, look.line)
                .then(tap),
        ) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.Top) {
                BasicText(item.action ?: stringResource(Str.amend), style = look.body.copy(color = look.dim))
                Spacer(Modifier.width(8.dp))
                BasicText(item.document, Modifier.weight(1f), style = code.copy(color = look.ink), softWrap = true)
                Spacer(Modifier.width(8.dp))
                BasicText("+${item.linesIn}", style = code.copy(color = look.live))
                Spacer(Modifier.width(6.dp))
                BasicText("−${item.linesOut}", style = code.copy(color = look.stop))
            }
            if (shown.isNotEmpty()) PatchLines(shown, side = 12.dp)
            if (more) {
                val hidden = item.textRows.size - TR_DIFF_FOLD
                val words = if (open) stringResource(Str.shrink) else pluralStringResource(Plural.extra_notes, hidden, hidden)
                Box(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .trTap(null) { open = !open }
                        .padding(horizontal = 12.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    BasicText(words, style = look.body.copy(color = Hue.highlightDim))
                }
            } else {
                Spacer(Modifier.height(8.dp))
            }
        }
        if (path != null && onPreviewFile != null && looksLikeWeb(path)) {
            Spacer(Modifier.height(8.dp))
            Button(
                text = stringResource(Str.view_peek),
                onClick = { onPreviewFile(path) },
                kind = ButtonKind.Outline,
                glyph = Mark.World,
            )
        }
    }
}

/**
 * A change's lines in a column, each padded [side] at its start and end: added on a faint wash of `live`, removed on a
 * faint wash of `stop`, a gap as `⋯`, "N more lines", and unchanged lines quiet. The marks share one width so the texts
 * line up, and every line wraps whole; [wrap] is kept for callers and changes nothing.
 */
@Composable
internal fun PatchLines(lines: List<PatchLine>, side: Dp = 14.dp, wrap: Int = 1) {
    val look = kitLook()
    val small = look.trSmallCode()
    val markWidth = (12 * look.textScale).dp
    Column(Modifier.fillMaxWidth()) {
        lines.forEach { line ->
            when (line.category) {
                '+' -> TrDiffRow("+", line.content, Hue.highlightBright, look.live.copy(alpha = look.live.alpha * 0.08f), side, markWidth, small)
                '-' -> TrDiffRow("−", line.content, look.stop, look.stop.copy(alpha = look.stop.alpha * 0.08f), side, markWidth, small)
                '~' -> BasicText(
                    "⋯",
                    Modifier.fillMaxWidth().padding(horizontal = side, vertical = 1.dp),
                    style = small.copy(color = look.dim),
                )
                '…' -> {
                    val n = line.content.trim().toIntOrNull() ?: 0
                    BasicText(
                        pluralStringResource(Plural.extra_notes, n, n),
                        Modifier.fillMaxWidth().padding(horizontal = side, vertical = 1.dp),
                        style = small.copy(color = look.dim),
                        softWrap = true,
                    )
                }
                else -> TrDiffRow(" ", line.content, look.dim, null, side, markWidth, small)
            }
        }
    }
}

/** One line of a change: its mark in a fixed width, then its text, both in [colour], on [wash] the full width. */
@Composable
private fun TrDiffRow(mark: String, text: String, colour: Color, wash: Color?, side: Dp, markWidth: Dp, style: TextStyle) {
    Row(
        Modifier
            .fillMaxWidth()
            .then(if (wash != null) Modifier.background(wash) else Modifier)
            .padding(horizontal = side, vertical = 1.dp),
    ) {
        BasicText(mark, Modifier.width(markWidth), style = style.copy(color = colour))
        BasicText(text, Modifier.weight(1f), style = style.copy(color = colour), softWrap = true)
    }
}

/** Whether [path] is a web page: it ends in `.html` or `.htm`, in any letter case. */
fun looksLikeWeb(path: String): Boolean {
    val lower = path.lowercase(Locale.ROOT)
    return lower.endsWith(".html") || lower.endsWith(".htm")
}

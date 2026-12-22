package com.prudnikweb.hypernova.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.AlignmentLine
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.layout.IntrinsicMeasurable
import androidx.compose.ui.layout.IntrinsicMeasureScope
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasurePolicy
import androidx.compose.ui.layout.MeasureResult
import com.prudnikweb.hypernova.ui.console.ConsoleButton
import com.prudnikweb.hypernova.ui.console.button
import com.prudnikweb.hypernova.ui.console.ConsoleAnswers
import com.prudnikweb.hypernova.ui.console.ConsoleCard
import com.prudnikweb.hypernova.ui.console.ConsoleHeading
import com.prudnikweb.hypernova.ui.console.ConsoleLine
import com.prudnikweb.hypernova.ui.console.ConsoleLook
import com.prudnikweb.hypernova.ui.console.ConsolePair
import com.prudnikweb.hypernova.ui.console.ConsolePairs
import com.prudnikweb.hypernova.ui.console.ConsoleTitleLine
import com.prudnikweb.hypernova.ui.console.body
import com.prudnikweb.hypernova.ui.console.strong
import com.prudnikweb.hypernova.ui.console.tag
import com.prudnikweb.hypernova.ui.console.title
import com.prudnikweb.hypernova.data.Ruling
import com.prudnikweb.hypernova.data.HoldUp
import android.os.Build
import com.prudnikweb.hypernova.ui.components.ShadowMark
import com.prudnikweb.hypernova.data.Finished
import com.prudnikweb.hypernova.ui.components.Mark
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.ui.theme.Prose
import android.view.HapticFeedbackConstants
import com.prudnikweb.hypernova.data.Isolation
import com.prudnikweb.hypernova.ui.session.isolatedMarkWords
import com.prudnikweb.hypernova.ui.session.isolatedTag
import com.prudnikweb.hypernova.ui.session.pendingNameNote
import com.prudnikweb.hypernova.ui.session.pendingNameSaid
import com.prudnikweb.hypernova.ui.components.Emblem
import com.prudnikweb.hypernova.ui.LocalLifeScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import com.prudnikweb.hypernova.data.ChatStage
import com.prudnikweb.hypernova.R
import android.content.res.Resources
import com.prudnikweb.hypernova.data.Chat
import com.prudnikweb.hypernova.data.ChatState
import com.prudnikweb.hypernova.ui.components.ConditionChip
import com.prudnikweb.hypernova.data.TextHit
import com.prudnikweb.hypernova.ui.theme.atlasConsoleLook
import com.prudnikweb.hypernova.ui.theme.consoleCodeLook
import com.prudnikweb.hypernova.ui.components.modeMark
import androidx.compose.ui.res.pluralStringResource
import com.prudnikweb.hypernova.ui.platform.rememberHaptics
import com.prudnikweb.hypernova.ui.fx.rememberGarbled
import com.prudnikweb.hypernova.ui.components.chatSaid
import androidx.compose.ui.res.stringResource

// ─── The completed card's stamp ─────────────────────────────────────────────

/** A completed card's drawn stamp ("just now", "5m ago", "yesterday" …). */
private fun finishedStamp(res: Resources, f: Finished): String = when (f) {
    Finished.Now -> res.getString(R.string.done_ago_now)
    is Finished.Minutes -> res.getString(R.string.done_ago_minutes, f.n)
    is Finished.Hours -> res.getString(R.string.done_ago_hours, f.n)
    Finished.Yesterday -> res.getString(R.string.done_ago_yesterday)
    is Finished.Days -> res.getString(R.string.done_ago_days, f.n)
}

/** The same for a screen reader: "Finished 5 minutes ago." */
private fun finishedSaid(res: Resources, f: Finished): String {
    val time = when (f) {
        Finished.Now -> res.getString(R.string.facts_since_now)
        is Finished.Minutes -> res.getQuantityString(R.plurals.facts_since_minutes, f.n, f.n)
        is Finished.Hours -> res.getQuantityString(R.plurals.facts_since_hours, f.n, f.n)
        Finished.Yesterday -> res.getString(R.string.done_ago_yesterday)
        is Finished.Days -> res.getQuantityString(R.plurals.facts_since_days, f.n, f.n)
    }
    return res.getString(R.string.meta_finished_said, time)
}

// ─── The state ──────────────────────────────────────────────────────────────

private class CardState(val tag: String, val tone: Color, val filled: Boolean, val said: String)

private fun blockCalm(b: HoldUp): Boolean = when (b.cause) {
    HoldUp.CAP, HoldUp.LLM -> true
    HoldUp.SIGNED_OUT, HoldUp.PLAN_ABSENT, HoldUp.PAUSED_NOW, HoldUp.CREDIT_OUT -> false
    else -> b.pickUp?.let { it.scheduled || it.due } == true
}

private fun hasAnswers(block: HoldUp?, ask: CardAsk?): Boolean =
    block == null && (ask is CardAsk.Exact || ask is CardAsk.Partial || ask is CardAsk.Terminal)

private fun isWorking(s: Chat, block: HoldUp?): Boolean =
    s.condition != ChatState.YourTurn && s.occupied && block == null &&
        s.stage != ChatStage.Launching && s.stage != ChatStage.Broke && s.stage != ChatStage.Over

private fun cardState(res: Resources, L: ConsoleLook, s: Chat, block: HoldUp?, ask: CardAsk?, working: Boolean, elapsed: Elapsed?): CardState = when {
    block != null -> CardState(
        res.getString(R.string.console_tag_wait), if (blockCalm(block)) L.dim else L.ask, true,
        res.getString(
            when (block.cause) {
                HoldUp.SIGNED_OUT -> R.string.console_signed_out
                HoldUp.PLAN_ABSENT -> R.string.console_no_plan
                HoldUp.PAUSED_NOW -> R.string.console_on_hold
                HoldUp.CREDIT_OUT -> R.string.console_no_credit
                else -> R.string.console_paused
            },
        ),
    )
    s.stage == ChatStage.Launching -> CardState(res.getString(R.string.console_tag_run), L.live, false, res.getString(R.string.console_starting))
    s.stage == ChatStage.Broke -> CardState(res.getString(R.string.console_tag_err), L.stop, true, res.getString(R.string.console_error))
    s.stage == ChatStage.Over -> CardState(
        res.getString(R.string.console_tag_end), L.dim, false,
        res.getString(if (s.endedByRestart) R.string.console_restarted else R.string.console_ended),
    )
    s.condition == ChatState.YourTurn -> CardState(
        res.getString(R.string.console_tag_ask), L.ask, true,
        res.getString(if (hasAnswers(null, ask)) R.string.console_needs_allow else R.string.console_needs_answer),
    )
    working -> CardState(
        res.getString(R.string.console_tag_run), L.live, true,
        if (elapsed != null) res.getString(R.string.working_for_said, elapsedSaid(res, elapsed)) else res.getString(R.string.console_working),
    )
    else -> CardState(res.getString(R.string.console_tag_idle), L.idle, true, res.getString(R.string.console_finished))
}

// ─── The card ───────────────────────────────────────────────────────────────

/** A session's card on Home: its state and name, two lines of what it's doing, Deny and Allow when it asks, and its facts. */
@Composable
fun ChatCard(
    s: Chat, now: Long, scramble: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, block: HoldUp? = null, waiting: Int = 0, codex: Boolean = false,
    ask: CardAsk? = null, onAnswer: suspend (id: String, answer: Ruling) -> Boolean = { _, _ -> false },
    menu: (@Composable (onDismiss: () -> Unit) -> Unit)? = null,
    held: Int = 0,
    completed: Boolean = false,
    unread: Boolean = false,
    hit: TextHit? = null,
    server: String? = null,
    offline: Boolean = false,
    place: String? = server,
    defaultModel: String? = null,
    stateTag: Boolean = true,
    starter: String? = null,
    under: Boolean = false,
    foldMark: (@Composable () -> Unit)? = null,
) {
    val L = atlasConsoleLook()
    val res = LocalContext.current.resources
    var menuOpen by rememberSaveable(s.ref) { mutableStateOf(false) }
    val haptics = rememberHaptics()
    // Change 15: whether a pointer is down on the fold mark, so the card's own tap and long press leave it alone. Only
    // used when the mark is given; without it the card is built exactly as before.
    val markPress = remember { MarkPress() }

    // The card's clock: moves on by itself while working with a known turn start.
    val working = isWorking(s, block)
    val turn = s.turnStartedAt
    var clock by remember(now, turn, working) { mutableLongStateOf(now) }
    LaunchedEffect(now, turn, working) {
        if (working && turn > 0L) {
            while (true) {
                val wait = Elapsed.nextTick(turn, clock) + 50
                delay(wait)
                clock += wait
            }
        }
    }
    val elapsed = if (working) Elapsed.of(turn, clock) else null
    val state = cardState(res, L, s, block, ask, working, elapsed)

    val where = place?.let { if (offline) res.getString(R.string.servers_tag_offline, it) else it }
    // Change 13: a card the list shows right under its starter says whose it is in its first line's words; one that
    // stands by itself draws the from line instead (heard there, so not twice).
    val startedBy = if (starter != null && under) startedBySaid(starter) else null
    val spokenTitle = listOfNotNull(
        state.said,
        s.name,
        startedBy,
        if (where != null) res.getString(R.string.console_where_said, s.workspace, where) else s.workspace,
        if (unread) res.getString(R.string.unread_said) else null,
    ).joinToString(". ")

    val answers = hasAnswers(block, ask)

    ConsoleCard(
        L,
        modifier.fillMaxWidth(),
        edge = if (s.condition == ChatState.YourTurn) L.ask else null,
        onClick = if (foldMark == null) onClick else {
            { if (!markPress.down) onClick() }
        },
        onClickLabel = res.getString(R.string.view_chat),
        onLongClick = if (menu != null) {
            { if (foldMark == null || !markPress.down) { haptics.longPress(); menuOpen = true } }
        } else null,
        onLongClickLabel = res.getString(R.string.session_menu),
    ) {
        val firstLine = Modifier.clearAndSetSemantics {
            contentDescription = spokenTitle
            text = AnnotatedString(s.name)
        }
        val title = rememberGarbled(s.name, scramble)
        val point = if (unread) L.live else null
        if (stateTag) {
            ConsoleTitleLine(
                tag = state.tag,
                tone = state.tone,
                title = title,
                look = L,
                modifier = firstLine,
                filled = state.filled,
                place = null,
                end = where,
                point = point,
                maxLines = 1,
            )
        } else {
            UntaggedTitleLine(
                title, L, firstLine, end = where, point = point,
                tag = state.tag, tone = state.tone, filled = state.filled,
            )
        }
        if (starter != null && under && slotShowsWork(s, block, answers)) {
            // Change 16: right under its starter, a card at work leaves out the two lines and the 8 dp after them. Only
            // the 6 dp under the title stay, and they carry the line's words, so a screen reader hears what it did.
            val doing = workWords(WorkingLine.of(s))
            Spacer(Modifier.fillMaxWidth().height(6.dp).semantics { text = AnnotatedString(doing) })
        } else {
            Spacer(Modifier.height(6.dp))
            TwoLines(L, s, block, ask, answers, hit)
            if (answers && ask != null) {
                Spacer(Modifier.height(12.dp))
                Answers(L, ask, onAnswer, onClick)
            }
            Spacer(Modifier.height(8.dp))
        }
        if (starter != null && !under) {
            StartedFrom(starter, L)
            Spacer(Modifier.height(4.dp))
        }
        s.isolation?.let {
            IsolatedLine(L, it)
            Spacer(Modifier.height(4.dp))
        }
        s.pendingName?.let {
            PendingNameLine(L, it)
            Spacer(Modifier.height(4.dp))
        }
        if (foldMark == null) {
            LastLine(L, res, s, now, waiting, codex, ask, held, completed, defaultModel)
        } else {
            // Change 15: the list's agents mark at the end of the last line, centred on it at its own size; the
            // last line takes the rest of the width. The mark is its own target and its own item for a reader.
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                LastLine(L, res, s, now, waiting, codex, ask, held, completed, defaultModel, Modifier.weight(1f))
                Spacer(Modifier.width(8.dp))
                Box(
                    Modifier
                        .semantics(mergeDescendants = true) {}
                        .pointerInput(markPress) { guardMark(markPress) },
                    contentAlignment = Alignment.Center,
                ) { foldMark() }
            }
        }
    }
    if (menuOpen && menu != null) menu { menuOpen = false }
}

/** Change 15: whether a pointer is down on the fold mark right now. Plain (not state): nothing draws from it. */
private class MarkPress {
    var down = false
}

/**
 * Change 15: the fold mark's pointer guard. Runs after the mark's own handling (Main pass, children first) and before
 * the card's: it consumes every change on the mark, so the card's clickable neither presses, taps nor long-presses
 * for it (whether or not the mark consumes them itself). As a backstop it also notes that a pointer is down on the
 * mark ([MarkPress.down], cleared in the Final pass, after the card has had the event), and the card's tap and long
 * press do nothing while it is.
 */
private suspend fun PointerInputScope.guardMark(press: MarkPress) {
    awaitPointerEventScope {
        while (true) {
            val e = awaitPointerEvent(PointerEventPass.Main)
            if (e.changes.any { it.pressed }) press.down = true
            e.changes.forEach { it.consume() }
            val f = awaitPointerEvent(PointerEventPass.Final)
            if (f.changes.none { it.pressed }) press.down = false
        }
    }
}


/**
 * The first line without the state's tag (Change 2): [ConsoleTitleLine]'s layout with the tag's box and the 8 dp
 * after it taken out. The optional [point] (6 dp, then 6 dp) and the title (one line, "…") start at the line's
 * start; [end] keeps its natural width at the end edge, never more than half of what's left beside the point, and
 * wraps its words when longer. All share the first baseline.
 *
 * Change 3: the state's [ConsoleTag] is still measured, never placed, so it takes part in the first baseline and
 * in the line's height exactly as in [ConsoleTitleLine]; the line is as tall as the tagged one, with every part at
 * the same y. Only the horizontal room differs.
 */
@Composable
private fun UntaggedTitleLine(
    title: String, L: ConsoleLook, modifier: Modifier, end: String?, point: Color?,
    tag: String, tone: Color, filled: Boolean,
) {
    val titleStyle = L.title
    // Change 3: the tag's word is set as ConsoleTag sets it, and its box is measured but never composed, so no
    // pixels and no semantics node carry it (a composed BasicText keeps its word in the semantics tree even when
    // unplaced or under clearAndSetSemantics). Tone and filling only colour the box, so they don't change its size.
    val tagMeasurer = rememberTextMeasurer(cacheSize = 4)
    val tagStyle = L.tag.copy(color = if (filled) L.ground else tone, textAlign = TextAlign.Center)
    Layout(
        modifier = modifier.semantics(mergeDescendants = true) {},
        content = {
            if (point != null) Box(Modifier.size(6.dp).background(point))
            BasicText(
                text = AnnotatedString(title),
                style = titleStyle.copy(color = L.ink),
                softWrap = true,
                overflow = TextOverflow.Ellipsis,
                maxLines = 1,
            )
            if (end != null) {
                BasicText(text = AnnotatedString(end), style = L.body.copy(color = L.dim), softWrap = true)
            }
        },
    ) { measurables, constraints ->
        val gap = 8.dp.roundToPx()
        val pointSize = 6.dp.roundToPx()
        val pointGap = 6.dp.roundToPx()
        val bounded = constraints.hasBoundedWidth
        val maxW = if (bounded) constraints.maxWidth else Int.MAX_VALUE
        var i = 0
        val pointM = if (point != null) measurables[i++] else null
        val textM = measurables[i++]
        val endM = if (end != null) measurables[i] else null

        val tagBox = measureTagBox(tagMeasurer, tag, tagStyle, maxW)
        val pointP = pointM?.measure(Constraints.fixed(pointSize, pointSize))
        val lead = if (pointP != null) pointSize + pointGap else 0
        val left = if (bounded) (maxW - lead).coerceAtLeast(0) else Int.MAX_VALUE
        val endP = endM?.let { m ->
            val cap = if (bounded) ((left - gap) / 2).coerceAtLeast(0) else Int.MAX_VALUE
            m.measure(Constraints(maxWidth = minOf(m.maxIntrinsicWidth(Constraints.Infinity), cap)))
        }
        val endRoom = if (endP != null) gap + endP.width else 0
        val textMax = if (bounded) (left - endRoom).coerceAtLeast(0) else Int.MAX_VALUE
        val textP = textM.measure(Constraints(maxWidth = textMax))

        val w = if (bounded) constraints.maxWidth
        else maxOf(lead + textP.width + endRoom, constraints.minWidth)
        fun base(p: Placeable): Int = p[FirstBaseline].takeIf { it != AlignmentLine.Unspecified } ?: p.height
        val tagB = tagBox.baseline
        val textB = base(textP)
        val endB = endP?.let(::base) ?: 0
        val b = maxOf(tagB, textB, endB)
        val tagY = b - tagB
        val textY = b - textB
        val endY = if (endP != null) b - endB else 0
        val pointY = textY + titleStyle.lineHeight.roundToPx() / 2 - pointSize / 2
        val h = maxOf(
            tagY + tagBox.height,
            textY + textP.height,
            if (endP != null) endY + endP.height else 0,
            if (pointP != null) pointY + pointSize else 0,
            constraints.minHeight,
        )
        layout(w, h) {
            var x = 0
            if (pointP != null) {
                pointP.placeRelative(x, pointY)
                x += pointSize + pointGap
            }
            textP.placeRelative(x, textY)
            endP?.placeRelative(w - endP.width, endY)
        }
    }
}

/** The height and first baseline of a [ConsoleTag]'s box, in px. */
private class TagBox(val height: Int, val baseline: Int)

/**
 * Measures [ConsoleTag]'s box for [word] without composing it: the same text (in [style], already given
 * ConsoleTag's colour and centring), the same 6 dp × 1 dp padding inside a box at least 40 dp wide, under the same
 * width the title line gives the tag ([maxW]). The box's first baseline is its top padding plus the text's.
 */
private fun MeasureScope.measureTagBox(measurer: TextMeasurer, word: String, style: TextStyle, maxW: Int): TagBox {
    val padH = 6.dp.roundToPx()
    val padV = 1.dp.roundToPx()
    val textMax = if (maxW == Int.MAX_VALUE) Constraints.Infinity else (maxW - 2 * padH).coerceAtLeast(0)
    val t = measurer.measure(
        AnnotatedString(word), style, softWrap = true,
        constraints = Constraints(maxWidth = textMax),
        layoutDirection = layoutDirection, density = this,
    )
    return TagBox(height = t.size.height + 2 * padV, baseline = padV + t.firstBaseline.roundToInt())
}

/** Whether the two-line slot holds the line of what the session is doing at work (a to-do or a doing line). */
private fun slotShowsWork(s: Chat, block: HoldUp?, answers: Boolean): Boolean =
    !answers && block == null && s.condition != ChatState.YourTurn && s.occupied

/** The working line's words as [ConsoleLine] writes them in the slot: the mark, the text, and a to-do's tally. */
private fun workWords(w: WorkingLine): String = when (w) {
    is WorkingLine.Todo -> "> ${w.text} ${w.tally}"
    is WorkingLine.Doing -> "> ${w.text}"
}

/** The slot of exactly two `body` lines under the title. */
@Composable
private fun TwoLines(L: ConsoleLook, s: Chat, block: HoldUp?, ask: CardAsk?, answers: Boolean, hit: TextHit?) {
    val res = LocalContext.current.resources
    // Two lines added together in sp, then converted once (the sp → dp conversion need not be proportional).
    val height = with(LocalDensity.current) { (L.body.lineHeight * 2).toDp() }
    val needs = s.condition == ChatState.YourTurn
    val plain = block == null && ask == null && (needs || !s.occupied) && !s.diedLine
    Box(Modifier.fillMaxWidth().height(height)) {
        when {
            answers && ask is CardAsk.Exact -> ConsoleLine(
                ask.text, consoleCodeLook(L), tone = L.ask,
                mark = if (ask.tool == "Bash") "$" else ask.tool, markTone = L.ask, maxLines = 2,
            )
            answers && ask is CardAsk.Terminal -> {
                val t = ask.ask
                ConsoleLine(
                    t.command ?: t.lines.lastOrNull() ?: "", consoleCodeLook(L), tone = L.ask,
                    mark = if (t.isBash) "$" else t.tool ?: res.getString(R.string.picker_in_tty),
                    markTone = L.ask, maxLines = 2,
                )
            }
            answers && ask is CardAsk.Partial -> ConsoleLine(s.busyWith, L, tone = L.ask, maxLines = 2)
            hit != null && plain -> HitSnippet(hit, maxLines = 2)
            block != null -> {
                val tone = if (block.cause == HoldUp.CAP || block.cause == HoldUp.LLM) L.muted else L.ask
                Row(verticalAlignment = Alignment.Top) {
                    ShadowMark(tone, Modifier.padding(top = 3.dp), size = 11.dp)
                    Spacer(Modifier.width(7.dp))
                    ConsoleLine(s.busyWith, L, tone = tone, maxLines = 2)
                }
            }
            slotShowsWork(s, block, answers) -> when (val w = WorkingLine.of(s)) {
                is WorkingLine.Todo -> ConsoleLine(w.text, L, mark = ">", after = w.tally, maxLines = 2)
                is WorkingLine.Doing -> ConsoleLine(w.text, L, mark = ">", maxLines = 2)
            }
            s.diedLine -> ConsoleLine(res.getString(R.string.card_job_died), L, tone = L.stop, maxLines = 2)
            else -> ConsoleLine(
                s.busyWith, L, tone = if (needs) L.ask else L.muted,
                mark = if (needs && ask is CardAsk.Open) "?" else null, markTone = L.ask, maxLines = 2,
            )
        }
    }
}

/** Deny and Allow (or Deny and Open when the whole command doesn't show), or the answer on its way. */
@Composable
private fun Answers(
    L: ConsoleLook, ask: CardAsk, onAnswer: suspend (id: String, answer: Ruling) -> Boolean, onOpen: () -> Unit,
) {
    val res = LocalContext.current.resources
    val scope = LocalLifeScope.current
    val view = LocalView.current
    var going by remember(ask.id) { mutableStateOf<Ruling?>(null) }
    val send: (Ruling) -> Unit = send@{ answer ->
        if (going != null) return@send
        going = answer
        scope.launch {
            val ok = onAnswer(ask.id, answer)
            if (!ok) going = null
        }
    }
    val now = going
    if (now != null) {
        val allow = now == Ruling.Grant
        Box(Modifier.fillMaxWidth().heightIn(min = 48.dp), contentAlignment = Alignment.CenterEnd) {
            Prose(
                res.getString(if (allow) R.string.tile_letting else R.string.tile_refusing),
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                style = L.strong,
                color = if (allow) L.live else L.muted,
            )
        }
    } else if (!ask.allow) {
        DenyAndOpen(
            L,
            deny = res.getString(R.string.refuse),
            open = res.getString(R.string.notif_open),
            allow = res.getString(R.string.let),
            onDeny = { send(Ruling.Refuse) },
            onOpen = onOpen,
        )
    } else {
        ConsoleAnswers(
            deny = res.getString(R.string.refuse),
            allow = res.getString(R.string.let),
            onDeny = { send(Ruling.Refuse) },
            onAllow = {
                view.performHapticFeedback(
                    if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.VIRTUAL_KEY,
                )
                send(Ruling.Grant)
            },
            look = L,
            denyMark = { tint -> Emblem(Mark.Close, size = 13.dp, color = tint, stroke = 1.8.dp) },
            allowMark = { tint -> Emblem(Mark.Tick, size = 13.dp, color = tint, stroke = 1.8.dp) },
        )
    }
}

/**
 * Deny and Open: `ConsoleAnswers`' row with Open (outlined, `ink`, no mark) in Allow's place. Deny is exactly
 * `ConsoleAnswers`' Deny. Open's slot reports Allow's height (see [allowHeight]), so the row is as tall as it would be
 * with Allow, without composing an Allow (no node, no pixels, nothing heard).
 */
@Composable
private fun DenyAndOpen(L: ConsoleLook, deny: String, open: String, allow: String, onDeny: () -> Unit, onOpen: () -> Unit) {
    val measurer = rememberTextMeasurer()
    val allowStyle = L.button.copy(color = L.ground, textAlign = TextAlign.Center)
    Row(modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
        ConsoleButton(
            word = deny, onClick = onDeny, tone = L.stop, look = L,
            modifier = Modifier.weight(2f).fillMaxHeight(),
            filled = false, mark = { tint -> Emblem(Mark.Close, size = 13.dp, color = tint, stroke = 1.8.dp) },
        )
        Spacer(Modifier.width(28.dp))
        Layout(
            modifier = Modifier.weight(3f).fillMaxHeight(),
            content = {
                ConsoleButton(word = open, onClick = onOpen, tone = L.ink, look = L, modifier = Modifier.fillMaxSize(), filled = false)
            },
            measurePolicy = object : MeasurePolicy {
                override fun MeasureScope.measure(measurables: List<Measurable>, constraints: Constraints): MeasureResult {
                    val p = measurables[0].measure(constraints)
                    return layout(p.width, p.height) { p.place(0, 0) }
                }

                override fun IntrinsicMeasureScope.minIntrinsicHeight(measurables: List<IntrinsicMeasurable>, width: Int): Int =
                    maxOf(measurables[0].minIntrinsicHeight(width), allowHeight(measurer, allow, allowStyle, width))

                override fun IntrinsicMeasureScope.maxIntrinsicHeight(measurables: List<IntrinsicMeasurable>, width: Int): Int =
                    maxOf(measurables[0].maxIntrinsicHeight(width), allowHeight(measurer, allow, allowStyle, width))

                override fun IntrinsicMeasureScope.minIntrinsicWidth(measurables: List<IntrinsicMeasurable>, height: Int): Int =
                    measurables[0].minIntrinsicWidth(height)

                override fun IntrinsicMeasureScope.maxIntrinsicWidth(measurables: List<IntrinsicMeasurable>, height: Int): Int =
                    measurables[0].maxIntrinsicWidth(height)
            },
        )
    }
}

/**
 * The height `ConsoleButton` gives Allow (word [allow] with its 13 dp mark) at [width]: at least 48 dp, else 4 dp above
 * and below the taller of the mark and the word, the word wrapping in what's left after 12 dp each side, the mark and
 * 8 dp. Copies `ConsoleButton`'s metrics; a test compares it with a real Deny and Allow row.
 */
private fun IntrinsicMeasureScope.allowHeight(measurer: TextMeasurer, allow: String, style: TextStyle, width: Int): Int {
    val inner = if (width == Constraints.Infinity) Constraints.Infinity
    else (width - 2 * 12.dp.roundToPx()).coerceAtLeast(0)
    val mark = 13.dp.roundToPx()
    val textMax = if (inner == Constraints.Infinity) Constraints.Infinity
    else (inner - mark - 8.dp.roundToPx()).coerceAtLeast(0)
    val t = measurer.measure(
        AnnotatedString(allow), style, softWrap = true,
        constraints = Constraints(maxWidth = textMax),
        layoutDirection = layoutDirection, density = this,
    )
    val content = maxOf(mark, t.size.height) + 2 * 4.dp.roundToPx()
    return maxOf(48.dp.roundToPx(), content)
}

/**
 * Change 11: an isolated session's mark on a line of its own, above the last line: the kit's wrapping pairs with the one
 * pair (key [isolatedTag], value [isolatedMarkWords]), so long words wrap rather than being cut. Heard as one item: the
 * key, the value, then a full stop.
 */
@Composable
private fun IsolatedLine(L: ConsoleLook, isolation: Isolation) {
    val key = isolatedTag()
    val value = isolatedMarkWords(isolation)
    val spoken = "$key $value."
    ConsolePairs(
        listOf(ConsolePair(key, value)), L,
        Modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = spoken },
    )
}

/**
 * Change 12: the name a rename gives the session once it's back at its prompt, on a line of its own above the last
 * line (below the isolated line when there is one): the kit's wrapping pairs with no keys, the name in ink and then
 * the note ([pendingNameNote]) dim, so a long name wraps rather than being cut. Heard as one item:
 * [pendingNameSaid] then a full stop.
 */
@Composable
private fun PendingNameLine(L: ConsoleLook, name: String) {
    val note = pendingNameNote()
    val spoken = pendingNameSaid(name) + "."
    ConsolePairs(
        listOf(ConsolePair("", name, L.ink), ConsolePair("", note, L.dim)), L,
        Modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = spoken },
    )
}

/** The facts on one line, the age and the mode's glyph at its end, heard as one sentence. */
@Composable
private fun LastLine(
    L: ConsoleLook, res: Resources, s: Chat, now: Long, waiting: Int, codex: Boolean, ask: CardAsk?, held: Int,
    completed: Boolean, defaultModel: String?, modifier: Modifier = Modifier.fillMaxWidth(),
) {
    val defaultWord = res.getString(R.string.console_effort_default)
    val model = cardModel(s, defaultModel, defaultWord)
    val effort = s.effort?.takeIf { it.isNotBlank() } ?: defaultWord
    val pairs = mutableListOf<ConsolePair>()
    val said = mutableListOf<String>()
    pairs += ConsolePair("", if (model != null) "$model / $effort" else "/ $effort")
    if (model != null) said += res.getString(R.string.facts_llm_spoken, model)
    said += res.getString(R.string.console_effort_said, effort)
    if (s.reviewPrs > 0) {
        pairs += ConsolePair("", res.getQuantityString(R.plurals.review_prs, s.reviewPrs, s.reviewPrs))
        said += res.getQuantityString(R.plurals.review_prs_said, s.reviewPrs, s.reviewPrs)
    }
    fun keyed(key: String, value: String) {
        pairs += ConsolePair(key, value)
        said += "$key $value."
    }
    if (s.blockedCalls > 0) {
        pairs += ConsolePair(res.getString(R.string.console_blocked), s.blockedCalls.toString(), L.ask)
        said += res.getQuantityString(R.plurals.blocked_mark_said, s.blockedCalls, s.blockedCalls)
    }
    if (waiting > 0) {
        pairs += ConsolePair(res.getString(R.string.console_waiting), waiting.toString())
        said += res.getString(R.string.pending_reader, waiting)
    }
    if (held > 0) keyed(res.getString(R.string.console_held), held.toString())
    if (codex) keyed(res.getString(R.string.console_agent), res.getString(R.string.engine_worker_codex))
    if (s.plainShells > 0 && ask == null) {
        pairs += ConsolePair(res.getString(R.string.console_shells), s.plainShells.toString())
        said += res.getQuantityString(R.plurals.session_sheet_shells_said, s.plainShells, s.plainShells)
    }
    said += res.getString(R.string.facts_level_spoken, modeWording(s.permissionLevel))
    val age: String
    val ageSaid: String
    if (completed) {
        val f = Finished.of(s.touchedTime, now)
        age = finishedStamp(res, f)
        ageSaid = finishedSaid(res, f)
    } else {
        age = sinceText(s.touchedTime, now)
        ageSaid = chatSaid(res, s.touchedTime, now)
    }
    said += "$ageSaid."
    val spoken = said.joinToString(" ")
    Row(
        modifier.clearAndSetSemantics { contentDescription = spoken },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ConsolePairs(pairs, L, Modifier.weight(1f), end = ConsolePair("", age, L.dim), oneLine = true)
        Spacer(Modifier.width(8.dp))
        Emblem(
            modeMark(s.permissionLevel), size = 14.dp, stroke = 1.3.dp,
            color = when (s.permissionLevel) {
                "auto" -> L.ask
                "bypassPermissions" -> L.stop
                else -> L.muted
            },
        )
    }
}

// ─── The group heading ──────────────────────────────────────────────────────

/** A group's heading on Home: its name, count and fold mark; a tap folds or opens it. */
@Composable
internal fun GroupHeading(group: HomeGroup, count: Int, modifier: Modifier = Modifier, folded: Boolean = false, onToggle: () -> Unit = {}) {
    val L = atlasConsoleLook()
    val name = stringResource(
        when (group) {
            HomeGroup.ReadyForReview -> R.string.group_review
            HomeGroup.NeedsInput -> R.string.group_needs
            HomeGroup.Working -> R.string.group_working
            HomeGroup.Completed -> R.string.group_done
        },
    )
    ConsoleHeading(
        name = name,
        count = count,
        look = L,
        modifier = modifier,
        tone = if (group == HomeGroup.NeedsInput) L.ask else L.ink,
        said = stringResource(R.string.group_said, name, pluralStringResource(R.plurals.chats_count, count, count)),
        folded = folded,
        onToggle = onToggle,
        foldedWords = stringResource(R.string.group_folded),
        openWords = stringResource(R.string.group_open),
    )
}

// ─── The older state chip ───────────────────────────────────────────────────

/** A session's state as the older look's chip. */
@Composable
fun StageChip(s: Chat, block: HoldUp? = null) {
    if (block != null) {
        when (block.cause) {
            HoldUp.CAP, HoldUp.LLM -> ConditionChip(stringResource(R.string.condition_suspended), Hue.textDim)
            HoldUp.SIGNED_OUT -> ConditionChip(stringResource(R.string.condition_logged_out), Hue.caution)
            HoldUp.PLAN_ABSENT -> ConditionChip(stringResource(R.string.condition_no_plan), Hue.caution)
            HoldUp.PAUSED_NOW -> ConditionChip(stringResource(R.string.condition_on_freeze), Hue.caution)
            HoldUp.CREDIT_OUT -> ConditionChip(stringResource(R.string.condition_no_funds), Hue.caution)
            else -> ConditionChip(
                stringResource(R.string.condition_suspended),
                if (block.pickUp?.let { it.scheduled || it.due } == true) Hue.textDim else Hue.caution,
            )
        }
        return
    }
    when {
        s.stage == ChatStage.Launching -> ConditionChip(stringResource(R.string.condition_booting), Hue.highlight, live = true)
        s.stage == ChatStage.Broke -> ConditionChip(stringResource(R.string.condition_fault), Hue.alarm)
        s.stage == ChatStage.Over && s.endedByRestart -> ConditionChip(stringResource(R.string.condition_computer_rebooted), Hue.textMuted, glyph = Mark.Refresh)
        s.stage == ChatStage.Over -> ConditionChip(stringResource(R.string.condition_concluded), Hue.textDim, hollow = true)
        else -> when (s.condition) {
            ChatState.Busy -> ConditionChip(stringResource(R.string.condition_active), Hue.highlight, live = true)
            ChatState.YourTurn -> ConditionChip(stringResource(R.string.condition_wants_you), Hue.caution, filled = true)
            ChatState.Resting ->
                if (s.occupied) ConditionChip(stringResource(R.string.condition_active), Hue.highlight, live = true)
                else ConditionChip(stringResource(R.string.condition_resting), Hue.textDim)
        }
    }
}

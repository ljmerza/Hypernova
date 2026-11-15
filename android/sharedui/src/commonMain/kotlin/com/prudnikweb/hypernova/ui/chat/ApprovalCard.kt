package com.prudnikweb.hypernova.ui.chat

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import com.prudnikweb.hypernova.data.Answer
import com.prudnikweb.hypernova.ui.components.AnswerButtons
import com.prudnikweb.hypernova.data.ApprovalKind
import com.prudnikweb.hypernova.ui.components.Button
import com.prudnikweb.hypernova.ui.components.ButtonKind
import com.prudnikweb.hypernova.ui.components.CheckRow
import com.prudnikweb.hypernova.data.DiffLine
import com.prudnikweb.hypernova.ui.components.Glyph
import com.prudnikweb.hypernova.ui.theme.HN
import com.prudnikweb.hypernova.ui.theme.HText
import com.prudnikweb.hypernova.ui.components.Icon
import com.prudnikweb.hypernova.data.Item
import com.prudnikweb.hypernova.ui.components.KitScreen
import com.prudnikweb.hypernova.ui.theme.Motion
import com.prudnikweb.hypernova.ui.components.MultiLineInput
import com.prudnikweb.hypernova.ui.components.Panel
import com.prudnikweb.hypernova.data.Plural
import com.prudnikweb.hypernova.ui.components.RadioRow
import com.prudnikweb.hypernova.data.Resolution
import com.prudnikweb.hypernova.ui.components.Seam
import com.prudnikweb.hypernova.ui.platform.SelectableOutput
import com.prudnikweb.hypernova.ui.components.StateLine
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.ui.theme.Type
import com.prudnikweb.hypernova.ui.fx.formatDuration
import com.prudnikweb.hypernova.ui.components.kitLook
import com.prudnikweb.hypernova.ui.platform.pluralStringResource
import com.prudnikweb.hypernova.ui.platform.rememberHaptics
import com.prudnikweb.hypernova.ui.platform.stringResource
import com.prudnikweb.hypernova.ui.platform.windowHeightDp
import com.prudnikweb.hypernova.ui.platform.wordsNow

/** Lines a folded command or change shows. */
private const val FOLD_LINES = 12

/** A change line longer than this might not fit in 3 wrapped lines on a small phone. */
private const val LONG_CHANGE_LINE = 120

/** How often a countdown is refreshed, ms. */
private const val COUNTDOWN_TICK = 15_000L

/** Room left above the keyboard under the buttons, dp. */
private const val ABOVE_KEYBOARD = 200

/**
 * The chat's card for an approval [item]: what's asked and its answers, or, once answered ([Item.Approval.resolved]),
 * one line of how it ended. [onAnswer] gets the answer the user chose.
 */
@Composable
fun ApprovalBlock(item: Item.Approval, onAnswer: (Answer) -> Unit, modifier: Modifier = Modifier) {
    AnimatedContent(
        targetState = item.resolved,
        modifier = modifier.fillMaxWidth(),
        transitionSpec = { fadeIn(tween(Motion.REVEAL)) togetherWith fadeOut(tween(Motion.FAST)) },
        label = "approval",
    ) { resolved ->
        if (resolved == null) AskCard(item, onAnswer) else FoldedLine(item, resolved)
    }
}

// ─── The card ───────────────────────────────────────────────────────────────

@Composable
private fun AskCard(item: Item.Approval, onAnswer: (Answer) -> Unit) {
    KitScreen {
        Panel(Modifier.fillMaxWidth(), edge = kitLook().ask) {
            Band(item)
            Column(Modifier.fillMaxWidth()) {
                when (item.kind) {
                    ApprovalKind.Tool -> ToolBody(item, onAnswer)
                    ApprovalKind.Question -> QuestionBody(item, onAnswer)
                    ApprovalKind.Plan -> PlanBody(item, onAnswer)
                }
            }
        }
    }
}

/** The tool's name after its last `__`, underscores as spaces; the name itself when that's blank. */
private fun toolTag(tool: String): String =
    tool.substringAfterLast("__").replace('_', ' ').takeIf { it.isNotBlank() } ?: tool

@Composable
private fun Band(item: Item.Approval) {
    val tag = when (item.kind) {
        ApprovalKind.Tool -> toolTag(item.tool)
        ApprovalKind.Question -> stringResource(Str.question)
        ApprovalKind.Plan -> stringResource(Str.plan)
    }
    val current by rememberUpdatedState(item)
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(item.expiresAt, item.autoDeny) {
        while (true) {
            now = System.currentTimeMillis()
            if (current.autoDenyIn(now) == null) break
            delay(COUNTDOWN_TICK)
        }
    }
    val left = item.autoDenyIn(now)
    val words = wordsNow()
    val parts = listOfNotNull(
        left?.let { stringResource(Str.auto_deny_in, formatDuration(words, it)) },
        item.agent?.let { name -> name.takeIf { it.isNotBlank() } ?: stringResource(Str.agent_label) },
    )
    StateLine(
        tag = stringResource(Str.console_tag_ask),
        tone = kitLook().ask,
        words = stringResource(Str.state_needs_you) + " · " + tag,
        end = parts.takeIf { it.isNotEmpty() }?.joinToString(" · "),
    )
}

/** A row of buttons 8 dp apart, all as tall as the tallest. */
@Composable
private fun EvenRow(content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) {
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(8.dp), content = content)
}

/** A plain tap area at least 48 dp tall, its [text] at its start, in the small amber words. */
@Composable
private fun TapLine(text: String, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    Box(
        Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .clickable(interactionSource = source, indication = null, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.CenterStart,
    ) {
        HText(text, style = Type.small, color = HN.amber)
    }
}

// ─── A tool ─────────────────────────────────────────────────────────────────

@Composable
private fun sessionWords(tool: String): String = stringResource(
    when (tool) {
        "WebFetch" -> Str.session_tool_fetch
        "WebSearch" -> Str.session_tool_search
        else -> Str.session_tool_read
    },
)

@Composable
private fun ToolBody(item: Item.Approval, onAnswer: (Answer) -> Unit) {
    val haptics = rememberHaptics()
    if (item.reason.isNotBlank()) {
        HText(item.reason, style = Type.small, color = HN.inkMuted)
        Spacer(Modifier.height(10.dp))
    } else if (item.partial) {
        HText(stringResource(Str.approval_loading), style = Type.small, color = HN.inkDim)
        Spacer(Modifier.height(10.dp))
    }
    var whole by rememberSaveable(item.key) { mutableStateOf(false) }
    val change = item.change
    if (change != null) ChangeAsk(item.detail, change, whole) { whole = !whole }
    else CommandAsk(item.tool, item.detail, whole) { whole = !whole }

    Spacer(Modifier.height(14.dp))
    val allow = { haptics.confirm(); onAnswer(Answer.Allow) }
    if (item.canAlways) {
        EvenRow {
            Button(stringResource(Str.deny), { onAnswer(Answer.Deny) }, Modifier.weight(1f).fillMaxHeight(), kind = ButtonKind.Danger)
            Button(stringResource(Str.always), { onAnswer(Answer.Always) }, Modifier.weight(1f).fillMaxHeight())
            Button(stringResource(Str.allow), allow, Modifier.weight(1.5f).fillMaxHeight(), kind = ButtonKind.Main)
        }
    } else {
        AnswerButtons(
            deny = stringResource(Str.deny),
            allow = stringResource(Str.allow),
            onDeny = { onAnswer(Answer.Deny) },
            onAllow = allow,
            modifier = Modifier.fillMaxWidth(),
        )
    }
    if (item.canSession) {
        Spacer(Modifier.height(8.dp))
        Button(
            stringResource(Str.allow_session, sessionWords(item.tool)),
            { onAnswer(Answer.Session) },
            Modifier.fillMaxWidth(),
            kind = ButtonKind.Quiet,
        )
    }
}

/** The box a command or a change sits in; scrolling and selectable while [whole]. */
@Composable
private fun AskBox(whole: Boolean, content: @Composable () -> Unit) {
    val look = kitLook()
    val most = (windowHeightDp() * 0.6f).dp
    val sized = if (whole) Modifier.heightIn(max = most) else Modifier
    val scroll = if (whole) Modifier.verticalScroll(rememberScrollState()) else Modifier
    Box(Modifier.fillMaxWidth().then(sized).background(look.ground).border(1.dp, look.line).then(scroll)) {
        if (whole) SelectionContainer { content() } else content()
    }
}

@Composable
private fun ShowAll(whole: Boolean, lines: Int, onToggle: () -> Unit) {
    val words = if (whole) stringResource(Str.ask_show_less) else pluralStringResource(Plural.ask_show_all, lines, lines)
    TapLine(words, onToggle)
}

@Composable
private fun CommandAsk(tool: String, detail: String, whole: Boolean, onToggle: () -> Unit) {
    val text = buildAnnotatedString {
        withStyle(SpanStyle(color = HN.amber)) { append(if (tool == "Bash") "$ " else "› ") }
        withStyle(SpanStyle(color = HN.ink)) { append(detail) }
    }
    val lines = detail.lines().size
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val inner = with(density) { (maxWidth - 24.dp).roundToPx() }.coerceAtLeast(0)
        val cut = remember(text, inner) {
            measurer.measure(
                text, style = Type.mono, maxLines = FOLD_LINES,
                constraints = Constraints(maxWidth = inner),
            ).hasVisualOverflow
        }
        Column(Modifier.fillMaxWidth()) {
            AskBox(whole) {
                CommandText(text, whole)
            }
            if (whole || cut || lines > FOLD_LINES) ShowAll(whole, lines, onToggle)
        }
    }
}

@Composable
private fun CommandText(text: AnnotatedString, whole: Boolean) {
    HText(
        text,
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
        style = Type.mono,
        color = HN.ink,
        maxLines = if (whole) Int.MAX_VALUE else FOLD_LINES,
    )
}

@Composable
private fun ChangeAsk(path: String, change: List<DiffLine>, whole: Boolean, onToggle: () -> Unit) {
    HText(
        buildAnnotatedString {
            withStyle(SpanStyle(color = HN.amber)) { append("› ") }
            withStyle(SpanStyle(color = HN.ink)) { append(path) }
        },
        style = Type.monoSmall,
        color = HN.ink,
    )
    Spacer(Modifier.height(6.dp))
    AskBox(whole) {
        Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
            DiffLines(
                if (whole) change else change.take(FOLD_LINES),
                side = 10.dp,
                wrap = if (whole) Int.MAX_VALUE else 3,
            )
        }
    }
    if (change.size > FOLD_LINES || change.any { it.text.length > LONG_CHANGE_LINE }) ShowAll(whole, change.size, onToggle)
}

// ─── A question ─────────────────────────────────────────────────────────────

@Composable
private fun QuestionBody(item: Item.Approval, onAnswer: (Answer) -> Unit) {
    val haptics = rememberHaptics()
    var steps by remember(item.key, item.questions) { mutableStateOf(QuestionSteps(item.questions)) }
    val requester = remember { BringIntoViewRequester() }
    var rowSize by remember { mutableStateOf(IntSize.Zero) }
    var otherFocused by remember { mutableStateOf(false) }
    val density = LocalDensity.current
    val ime = WindowInsets.ime.getBottom(density)
    val imeNow by rememberUpdatedState(ime)
    /** The step whose Other was just turned on by a tap on its row: its box is to be brought into view once. */
    var revealOther by remember(item.key, item.questions) { mutableStateOf<Int?>(null) }
    val otherRequester = remember { BringIntoViewRequester() }

    LaunchedEffect(otherFocused, ime > 0) {
        if (otherFocused && imeNow > 0) {
            delay(300)
            val extra = imeNow + with(density) { ABOVE_KEYBOARD.dp.toPx() }
            requester.bringIntoView(Rect(0f, 0f, rowSize.width.toFloat(), rowSize.height + extra))
        }
    }

    val q = steps.current
    if (q == null) {
        HText(item.detail.takeIf { it.isNotBlank() } ?: stringResource(Str.approval_loading), style = Type.body, color = HN.ink)
    } else {
        val i = steps.at
        // A reveal belongs to the tap that asked for it: never carried over to a step shown again later.
        if (revealOther != null && revealOther != i) revealOther = null
        val header = q.header.takeIf { it.isNotBlank() } ?: stringResource(Str.question)
        val pick = stringResource(if (q.multiSelect) Str.pick_many else Str.pick_one)
        if (steps.stepped) {
            Seam(
                label = stringResource(Str.ask_step, i + 1, steps.count, header),
                trailContent = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        HText(
                            pick,
                            style = Type.label.copy(letterSpacing = Type.label.letterSpacing / 2),
                            color = HN.inkDim,
                            maxLines = 1,
                        )
                        Spacer(Modifier.width(4.dp))
                        StepDots(steps) { steps = steps.jump(it) }
                    }
                },
            )
        } else {
            Seam(label = header, trail = pick)
        }
        Spacer(Modifier.height(8.dp))
        val scroll = remember(i) { ScrollState(0) }
        Column(Modifier.fillMaxWidth().heightIn(max = (windowHeightDp() * 0.45f).dp).verticalScroll(scroll)) {
            HText(q.question, style = Type.heading, color = HN.ink)
            Spacer(Modifier.height(8.dp))
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val chosen = steps.chosen[i].orEmpty()
                for (o in q.options) {
                    val on = o.label in chosen
                    if (q.multiSelect) CheckRow(o.label, on, { steps = steps.pick(o.label) }, detail = o.description)
                    else RadioRow(o.label, on, { steps = steps.pick(o.label) }, detail = o.description)
                }
                val otherOn = i in steps.otherOn
                val other = stringResource(Str.other)
                val tapOther = {
                    revealOther = if (i in steps.otherOn) null else i
                    steps = steps.toggleOther()
                }
                if (q.multiSelect) CheckRow(other, otherOn, { tapOther() })
                else RadioRow(other, otherOn, { tapOther() })
                if (otherOn) {
                    if (revealOther == i) {
                        LaunchedEffect(i) {
                            // Wait for a frame so the box has been laid out, then show all of it.
                            withFrameNanos { }
                            otherRequester.bringIntoView()
                            revealOther = null
                        }
                    }
                    MultiLineInput(
                        value = steps.other[i].orEmpty(),
                        onValueChange = { steps = steps.type(it) },
                        modifier = Modifier.fillMaxWidth().bringIntoViewRequester(otherRequester)
                            .onFocusChanged { otherFocused = it.isFocused },
                        placeholder = stringResource(Str.other_hint),
                        minLines = 1,
                        maxLines = 4,
                    )
                } else if (otherFocused) {
                    otherFocused = false
                }
            }
        }
    }

    Spacer(Modifier.height(14.dp))
    Box(Modifier.fillMaxWidth().bringIntoViewRequester(requester).onSizeChanged { rowSize = it }) {
        EvenRow {
            val stepped = steps.stepped
            Button(
                stringResource(Str.skip), { onAnswer(Answer.Deny) },
                Modifier.weight(if (stepped) 0.8f else 1f).fillMaxHeight(), kind = ButtonKind.Quiet,
            )
            if (stepped) {
                Button(stringResource(Str.back), { steps = steps.back() }, Modifier.weight(1f).fillMaxHeight(), enabled = !steps.isFirst)
            }
            if (stepped && !steps.isLast) {
                Button(stringResource(Str.ask_next), { steps = steps.next() }, Modifier.weight(1.3f).fillMaxHeight(), kind = ButtonKind.Main)
            } else {
                Button(
                    stringResource(if (stepped) Str.send_answers else Str.send_answer),
                    { haptics.confirm(); onAnswer(Answer.Answers(steps.answers())) },
                    Modifier.weight(if (stepped) 1.3f else 1.6f).fillMaxHeight(),
                    kind = ButtonKind.Main,
                    enabled = steps.complete,
                )
            }
        }
    }
    val open = steps.firstUnanswered
    if (steps.stepped && steps.isLast && open != null) {
        val h = steps.questions[open].header
        val name = h.takeIf { it.isNotBlank() } ?: stringResource(Str.ask_step_n, open + 1)
        TapLine(stringResource(Str.ask_still_open, name)) { steps = steps.jump(open) }
    }
}

@Composable
private fun StepDots(steps: QuestionSteps, onJump: (Int) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        for (n in steps.questions.indices) {
            val here = n == steps.at
            val answered = steps.answered(n)
            val h = steps.questions[n].header
            val name = h.takeIf { it.isNotBlank() } ?: stringResource(Str.ask_step_n, n + 1)
            val said = stringResource(
                Str.ask_step_said, n + 1, steps.count, name,
                stringResource(if (answered) Str.ask_answered else Str.ask_unanswered),
            )
            val source = remember { MutableInteractionSource() }
            Box(
                Modifier.size(32.dp)
                    .semantics { contentDescription = said; selected = here }
                    .clickable(interactionSource = source, indication = null, role = Role.Tab) { onJump(n) },
                contentAlignment = Alignment.Center,
            ) {
                Dot(here, answered)
            }
        }
    }
}

@Composable
private fun Dot(here: Boolean, answered: Boolean) {
    val fill = if (answered) HN.amber else Color.Transparent
    val edge = if (here || answered) HN.amber else HN.inkDim
    Box(Modifier.size(if (here) 11.dp else 8.dp).clip(CircleShape).background(fill, CircleShape).border(1.dp, edge, CircleShape))
}

// ─── A plan ─────────────────────────────────────────────────────────────────

@Composable
private fun PlanBody(item: Item.Approval, onAnswer: (Answer) -> Unit) {
    val haptics = rememberHaptics()
    val plan = item.plan
    if (plan.isNullOrBlank()) {
        HText(item.detail.takeIf { it.isNotBlank() } ?: stringResource(Str.approval_loading), style = Type.body, color = HN.inkMuted)
    } else {
        SelectableOutput { Markdown(plan, color = HN.inkMuted) }
    }
    Spacer(Modifier.height(16.dp))
    EvenRow {
        Button(stringResource(Str.keep_planning), { onAnswer(Answer.KeepPlanning) }, Modifier.weight(1f).fillMaxHeight())
        Button(
            stringResource(Str.approve_plan),
            { haptics.confirm(); onAnswer(Answer.ApprovePlan) },
            Modifier.weight(1.5f).fillMaxHeight(),
            kind = ButtonKind.Main,
        )
    }
}

// ─── The folded line ────────────────────────────────────────────────────────

@Composable
private fun FoldedLine(item: Item.Approval, resolved: Resolution) {
    val (glyph, color) = when (resolved) {
        Resolution.Allowed, Resolution.AllowedSession, Resolution.AllowedAlways,
        Resolution.Answered, Resolution.PlanApproved -> Glyph.Check to HN.accent
        Resolution.Denied, Resolution.TimedOut -> Glyph.Cross to HN.danger
        Resolution.KeptPlanning -> Glyph.Cross to HN.inkMuted
        Resolution.AnsweredOnMac, Resolution.AnsweredElsewhere, Resolution.Closed -> Glyph.Chevron to HN.inkMuted
    }
    val base = when (resolved) {
        Resolution.Allowed -> stringResource(Str.allowed)
        Resolution.AllowedSession -> stringResource(Str.session_allowed, sessionWords(item.tool))
        Resolution.AllowedAlways ->
            if (item.approvalId == null) stringResource(Str.always_allowed, item.tool + "(" + item.detail.substringBefore(' ') + " …)")
            else stringResource(Str.always_allowed_short)
        Resolution.Denied -> stringResource(Str.denied)
        Resolution.TimedOut -> stringResource(Str.denied_timeout)
        Resolution.Answered -> stringResource(Str.answered)
        Resolution.PlanApproved -> stringResource(Str.plan_approved)
        Resolution.KeptPlanning -> stringResource(Str.kept_planning)
        Resolution.AnsweredOnMac -> stringResource(Str.answered_on_mac)
        Resolution.AnsweredElsewhere -> stringResource(Str.answered_elsewhere)
        Resolution.Closed -> stringResource(Str.approval_closed)
    }
    val where = when (resolved) {
        Resolution.AnsweredOnMac, Resolution.AnsweredElsewhere, Resolution.Closed -> null
        else -> when (item.by) {
            "mac" -> stringResource(Str.by_mac)
            "terminal" -> stringResource(Str.by_terminal)
            else -> null
        }
    }
    val words = if (where != null) "$base $where" else base
    val detail = when (item.kind) {
        ApprovalKind.Question -> item.questions.firstOrNull()?.question ?: item.detail
        ApprovalKind.Plan -> ""
        ApprovalKind.Tool -> item.detail
    }
    Row(Modifier.fillMaxWidth().heightIn(min = 24.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(glyph, size = 12.dp, color = color)
        Spacer(Modifier.width(8.dp))
        HText(words, style = Type.small, color = color, maxLines = 1)
        Spacer(Modifier.width(8.dp))
        HText(detail, Modifier.weight(1f), style = Type.monoSmall, color = HN.inkDim, maxLines = 1)
    }
}

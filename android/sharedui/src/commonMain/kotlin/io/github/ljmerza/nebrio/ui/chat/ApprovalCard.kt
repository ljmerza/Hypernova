package io.github.ljmerza.nebrio.ui.chat

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import io.github.ljmerza.nebrio.ui.console.ConsoleLook
import io.github.ljmerza.nebrio.ui.console.body
import io.github.ljmerza.nebrio.ui.console.strong
import io.github.ljmerza.nebrio.ui.console.title
import io.github.ljmerza.nebrio.data.Ruling
import io.github.ljmerza.nebrio.ui.components.AnswerButtons
import io.github.ljmerza.nebrio.data.PermitKind
import io.github.ljmerza.nebrio.ui.components.Button
import io.github.ljmerza.nebrio.ui.components.ButtonKind
import io.github.ljmerza.nebrio.ui.components.CheckRow
import io.github.ljmerza.nebrio.ui.components.Mark
import io.github.ljmerza.nebrio.ui.components.Emblem
import io.github.ljmerza.nebrio.data.Post
import io.github.ljmerza.nebrio.ui.components.KitScreen
import io.github.ljmerza.nebrio.ui.theme.LocalConsole
import io.github.ljmerza.nebrio.ui.theme.LocalMovement
import io.github.ljmerza.nebrio.ui.theme.Easing
import io.github.ljmerza.nebrio.ui.components.MultiLineInput
import io.github.ljmerza.nebrio.ui.components.Panel
import io.github.ljmerza.nebrio.data.Plural
import io.github.ljmerza.nebrio.ui.components.RadioRow
import io.github.ljmerza.nebrio.data.Settlement
import io.github.ljmerza.nebrio.ui.platform.SelectableOutput
import io.github.ljmerza.nebrio.ui.components.StateLine
import io.github.ljmerza.nebrio.data.Str
import io.github.ljmerza.nebrio.ui.theme.consoleCodeLook
import io.github.ljmerza.nebrio.ui.fx.durationWords
import io.github.ljmerza.nebrio.ui.components.kitLook
import io.github.ljmerza.nebrio.ui.platform.pluralStringResource
import io.github.ljmerza.nebrio.ui.platform.rememberHaptics
import io.github.ljmerza.nebrio.ui.platform.stringResource
import io.github.ljmerza.nebrio.ui.platform.windowHeightDp
import io.github.ljmerza.nebrio.ui.platform.wordsNow

/**
 * The chat's card for something an agent asks the owner: a tool it wants to run (its whole command or change, with Deny,
 * Always and Allow), a question or several (one step at a time, with their options and Other…), or a plan to approve.
 * While [item] waits ([Post.Permit.settled] null) it's the card; once answered it folds to one line saying how it ended,
 * cross-fading between the two. Every answer goes to [onAnswer] in one tap. Fills the width it's given by [modifier].
 */
@Composable
fun PermitBlock(item: Post.Permit, onAnswer: (Ruling) -> Unit, modifier: Modifier = Modifier) {
    val still = LocalMovement.current.subdued
    AnimatedContent(
        targetState = item,
        modifier = modifier.fillMaxWidth(),
        contentKey = { it.settled == null },
        transitionSpec = {
            fadeIn(tween(if (still) 0 else Easing.UNVEIL)) togetherWith fadeOut(tween(if (still) 0 else Easing.QUICK))
        },
        label = "approval",
    ) { shown ->
        KitScreen {
            val resolved = shown.settled
            if (resolved == null) ApprovalCardBody(shown, onAnswer) else ApprovalFolded(shown, resolved)
        }
    }
}

// ---------------------------------------------------------------------------------------------------------------------
// Words and small pieces shared by the parts.

/** The test tag of a question step's scrolling column. */
private const val ApprovalStepColumnTag = "ApprovalStepColumn"

/** More lines than this (or a change line longer than [ApprovalLongLine]) offers reading mode. */
private const val ApprovalFewLines = 12
private const val ApprovalLongLine = 120

/** A tool's tag: its name after the last `__`, `_` as spaces (`mcp__github__create_issue` → `create issue`). */
private fun approvalToolTag(tool: String): String =
    tool.substringAfterLast("__").replace('_', ' ').trim().ifBlank { tool }

/**
 * The words for "all of these this session" by a tool's name: web pages ([Str.chat_action_fetch]) for `WebFetch`, web
 * searches ([Str.chat_action_find]) for `WebSearch`, else file reads ([Str.chat_action_look]). Internal so the app's other
 * screens offering "Allow … for this session" take the same word as this card.
 */
internal fun approvalSessionWord(tool: String): Str = when (tool) {
    "WebFetch" -> Str.chat_action_fetch
    "WebSearch" -> Str.chat_action_find
    else -> Str.chat_action_look
}

/** The code face's look: the kit's look with its words in the monospaced face. */
@Composable
private fun approvalCode(): ConsoleLook = consoleCodeLook(kitLook())

/** The look's small size (11 / 15) in [style]'s face. */
private fun ConsoleLook.smallOf(style: TextStyle): TextStyle =
    style.copy(fontSize = (11 * textScale).sp, lineHeight = (15 * textScale).sp)

/** Words that always wrap, never cut. */
@Composable
private fun ApprovalText(text: String, style: TextStyle, color: Color, modifier: Modifier = Modifier) {
    BasicText(text, modifier, style.copy(color = color), softWrap = true)
}

/** A full-width line that is one 48dp target, its words small in the ask colour (Show all, a still-open question). */
@Composable
private fun ApprovalTapLine(words: String, onClick: () -> Unit) {
    val look = kitLook()
    Box(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(remember { MutableInteractionSource() }, indication = null, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.CenterStart,
    ) {
        ApprovalText(words, look.smallOf(look.strong), look.ask)
    }
}

// ---------------------------------------------------------------------------------------------------------------------
// The card.

@Composable
private fun ApprovalCardBody(item: Post.Permit, onAnswer: (Ruling) -> Unit) {
    val look = kitLook()
    Panel(Modifier.fillMaxWidth(), edge = look.ask) {
        ApprovalBand(item)
        when (item.category) {
            PermitKind.Call -> ApprovalToolPart(item, onAnswer)
            PermitKind.Inquiry -> ApprovalQuestionPart(item, onAnswer)
            PermitKind.Proposal -> ApprovalPlanPart(item, onAnswer)
        }
    }
}

/** The card's first line: ASK, "Needs you · what's asked", and quietly at the end the countdown and the agent. */
@Composable
private fun ApprovalBand(item: Post.Permit) {
    val look = kitLook()
    val what = when (item.category) {
        PermitKind.Call -> approvalToolTag(item.function)
        PermitKind.Inquiry -> stringResource(Str.inquiry)
        PermitKind.Proposal -> stringResource(Str.blueprint)
    }
    val expiresAt = item.lapseTime
    val autoDeny = item.autoDeny
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    // The countdown moves on every 15 seconds until the server's no is due (or there's none coming).
    LaunchedEffect(expiresAt, autoDeny) {
        while (true) {
            now = System.currentTimeMillis()
            if (expiresAt == null || !autoDeny || expiresAt <= now) break
            delay(15_000L)
        }
    }
    val left = item.autoDenyIn(now)
    val countdown = left?.let { stringResource(Str.auto_refuse_in, durationWords(wordsNow(), it)) }
    val agent = item.worker?.let { name -> name.ifBlank { stringResource(Str.worker_caption) } }
    val end = listOfNotNull(countdown, agent).takeIf { it.isNotEmpty() }?.joinToString(" · ")
    StateLine(
        tag = stringResource(Str.console_tag_ask),
        tone = look.ask,
        words = stringResource(Str.condition_wants_you) + " · " + what,
        end = end,
    )
}

// ---------------------------------------------------------------------------------------------------------------------
// A tool.

@Composable
private fun ApprovalToolPart(item: Post.Permit, onAnswer: (Ruling) -> Unit) {
    val look = kitLook()
    val code = approvalCode()
    val haptics = rememberHaptics()
    when {
        item.cause.isNotBlank() -> ApprovalText(item.cause, look.body, look.muted)
        item.incomplete -> ApprovalText(stringResource(Str.permit_pulling), look.body, look.dim)
    }

    var reading by rememberSaveable(item.rowId) { mutableStateOf(false) }
    val change = item.editLines
    val lines: Int
    val long: Boolean
    if (change == null) {
        var laidOut by remember(item.subline) { mutableIntStateOf(0) }
        val own = item.subline.lines().size
        lines = maxOf(own, laidOut)
        long = lines > ApprovalFewLines
        val mark = if (item.function == "Bash") "$ " else "› "
        val words = buildAnnotatedString {
            withStyle(SpanStyle(color = look.ask)) { append(mark) }
            append(item.subline)
        }
        ApprovalCodeBox(reading) {
            BasicText(
                words,
                style = code.body.copy(color = look.ink),
                softWrap = true,
                onTextLayout = { laidOut = it.lineCount },
            )
        }
    } else {
        lines = change.size
        long = change.size > ApprovalFewLines || change.any { it.content.length > ApprovalLongLine }
        val path = buildAnnotatedString {
            withStyle(SpanStyle(color = look.ask)) { append("› ") }
            append(item.subline)
        }
        BasicText(path, style = look.smallOf(code.body).copy(color = look.ink), softWrap = true)
        ApprovalCodeBox(reading) {
            CompositionLocalProvider(LocalConsole provides code) { PatchLines(change, side = 0.dp) }
        }
    }
    if (long || reading) {
        val words = if (reading) stringResource(Str.query_display_less) else pluralStringResource(Plural.query_display_all, lines, lines)
        ApprovalTapLine(words) { reading = !reading }
    }

    Spacer(Modifier.height(4.dp))
    val allow = { haptics.confirm(); onAnswer(Ruling.Grant) }
    if (item.canRemember) {
        ApprovalButtonsRow {
            Button(stringResource(Str.refuse), { onAnswer(Ruling.Refuse) }, Modifier.weight(1f).fillMaxHeight(), kind = ButtonKind.Danger)
            Button(stringResource(Str.forever), { onAnswer(Ruling.Remember) }, Modifier.weight(1f).fillMaxHeight())
            Button(stringResource(Str.let), allow, Modifier.weight(1.5f).fillMaxHeight(), kind = ButtonKind.Main)
        }
    } else {
        AnswerButtons(stringResource(Str.refuse), stringResource(Str.let), { onAnswer(Ruling.Refuse) }, allow, Modifier.fillMaxWidth())
    }
    if (item.canForChat) {
        Button(
            stringResource(Str.let_chat, stringResource(approvalSessionWord(item.function))),
            { onAnswer(Ruling.ForChat) },
            Modifier.fillMaxWidth(),
            kind = ButtonKind.Quiet,
        )
    }
}

/**
 * The dark box a command or a change sits in, every line of it. In [reading] mode it's held to about 60% of the window,
 * scrolls inside, and its text can be selected.
 */
@Composable
private fun ApprovalCodeBox(reading: Boolean, content: @Composable () -> Unit) {
    val look = kitLook()
    val held = (windowHeightDp() * 0.6f).dp
    Box(
        Modifier
            .fillMaxWidth()
            .background(look.ground)
            .border(1.dp, look.line)
            .then(if (reading) Modifier.heightIn(max = held).verticalScroll(rememberScrollState()) else Modifier)
            .padding(horizontal = 10.dp, vertical = 8.dp),
    ) {
        if (reading) SelectableOutput(content) else content()
    }
}

/** Buttons sharing the width, 8dp apart, all as tall as the tallest. */
@Composable
private fun ApprovalButtonsRow(modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) {
    Row(
        modifier.fillMaxWidth().height(IntrinsicSize.Min),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        content = content,
    )
}

// ---------------------------------------------------------------------------------------------------------------------
// A question.

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ApprovalQuestionPart(item: Post.Permit, onAnswer: (Ruling) -> Unit) {
    val look = kitLook()
    val haptics = rememberHaptics()
    var steps by remember(item.rowId, item.inquiries) { mutableStateOf(QuestionSteps(item.inquiries)) }
    // Each step's own scroll position, starting at the top.
    val scrolls = remember(item.rowId, item.inquiries) { mutableMapOf<Int, ScrollState>() }
    // The step whose Other… was just ticked on: its box is brought into view once, after it's laid out.
    var reveal by remember(item.rowId, item.inquiries) { mutableStateOf<Int?>(null) }
    var otherFocused by remember { mutableStateOf(false) }
    val buttons = remember { BringIntoViewRequester() }
    var buttonsSize by remember { mutableStateOf(IntSize.Zero) }

    val q = steps.current
    if (q == null) {
        ApprovalText(item.subline.ifBlank { stringResource(Str.permit_pulling) }, look.body, look.muted)
    } else {
        val at = steps.at
        val pick = stringResource(if (q.pickMany) Str.choose_several else Str.choose_single)
        val header = q.chip.ifBlank { stringResource(Str.inquiry) }
        if (steps.stepped) {
            ApprovalStepHeading(stringResource(Str.ask_step, at + 1, steps.count, header), pick) {
                ApprovalStepMarks(steps) { steps = steps.jump(it) }
            }
        } else {
            ApprovalStepHeading(header, pick, null)
        }

        key(at) {
            val scroll = scrolls.getOrPut(at) { ScrollState(0) }
            val box = remember { BringIntoViewRequester() }
            LaunchedEffect(reveal) {
                if (reveal == at) {
                    withFrameNanos { }
                    box.bringIntoView()
                    reveal = null
                }
            }
            Column(
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = (windowHeightDp() * 0.45f).dp)
                    .testTag(ApprovalStepColumnTag)
                    .verticalScroll(scroll),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ApprovalText(q.inquiry, look.title, look.ink)
                val chosen = steps.chosen[at].orEmpty()
                for (o in q.alternatives) {
                    val on = o.caption in chosen
                    if (q.pickMany) {
                        CheckRow(o.caption, on, { steps = steps.pick(o.caption) }, detail = o.about)
                    } else {
                        RadioRow(o.caption, on, { steps = steps.pick(o.caption) }, detail = o.about)
                    }
                }
                val otherOn = at in steps.otherOn
                val toggleOther = {
                    if (!otherOn) reveal = at
                    steps = steps.toggleOther()
                }
                if (q.pickMany) {
                    CheckRow(stringResource(Str.misc), otherOn, { toggleOther() })
                } else {
                    RadioRow(stringResource(Str.misc), otherOn, toggleOther)
                }
                if (otherOn) {
                    DisposableEffect(Unit) { onDispose { otherFocused = false } }
                    MultiLineInput(
                        value = steps.other[at].orEmpty(),
                        onValueChange = { steps = steps.type(it) },
                        modifier = Modifier
                            .bringIntoViewRequester(box)
                            .onFocusChanged { otherFocused = it.isFocused },
                        placeholder = stringResource(Str.misc_cue),
                        minLines = 1,
                        maxLines = 4,
                        said = stringResource(Str.misc_cue),
                    )
                }
            }
        }

        val open = steps.firstUnanswered
        if (steps.stepped && steps.isLast && open != null) {
            val name = steps.questions[open].chip.ifBlank { stringResource(Str.ask_step_n, open + 1) }
            ApprovalTapLine(stringResource(Str.ask_still_open, name)) { steps = steps.jump(open) }
        }
    }

    // While Other's box has the focus and the keyboard is up, bring the buttons (and room for the keyboard) into view.
    val density = LocalDensity.current
    val ime = WindowInsets.ime.getBottom(density)
    val imeNow by rememberUpdatedState(ime)
    LaunchedEffect(otherFocused, ime > 0) {
        if (otherFocused && ime > 0) {
            delay(300L)
            val room = imeNow + with(density) { 200.dp.toPx() }
            buttons.bringIntoView(Rect(0f, 0f, buttonsSize.width.toFloat(), buttonsSize.height + room))
        }
    }

    Spacer(Modifier.height(4.dp))
    val stepped = steps.stepped
    ApprovalButtonsRow(Modifier.bringIntoViewRequester(buttons).onSizeChanged { buttonsSize = it }) {
        Button(stringResource(Str.pass), { onAnswer(Ruling.Refuse) }, Modifier.weight(if (stepped) 0.8f else 1f).fillMaxHeight(), kind = ButtonKind.Quiet)
        if (stepped) {
            Button(stringResource(Str.go_previous), { steps = steps.back() }, Modifier.weight(1f).fillMaxHeight(), enabled = !steps.isFirst)
        }
        if (stepped && !steps.isLast) {
            Button(stringResource(Str.ask_next), { steps = steps.next() }, Modifier.weight(1.5f).fillMaxHeight(), kind = ButtonKind.Main)
        } else {
            Button(
                stringResource(if (stepped) Str.deliver_replies else Str.deliver_verdict),
                { haptics.confirm(); onAnswer(Ruling.Replies(steps.answers())) },
                Modifier.weight(1.5f).fillMaxHeight(),
                kind = ButtonKind.Main,
                enabled = steps.complete,
            )
        }
    }
}

/**
 * The heading line: [title] (wrapping) with the quiet [pick] words and the step [marks] at its end; when that would
 * squeeze the title (a narrow screen), the pick words and marks go on a line of their own under it, at the end.
 */
@Composable
private fun ApprovalStepHeading(title: String, pick: String, marks: (@Composable () -> Unit)?) {
    val look = kitLook()
    val titleContent: @Composable () -> Unit = { ApprovalText(title, look.strong, look.ink) }
    val pickContent: @Composable () -> Unit = { ApprovalText(pick, look.body, look.dim) }
    val marksContent: @Composable () -> Unit = { marks?.invoke() }
    Layout(contents = listOf(titleContent, pickContent, marksContent), modifier = Modifier.fillMaxWidth()) { (tM, pM, mM), c ->
        val width = c.maxWidth
        val gap = 8.dp.roundToPx()
        val marksP = mM.firstOrNull()?.measure(Constraints(maxWidth = width))
        val marksW = marksP?.width ?: 0
        val pickNatural = pM.first().maxIntrinsicWidth(Constraints.Infinity)
        val endNatural = pickNatural + (if (marksP != null) gap + marksW else 0)
        val room = width - endNatural - gap
        val titleNeeds = maxOf(tM.first().minIntrinsicWidth(Constraints.Infinity), (width * 0.4f).toInt())
        if (room >= titleNeeds) {
            val titleP = tM.first().measure(Constraints(maxWidth = room))
            val pickP = pM.first().measure(Constraints(maxWidth = pickNatural))
            val h = maxOf(titleP.height, pickP.height, marksP?.height ?: 0)
            layout(width, h) {
                titleP.placeRelative(0, (h - titleP.height) / 2)
                var x = width - marksW
                marksP?.placeRelative(x, (h - marksP.height) / 2)
                if (marksP != null) x -= gap
                pickP.placeRelative(x - pickP.width, (h - pickP.height) / 2)
            }
        } else {
            val titleP = tM.first().measure(Constraints(maxWidth = width))
            val pickMax = (width - (if (marksP != null) gap + marksW else 0)).coerceAtLeast(0)
            val pickP = pM.first().measure(Constraints(maxWidth = pickMax))
            val second = maxOf(pickP.height, marksP?.height ?: 0)
            val top = titleP.height + 4.dp.roundToPx()
            layout(width, top + second) {
                titleP.placeRelative(0, 0)
                var x = width - marksW
                marksP?.placeRelative(x, top + (second - marksP.height) / 2)
                if (marksP != null) x -= gap
                pickP.placeRelative((x - pickP.width).coerceAtLeast(0), top + (second - pickP.height) / 2)
            }
        }
    }
}

/** One mark per question: a 48dp tab that jumps to it, drawn as a small square (filled when answered). */
@Composable
private fun ApprovalStepMarks(steps: QuestionSteps, onJump: (Int) -> Unit) {
    val look = kitLook()
    val answered = stringResource(Str.ask_answered)
    val unanswered = stringResource(Str.ask_unanswered)
    Row(Modifier.selectableGroup()) {
        for (i in steps.questions.indices) {
            val shown = i == steps.at
            val done = steps.answered(i)
            val name = steps.questions[i].chip.ifBlank { stringResource(Str.ask_step_n, i + 1) }
            val said = stringResource(Str.ask_step_said, i + 1, steps.count, name, if (done) answered else unanswered)
            Box(
                Modifier
                    .size(48.dp)
                    .semantics {
                        selected = shown
                        contentDescription = said
                    }
                    .clickable(remember { MutableInteractionSource() }, indication = null, role = Role.Tab) { onJump(i) },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier
                        .size(if (shown) 14.dp else 8.dp)
                        .then(if (done) Modifier.background(look.ask) else Modifier)
                        .border(1.dp, if (shown) look.ask else look.dim),
                )
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------------------------------
// A plan.

@Composable
private fun ApprovalPlanPart(item: Post.Permit, onAnswer: (Ruling) -> Unit) {
    val look = kitLook()
    val haptics = rememberHaptics()
    val plan = item.proposal
    if (!plan.isNullOrBlank()) {
        SelectableOutput { Markdown(plan, color = look.muted) }
    } else {
        ApprovalText(item.subline.ifBlank { stringResource(Str.permit_pulling) }, look.body, look.muted)
    }
    Spacer(Modifier.height(4.dp))
    ApprovalButtonsRow {
        Button(stringResource(Str.retain_drafting), { onAnswer(Ruling.KeepDrafting) }, Modifier.weight(1f).fillMaxHeight())
        Button(
            stringResource(Str.grant_plan),
            { haptics.confirm(); onAnswer(Ruling.GoAhead) },
            Modifier.weight(1.5f).fillMaxHeight(),
            kind = ButtonKind.Main,
        )
    }
}

// ---------------------------------------------------------------------------------------------------------------------
// The folded line.

@Composable
private fun ApprovalFolded(item: Post.Permit, resolved: Settlement) {
    val look = kitLook()
    val code = approvalCode()
    val (glyph, tone) = when (resolved) {
        Settlement.Granted, Settlement.GrantedForChat, Settlement.Remembered, Settlement.Replied, Settlement.WentAhead ->
            Mark.Tick to look.live
        Settlement.Refused, Settlement.Lapsed -> Mark.Close to look.stop
        Settlement.KeptDrafting -> Mark.Close to look.muted
        Settlement.RepliedOnComputer, Settlement.RepliedElsewhere, Settlement.Shut -> Mark.Caret to look.muted
    }
    val base = when (resolved) {
        Settlement.Granted -> stringResource(Str.permitted)
        Settlement.GrantedForChat -> stringResource(Str.chat_permitted, stringResource(approvalSessionWord(item.function)))
        Settlement.Remembered ->
            if (item.permitId == null) stringResource(Str.forever_permitted, "${item.function}(${item.subline.substringBefore(' ')} …)")
            else stringResource(Str.forever_permitted_brief)
        Settlement.Refused -> stringResource(Str.refused)
        Settlement.Lapsed -> stringResource(Str.refused_expiry)
        Settlement.Replied -> stringResource(Str.replied)
        Settlement.WentAhead -> stringResource(Str.plan_granted)
        Settlement.KeptDrafting -> stringResource(Str.retained_drafting)
        Settlement.RepliedOnComputer -> stringResource(Str.replied_on_computer)
        Settlement.RepliedElsewhere -> stringResource(Str.replied_elsewhere)
        Settlement.Shut -> stringResource(Str.permit_shut)
    }
    val elsewhere = resolved == Settlement.RepliedOnComputer || resolved == Settlement.RepliedElsewhere || resolved == Settlement.Shut
    val by = when {
        elsewhere -> null
        item.actor == "computer" -> stringResource(Str.by_computer)
        item.actor == "tty" -> stringResource(Str.by_tty)
        else -> null
    }
    val words = if (by != null) "$base $by" else base
    val detail = when (item.category) {
        PermitKind.Inquiry -> item.inquiries.firstOrNull()?.inquiry ?: item.subline
        PermitKind.Proposal -> ""
        PermitKind.Call -> item.subline
    }.takeIf { it.isNotBlank() }

    val markContent: @Composable () -> Unit = { Emblem(glyph, size = 14.dp, color = tone) }
    val wordsContent: @Composable () -> Unit = { ApprovalText(words, look.strong, tone) }
    val detailContent: @Composable () -> Unit = { if (detail != null) ApprovalText(detail, code.body, look.dim) }
    Layout(
        contents = listOf(markContent, wordsContent, detailContent),
        modifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.padding(horizontal = look.side),
    ) { (markM, wordsM, detailM), c ->
        val width = c.maxWidth
        val gap = 8.dp.roundToPx()
        val least = 24.dp.roundToPx()
        val markP = markM.first().measure(Constraints())
        val avail = (width - markP.width - gap).coerceAtLeast(0)
        val detailMeasurable = detailM.firstOrNull()
        val wordsNatural = wordsM.first().maxIntrinsicWidth(Constraints.Infinity)
        val wordsW = if (detailMeasurable == null) avail else {
            val detailNatural = detailMeasurable.maxIntrinsicWidth(Constraints.Infinity)
            // The words keep at least half the row (or all they need); the detail takes the rest and wraps.
            minOf(wordsNatural, maxOf((avail * 0.5f).toInt(), avail - gap - detailNatural)).coerceAtLeast(0)
        }
        val wordsP = wordsM.first().measure(Constraints(maxWidth = wordsW))
        val detailX = markP.width + gap + wordsP.width + gap
        val detailP = detailMeasurable?.measure(Constraints(maxWidth = (width - detailX).coerceAtLeast(0)))
        val content = maxOf(wordsP.height, detailP?.height ?: 0, markP.height)
        val h = maxOf(content, least)
        val top = (h - content) / 2
        val firstLine = look.strong.lineHeight.roundToPx()
        layout(width, h) {
            markP.placeRelative(0, top + ((minOf(firstLine, wordsP.height) - markP.height) / 2).coerceAtLeast(0))
            wordsP.placeRelative(markP.width + gap, top)
            detailP?.placeRelative(detailX, top)
        }
    }
}

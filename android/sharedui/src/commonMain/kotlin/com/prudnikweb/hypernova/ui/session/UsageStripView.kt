package com.prudnikweb.hypernova.ui.session

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.ui.console.ConsoleLook
import com.prudnikweb.hypernova.ui.console.body
import com.prudnikweb.hypernova.ui.console.strong
import com.prudnikweb.hypernova.ui.components.Card
import com.prudnikweb.hypernova.ui.components.Mark
import com.prudnikweb.hypernova.ui.components.MarkFigure
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.ui.theme.LocalMovement
import com.prudnikweb.hypernova.ui.components.ModeBadge
import com.prudnikweb.hypernova.ui.components.LlmChip
import com.prudnikweb.hypernova.data.LlmNames
import com.prudnikweb.hypernova.ui.home.LlmWeekMeters
import com.prudnikweb.hypernova.ui.theme.Easing
import com.prudnikweb.hypernova.data.Plural
import com.prudnikweb.hypernova.data.Chat
import com.prudnikweb.hypernova.data.ChatSpend
import com.prudnikweb.hypernova.ui.components.ConditionChip
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.ui.components.UsageMeter
import com.prudnikweb.hypernova.ui.components.UsageMeterCompact
import com.prudnikweb.hypernova.data.AllowanceRefresh
import com.prudnikweb.hypernova.data.UsageWindow
import com.prudnikweb.hypernova.data.compactCount
import com.prudnikweb.hypernova.ui.theme.consoleCodeLook
import com.prudnikweb.hypernova.ui.components.kitLook
import com.prudnikweb.hypernova.ui.platform.pluralStringResource
import com.prudnikweb.hypernova.ui.fx.rememberTimeLeftNow
import com.prudnikweb.hypernova.ui.platform.stringResource
import com.prudnikweb.hypernova.ui.components.usageSaid
import com.prudnikweb.hypernova.ui.platform.wordsNow

// Sizes of the strip, picked for "Console, spaced".
private val StripTarget = 48.dp
private val StripPartGap = 16.dp
private val StripInnerGap = 6.dp
private val StripRingSize = 16.dp
private val StripMeterBar = 32.dp
private val StripFadeMost = 18.dp
private val StripCompactGap = 8.dp
private val StripBranchSize = 12.dp
private val DetailsGap = 12.dp
private val DetailsNoteGap = 8.dp

/**
 * The strip of facts over the desktop's chat: the parts the owner chose ([rememberStripFacts]) on one line inside the kit's
 * card, which is one target that opens the session's sheet ([onOpen]) and speaks the facts' sentence (with [more] at its end)
 * for all its parts. A line too long for the width scrolls sideways and fades at an edge with more beyond it. The agents' part
 * is a target of its own ([onAgents], also offered to screen readers as the card's custom action). When the context is full
 * enough, and the session isn't Codex, a Compact button ([onCompact]) follows the card.
 */
@Composable
internal fun AllowanceStrip(hub: Station, session: Chat, usage: ChatSpend, agents: Int, git: SheetGit?,
    onCompact: () -> Unit, onOpen: () -> Unit, onAgents: () -> Unit, more: String, modifier: Modifier = Modifier) {
    val look = kitLook()
    val facts = rememberStripFacts(hub, session, usage, agents, git, more)
    val latestAgents by rememberUpdatedState(onAgents)
    val agentsLabel = stringResource(Str.top_bar_agents_open)
    val withAgents = TopBarItem.AGENTS in facts.parts
    val pct = facts.pct
    val compact = pct != null && pct >= SQUEEZE_AT && !session.codex
    val scroll = rememberScrollState()

    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Card(
            modifier = Modifier
                .weight(1f)
                .heightIn(min = StripTarget)
                .semantics {
                    contentDescription = facts.said
                    if (withAgents) customActions = listOf(CustomAccessibilityAction(agentsLabel) { latestAgents(); true })
                },
            onClick = onOpen,
            onClickLabel = stringResource(Str.session_sheet_open),
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = StripTarget)
                    .stripEdgeFade(scroll)
                    .horizontalScroll(scroll),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                var first = true
                for (part in facts.parts) {
                    if (!stripPartShows(part, facts, agents, git)) continue
                    if (!first) Spacer(Modifier.width(StripPartGap))
                    first = false
                    StripPart(part, facts, look, session, usage, agents, git, onAgents)
                }
            }
        }
        if (compact) {
            Spacer(Modifier.width(StripCompactGap))
            StripCompactKey(look, onCompact)
        }
    }
}

/** Whether [part] draws anything now, so that a part with nothing to show takes no gap either. */
private fun stripPartShows(part: TopBarItem, facts: StripFacts, agents: Int, git: SheetGit?): Boolean = when (part) {
    TopBarItem.EFFORT -> facts.effort != null
    TopBarItem.AGENTS -> agents > 0 || facts.facts.shells > 0
    TopBarItem.WEEK_PACE -> facts.facts.weekPace != null
    TopBarItem.GIT -> git != null
    TopBarItem.MODEL_WEEK -> facts.week != null && facts.weekWindow != null
    else -> true
}

/** A part kept out of a screen reader's way: its own merged node, hidden (the card speaks for it). */
private val StripSilent: Modifier = Modifier.semantics(mergeDescendants = true) { hideFromAccessibility() }

/** One part of the strip, as the table in the specification draws it. */
@Composable
private fun StripPart(
    part: TopBarItem, facts: StripFacts, look: ConsoleLook, session: Chat, usage: ChatSpend, agents: Int, git: SheetGit?,
    onAgents: () -> Unit,
) {
    val words = look.body
    val figures = consoleCodeLook(look).body
    when (part) {
        TopBarItem.CONTEXT -> StripRow {
            ContextHalo(facts.pct, size = StripRingSize)
            Spacer(Modifier.width(StripInnerGap))
            val pct = facts.pct
            val share = if (pct == null) "—" else (if (usage.windowExact) "" else "≈") + stringResource(Str.pct_value, pct)
            StripWord(share, figures, haloColor(pct))
        }
        TopBarItem.MODE -> Box(StripSilent) { ModeBadge(session.permissionLevel, facts.mode, color = look.muted) }
        TopBarItem.EFFORT -> facts.effort?.let { StripRow { StripWord(it.lowercase(), words, look.muted) } }
        TopBarItem.FIVE_HOUR -> Box(StripSilent) {
            UsageMeterCompact(stringResource(Str.allowance_fivehr_brief), facts.five, barWidth = StripMeterBar)
        }
        TopBarItem.SEVEN_DAY -> Box(StripSilent) {
            UsageMeterCompact(stringResource(Str.usage_seven_short), facts.seven, barWidth = StripMeterBar)
        }
        TopBarItem.MODEL -> Box(StripSilent) { LlmChip(LlmNames.short(facts.model)) }
        TopBarItem.TOKENS -> Box(StripSilent) { MarkFigure(Mark.Coin, compactCount(wordsNow(), usage.units)) }
        TopBarItem.COST -> StripRow { StripWord(costWords(usage), figures, look.muted) }
        TopBarItem.AGENTS -> StripAgentsKey(agents, facts.facts.shells, words, onAgents)
        TopBarItem.TURN -> Box(StripSilent) { MarkFigure(Mark.Hourglass, turnShort(facts.turnMs)) }
        TopBarItem.WEEK_PACE -> facts.facts.weekPace?.let { pace ->
            StripRow { StripWord(stringResource(Str.top_bar_week_pace, pace.day, pace.figure), words, look.muted) }
        }
        TopBarItem.GIT -> if (git != null) StripRow {
            StripBranchMark(look.dim)
            Spacer(Modifier.width(StripInnerGap))
            StripWord(git.branch ?: stringResource(Str.session_sheet_detached), figures, look.muted)
            if (git.linesChanged) {
                val (added, removed) = lineCounts(git.add, git.del)
                Spacer(Modifier.width(StripInnerGap))
                StripWord(added, figures, look.live)
                Spacer(Modifier.width(StripInnerGap))
                StripWord(removed, figures, look.stop)
            }
        }
        TopBarItem.MODEL_WEEK -> {
            val week = facts.week
            val window = facts.weekWindow
            if (week != null && window != null) Box(StripSilent) {
                UsageMeterCompact(week.shortLabel, window, barWidth = StripMeterBar, resetText = facts.weekAt)
            }
        }
    }
}

/** A part's pieces side by side, centred on the line, silent. */
@Composable
private fun StripRow(content: @Composable RowScope.() -> Unit) {
    Row(StripSilent, verticalAlignment = Alignment.CenterVertically, content = content)
}

/** Words on one line, whole: never wrapped or cut (the line scrolls instead). */
@Composable
private fun StripWord(text: String, style: TextStyle, color: Color) {
    BasicText(AnnotatedString(text), style = style.copy(color = color), softWrap = false, maxLines = 1)
}

/** The agents' part: its own button target, at least 48dp tall, with the agents' and the shells' counts. */
@Composable
private fun StripAgentsKey(agents: Int, shells: Int, style: TextStyle, onAgents: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val held by source.collectIsPressedAsState()
    val tone = if (held) Hue.highlight else Hue.highlightDim
    Row(
        Modifier
            .heightIn(min = StripTarget)
            .widthIn(min = StripTarget)
            .clickable(source, indication = null, role = Role.Button, onClick = onAgents)
            .semantics { hideFromAccessibility() },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        if (agents > 0) StripWord(pluralStringResource(Plural.top_bar_agents, agents, agents), style, tone)
        if (agents > 0 && shells > 0) Spacer(Modifier.width(StripInnerGap * 2))
        if (shells > 0) StripWord(pluralStringResource(Plural.top_bar_shells, shells, shells), style, tone)
    }
}

/** A quiet branch mark: two rings joined by a line, a third to one side joined to it by a curve. */
@Composable
private fun StripBranchMark(color: Color) {
    Canvas(Modifier.size(StripBranchSize)) {
        val w = size.width
        val h = size.height
        val r = w * 0.14f
        val line = Stroke(width = 1.dp.toPx(), cap = StrokeCap.Round)
        val trunkX = w * 0.28f
        val top = Offset(trunkX, r + 0.5f)
        val bottom = Offset(trunkX, h - r - 0.5f)
        val side = Offset(w - r - 0.5f, h * 0.32f)
        drawCircle(color, r, top, style = line)
        drawCircle(color, r, bottom, style = line)
        drawCircle(color, r, side, style = line)
        drawLine(color, Offset(trunkX, top.y + r), Offset(trunkX, bottom.y - r), line.width, StrokeCap.Round)
        val curve = Path().apply {
            moveTo(side.x, side.y + r)
            cubicTo(side.x, h * 0.7f, trunkX, h * 0.55f, trunkX, bottom.y - r)
        }
        drawPath(curve, color, style = line)
    }
}

/** Compact: a 48dp-tall button target around a square box washed faintly with `ask` and outlined in it. */
@Composable
private fun StripCompactKey(look: ConsoleLook, onCompact: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val held by source.collectIsPressedAsState()
    Box(
        Modifier
            .heightIn(min = StripTarget)
            .widthIn(min = StripTarget)
            .clickable(source, indication = null, role = Role.Button, onClick = onCompact),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .background(look.ask.copy(alpha = if (held) 0.22f else 0.1f))
                .border(1.dp, look.ask)
                .padding(horizontal = 10.dp, vertical = 6.dp),
            contentAlignment = Alignment.Center,
        ) {
            BasicText(AnnotatedString(stringResource(Str.thread_condense)), style = look.strong.copy(color = look.ask), softWrap = false)
        }
    }
}

/** Fades the line out at an edge with more beyond it, over about 18dp (at most a third of the width). */
private fun Modifier.stripEdgeFade(scroll: ScrollState): Modifier =
    graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
        .drawWithContent {
            drawContent()
            val fade = StripFadeMost.toPx().coerceAtMost(size.width / 3f)
            if (fade <= 0f) return@drawWithContent
            val beforeStart = scroll.value > 0
            val beyondEnd = scroll.value < scroll.maxValue
            val rtl = layoutDirection == LayoutDirection.Rtl
            if (if (rtl) beyondEnd else beforeStart) {
                drawRect(
                    Brush.horizontalGradient(listOf(Color.Black, Color.Transparent), startX = 0f, endX = fade),
                    topLeft = Offset.Zero, size = Size(fade, size.height), blendMode = BlendMode.DstOut,
                )
            }
            if (if (rtl) beforeStart else beyondEnd) {
                drawRect(
                    Brush.horizontalGradient(listOf(Color.Transparent, Color.Black), startX = size.width - fade, endX = size.width),
                    topLeft = Offset(size.width - fade, 0f), size = Size(fade, size.height), blendMode = BlendMode.DstOut,
                )
            }
        }

/**
 * A ring showing the context's share: a [size]-square circle whose track is drawn [stroke] wide, and over it, when [pct] is
 * known and above 0, an arc from the top, clockwise, for the share (never less than a sliver), easing to each new value.
 * It has no semantics: whatever shows it says the share.
 */
@Composable
internal fun ContextHalo(pct: Int?, size: Dp, stroke: Dp = 2.dp) {
    val shown = pct != null && pct > 0
    val target = if (shown) (pct.coerceIn(0, 100) / 100f).coerceAtLeast(0.02f) else 0f
    val spec = if (LocalMovement.current.subdued) snap() else tween<Float>(Easing.PART, easing = Easing.Swift)
    val share by animateFloatAsState(target, spec, label = "context share")
    val tone = haloColor(pct)
    Canvas(Modifier.size(size)) {
        val w = stroke.toPx()
        val inset = w / 2f
        val box = Size(this.size.width - w, this.size.height - w)
        drawArc(Hue.ruleStrong, 0f, 360f, false, Offset(inset, inset), box, style = Stroke(w))
        if (shown && share > 0f) {
            val sweep = share.coerceAtLeast(0.02f).coerceAtMost(1f) * 360f
            drawArc(tone, -90f, sweep, false, Offset(inset, inset), box, style = Stroke(w, cap = StrokeCap.Round))
        }
    }
}

/**
 * The mark for calls refused while nobody answered: one button target at least 48dp tall that opens them ([onClick]), heard
 * as how many were refused (nothing inside is heard), showing a status chip with the [count].
 */
@Composable
internal fun BlockedMark(count: Int, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val said = pluralStringResource(Plural.blocked_mark_said, count, count)
    Box(
        modifier
            .heightIn(min = StripTarget)
            .widthIn(min = StripTarget)
            .clickable(
                remember { MutableInteractionSource() }, indication = null,
                onClickLabel = stringResource(Str.blocked_mark_open), role = Role.Button, onClick = onClick,
            )
            .semantics { contentDescription = said },
        contentAlignment = Alignment.Center,
    ) {
        Box(StripSilent) { ConditionChip(pluralStringResource(Plural.blocked_chip, count, count), Hue.caution) }
    }
}

/**
 * The plan's usage in the session's sheet: the five-hour meter (when the plan reports one), the weekly meter, each model's
 * own week, and a note saying the windows are shared by every session. Asks for fresh numbers once when it first shows.
 */
@Composable
internal fun UsageDetails(hub: Station) {
    LaunchedEffect(Unit) { AllowanceRefresh.request() }
    val look = kitLook()
    val usage = hub.allowance
    val now = rememberTimeLeftNow(usage.shortRefillTime, usage.weeklyRefillTime)
    Column(Modifier.fillMaxWidth()) {
        if (usage.fiveHourReported) {
            val five = UsageWindow.fiveHour(usage, now)
            UsageMeter(stringResource(Str.short_span), five, usageSaid(stringResource(Str.allowance_naming_fivehr), five))
            Spacer(Modifier.height(DetailsGap))
        }
        val seven = UsageWindow.sevenDay(usage, now)
        UsageMeter(stringResource(Str.week_span), seven, usageSaid(stringResource(Str.allowance_naming_sevenday), seven))
        if (usage.perLlm.isNotEmpty()) Spacer(Modifier.height(DetailsGap))
        LlmWeekMeters(usage.perLlm, now, gap = DetailsGap)
        Spacer(Modifier.height(DetailsNoteGap))
        BasicText(AnnotatedString(stringResource(Str.thread_plan_remark)), style = look.body.copy(color = look.dim), softWrap = true)
    }
}

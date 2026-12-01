package com.prudnikweb.hypernova.ui.session

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.prudnikweb.hypernova.data.IdentityText
import com.prudnikweb.hypernova.ui.components.Liveliness
import com.prudnikweb.hypernova.data.HoldUp
import com.prudnikweb.hypernova.ui.components.Button
import com.prudnikweb.hypernova.ui.components.ButtonKind
import com.prudnikweb.hypernova.ui.components.Card
import com.prudnikweb.hypernova.ui.components.CheckRow
import com.prudnikweb.hypernova.ui.components.Mark
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.ui.theme.Prose
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.ui.components.Emblem
import com.prudnikweb.hypernova.ui.theme.CodeFont
import com.prudnikweb.hypernova.ui.components.KitScreen
import com.prudnikweb.hypernova.ui.components.ListRow
import com.prudnikweb.hypernova.ui.LocalLifeScope
import androidx.compose.ui.platform.LocalContext
import com.prudnikweb.hypernova.ui.LocalLauncher
import com.prudnikweb.hypernova.ui.LocalFlash
import com.prudnikweb.hypernova.ui.components.Orb
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.ui.components.Ribbon
import com.prudnikweb.hypernova.data.Chat
import com.prudnikweb.hypernova.ui.home.AuthPanel
import com.prudnikweb.hypernova.ui.components.SwitchRow
import com.prudnikweb.hypernova.data.Dialog
import com.prudnikweb.hypernova.ui.theme.Lettering
import com.prudnikweb.hypernova.ui.components.engineName
import com.prudnikweb.hypernova.ui.home.proceedLabel
import com.prudnikweb.hypernova.data.sparePick
import com.prudnikweb.hypernova.ui.components.kitLook
import androidx.compose.ui.res.stringResource
import com.prudnikweb.hypernova.data.strings

// ─── The contract ───────────────────────────────────────────────────────────

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun StalledCard(hub: Station, s: Chat, b: HoldUp, onMoved: (String) -> Unit) {
    val res = LocalContext.current.strings
    val opener = LocalLauncher.current
    val now = System.currentTimeMillis()
    val provider = hub.backends.firstOrNull { it.ref == s.backendRef }
    val name = provider?.name ?: s.llm
    val other = if (s.codex) null else hub.backends.sparePick(hub.identity, s.backendRef, now)

    if (!s.codex && b.takenByLimitCard()) {
        CapCard(hub, s, b, other, onMoved)
        return
    }
    val act = rememberBlockAct(onMoved)

    val title = when {
        b.unavailable() -> stringResource(R.string.blocked_model_unavailable)
        b.cause == HoldUp.CAP || b.cause == HoldUp.LLM -> stringResource(R.string.blocked_limit, IdentityText.caption(res, b, hub.identity))
        b.cause == HoldUp.SIGNED_OUT -> stringResource(R.string.blocked_signed_out)
        b.cause == HoldUp.PLAN_ABSENT -> stringResource(R.string.blocked_no_plan)
        b.cause == HoldUp.PAUSED_NOW -> stringResource(R.string.blocked_on_hold)
        b.cause == HoldUp.CREDIT_OUT -> stringResource(R.string.blocked_no_credit)
        else -> stringResource(R.string.blocked_provider, name)
    }

    val autoResumeAt = b.wakeTime
    val resetsAt = b.refillTime
    val line: String? = when {
        autoResumeAt != null && autoResumeAt > now -> stringResource(R.string.blocked_carries_on, IdentityText.atTimeText(res, autoResumeAt, now))
        resetsAt != null && resetsAt > now -> stringResource(R.string.blocked_back, IdentityText.atTimeText(res, resetsAt, now))
        b.cause == HoldUp.BACKEND -> provider?.standing?.content?.takeIf { it.isNotBlank() } ?: b.content.takeIf { it.isNotBlank() }
        b.unavailable() -> stringResource(blockedLineId(b.content))
        else -> null
    }
    val resume = if (s.codex) null else b.pickUp?.takeIf { it.scheduled || it.inactive }

    KitScreen {
        Card(Modifier.fillMaxWidth(), edge = if (b.yourMove) Hue.caution else Hue.highlight) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Prose(title, Modifier.fillMaxWidth(), style = Lettering.headline, color = Hue.text)
                if (resume != null) {
                    CarryOnLine(hub, s, resume, amber = b.yourMove, resetsAt = b.refillTime, onMoved = onMoved)
                } else if (line != null) {
                    Prose(line, Modifier.fillMaxWidth(), style = Lettering.codeSmall, color = if (b.yourMove) Hue.caution else Hue.highlightDim)
                }
                if (b.cause == HoldUp.SIGNED_OUT) {
                    AuthPanel(hub, hub.computer.name, Modifier.fillMaxWidth(), more = {
                        if (other != null) {
                            Button(proceedLabel(other), onClick = { act.go { hub.moveBackend(s.ref, other.ref) } })
                        } else {
                            Button(stringResource(R.string.account_add_provider), onClick = { opener.providers() }, glyph = Mark.Add)
                        }
                    })
                } else {
                    val ways = blockedWays(b.cause, s.codex, other != null)
                    if (ways.isNotEmpty()) {
                        FlowRow(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            for (way in ways) when (way) {
                                BlockWay.SwitchModel -> {
                                    val model = otherLlm(hub, b)
                                    val locale = res.locale
                                    Button(
                                        stringResource(R.string.account_switch_model, model.replaceFirstChar { it.uppercase(locale) }),
                                        onClick = { act.go { hub.changeLlm(s.ref, model).map { s.ref } } },
                                        kind = ButtonKind.Main,
                                    )
                                }
                                BlockWay.OtherMain, BlockWay.OtherOutline -> if (other != null) Button(
                                    proceedLabel(other),
                                    onClick = { act.go { hub.moveBackend(s.ref, other.ref) } },
                                    kind = if (way == BlockWay.OtherMain) ButtonKind.Main else ButtonKind.Outline,
                                )
                                BlockWay.AddProvider -> Button(stringResource(R.string.account_add_provider), onClick = { opener.providers() }, glyph = Mark.Add)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun HaltedCard(busy: Boolean, codex: Boolean, onContinue: () -> Unit) {
    KitScreen {
        Card(Modifier.fillMaxWidth(), edge = Hue.caution) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Prose(stringResource(R.string.paused_title), Modifier.fillMaxWidth(), style = Lettering.headline, color = Hue.text)
                Prose(stringResource(R.string.paused_body, engineName(codex)), Modifier.fillMaxWidth(), style = Lettering.fine, color = Hue.textMuted)
                Button(
                    stringResource(R.string.continue_session), onContinue, Modifier.fillMaxWidth(),
                    kind = ButtonKind.Main, enabled = !busy, glyph = Mark.Run,
                )
            }
        }
    }
}

@Composable
internal fun ChoicesCard(menu: Dialog, onPick: (Int?, Boolean) -> Unit, onOpen: () -> Unit, onStep: (move: Int?, step: Int?) -> Unit = { _, _ -> }) {
    var alt by remember(menu.ref) { mutableStateOf(false) }
    val sentState: MutableState<Int?> = remember(menu.ref, if (menu.checklist) menu.alternatives else null) { mutableStateOf(null) }
    var sent by sentState
    var expanded by remember(menu.ref) { mutableStateOf(false) }

    // What's on its way frees the card by itself after a while.
    val current = sent
    LaunchedEffect(sentState, current) {
        if (current != null) {
            delay(SENT_HOLD_MS)
            if (sentState.value == current) sentState.value = null
        }
    }

    val pick by rememberUpdatedState(onPick)
    val step by rememberUpdatedState(onStep)
    val submit = if (menu.checklist) menu.submit?.takeIf { it in menu.alternatives.indices } else null
    val free = sent == null

    fun press(i: Int, check: Boolean) {
        if (sent != null) return
        sent = i
        pick(i, if (check) false else alt)
    }

    fun stepTo(move: Int?, to: Int?) {
        if (sent != null) return
        sent = STEP_SENT
        step(move, to)
    }

    KitScreen {
        Card(Modifier.fillMaxWidth(), edge = Hue.caution) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Ribbon(stringResource(R.string.menu_in_terminal), activity = Liveliness.Urgent, line = false)

                menu.steps?.let { steps -> MenuStepsRow(steps, free, ::stepTo) }

                menu.heading?.let { Prose(it, Modifier.fillMaxWidth(), style = Lettering.headline, color = Hue.text) }

                if (menu.mainText.isNotEmpty()) MenuBodyText(menu.mainText.joinToString("\n"), expanded) { expanded = !expanded }

                Column(
                    Modifier.fillMaxWidth().heightIn(max = thirdOfScreen()).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    menu.alternatives.forEachIndexed { i, option ->
                        if (i == submit) return@forEachIndexed
                        val onItsWay = sent == i
                        val enabled = free || onItsWay
                        if (menu.checklist && option.checked != null) {
                            CheckRow(
                                title = option.caption,
                                checked = option.checked == true,
                                onChange = { press(i, check = true) },
                                detail = option.subline,
                                enabled = enabled,
                                lead = if (onItsWay) { _ -> Orb(Liveliness.Busy) } else null,
                            )
                        } else {
                            MenuNumberedRow(option, optionNumber(i, menu.checklist, submit), onItsWay, enabled) { press(i, check = false) }
                        }
                    }
                }

                if (submit != null) {
                    Button(
                        menu.alternatives[submit].caption, onClick = { press(submit, check = true) }, Modifier.fillMaxWidth(),
                        kind = ButtonKind.Main, enabled = free,
                    )
                }

                if (menu.beyondShown) Prose(stringResource(R.string.menu_more), Modifier.fillMaxWidth(), style = Lettering.fine, color = Hue.textDim)

                menu.alternate?.let { a ->
                    SwitchRow(a.caption.replaceFirstChar { it.uppercase(LocalContext.current.strings.locale) }, checked = alt, onChange = { alt = it })
                }

                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (menu.backOut) {
                        Button(
                            stringResource(R.string.cancel),
                            onClick = { if (sent == null) { sent = CANCEL_SENT; pick(null, false) } },
                            Modifier.weight(1f),
                            kind = ButtonKind.Quiet,
                        )
                    }
                    Button(
                        stringResource(if (menu.backOut) R.string.menu_open_terminal else R.string.open_terminal),
                        onClick = onOpen,
                        Modifier.weight(1f),
                        glyph = Mark.Tty,
                    )
                }
            }
        }
    }
}

@Composable
internal fun PendingCard(codex: Boolean, onOpen: () -> Unit) {
    KitScreen {
        Card(Modifier.fillMaxWidth(), edge = Hue.caution) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Prose(stringResource(R.string.waiting_terminal_title, engineName(codex)), Modifier.fillMaxWidth(), style = Lettering.headline, color = Hue.text)
                Prose(stringResource(R.string.waiting_terminal_body), Modifier.fillMaxWidth(), style = Lettering.fine, color = Hue.textMuted)
                Button(stringResource(R.string.open_terminal), onOpen, Modifier.fillMaxWidth(), kind = ButtonKind.Main, glyph = Mark.Tty)
            }
        }
    }
}

// ─── Inside: the blocked card ───────────────────────────────────────────────

/** The line for a model that isn't available, by the agent's [text]. */
private fun blockedLineId(text: String): Int = when {
    text.contains("not available", ignoreCase = true) -> R.string.blocked_model_not_on_plan
    text.contains("credit", ignoreCase = true) -> R.string.blocked_model_needs_credits
    text.contains("limit", ignoreCase = true) -> R.string.blocked_model_at_limit
    else -> R.string.blocked_model_not_on_plan
}

/** The blocked card's buttons (not signed out), each naming its button and kind. */
private enum class BlockWay { SwitchModel, OtherMain, OtherOutline, AddProvider }

private fun blockedWays(kind: String, codex: Boolean, hasOther: Boolean): List<BlockWay> {
    val ways = mutableListOf<BlockWay>()
    val model = kind == HoldUp.LLM
    if (model && !codex) ways += BlockWay.SwitchModel
    if (hasOther) ways += if (model) BlockWay.OtherOutline else BlockWay.OtherMain
    else if (!model && !codex) ways += BlockWay.AddProvider
    return ways
}

/** One action that moves the conversation at a time, on the app's scope. */
@Stable
private class BlockAct(private val scope: CoroutineScope, private val toast: (String) -> Unit, private val moved: () -> (String) -> Unit) {
    var busy by mutableStateOf(false)
        private set

    fun go(call: suspend () -> Result<String>) {
        if (busy) return
        busy = true
        scope.launch {
            val result = try {
                call()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Result.failure(e)
            } finally {
                busy = false
            }
            result.fold({ moved()(it) }, { toast(it.message ?: "") })
        }
    }
}

@Composable
private fun rememberBlockAct(onMoved: (String) -> Unit): BlockAct {
    val scope = LocalLifeScope.current
    val toast = rememberUpdatedState(LocalFlash.current)
    val moved = rememberUpdatedState(onMoved)
    return remember(scope) { BlockAct(scope, { toast.value(it) }, { moved.value }) }
}

// ─── Inside: the terminal's menu ────────────────────────────────────────────

private const val SENT_HOLD_MS = 4_000L
private const val CANCEL_SENT = -1
private const val STEP_SENT = -2
private const val BODY_FOLDED_LINES = 4

/** The number the terminal gives option [i]: a checklist's submit item isn't counted. */
private fun optionNumber(i: Int, checklist: Boolean, submit: Int?): Int =
    if (checklist && submit != null && i > submit) i else i + 1

/** About a third of the screen's height, for the options' scrolling column. */
@Composable
private fun thirdOfScreen(): Dp {
    val height = LocalWindowInfo.current.containerSize.height
    val third = with(LocalDensity.current) { (height / 3).toDp() }
    return if (height > 0) third.coerceAtLeast(160.dp) else 280.dp
}

/**
 * The menu's body, folded to [BODY_FOLDED_LINES] lines unless [expanded]. It is a tap target only when it is long
 * enough to fold (so never a short target that does nothing). The host's text draws in the Console look's face, which
 * Prose doesn't let us measure, so the line count is measured in a monospaced face at a little less than the width:
 * it errs toward offering the fold, never toward hiding words that can't be unfolded.
 */
@Composable
private fun MenuBodyText(text: String, expanded: Boolean, onToggle: () -> Unit) {
    val tap = remember { MutableInteractionSource() }
    val measurer = rememberTextMeasurer()
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val width = (constraints.maxWidth * 0.9f).toInt().coerceAtLeast(1)
        val foldable = remember(text, width, measurer) {
            text.lines().size > BODY_FOLDED_LINES ||
                measurer.measure(text, Lettering.fine.copy(fontFamily = CodeFont), constraints = Constraints(maxWidth = width)).lineCount > BODY_FOLDED_LINES
        }
        Prose(
            text,
            Modifier
                .fillMaxWidth()
                .animateContentSize()
                .then(if (foldable || expanded) Modifier.clickable(interactionSource = tap, indication = null, onClick = onToggle) else Modifier),
            style = Lettering.fine,
            color = Hue.textMuted,
            maxLines = if (expanded) Int.MAX_VALUE else BODY_FOLDED_LINES,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun MenuNumberedRow(option: Dialog.Choice, number: Int, onItsWay: Boolean, enabled: Boolean, onPress: () -> Unit) {
    val currentWord = stringResource(R.string.menu_current)
    ListRow(
        title = option.caption,
        modifier = if (option.selected) Modifier.semantics { selected = true; stateDescription = currentWord } else Modifier,
        detail = option.subline,
        onClick = onPress,
        chevron = false,
        enabled = enabled,
        trailing = if (option.selected) { { Emblem(Mark.Tick, color = Hue.highlight) } } else null,
        lead = { _ ->
            if (onItsWay) Orb(Liveliness.Busy) else Prose(number.toString(), style = Lettering.codeSmall, color = Hue.caution)
        },
    )
}

@Composable
private fun MenuStepsRow(steps: Dialog.Steps, free: Boolean, onStep: (move: Int?, to: Int?) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Button(stringResource(R.string.back), onClick = { onStep(-1, null) }, kind = ButtonKind.Quiet, enabled = free)
        Row(
            Modifier.weight(1f).horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            val names = steps.labels + stringResource(R.string.menu_step_submit)
            names.forEachIndexed { i, name ->
                MenuStepChip(name, answered = steps.answered.getOrElse(i) { false }, free = free) { onStep(null, i) }
            }
        }
        Button(stringResource(R.string.ask_next), onClick = { onStep(1, null) }, kind = ButtonKind.Quiet, enabled = free)
    }
}

@Composable
private fun MenuStepChip(name: String, answered: Boolean, free: Boolean, onTap: () -> Unit) {
    val tap = remember { MutableInteractionSource() }
    Row(
        Modifier
            .heightIn(min = 48.dp)
            .border(1.dp, if (answered) Hue.caution.copy(alpha = 0.66f) else kitLook().line)
            .clickable(
                interactionSource = tap,
                indication = null,
                enabled = free,
                onClickLabel = stringResource(R.string.menu_step_said, name),
                role = Role.Tab,
                onClick = onTap,
            )
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (answered) Emblem(Mark.Tick, color = Hue.caution)
        Prose(name, style = Lettering.fine, color = if (answered) Hue.text else Hue.textMuted)
    }
}

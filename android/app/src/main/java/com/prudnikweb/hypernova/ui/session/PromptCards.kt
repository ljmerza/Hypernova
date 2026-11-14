@file:OptIn(ExperimentalLayoutApi::class)

package com.prudnikweb.hypernova.ui.session

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.prudnikweb.hypernova.data.AccountWords
import com.prudnikweb.hypernova.ui.components.Activity
import com.prudnikweb.hypernova.data.Blocked
import com.prudnikweb.hypernova.ui.components.Button
import com.prudnikweb.hypernova.ui.components.ButtonKind
import com.prudnikweb.hypernova.ui.components.Card
import com.prudnikweb.hypernova.ui.components.CheckRow
import com.prudnikweb.hypernova.ui.components.Glyph
import com.prudnikweb.hypernova.ui.theme.HN
import com.prudnikweb.hypernova.ui.theme.HText
import com.prudnikweb.hypernova.data.Hub
import com.prudnikweb.hypernova.ui.components.Icon
import com.prudnikweb.hypernova.ui.components.KitScreen
import com.prudnikweb.hypernova.ui.components.ListRow
import com.prudnikweb.hypernova.ui.LocalAppScope
import androidx.compose.ui.platform.LocalContext
import com.prudnikweb.hypernova.ui.LocalOpener
import com.prudnikweb.hypernova.ui.LocalToast
import com.prudnikweb.hypernova.ui.components.Planet
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.ui.components.Seam
import com.prudnikweb.hypernova.data.Session
import com.prudnikweb.hypernova.ui.home.SignInPanel
import com.prudnikweb.hypernova.ui.components.SwitchRow
import com.prudnikweb.hypernova.data.TermMenu
import com.prudnikweb.hypernova.ui.theme.Type
import com.prudnikweb.hypernova.ui.components.agentName
import com.prudnikweb.hypernova.ui.home.continueLabel
import com.prudnikweb.hypernova.data.healthyOther
import com.prudnikweb.hypernova.ui.components.kitLook
import androidx.compose.ui.res.stringResource
import com.prudnikweb.hypernova.data.strings
import kotlin.coroutines.cancellation.CancellationException

// ─── Shared ─────────────────────────────────────────────────────────────────

@Composable
private fun Gap(h: Int) = Spacer(Modifier.height(h.dp))

/** One action at a time on the app's scope; [busy] while it's on its way. */
private class PromptAct(private val scope: CoroutineScope) {
    var busy by mutableStateOf(false)
        private set

    fun run(call: suspend () -> Result<String>, fail: (Throwable) -> Unit, ok: (String) -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            val result = try {
                call()
            } catch (e: CancellationException) {
                busy = false
                throw e
            } catch (e: Throwable) {
                Result.failure(e)
            }
            busy = false
            result.fold(ok, fail)
        }
    }
}

@Composable
private fun rememberPromptAct(onMoved: (String) -> Unit): (suspend () -> Result<String>) -> Unit {
    val scope = LocalAppScope.current
    val toast by rememberUpdatedState(LocalToast.current)
    val moved by rememberUpdatedState(onMoved)
    val act = remember(scope) { PromptAct(scope) }
    return { call -> act.run(call, fail = { toast(it.message ?: "") }, ok = { moved(it) }) }
}

private fun String.upperFirst(): String = replaceFirstChar { it.uppercase() }

// ─── BlockedCard ────────────────────────────────────────────────────────────

@Composable
internal fun BlockedCard(hub: Hub, s: Session, b: Blocked, onMoved: (String) -> Unit) {
    val now = System.currentTimeMillis()
    val other = if (s.codex) null else hub.providers.healthyOther(hub.account, s.providerId, now)
    if (!s.codex && b.takenByLimitCard()) {
        LimitCard(hub, s, b, other, onMoved)
        return
    }
    val res = LocalContext.current.strings
    val opener = LocalOpener.current
    val act = rememberPromptAct(onMoved)
    val provider = hub.providers.firstOrNull { it.id == s.providerId }

    val title = if (b.unavailable()) stringResource(R.string.blocked_model_unavailable) else when (b.kind) {
        Blocked.LIMIT, Blocked.MODEL -> stringResource(R.string.blocked_limit, AccountWords.label(res, b, hub.account))
        Blocked.LOGGED_OUT -> stringResource(R.string.blocked_signed_out)
        Blocked.NO_SUBSCRIPTION -> stringResource(R.string.blocked_no_plan)
        Blocked.ON_HOLD -> stringResource(R.string.blocked_on_hold)
        Blocked.NO_CREDIT -> stringResource(R.string.blocked_no_credit)
        else -> stringResource(R.string.blocked_provider, provider?.name ?: s.model)
    }

    val autoAt = b.autoResumeAt
    val resetsAt = b.resetsAt
    val line: String? = when {
        autoAt != null && autoAt > now -> stringResource(R.string.blocked_carries_on, AccountWords.atClock(res, autoAt, now))
        resetsAt != null && resetsAt > now -> stringResource(R.string.blocked_back, AccountWords.atClock(res, resetsAt, now))
        b.kind == Blocked.PROVIDER ->
            provider?.status?.text?.takeIf { it.isNotBlank() } ?: b.text.takeIf { it.isNotBlank() }
        b.unavailable() -> stringResource(
            when {
                b.text.contains("not available", ignoreCase = true) -> R.string.blocked_model_not_on_plan
                b.text.contains("credit", ignoreCase = true) -> R.string.blocked_model_needs_credits
                b.text.contains("limit", ignoreCase = true) -> R.string.blocked_model_at_limit
                else -> R.string.blocked_model_not_on_plan
            },
        )
        else -> null
    }

    KitScreen {
        Card(Modifier.fillMaxWidth(), edge = if (b.needsYou) HN.amber else HN.accent) {
            Column {
                HText(title, style = Type.heading, color = HN.ink)
                val resume = if (s.codex) null else b.resume
                if (resume != null && (resume.armed || resume.off)) {
                    Gap(4)
                    ResumeLine(hub, s, resume, amber = b.needsYou, resetsAt = b.resetsAt, onMoved = onMoved)
                } else if (line != null) {
                    Gap(4)
                    HText(line, style = Type.monoSmall, color = if (b.needsYou) HN.amber else HN.accentDim, maxLines = 2)
                }
                Gap(12)
                if (b.kind == Blocked.LOGGED_OUT) {
                    SignInPanel(hub, hub.mac.name, more = {
                        if (other != null) {
                            Button(continueLabel(other), onClick = { act { hub.switchProvider(s.id, other.id) } })
                        } else {
                            Button(stringResource(R.string.account_add_provider), onClick = { opener.providers() }, glyph = Glyph.Plus)
                        }
                    })
                } else {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        val model = b.kind == Blocked.MODEL
                        if (model && !s.codex) {
                            val target = otherModel(hub, b)
                            Button(
                                stringResource(R.string.account_switch_model, target.upperFirst()),
                                onClick = { act { hub.setModel(s.id, target).map { s.id } } },
                                kind = ButtonKind.Main,
                            )
                        }
                        if (other != null) {
                            Button(
                                continueLabel(other),
                                onClick = { act { hub.switchProvider(s.id, other.id) } },
                                kind = if (model) ButtonKind.Outline else ButtonKind.Main,
                            )
                        } else if (!model && !s.codex) {
                            Button(stringResource(R.string.account_add_provider), onClick = { opener.providers() }, glyph = Glyph.Plus)
                        }
                    }
                }
            }
        }
    }
}

// ─── PausedCard and WaitingCard ─────────────────────────────────────────────

@Composable
internal fun PausedCard(busy: Boolean, codex: Boolean, onContinue: () -> Unit) {
    KitScreen {
        Card(Modifier.fillMaxWidth(), edge = HN.amber) {
            Column {
                HText(stringResource(R.string.paused_title), style = Type.heading, color = HN.ink)
                Gap(4)
                HText(stringResource(R.string.paused_body, agentName(codex)), style = Type.small, color = HN.inkMuted)
                Gap(12)
                Button(
                    stringResource(R.string.continue_session),
                    onContinue,
                    Modifier.fillMaxWidth(),
                    kind = ButtonKind.Main,
                    enabled = !busy,
                    glyph = Glyph.Play,
                )
            }
        }
    }
}

@Composable
internal fun WaitingCard(codex: Boolean, onOpen: () -> Unit) {
    KitScreen {
        Card(Modifier.fillMaxWidth(), edge = HN.amber) {
            Column {
                HText(stringResource(R.string.waiting_terminal_title, agentName(codex)), style = Type.heading, color = HN.ink)
                Gap(4)
                HText(stringResource(R.string.waiting_terminal_body), style = Type.small, color = HN.inkMuted)
                Gap(12)
                Button(
                    stringResource(R.string.open_terminal),
                    onOpen,
                    Modifier.fillMaxWidth(),
                    kind = ButtonKind.Main,
                    glyph = Glyph.Terminal,
                )
            }
        }
    }
}

// ─── MenuCard ───────────────────────────────────────────────────────────────

/** How long a press freezes the card when the terminal doesn't answer. */
private const val SentHoldMs = 4_000L

@Composable
internal fun MenuCard(menu: TermMenu, onPick: (Int?, Boolean) -> Unit, onOpen: () -> Unit, onStep: (move: Int?, step: Int?) -> Unit = { _, _ -> }) {
    var alt by remember(menu.id) { mutableStateOf(false) }
    val checklist = menu.checklist
    val sentState: MutableState<Int?> = remember(menu.id, if (checklist) menu.options else null) { mutableStateOf(null) }
    var sent by sentState
    var expanded by remember(menu.id) { mutableStateOf(false) }
    val pick by rememberUpdatedState(onPick)
    val step by rememberUpdatedState(onStep)

    val sentNow = sent
    LaunchedEffect(sentState, sentNow) {
        if (sentNow != null) {
            delay(SentHoldMs)
            sentState.value = null
        }
    }

    val submit = if (checklist) menu.submit?.takeIf { it in menu.options.indices } else null
    val free = sent == null

    KitScreen {
        Card(Modifier.fillMaxWidth(), edge = HN.amber) {
            Column {
                Seam(stringResource(R.string.menu_in_terminal), activity = Activity.Alert, line = false)

                val steps = menu.steps
                if (steps != null) {
                    Gap(10)
                    StepsRow(steps, free) { move, at ->
                        sent = -2
                        step(move, at)
                    }
                }

                val title = menu.title
                if (title != null) {
                    Gap(10)
                    HText(title, style = Type.heading, color = HN.ink)
                }

                if (menu.body.isNotEmpty()) {
                    Gap(4)
                    HText(
                        menu.body.joinToString("\n"),
                        Modifier
                            .animateContentSize()
                            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { expanded = !expanded },
                        style = Type.small,
                        color = HN.inkMuted,
                        maxLines = if (expanded) Int.MAX_VALUE else 4,
                    )
                }

                Gap(12)
                Column(
                    Modifier.heightIn(max = 300.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    menu.options.forEachIndexed { i, option ->
                        if (i == submit) return@forEachIndexed
                        val onTheWay = sent == i
                        if (checklist && option.checked != null) {
                            CheckRow(
                                title = option.label,
                                checked = option.checked == true,
                                onChange = {
                                    if (sent == null) {
                                        sent = i
                                        pick(i, false)
                                    }
                                },
                                detail = option.detail,
                                enabled = free || onTheWay,
                                lead = if (onTheWay) { _ -> Planet(Activity.Live) } else null,
                            )
                        } else {
                            val number = if (submit != null && i > submit) i else i + 1
                            val currentWords = stringResource(R.string.menu_current)
                            ListRow(
                                title = option.label,
                                modifier = if (option.current) Modifier.semantics {
                                    selected = true
                                    stateDescription = currentWords
                                } else Modifier,
                                detail = option.detail,
                                onClick = {
                                    if (sent == null) {
                                        sent = i
                                        pick(i, alt)
                                    }
                                },
                                chevron = false,
                                enabled = free || onTheWay,
                                trailing = if (option.current) {
                                    { Icon(Glyph.Check, size = 13.dp, color = HN.accent) }
                                } else null,
                                lead = { _ ->
                                    if (onTheWay) Planet(Activity.Live)
                                    else HText(number.toString(), style = Type.monoSmall, color = HN.amber)
                                },
                            )
                        }
                    }
                }

                if (submit != null) {
                    Gap(10)
                    Button(
                        menu.options[submit].label,
                        onClick = {
                            if (sent == null) {
                                sent = submit
                                pick(submit, false)
                            }
                        },
                        Modifier.fillMaxWidth(),
                        kind = ButtonKind.Main,
                        enabled = free,
                    )
                }

                if (menu.more) {
                    Gap(8)
                    HText(stringResource(R.string.menu_more), style = Type.small, color = HN.inkDim)
                }

                val altKey = menu.alt
                if (altKey != null) {
                    Gap(6)
                    SwitchRow(altKey.label.upperFirst(), checked = alt, onChange = { alt = it })
                }

                Gap(12)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (menu.cancel) {
                        Button(
                            stringResource(R.string.cancel),
                            onClick = {
                                if (sent == null) {
                                    sent = -1
                                    pick(null, false)
                                }
                            },
                            Modifier.weight(1f),
                            kind = ButtonKind.Quiet,
                        )
                    }
                    Button(
                        stringResource(if (menu.cancel) R.string.menu_open_terminal else R.string.open_terminal),
                        onClick = onOpen,
                        Modifier.weight(1f),
                        glyph = Glyph.Terminal,
                    )
                }
            }
        }
    }
}

/** Back, one chip per question and Submit, Next: moving between a form's tabs. */
@Composable
private fun StepsRow(steps: TermMenu.Steps, free: Boolean, press: (Int?, Int?) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Button(
            stringResource(R.string.back),
            onClick = { if (free) press(-1, null) },
            kind = ButtonKind.Quiet,
            enabled = free,
        )
        Spacer(Modifier.width(6.dp))
        Row(
            Modifier.weight(1f).horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val names = steps.labels + stringResource(R.string.menu_step_submit)
            names.forEachIndexed { i, name ->
                StepChip(name, steps.answered.getOrElse(i) { false }, free) { press(null, i) }
            }
        }
        Spacer(Modifier.width(6.dp))
        Button(
            stringResource(R.string.ask_next),
            onClick = { if (free) press(1, null) },
            kind = ButtonKind.Quiet,
            enabled = free,
        )
    }
}

@Composable
private fun StepChip(name: String, answered: Boolean, free: Boolean, onClick: () -> Unit) {
    Row(
        Modifier
            .heightIn(min = 48.dp)
            .border(1.dp, if (answered) HN.amber.copy(alpha = 0.6f) else kitLook().line)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                enabled = free,
                onClickLabel = stringResource(R.string.menu_step_said, name),
                role = Role.Tab,
                onClick = onClick,
            )
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (answered) {
            Icon(Glyph.Check, size = 11.dp, color = HN.amber)
            Spacer(Modifier.width(5.dp))
        }
        HText(name, style = Type.small, color = if (answered) HN.ink else HN.inkMuted, maxLines = 1)
    }
}

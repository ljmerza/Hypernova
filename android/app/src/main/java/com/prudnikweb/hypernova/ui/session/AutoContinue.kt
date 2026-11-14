// Modified by Leonardo Merza, 2026. See NOTICE.
@file:OptIn(ExperimentalLayoutApi::class)

package com.prudnikweb.hypernova.ui.session

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import com.prudnikweb.hypernova.data.AccountWords
import com.prudnikweb.hypernova.data.Blocked
import com.prudnikweb.hypernova.ui.components.Button
import com.prudnikweb.hypernova.ui.components.ButtonKind
import com.prudnikweb.hypernova.ui.components.Card
import com.prudnikweb.hypernova.ui.components.Glyph
import com.prudnikweb.hypernova.ui.theme.HN
import com.prudnikweb.hypernova.ui.theme.HText
import com.prudnikweb.hypernova.data.Hub
import com.prudnikweb.hypernova.ui.components.KitScreen
import com.prudnikweb.hypernova.ui.LocalAppScope
import androidx.compose.ui.platform.LocalContext
import com.prudnikweb.hypernova.ui.LocalOpener
import com.prudnikweb.hypernova.ui.LocalToast
import com.prudnikweb.hypernova.data.Provider
import com.prudnikweb.hypernova.data.ProviderStatus
import com.prudnikweb.hypernova.data.ProviderWords
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.Resume
import com.prudnikweb.hypernova.data.Session
import com.prudnikweb.hypernova.ui.theme.Type
import com.prudnikweb.hypernova.ui.home.continueLabel
import com.prudnikweb.hypernova.data.openLink
import androidx.compose.ui.res.stringResource
import com.prudnikweb.hypernova.data.strings
import kotlin.coroutines.cancellation.CancellationException

/** The limit card takes this block: another provider's, or one that's over and waits for Continue. */
internal fun Blocked.takenByLimitCard(): Boolean = kind == Blocked.PROVIDER || resume?.ready == true

/** One request at a time on the app's scope; [busy] while it's on its way. */
private class LimitStep(private val scope: CoroutineScope) {
    var busy by mutableStateOf(false)
        private set

    /** Runs [call] unless one is on its way; a success goes to [ok], a failure (or a throw) to [fail]. */
    fun <T> run(call: suspend () -> Result<T>, fail: (Throwable) -> Unit, ok: (T) -> Unit) {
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

/** A card's one action that moves the conversation: success to [onMoved], failure toasted. */
@Composable
private fun rememberLimitAct(onMoved: (String) -> Unit): (suspend () -> Result<String>) -> Unit {
    val scope = LocalAppScope.current
    val toast by rememberUpdatedState(LocalToast.current)
    val moved by rememberUpdatedState(onMoved)
    val step = remember(scope) { LimitStep(scope) }
    return { call -> step.run(call, fail = { toast(it.message ?: "") }, ok = { moved(it) }) }
}

private fun whyRes(why: String?): Int? = when (why) {
    "far" -> R.string.resume_why_far
    "repeated" -> R.string.resume_why_repeated
    "setting" -> R.string.resume_why_setting
    "exited" -> R.string.resume_why_exited
    else -> null
}

@Composable
private fun ResumeSpace(h: Int) = Spacer(Modifier.height(h.dp))

@Composable
internal fun ResumeLine(hub: Hub, s: Session, r: Resume, amber: Boolean, resetsAt: Long?, onMoved: (String) -> Unit = {}) {
    if (!r.armed && !r.off) return
    val tone = if (amber) HN.amber else HN.accentDim
    val now = System.currentTimeMillis()
    val res = LocalContext.current.strings
    val scope = LocalAppScope.current
    val toast by rememberUpdatedState(LocalToast.current)
    val moved by rememberUpdatedState(onMoved)
    val failed = stringResource(R.string.resume_failed)
    val watchOnly = r.byClaude && !r.canCancel && !r.canArm

    // What's asked: remembered per (session, server state), so a new state forgets it.
    val asking = remember(s.id, r.state) { LimitStep(scope) }
    val continuing = remember(s.id, r.state) { LimitStep(scope) }
    val fail: (Throwable) -> Unit = { e -> toast(e.message?.takeIf { it.isNotBlank() } ?: failed) }
    val ask: (Boolean) -> Unit = { on -> asking.run({ hub.autoContinue(s.id, on) }, fail) {} }
    val continueNow: () -> Unit = { continuing.run({ hub.continueAfterLimit(s.id) }, fail) { moved(it) } }

    val inTerminal: @Composable (String) -> String = { line ->
        if (watchOnly) stringResource(R.string.resume_in_terminal, line) else line
    }

    Column {
        if (r.armed) {
            val at = r.at
            val line = if (at != null && at > now) stringResource(R.string.resume_carries_on, AccountWords.atClock(res, at, now))
            else stringResource(R.string.resume_carries_on_soon)
            HText(inTerminal(line), style = Type.monoSmall, color = tone, maxLines = 2)
            if (!watchOnly) {
                ResumeSpace(8)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (r.canCancel) {
                        Button(
                            stringResource(if (asking.busy) R.string.resume_turning_off else R.string.resume_dont),
                            onClick = { ask(false) },
                            kind = ButtonKind.Quiet,
                        )
                    }
                    Button(
                        stringResource(if (continuing.busy) R.string.resume_continuing else R.string.resume_continue_now),
                        onClick = continueNow,
                        glyph = Glyph.Play,
                    )
                }
            }
        } else {
            val back = (r.at ?: resetsAt)?.takeIf { it > now }
            val backClock = back?.let { AccountWords.atClock(res, it, now) }
            var drawn = false
            if (backClock != null) {
                HText(inTerminal(stringResource(R.string.resume_back, backClock)), style = Type.monoSmall, color = tone, maxLines = 2)
                drawn = true
            }
            val why = whyRes(r.why)
            if (why != null) {
                if (drawn) ResumeSpace(2)
                HText(stringResource(why), style = Type.small, color = HN.inkDim, maxLines = 2)
                drawn = true
            }
            if (r.canArm) {
                if (drawn) ResumeSpace(10)
                val words = when {
                    asking.busy -> stringResource(R.string.resume_turning_on)
                    backClock != null -> stringResource(R.string.resume_arm, backClock)
                    else -> stringResource(R.string.resume_arm_plain)
                }
                Button(words, onClick = { ask(true) }, glyph = Glyph.Reload)
            }
        }
    }
}

private val Credit402 = Regex("""\b402\b""")

@Composable
internal fun LimitCard(hub: Hub, s: Session, b: Blocked, other: Provider?, onMoved: (String) -> Unit) {
    val context = LocalContext.current
    val res = context.strings
    val opener = LocalOpener.current
    val now = System.currentTimeMillis()
    val act = rememberLimitAct(onMoved)

    val provider = hub.providers.firstOrNull { it.id == s.providerId }
    val name = provider?.name ?: s.model
    val isProvider = b.kind == Blocked.PROVIDER
    val st: ProviderStatus? = if (isProvider) provider?.status else null
    val r = b.resume
    val ready = r?.ready == true
    val needsYou = !ready && (ProviderWords.needsYou(st) || (st == null && r == null))
    val creditBack = ready && isProvider && (Credit402.containsMatchIn(b.text) || b.text.contains("credit", ignoreCase = true))
    val balance = ProviderWords.balance(res, provider?.balance, provider?.status)
    val resumeShown = !ready && r != null && (r.armed || r.off) && r.why != "no_reset"

    val title = when {
        ready && isProvider -> stringResource(if (creditBack) R.string.provider_credit_back_title else R.string.provider_back_title, name)
        ready && b.kind == Blocked.SIGNED_IN && r?.why != "dropped" -> stringResource(R.string.resume_ready_login)
        ready && r?.why == "slept" -> stringResource(R.string.resume_ready_slept)
        ready && r?.why == "dropped" -> stringResource(R.string.resume_ready_dropped)
        ready -> stringResource(R.string.resume_ready_limit)
        else -> ProviderWords.title(res, name, st)
    }

    val line: String? = when {
        ready -> if (isProvider && balance != null) balance
        else r?.at?.let { stringResource(R.string.resume_ready_line, AccountWords.clock(res, it, now)) }
        r != null && (r.armed || r.off) && r.why != "no_reset" -> null
        st?.state == ProviderStatus.NO_CREDIT -> balance ?: st.text.takeIf { it.isNotBlank() }
        st?.state == ProviderStatus.BAD_KEY -> stringResource(R.string.provider_key_line)
        st?.state == ProviderStatus.DOWN -> stringResource(R.string.provider_down_line)
        st?.state == ProviderStatus.LIMITED -> stringResource(R.string.provider_no_reset)
        else -> b.text.takeIf { it.isNotBlank() }
    }

    KitScreen {
        Card(Modifier.fillMaxWidth(), edge = if (needsYou) HN.amber else HN.accent) {
            Column {
                HText(title, style = Type.heading, color = HN.ink)
                if (line != null) {
                    ResumeSpace(4)
                    HText(line, style = Type.monoSmall, color = if (needsYou) HN.amber else HN.accentDim, maxLines = 2)
                }
                if (resumeShown && r != null) {
                    ResumeSpace(4)
                    ResumeLine(hub, s, r, amber = needsYou, resetsAt = st?.resetsAt ?: b.resetsAt, onMoved = onMoved)
                }
                ResumeSpace(12)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (ready) {
                        Button(
                            stringResource(R.string.resume_continue),
                            onClick = { act { hub.continueAfterLimit(s.id) } },
                            kind = ButtonKind.Main,
                            glyph = Glyph.Play,
                        )
                    } else {
                        when (st?.state) {
                            ProviderStatus.NO_CREDIT -> {
                                if (provider?.kind == "openrouter") {
                                    Button(
                                        stringResource(R.string.provider_add_credits),
                                        onClick = { openLink(context, "https://openrouter.ai/settings/credits") },
                                        glyph = Glyph.Globe,
                                    )
                                }
                                Button(
                                    stringResource(R.string.try_again),
                                    onClick = { act { hub.continueAfterLimit(s.id) } },
                                    kind = ButtonKind.Quiet,
                                )
                            }
                            ProviderStatus.BAD_KEY ->
                                Button(stringResource(R.string.provider_fix_key), onClick = { opener.providers() })
                            ProviderStatus.DOWN, ProviderStatus.LIMITED ->
                                if (r == null || r.why == "no_reset") {
                                    Button(
                                        stringResource(R.string.try_again),
                                        onClick = { act { hub.continueAfterLimit(s.id) } },
                                        glyph = Glyph.Reload,
                                    )
                                }
                            else -> {}
                        }
                        if (other != null) {
                            Button(
                                continueLabel(other),
                                onClick = { act { hub.switchProvider(s.id, other.id) } },
                                kind = if (needsYou) ButtonKind.Main else ButtonKind.Outline,
                            )
                        }
                    }
                }
            }
        }
    }
}

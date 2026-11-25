// Modified by Leonardo Merza, 2026. See NOTICE.
package com.prudnikweb.hypernova.ui.session

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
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

// ─── The contract ───────────────────────────────────────────────────────────

internal fun Blocked.takenByLimitCard(): Boolean = kind == Blocked.PROVIDER || resume?.ready == true

@Composable
internal fun ResumeLine(hub: Hub, s: Session, r: Resume, amber: Boolean, resetsAt: Long?, onMoved: (String) -> Unit = {}) {
    if (!r.armed && !r.off) return
    val res = LocalContext.current.strings
    val scope = LocalAppScope.current
    val toast = LocalToast.current
    val failed = stringResource(R.string.resume_failed)
    val moved by rememberUpdatedState(onMoved)
    val tone = if (amber) HN.amber else HN.accentDim
    val now = System.currentTimeMillis()
    val watchOnly = r.byClaude && !r.canCancel && !r.canArm

    // What's on its way, remembered per session and the server's state: the setting asked for, and continuing.
    var asking by remember(s.id, r.state) { mutableStateOf<Boolean?>(null) }
    var continuing by remember(s.id, r.state) { mutableStateOf(false) }

    fun toastFailure(e: Throwable) = toast(e.message?.takeIf { it.isNotBlank() } ?: failed)

    fun ask(on: Boolean) {
        if (asking != null) return
        asking = on
        scope.launch {
            val result = try { resumeCall { hub.autoContinue(s.id, on) } } finally { asking = null }
            result.onFailure(::toastFailure)
        }
    }

    fun continueNow() {
        if (continuing) return
        continuing = true
        scope.launch {
            val result = try { resumeCall { hub.continueAfterLimit(s.id) } } finally { continuing = false }
            result.fold({ moved(it) }, ::toastFailure)
        }
    }

    @Composable
    fun TimeLine(line: String) {
        val words = if (watchOnly) stringResource(R.string.resume_in_terminal, line) else line
        HText(words, Modifier.fillMaxWidth(), style = Type.monoSmall, color = tone)
    }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (r.armed) {
            val at = r.at
            TimeLine(
                if (at != null && at > now) stringResource(R.string.resume_carries_on, AccountWords.atClock(res, at, now))
                else stringResource(R.string.resume_carries_on_soon),
            )
            if (!watchOnly) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (r.canCancel) {
                        Button(
                            stringResource(if (asking == false) R.string.resume_turning_off else R.string.resume_dont),
                            onClick = { ask(false) },
                            modifier = Modifier.weight(1f, fill = false),
                            kind = ButtonKind.Quiet,
                        )
                    }
                    Button(
                        stringResource(if (continuing) R.string.resume_continuing else R.string.resume_continue_now),
                        onClick = ::continueNow,
                        modifier = Modifier.weight(1f, fill = false),
                        glyph = Glyph.Play,
                    )
                }
            }
        } else {
            val back = (r.at ?: resetsAt)?.takeIf { it > now }
            val backClock = back?.let { AccountWords.atClock(res, it, now) }
            if (backClock != null) TimeLine(stringResource(R.string.resume_back, backClock))
            whyWords(r.why)?.let { HText(stringResource(it), Modifier.fillMaxWidth(), style = Type.small, color = HN.inkDim) }
            if (r.canArm) {
                Button(
                    when {
                        asking == true -> stringResource(R.string.resume_turning_on)
                        backClock != null -> stringResource(R.string.resume_arm, backClock)
                        else -> stringResource(R.string.resume_arm_plain)
                    },
                    onClick = { ask(true) },
                    glyph = Glyph.Reload,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LimitCard(hub: Hub, s: Session, b: Blocked, other: Provider?, onMoved: (String) -> Unit) {
    val res = LocalContext.current.strings
    val context = LocalContext.current
    val opener = LocalOpener.current
    val now = System.currentTimeMillis()
    val act = rememberLimitAct(onMoved)

    val provider = hub.providers.firstOrNull { it.id == s.providerId }
    val name = provider?.name ?: s.model
    val st = if (b.kind == Blocked.PROVIDER) provider?.status else null
    val r = b.resume
    val ready = r?.ready == true
    val needsYou = !ready && (ProviderWords.needsYou(st) || (st == null && r == null))
    val creditBack = ready && b.kind == Blocked.PROVIDER && (CREDIT_402.containsMatchIn(b.text) || b.text.contains("credit", ignoreCase = true))
    val balance = ProviderWords.balance(res, provider?.balance, provider?.status)
    val resumeShown = r != null && (r.armed || r.off) && r.why != "no_refill"

    val title = when {
        ready && b.kind == Blocked.PROVIDER ->
            stringResource(if (creditBack) R.string.provider_credit_back_title else R.string.provider_back_title, name)
        ready && b.kind == Blocked.SIGNED_IN && r.why != "discarded" -> stringResource(R.string.resume_ready_login)
        ready && r.why == "suspended" -> stringResource(R.string.resume_ready_slept)
        ready && r.why == "discarded" -> stringResource(R.string.resume_ready_dropped)
        ready -> stringResource(R.string.resume_ready_limit)
        else -> ProviderWords.title(res, name, st)
    }

    val line: String? = when {
        ready -> (if (b.kind == Blocked.PROVIDER) balance else null)
            ?: r.at?.let { stringResource(R.string.resume_ready_line, AccountWords.clock(res, it, now)) }
        resumeShown -> null
        st?.state == ProviderStatus.NO_CREDIT -> balance ?: st.text.takeIf { it.isNotBlank() }
        st?.state == ProviderStatus.BAD_KEY -> stringResource(R.string.provider_key_line)
        st?.state == ProviderStatus.DOWN -> stringResource(R.string.provider_down_line)
        st?.state == ProviderStatus.LIMITED -> stringResource(R.string.provider_no_reset)
        else -> b.text.takeIf { it.isNotBlank() }
    }

    val ways = limitWays(ready, st?.state, provider?.kind == "openrouter", r, other != null, needsYou)

    KitScreen {
        Card(Modifier.fillMaxWidth(), edge = if (needsYou) HN.amber else HN.accent) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                HText(title, Modifier.fillMaxWidth(), style = Type.heading, color = HN.ink)
                if (line != null) {
                    HText(line, Modifier.fillMaxWidth(), style = Type.monoSmall, color = if (needsYou) HN.amber else HN.accentDim)
                }
                if (!ready && r != null && resumeShown) {
                    ResumeLine(hub, s, r, amber = needsYou, resetsAt = st?.resetsAt ?: b.resetsAt, onMoved = onMoved)
                }
                if (ways.isNotEmpty()) {
                    FlowRow(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        for (way in ways) when (way) {
                            LimitWay.Continue -> Button(stringResource(R.string.resume_continue), onClick = { act.go { hub.continueAfterLimit(s.id) } }, kind = ButtonKind.Main, glyph = Glyph.Play)
                            LimitWay.AddCredits -> Button(stringResource(R.string.provider_add_credits), onClick = { openLink(context, OPENROUTER_CREDITS) }, glyph = Glyph.Globe)
                            LimitWay.TryAgainQuiet -> Button(stringResource(R.string.try_again), onClick = { act.go { hub.continueAfterLimit(s.id) } }, kind = ButtonKind.Quiet)
                            LimitWay.FixKey -> Button(stringResource(R.string.provider_fix_key), onClick = { opener.providers() })
                            LimitWay.TryAgain -> Button(stringResource(R.string.try_again), onClick = { act.go { hub.continueAfterLimit(s.id) } }, glyph = Glyph.Reload)
                            LimitWay.OtherMain, LimitWay.OtherOutline -> if (other != null) Button(
                                continueLabel(other),
                                onClick = { act.go { hub.switchProvider(s.id, other.id) } },
                                kind = if (way == LimitWay.OtherMain) ButtonKind.Main else ButtonKind.Outline,
                            )
                        }
                    }
                }
            }
        }
    }
}

// ─── Inside ─────────────────────────────────────────────────────────────────

private val CREDIT_402 = Regex("\\b402\\b")
private const val OPENROUTER_CREDITS = "https://openrouter.ai/settings/credits"

/** The words for why a session won't carry on by itself, or null. */
private fun whyWords(why: String?): Int? = when (why) {
    "way_off" -> R.string.resume_why_far
    "again_said" -> R.string.resume_why_repeated
    "preference" -> R.string.resume_why_setting
    "quit" -> R.string.resume_why_exited
    else -> null
}

/** The limit card's ways on, each naming its button and kind. */
private enum class LimitWay { Continue, AddCredits, TryAgainQuiet, FixKey, TryAgain, OtherMain, OtherOutline }

/** The limit card's buttons, in order: what the rules give for its state ([state] the provider's, when it's the cause). */
private fun limitWays(ready: Boolean, state: String?, openRouter: Boolean, r: Resume?, hasOther: Boolean, needsYou: Boolean): List<LimitWay> {
    if (ready) return listOf(LimitWay.Continue)
    val ways = mutableListOf<LimitWay>()
    when (state) {
        ProviderStatus.NO_CREDIT -> {
            if (openRouter) ways += LimitWay.AddCredits
            ways += LimitWay.TryAgainQuiet
        }
        ProviderStatus.BAD_KEY -> ways += LimitWay.FixKey
        ProviderStatus.DOWN, ProviderStatus.LIMITED -> if (r == null || r.why == "no_refill") ways += LimitWay.TryAgain
    }
    if (hasOther) ways += if (needsYou) LimitWay.OtherMain else LimitWay.OtherOutline
    return ways
}

/** Runs a call to the server, turning a throw (but not a cancellation) into a failure. */
private suspend fun <T> resumeCall(call: suspend () -> Result<T>): Result<T> =
    try { call() } catch (e: CancellationException) { throw e } catch (e: Throwable) { Result.failure(e) }

/** One action that moves the conversation at a time, on the app's scope. */
@Stable
private class LimitAct(private val scope: CoroutineScope, private val toast: (String) -> Unit, private val moved: () -> (String) -> Unit) {
    var busy by mutableStateOf(false)
        private set

    fun go(call: suspend () -> Result<String>) {
        if (busy) return
        busy = true
        scope.launch {
            val result = try { resumeCall(call) } finally { busy = false }
            result.fold({ moved()(it) }, { toast(it.message ?: "") })
        }
    }
}

@Composable
private fun rememberLimitAct(onMoved: (String) -> Unit): LimitAct {
    val scope = LocalAppScope.current
    val toast = LocalToast.current
    val moved = rememberUpdatedState(onMoved)
    val toastNow = rememberUpdatedState(toast)
    return remember(scope) { LimitAct(scope, { toastNow.value(it) }, { moved.value }) }
}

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
import com.prudnikweb.hypernova.data.IdentityText
import com.prudnikweb.hypernova.data.HoldUp
import com.prudnikweb.hypernova.ui.components.Button
import com.prudnikweb.hypernova.ui.components.ButtonKind
import com.prudnikweb.hypernova.ui.components.Card
import com.prudnikweb.hypernova.ui.components.Mark
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.ui.theme.Prose
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.ui.components.KitScreen
import com.prudnikweb.hypernova.ui.LocalLifeScope
import androidx.compose.ui.platform.LocalContext
import com.prudnikweb.hypernova.ui.LocalLauncher
import com.prudnikweb.hypernova.ui.LocalFlash
import com.prudnikweb.hypernova.data.BackendInfo
import com.prudnikweb.hypernova.data.BackendStatus
import com.prudnikweb.hypernova.data.BackendText
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.PickUp
import com.prudnikweb.hypernova.data.Chat
import com.prudnikweb.hypernova.ui.theme.Lettering
import com.prudnikweb.hypernova.ui.home.proceedLabel
import com.prudnikweb.hypernova.data.browseTo
import androidx.compose.ui.res.stringResource
import com.prudnikweb.hypernova.data.strings

// ─── The contract ───────────────────────────────────────────────────────────

internal fun HoldUp.takenByLimitCard(): Boolean = cause == HoldUp.BACKEND || pickUp?.due == true

@Composable
internal fun CarryOnLine(hub: Station, s: Chat, r: PickUp, amber: Boolean, resetsAt: Long?, onMoved: (String) -> Unit = {}) {
    if (!r.scheduled && !r.inactive) return
    val res = LocalContext.current.strings
    val scope = LocalLifeScope.current
    val toast = LocalFlash.current
    val failed = stringResource(R.string.resume_failed)
    val moved by rememberUpdatedState(onMoved)
    val tone = if (amber) Hue.caution else Hue.highlightDim
    val now = System.currentTimeMillis()
    val watchOnly = r.claudeDoesIt && !r.canAbort && !r.canSchedule

    // What's on its way, remembered per session and the server's state: the setting asked for, and continuing.
    var asking by remember(s.ref, r.condition) { mutableStateOf<Boolean?>(null) }
    var continuing by remember(s.ref, r.condition) { mutableStateOf(false) }

    fun toastFailure(e: Throwable) = toast(e.message?.takeIf { it.isNotBlank() } ?: failed)

    fun ask(on: Boolean) {
        if (asking != null) return
        asking = on
        scope.launch {
            val result = try { resumeCall { hub.keepGoing(s.ref, on) } } finally { asking = null }
            result.onFailure(::toastFailure)
        }
    }

    fun continueNow() {
        if (continuing) return
        continuing = true
        scope.launch {
            val result = try { resumeCall { hub.goOnAfterCap(s.ref) } } finally { continuing = false }
            result.fold({ moved(it) }, ::toastFailure)
        }
    }

    @Composable
    fun TimeLine(line: String) {
        val words = if (watchOnly) stringResource(R.string.resume_in_terminal, line) else line
        Prose(words, Modifier.fillMaxWidth(), style = Lettering.codeSmall, color = tone)
    }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (r.scheduled) {
            val at = r.moment
            TimeLine(
                if (at != null && at > now) stringResource(R.string.resume_carries_on, IdentityText.atTimeText(res, at, now))
                else stringResource(R.string.resume_carries_on_soon),
            )
            if (!watchOnly) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (r.canAbort) {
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
                        glyph = Mark.Run,
                    )
                }
            }
        } else {
            val back = (r.moment ?: resetsAt)?.takeIf { it > now }
            val backClock = back?.let { IdentityText.atTimeText(res, it, now) }
            if (backClock != null) TimeLine(stringResource(R.string.resume_back, backClock))
            whyWords(r.because)?.let { Prose(stringResource(it), Modifier.fillMaxWidth(), style = Lettering.fine, color = Hue.textDim) }
            if (r.canSchedule) {
                Button(
                    when {
                        asking == true -> stringResource(R.string.resume_turning_on)
                        backClock != null -> stringResource(R.string.resume_arm, backClock)
                        else -> stringResource(R.string.resume_arm_plain)
                    },
                    onClick = { ask(true) },
                    glyph = Mark.Refresh,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CapCard(hub: Station, s: Chat, b: HoldUp, other: BackendInfo?, onMoved: (String) -> Unit) {
    val res = LocalContext.current.strings
    val context = LocalContext.current
    val opener = LocalLauncher.current
    val now = System.currentTimeMillis()
    val act = rememberLimitAct(onMoved)

    val provider = hub.backends.firstOrNull { it.ref == s.backendRef }
    val name = provider?.name ?: s.llm
    val st = if (b.cause == HoldUp.BACKEND) provider?.standing else null
    val r = b.pickUp
    val ready = r?.due == true
    val needsYou = !ready && (BackendText.yourMove(st) || (st == null && r == null))
    val creditBack = ready && b.cause == HoldUp.BACKEND && (CREDIT_402.containsMatchIn(b.content) || b.content.contains("credit", ignoreCase = true))
    val balance = BackendText.creditText(res, provider?.credit, provider?.standing)
    val resumeShown = r != null && (r.scheduled || r.inactive) && r.because != "no_refill"

    val title = when {
        ready && b.cause == HoldUp.BACKEND ->
            stringResource(if (creditBack) R.string.provider_credit_back_title else R.string.provider_back_title, name)
        ready && b.cause == HoldUp.SIGNED_IN && r.because != "discarded" -> stringResource(R.string.resume_ready_login)
        ready && r.because == "suspended" -> stringResource(R.string.resume_ready_slept)
        ready && r.because == "discarded" -> stringResource(R.string.resume_ready_dropped)
        ready -> stringResource(R.string.resume_ready_limit)
        else -> BackendText.heading(res, name, st)
    }

    val line: String? = when {
        ready -> (if (b.cause == HoldUp.BACKEND) balance else null)
            ?: r.moment?.let { stringResource(R.string.resume_ready_line, IdentityText.timeText(res, it, now)) }
        resumeShown -> null
        st?.condition == BackendStatus.CREDIT_OUT -> balance ?: st.content.takeIf { it.isNotBlank() }
        st?.condition == BackendStatus.KEY_REFUSED -> stringResource(R.string.provider_key_line)
        st?.condition == BackendStatus.UNREACHABLE_NOW -> stringResource(R.string.provider_down_line)
        st?.condition == BackendStatus.CAPPED -> stringResource(R.string.provider_no_reset)
        else -> b.content.takeIf { it.isNotBlank() }
    }

    val ways = limitWays(ready, st?.condition, provider?.category == "openrouter", r, other != null, needsYou)

    KitScreen {
        Card(Modifier.fillMaxWidth(), edge = if (needsYou) Hue.caution else Hue.highlight) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Prose(title, Modifier.fillMaxWidth(), style = Lettering.headline, color = Hue.text)
                if (line != null) {
                    Prose(line, Modifier.fillMaxWidth(), style = Lettering.codeSmall, color = if (needsYou) Hue.caution else Hue.highlightDim)
                }
                if (!ready && r != null && resumeShown) {
                    CarryOnLine(hub, s, r, amber = needsYou, resetsAt = st?.refillTime ?: b.refillTime, onMoved = onMoved)
                }
                if (ways.isNotEmpty()) {
                    FlowRow(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        for (way in ways) when (way) {
                            LimitWay.Continue -> Button(stringResource(R.string.resume_continue), onClick = { act.go { hub.goOnAfterCap(s.ref) } }, kind = ButtonKind.Main, glyph = Mark.Run)
                            LimitWay.AddCredits -> Button(stringResource(R.string.provider_add_credits), onClick = { browseTo(context, OPENROUTER_BALANCE) }, glyph = Mark.World)
                            LimitWay.TryAgainQuiet -> Button(stringResource(R.string.try_again), onClick = { act.go { hub.goOnAfterCap(s.ref) } }, kind = ButtonKind.Quiet)
                            LimitWay.FixKey -> Button(stringResource(R.string.provider_fix_key), onClick = { opener.providers() })
                            LimitWay.TryAgain -> Button(stringResource(R.string.try_again), onClick = { act.go { hub.goOnAfterCap(s.ref) } }, glyph = Mark.Refresh)
                            LimitWay.OtherMain, LimitWay.OtherOutline -> if (other != null) Button(
                                proceedLabel(other),
                                onClick = { act.go { hub.moveBackend(s.ref, other.ref) } },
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
private const val OPENROUTER_BALANCE = "https://openrouter.ai/settings/credits"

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
private fun limitWays(ready: Boolean, state: String?, openRouter: Boolean, r: PickUp?, hasOther: Boolean, needsYou: Boolean): List<LimitWay> {
    if (ready) return listOf(LimitWay.Continue)
    val ways = mutableListOf<LimitWay>()
    when (state) {
        BackendStatus.CREDIT_OUT -> {
            if (openRouter) ways += LimitWay.AddCredits
            ways += LimitWay.TryAgainQuiet
        }
        BackendStatus.KEY_REFUSED -> ways += LimitWay.FixKey
        BackendStatus.UNREACHABLE_NOW, BackendStatus.CAPPED -> if (r == null || r.because == "no_refill") ways += LimitWay.TryAgain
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
    val scope = LocalLifeScope.current
    val toast = LocalFlash.current
    val moved = rememberUpdatedState(onMoved)
    val toastNow = rememberUpdatedState(toast)
    return remember(scope) { LimitAct(scope, { toastNow.value(it) }, { moved.value }) }
}

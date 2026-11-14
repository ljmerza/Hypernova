package com.prudnikweb.hypernova.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.prudnikweb.hypernova.data.Account
import com.prudnikweb.hypernova.data.AccountWords
import com.prudnikweb.hypernova.data.AgentLead
import com.prudnikweb.hypernova.ui.components.AttentionAction
import com.prudnikweb.hypernova.ui.components.AttentionCard
import com.prudnikweb.hypernova.ui.components.AttentionLinks
import com.prudnikweb.hypernova.ui.components.Button
import com.prudnikweb.hypernova.ui.components.ButtonKind
import com.prudnikweb.hypernova.ui.components.Card
import com.prudnikweb.hypernova.ui.components.Glyph
import com.prudnikweb.hypernova.ui.theme.HN
import com.prudnikweb.hypernova.ui.theme.HText
import com.prudnikweb.hypernova.data.Hub
import com.prudnikweb.hypernova.data.Item
import com.prudnikweb.hypernova.ui.components.KitScreen
import com.prudnikweb.hypernova.data.LinkState
import com.prudnikweb.hypernova.ui.components.ListRow
import com.prudnikweb.hypernova.ui.components.LoadingLine
import com.prudnikweb.hypernova.ui.LocalAppScope
import androidx.compose.ui.platform.LocalContext
import com.prudnikweb.hypernova.ui.LocalOpener
import com.prudnikweb.hypernova.ui.LocalToast
import com.prudnikweb.hypernova.data.Mac
import com.prudnikweb.hypernova.data.Phase
import com.prudnikweb.hypernova.data.Provider
import com.prudnikweb.hypernova.data.ProviderStatus
import com.prudnikweb.hypernova.data.ProviderWords
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.ui.settings.RouteTriedRow
import com.prudnikweb.hypernova.data.Session
import com.prudnikweb.hypernova.ui.components.TextInput
import com.prudnikweb.hypernova.ui.theme.Type
import com.prudnikweb.hypernova.ui.components.clipboardText
import com.prudnikweb.hypernova.ui.fx.formatDuration
import com.prudnikweb.hypernova.data.healthyOther
import com.prudnikweb.hypernova.data.linkProblemText
import com.prudnikweb.hypernova.data.openLink
import androidx.compose.ui.res.pluralStringResource
import com.prudnikweb.hypernova.ui.fx.rememberCountdownNow
import androidx.compose.ui.res.stringResource
import com.prudnikweb.hypernova.data.strings

// ─── Doing something from a notice ──────────────────────────────────────────

/**
 * One piece of work at a time for one notice: a call while one is still going does nothing; the work runs in the app's
 * scope; a failure's message is toasted; either way the notice is free again afterwards.
 */
private class Doer {
    var busy by mutableStateOf(false)
        private set
    var scope: CoroutineScope? = null
    var toast: (String) -> Unit = {}

    fun <T> run(work: suspend () -> Result<T>, onDone: (T) -> Unit = {}) {
        val scope = scope ?: return
        if (busy) return
        busy = true
        val toast = toast
        scope.launch {
            try {
                val result = try {
                    work()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    Result.failure(e)
                }
                result.fold(onSuccess = onDone, onFailure = { toast(it.message ?: "") })
            } finally {
                busy = false
            }
        }
    }
}

@Composable
private fun rememberDoer(): Doer {
    val doer = remember { Doer() }
    doer.scope = LocalAppScope.current
    doer.toast = LocalToast.current
    return doer
}

// ─── Can't reach the server ─────────────────────────────────────────────────

@Composable
internal fun OfflineCard(hub: Hub, modifier: Modifier = Modifier) {
    val link = hub.link
    val context = LocalContext.current
    val res = context.resources
    val opener = LocalOpener.current
    var now by remember(link) { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(link) {
        while (true) {
            delay(1000)
            // A tick is at least a second on: the wall clock, or a second past the last tick when the clock lags.
            now = maxOf(System.currentTimeMillis(), now + 1000)
        }
    }
    val retryAt = link.retryAt
    val stamp = when {
        link.retrying -> stringResource(R.string.retrying_now)
        retryAt != null && retryAt - now >= 1000 -> stringResource(R.string.retrying_in, formatDuration(res, retryAt - now))
        retryAt != null -> stringResource(R.string.retrying_now)
        else -> null
    }
    val tried = link.tried
    AttentionCard(
        id = "offline",
        state = offlineAttention(link),
        tone = HN.danger,
        title = stringResource(R.string.cant_reach, hub.mac.name),
        line = linkProblemText(context.strings, link),
        modifier = modifier,
        glyph = Glyph.Unlink,
        stamp = stamp,
        action = AttentionAction(stringResource(R.string.retry_now), { hub.retry() }),
        links = listOf(AttentionAction(stringResource(R.string.connlog_open), { opener.connectionLog() })),
        content = tried?.let { report -> { RouteTriedRow(report, showBase = hub.mac.via == Mac.VIA_REMOTE) } },
    )
}

// ─── The account ────────────────────────────────────────────────────────────

@Composable
fun continueLabel(p: Provider): String =
    if (p.builtIn) stringResource(R.string.account_continue_subscription) else stringResource(R.string.account_continue_on, p.name)

/** Which way Sign in was tapped. */
private const val WAY_NONE = 0
private const val WAY_HERE = 1
private const val WAY_WINDOW = 2

@Composable
internal fun AccountCard(hub: Hub, onOpen: (String) -> Unit, onNewSession: () -> Unit, modifier: Modifier = Modifier) {
    val a = hub.account
    val now = rememberCountdownNow(a.limit?.resetsAt)
    val context = LocalContext.current
    val res = context.resources
    val strings = context.strings
    val opener = LocalOpener.current
    val doer = rememberDoer()
    var way by rememberSaveable { mutableIntStateOf(WAY_NONE) }

    val limit = a.resting(now)
    if (a.state == Account.LIMITED && limit == null) return

    val hit: Session? = a.sessionId?.let { hub.session(it) }?.takeIf { it.activeBlock(a, hub.providers, now) != null }
    val other: Provider? = hub.providers.healthyOther(a, hit?.providerId, now)
    val until: Long? = limit?.resetsAt
    val timeLeft: String? = until?.let { formatDuration(res, maxOf(0L, it - now)) }
    val label = AccountWords.label(strings, limit)
    fun clock(t: Long) = AccountWords.clock(strings, t, now)
    fun at(t: Long) = AccountWords.atClock(strings, t, now)

    // What it says.
    val resetsIn = timeLeft?.let { stringResource(R.string.resets_in, it) }
    val restTitle = if (until != null) stringResource(R.string.account_rest_title, clock(until)) else label
    var stamp: String? = null
    val title: String
    val line: String?
    when (a.state) {
        Account.LIMITED -> {
            limit!!
            when {
                limit.usingCredits -> {
                    stamp = resetsIn
                    title = stringResource(R.string.account_on_credits_title)
                    line = until?.let { stringResource(R.string.account_on_credits_body, clock(it)) }
                }
                limit.window == "seven_day" -> {
                    stamp = timeLeft?.let { stringResource(R.string.account_returns_in, it) }
                    title = stringResource(R.string.account_week_title)
                    line = until?.let { stringResource(R.string.account_week_body, at(it)) }
                }
                limit.window == "model" -> {
                    stamp = resetsIn
                    val model = AccountWords.model(limit)
                    title = if (model != null && until != null) stringResource(R.string.account_model_title, model, clock(until))
                    else stringResource(R.string.account_model_title_plain, label)
                    line = stringResource(R.string.account_model_body)
                }
                limit.window == "credits" -> {
                    stamp = resetsIn
                    title = restTitle
                    line = stringResource(R.string.account_credits_limit_body)
                }
                else -> {
                    stamp = resetsIn
                    title = restTitle
                    val auto = limit.autoResumeAt
                    line = if (auto != null && auto > now) stringResource(R.string.account_rest_body_auto, at(auto))
                    else stringResource(R.string.account_rest_body)
                }
            }
        }
        Account.NO_CREDIT -> {
            stamp = resetsIn
            title = stringResource(R.string.account_credits_title)
            line = when (a.reason) {
                "spend_cap" -> stringResource(R.string.account_credits_body_cap)
                "api_credit" -> stringResource(R.string.account_credits_body_api)
                else -> stringResource(R.string.account_credits_body)
            }
        }
        Account.LOGGED_OUT -> {
            title = stringResource(R.string.account_signed_out_title, hub.mac.name)
            line = when (a.reason) {
                "expired" -> stringResource(R.string.account_signed_out_expired)
                "revoked" -> stringResource(R.string.account_signed_out_revoked)
                "rejected" -> stringResource(R.string.account_signed_out_rejected)
                else -> stringResource(R.string.account_signed_out_body)
            }
        }
        Account.NO_SUBSCRIPTION -> {
            title = when (a.reason) {
                "ended", "trial_ended" -> stringResource(R.string.account_no_plan_ended)
                "downgraded", "org_disabled" -> stringResource(R.string.account_no_plan_cover)
                else -> stringResource(R.string.account_no_plan_maybe)
            }
            line = if (a.reason == "org_disabled") stringResource(R.string.account_no_plan_org) else stringResource(R.string.account_no_plan_body)
        }
        Account.ON_HOLD -> {
            title = stringResource(R.string.account_on_hold_title)
            line = stringResource(R.string.account_on_hold_body)
        }
        else -> {
            title = stringResource(R.string.account_unknown_title)
            line = a.text
        }
    }

    // Going on elsewhere.
    val goOn: AttentionAction = when {
        other != null && hit != null -> AttentionAction(continueLabel(other), {
            doer.run({ hub.switchProvider(hit.id, other.id) }) { onOpen(it) }
        })
        other != null -> AttentionAction(stringResource(R.string.account_new_on, other.name), { onNewSession() })
        else -> AttentionAction(stringResource(R.string.account_add_provider), { opener.providers() }, glyph = Glyph.Plus)
    }
    val usage = AttentionAction(
        stringResource(R.string.account_usage_link), { openLink(context, AccountWords.USAGE_URL) },
        glyph = Glyph.Globe, description = stringResource(R.string.a11y_account_usage_link),
    )
    val check = AttentionAction(stringResource(R.string.account_check), { doer.run({ hub.checkAccount() }) })
    val signInHere = { way = WAY_HERE }

    val signingIn = a.login != null
    val choosing = way != WAY_NONE
    val action: AttentionAction?
    val links: List<AttentionAction>
    when {
        signingIn || choosing -> {
            action = null; links = emptyList()
        }
        a.state == Account.LOGGED_OUT -> {
            action = AttentionAction(stringResource(R.string.account_sign_in), signInHere)
            links = buildList {
                if (hub.mac.has(Mac.FEATURE_OPEN_WINDOW)) {
                    add(AttentionAction(stringResource(R.string.account_sign_in_mac), { way = WAY_WINDOW }, glyph = Glyph.Laptop))
                }
                add(goOn)
            }
        }
        a.state == Account.LIMITED && limit!!.usingCredits -> {
            action = null; links = listOf(usage)
        }
        a.state == Account.LIMITED && limit!!.window == "model" -> {
            action = hit?.let { s ->
                val otherModel = if (AccountWords.model(limit).equals("sonnet", ignoreCase = true)) "opus" else "sonnet"
                AttentionAction(stringResource(R.string.account_switch_model, otherModel.replaceFirstChar { it.uppercaseChar() }), {
                    doer.run({ hub.send(s.id, "/model $otherModel") }) { onOpen(it) }
                })
            }
            links = listOf(usage)
        }
        a.state == Account.LIMITED -> {
            action = goOn; links = listOf(usage)
        }
        a.state == Account.NO_CREDIT -> {
            val url = if (a.reason == "api_credit") AccountWords.API_BILLING_URL else AccountWords.USAGE_URL
            action = AttentionAction(stringResource(R.string.account_add_funds), { openLink(context, url) })
            links = listOf(goOn)
        }
        a.state == Account.NO_SUBSCRIPTION -> {
            action = AttentionAction(
                stringResource(R.string.account_renew_short), { openLink(context, AccountWords.RENEW_URL) },
                glyph = Glyph.Globe, description = stringResource(R.string.account_renew),
            )
            links = listOf(goOn, AttentionAction(stringResource(R.string.account_sign_in_again), signInHere))
        }
        a.state == Account.ON_HOLD -> {
            val url = AccountWords.link(a.text, AccountWords.HOLD_URL)
            action = AttentionAction(stringResource(R.string.account_view_details), { openLink(context, url) })
            links = listOf(goOn, check)
        }
        else -> {
            action = check; links = emptyList()
        }
    }

    val glyph = when (a.state) {
        Account.NO_CREDIT -> Glyph.Note
        Account.LOGGED_OUT, Account.NO_SUBSCRIPTION, Account.ON_HOLD -> Glyph.Person
        else -> null
    }
    val panelWay = way
    AttentionCard(
        id = ACCOUNT_CARD,
        state = accountAttention(a, now),
        tone = if (a.needsYou) HN.amber else HN.accentDim,
        title = title,
        line = line,
        modifier = modifier,
        glyph = glyph,
        stamp = stamp,
        action = action,
        links = links,
        dismissible = !(signingIn || choosing),
        content = if (signingIn || choosing) {
            {
                SignInPanel(
                    hub, hub.mac.name,
                    choosing = panelWay != WAY_NONE,
                    onMac = panelWay == WAY_WINDOW,
                    onCancel = { way = WAY_NONE },
                )
            }
        } else null,
    )
}

// ─── Signing in again ───────────────────────────────────────────────────────

@Composable
fun SignInPanel(
    hub: Hub,
    mac: String,
    modifier: Modifier = Modifier,
    choosing: Boolean = false,
    onMac: Boolean = false,
    onCancel: () -> Unit = {},
    more: (@Composable () -> Unit)? = null,
) {
    val login = hub.account.login
    val context = LocalContext.current
    val toast = LocalToast.current
    val doer = rememberDoer()
    // The question: WAY_NONE when it isn't up, else the way it's up for.
    var question by rememberSaveable { mutableIntStateOf(if (!choosing) WAY_NONE else if (onMac) WAY_WINDOW else WAY_HERE) }
    // The code is a live, single-use credential: kept in memory only, never in saved state.
    var code by remember { mutableStateOf("") }

    fun start(window: Boolean, console: Boolean) {
        doer.run({ hub.signIn(onMac = window, console = console, again = hub.account.state == Account.OK) })
    }

    fun sendCode() {
        val c = code.trim()
        if (c.isEmpty()) return
        doer.run({ hub.sendSignInCode(c) }) { code = "" }
    }

    val cancelText = stringResource(R.string.cancel)

    @Composable
    fun CancelButton() {
        Button(cancelText, {
            question = WAY_NONE
            onCancel()
            doer.run({ hub.cancelSignIn() })
        }, kind = ButtonKind.Quiet)
    }

    Column(modifier.fillMaxWidth()) {
        when {
            login == null && question != WAY_NONE -> {
                val window = question == WAY_WINDOW
                HText(stringResource(R.string.signin_choice_title), style = Type.small, color = HN.inkMuted)
                Spacer(Modifier.height(10.dp))
                ListRow(
                    stringResource(R.string.signin_subscription), detail = stringResource(R.string.signin_subscription_detail),
                    onClick = { start(window, console = false) }, chevron = false,
                )
                Spacer(Modifier.height(6.dp))
                ListRow(
                    stringResource(R.string.signin_console), detail = stringResource(R.string.signin_console_detail),
                    onClick = { start(window, console = true) }, chevron = false,
                )
                Spacer(Modifier.height(6.dp))
                Button(cancelText, {
                    question = WAY_NONE
                    onCancel()
                }, kind = ButtonKind.Quiet)
            }
            login == null -> {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(stringResource(R.string.account_sign_in), { question = WAY_HERE }, kind = ButtonKind.Main)
                    if (hub.mac.has(Mac.FEATURE_OPEN_WINDOW)) {
                        Button(stringResource(R.string.account_sign_in_mac), { question = WAY_WINDOW }, kind = ButtonKind.Quiet, glyph = Glyph.Laptop)
                    }
                    more?.invoke()
                }
            }
            login.state == "starting" -> LoadingLine(stringResource(R.string.signin_starting, mac))
            login.state == "finishing" -> LoadingLine(stringResource(R.string.signin_finishing))
            login.state == "failed" -> {
                HText(login.error?.takeIf { it.isNotBlank() } ?: stringResource(R.string.signin_failed), style = Type.small, color = HN.danger)
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(stringResource(R.string.try_again), { start(login.onMac, login.console) })
                    CancelButton()
                }
            }
            login.onMac -> {
                LoadingLine(stringResource(R.string.signin_on_mac))
                Spacer(Modifier.height(8.dp))
                CancelButton()
            }
            else -> {
                val error = login.error?.takeIf { it.isNotBlank() }
                if (error != null) HText(error, style = Type.small, color = HN.danger)
                else HText(stringResource(R.string.signin_steps), style = Type.small, color = HN.inkMuted)
                Spacer(Modifier.height(12.dp))
                val url = login.url
                if (url != null) {
                    Button(
                        stringResource(R.string.signin_open_page), { openLink(context, url) }, Modifier.fillMaxWidth(),
                        kind = ButtonKind.Main, glyph = Glyph.Globe,
                    )
                    Spacer(Modifier.height(10.dp))
                }
                val nothingToPaste = stringResource(R.string.signin_nothing_to_paste)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val hint = stringResource(R.string.signin_code_hint)
                    TextInput(
                        code, { code = it }, Modifier.weight(1f),
                        placeholder = hint,
                        code = true,
                        keyboard = KeyboardOptions(
                            capitalization = KeyboardCapitalization.None,
                            autoCorrectEnabled = false,
                            imeAction = ImeAction.Done,
                        ),
                        onDone = { sendCode() },
                        said = hint,
                    )
                    Spacer(Modifier.width(8.dp))
                    if (code.isBlank()) {
                        Button(stringResource(R.string.signin_paste), {
                            val clip = clipboardText(context)?.trim()
                            if (!clip.isNullOrEmpty() && clip.lines().size == 1) code = clip else toast(nothingToPaste)
                        })
                    } else {
                        Button(stringResource(R.string.send), { sendCode() }, kind = ButtonKind.Main)
                    }
                }
                Spacer(Modifier.height(6.dp))
                CancelButton()
            }
        }
    }
}

// ─── A provider in trouble ──────────────────────────────────────────────────

@Composable
internal fun ProviderCard(t: Troubled, modifier: Modifier = Modifier) {
    val p = t.provider
    val st = p.status
    val now = rememberCountdownNow(st?.resetsAt)
    if (st == null) return
    val context = LocalContext.current
    val strings = context.strings
    val opener = LocalOpener.current
    val openSettings = { opener.provider(p.id, p.kind) }

    val title: String
    val line: String?
    val glyph: Glyph?
    when (st.state) {
        ProviderStatus.BAD_KEY -> {
            title = stringResource(R.string.provider_card_bad_key, p.name)
            line = stringResource(R.string.provider_card_bad_key_body)
            glyph = Glyph.Key
        }
        ProviderStatus.NO_CREDIT -> {
            title = if (st.budget) stringResource(R.string.provider_card_budget, p.name) else stringResource(R.string.provider_card_no_credit, p.name)
            line = stringResource(R.string.provider_card_no_credit_body)
            glyph = Glyph.Note
        }
        ProviderStatus.LIMITED -> {
            title = stringResource(R.string.provider_card_limited, p.name)
            val resetsAt = st.resetsAt
            line = if (resetsAt != null && resetsAt > now) stringResource(R.string.provider_card_limited_body, AccountWords.atClock(strings, resetsAt, now))
            else stringResource(R.string.provider_no_reset)
            glyph = Glyph.Timer
        }
        ProviderStatus.DOWN -> {
            title = stringResource(R.string.provider_card_down, p.name)
            line = stringResource(R.string.provider_down_line)
            glyph = Glyph.Unlink
        }
        else -> {
            title = stringResource(R.string.provider_card_other, p.name)
            line = st.text.takeIf { it.isNotBlank() }
            glyph = null
        }
    }
    val needsYou = ProviderWords.needsYou(st)
    val action = when {
        st.state == ProviderStatus.BAD_KEY -> AttentionAction(stringResource(R.string.provider_fix_key), openSettings)
        st.state == ProviderStatus.NO_CREDIT && !st.budget && p.kind == "openrouter" -> AttentionAction(
            stringResource(R.string.provider_add_credits), { openLink(context, "https://openrouter.ai/settings/credits") }, glyph = Glyph.Globe,
        )
        needsYou -> AttentionAction(stringResource(R.string.provider_fix), openSettings)
        else -> null
    }
    AttentionCard(
        id = "provider:" + p.id,
        state = providerAttention(st),
        tone = if (needsYou) HN.amber else HN.accentDim,
        title = title,
        line = line,
        modifier = modifier,
        glyph = glyph,
        stamp = if (t.sessions > 0) pluralStringResource(R.plurals.provider_card_paused, t.sessions, t.sessions) else null,
        stampGlyph = null,
        action = action,
        onClick = openSettings,
    )
}

// ─── A deleted provider ─────────────────────────────────────────────────────

@Composable
internal fun RemovedProviderCard(sessions: List<Session>, onOpen: (String) -> Unit, modifier: Modifier = Modifier) {
    val n = sessions.size
    val only = sessions.singleOrNull()
    AttentionCard(
        id = REMOVED_CARD,
        state = n.toString(),
        tone = HN.amber,
        title = stringResource(R.string.provider_removed_title),
        line = pluralStringResource(R.plurals.provider_removed_line, n, n),
        modifier = modifier,
        glyph = Glyph.Key,
        action = only?.let { s -> AttentionAction(stringResource(R.string.open_session_short), { onOpen(s.id) }) },
    )
}

// ─── A prompt whose session is gone ─────────────────────────────────────────

@Composable
internal fun GonePromptCard(hub: Hub, w: Item.User, onOpen: (String) -> Unit, modifier: Modifier = Modifier) {
    val doer = rememberDoer()
    val waitingId = w.waitingId ?: return
    AttentionCard(
        id = "gone:$waitingId",
        state = "gone",
        tone = HN.amber,
        title = stringResource(R.string.waiting_orphan_title),
        line = w.text,
        modifier = modifier,
        glyph = Glyph.Laptop,
        action = AttentionAction(stringResource(R.string.waiting_start_new), {
            doer.run({ hub.startFromWaiting(waitingId) }) { onOpen(it) }
        }),
        links = listOf(AttentionAction(stringResource(R.string.waiting_remove), { hub.removeWaiting(waitingId) })),
        dismissible = false,
    )
}

// ─── Nothing on Home ────────────────────────────────────────────────────────

@Composable
internal fun EmptyCard(hub: Hub, onHistory: () -> Unit, modifier: Modifier = Modifier) {
    val sessions = hub.sessions
    val anyEnded = remember(sessions) { sessions.any { it.phase == Phase.Ended } }
    KitScreen {
        Card(modifier.fillMaxWidth()) {
            Column {
                when {
                    hub.link.state == LinkState.Connecting -> LoadingLine(stringResource(R.string.connecting_to, hub.mac.name))
                    anyEnded -> {
                        HText(stringResource(R.string.empty_quiet_title), style = Type.heading, color = HN.ink)
                        Spacer(Modifier.height(4.dp))
                        HText(stringResource(R.string.empty_quiet_body), style = Type.small, color = HN.inkMuted)
                        AttentionLinks(
                            listOf(AttentionAction(stringResource(R.string.empty_open_history), { onHistory() })),
                            Modifier.padding(top = 4.dp),
                        )
                    }
                    else -> {
                        HText(stringResource(R.string.empty_title), style = Type.heading, color = HN.ink)
                        Spacer(Modifier.height(4.dp))
                        val claude = AgentLead.claudeAvailable(hub.claude)
                        val codex = AgentLead.codexInUse(hub.codex)
                        val body = when {
                            claude && codex -> R.string.empty_body_both
                            claude -> R.string.empty_body
                            codex -> R.string.empty_body_codex
                            hub.codex?.available == true -> R.string.empty_body_codex_off
                            else -> R.string.empty_body
                        }
                        HText(stringResource(body), style = Type.small, color = HN.inkMuted)
                    }
                }
            }
        }
    }
}

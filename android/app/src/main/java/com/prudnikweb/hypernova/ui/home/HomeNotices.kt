package com.prudnikweb.hypernova.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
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
import kotlin.math.max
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
import com.prudnikweb.hypernova.data.AppUpdater
import com.prudnikweb.hypernova.ui.link.VersionGap
import com.prudnikweb.hypernova.ui.link.VersionGapNote

// ─── Shared pieces ──────────────────────────────────────────────────────────

/** Room between a line and what follows it. */
private val LineGap = 6.dp

/** Extra room before a group of buttons. */
private val ButtonsGap = 6.dp

/** Room between buttons side by side, and between their rows when they wrap. */
private val ButtonGap = 8.dp

/** Which way Sign in was tapped for: none, here on the phone, or in a window on the server. */
private const val WAY_NONE = 0
private const val WAY_HERE = 1
private const val WAY_WINDOW = 2

/**
 * Doing something from a notice: one at a time. A tap while one is going does nothing; the work runs in the app's
 * scope, a failure's message (empty when it has none) is said through the toast, and the notice is free again after.
 */
private class OneAtATime {
    private var busy by mutableStateOf(false)
    var scope: CoroutineScope? = null
    var toast: (String) -> Unit = {}

    fun <T> go(work: suspend () -> Result<T>, then: (T) -> Unit = {}) {
        val s = scope ?: return
        if (busy) return
        busy = true
        val say = toast
        s.launch {
            try {
                work().fold(onSuccess = then, onFailure = { say(it.message ?: "") })
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                say(e.message ?: "")
            } finally {
                busy = false
            }
        }
    }
}

@Composable
private fun rememberOneAtATime(): OneAtATime {
    val doer = remember { OneAtATime() }
    doer.scope = LocalAppScope.current
    doer.toast = LocalToast.current
    return doer
}

/** Explanations: small and muted. */
@Composable
private fun QuietLine(text: String, modifier: Modifier = Modifier) {
    HText(text, modifier.fillMaxWidth(), style = Type.small, color = HN.inkMuted)
}

/** An error's words: small, in danger. */
@Composable
private fun ErrorLine(text: String, modifier: Modifier = Modifier) {
    HText(text, modifier.fillMaxWidth(), style = Type.small, color = HN.danger)
}

/** A heading's words, in ink. */
@Composable
private fun HeadingLine(text: String, modifier: Modifier = Modifier) {
    HText(text, modifier.fillMaxWidth(), style = Type.heading, color = HN.ink)
}

/** Buttons side by side that wrap onto another line when they don't fit, with room above them. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WrappingButtons(content: @Composable () -> Unit) {
    Spacer(Modifier.height(ButtonsGap))
    FlowRow(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(ButtonGap),
        verticalArrangement = Arrangement.spacedBy(ButtonGap),
    ) { content() }
}

// ─── Can't reach the server ─────────────────────────────────────────────────

@Composable
internal fun OfflineCard(hub: Hub, modifier: Modifier = Modifier) {
    val link = hub.link
    val context = LocalContext.current
    val gap = VersionGap.of(link.problem)
    if (gap != null) {
        // The server and this app don't speak the same protocol: the host's note is the whole card.
        val offer = link.offer
        val onUpdate: (() -> Unit)? =
            if (gap == VersionGap.AppBehind && offer != null) { { AppUpdater.start(context, offer) } } else null
        VersionGapNote(gap, hub.mac.name, modifier, onUpdate = onUpdate)
        return
    }
    val opener = LocalOpener.current
    var now by remember(link) { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(link) {
        while (true) {
            now = System.currentTimeMillis()
            delay(1000)
        }
    }
    val retryAt = link.retryAt
    val stamp = when {
        link.retrying -> stringResource(R.string.retrying_now)
        retryAt != null && retryAt - now >= 1000 -> stringResource(R.string.retrying_in, formatDuration(context.resources, retryAt - now))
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
        links = listOf(AttentionAction(stringResource(R.string.connlog_open), opener.connectionLog)),
        content = if (tried == null) null else {
            { RouteTriedRow(tried, showBase = hub.mac.via == Mac.VIA_REMOTE) }
        },
    )
}

// ─── The account ────────────────────────────────────────────────────────────

/** The account notice stays (can't be swiped away) while a sign-in is under way or one is being chosen. */
private fun accountCardKept(signingIn: Boolean, choosing: Boolean): Boolean = signingIn || choosing

@Composable
fun continueLabel(p: Provider): String =
    if (p.builtIn) stringResource(R.string.account_continue_subscription)
    else stringResource(R.string.account_continue_on, p.name)

@Composable
internal fun AccountCard(hub: Hub, onOpen: (String) -> Unit, onNewSession: () -> Unit, modifier: Modifier = Modifier) {
    val a = hub.account
    val now = rememberCountdownNow(a.limit?.resetsAt)
    var way by rememberSaveable { mutableIntStateOf(WAY_NONE) }
    val doer = rememberOneAtATime()
    val context = LocalContext.current
    val opener = LocalOpener.current
    val strings = context.strings

    val limit = a.resting(now)
    if (a.state == Account.LIMITED && limit == null) return

    val hit: Session? = a.sessionId?.let { hub.session(it) }?.takeIf { it.activeBlock(a, hub.providers, now) != null }
    val other: Provider? = hub.providers.healthyOther(a, hit?.providerId, now)
    val until: Long? = limit?.resetsAt
    val left: String? = until?.let { formatDuration(context.resources, max(0L, it - now)) }
    val resetsIn: String? = left?.let { stringResource(R.string.resets_in, it) }

    var title: String
    var line: String? = null
    var stamp: String? = null
    when (a.state) {
        Account.LIMITED -> {
            val l = limit!!
            val label = AccountWords.label(strings, l)
            val restTitle = until?.let { stringResource(R.string.account_rest_title, AccountWords.clock(strings, it, now)) } ?: label
            stamp = resetsIn
            when {
                l.usingCredits -> {
                    title = stringResource(R.string.account_on_credits_title)
                    line = until?.let { stringResource(R.string.account_on_credits_body, AccountWords.clock(strings, it, now)) }
                }
                l.window == "weekly_window" -> {
                    stamp = left?.let { stringResource(R.string.account_returns_in, it) }
                    title = stringResource(R.string.account_week_title)
                    line = until?.let { stringResource(R.string.account_week_body, AccountWords.atClock(strings, it, now)) }
                }
                l.window == "llm_window" -> {
                    val model = AccountWords.model(l)
                    title = if (model != null && until != null) {
                        stringResource(R.string.account_model_title, model, AccountWords.clock(strings, until, now))
                    } else {
                        stringResource(R.string.account_model_title_plain, label)
                    }
                    line = stringResource(R.string.account_model_body)
                }
                l.window == "prepaid" -> {
                    title = restTitle
                    line = stringResource(R.string.account_credits_limit_body)
                }
                else -> {
                    title = restTitle
                    val auto = l.autoResumeAt
                    line = if (auto != null && auto > now) {
                        stringResource(R.string.account_rest_body_auto, AccountWords.atClock(strings, auto, now))
                    } else {
                        stringResource(R.string.account_rest_body)
                    }
                }
            }
        }
        Account.NO_CREDIT -> {
            stamp = resetsIn
            title = stringResource(R.string.account_credits_title)
            line = stringResource(
                when (a.reason) {
                    "spend_limit" -> R.string.account_credits_body_cap
                    "prepaid_credit" -> R.string.account_credits_body_api
                    else -> R.string.account_credits_body
                }
            )
        }
        Account.LOGGED_OUT -> {
            title = stringResource(R.string.account_signed_out_title, hub.mac.name)
            line = stringResource(
                when (a.reason) {
                    "lapsed" -> R.string.account_signed_out_expired
                    "withdrawn" -> R.string.account_signed_out_revoked
                    "turned_down" -> R.string.account_signed_out_rejected
                    else -> R.string.account_signed_out_body
                }
            )
        }
        Account.NO_SUBSCRIPTION -> {
            title = stringResource(
                when (a.reason) {
                    "ended", "trial_over" -> R.string.account_no_plan_ended
                    "lowered", "org_blocked" -> R.string.account_no_plan_cover
                    else -> R.string.account_no_plan_maybe
                }
            )
            line = stringResource(if (a.reason == "org_blocked") R.string.account_no_plan_org else R.string.account_no_plan_body)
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
            doer.go({ hub.switchProvider(hit.id, other.id) }) { onOpen(it) }
        })
        other != null -> AttentionAction(stringResource(R.string.account_new_on, other.name), onNewSession)
        else -> AttentionAction(stringResource(R.string.account_add_provider), opener.providers, glyph = Glyph.Plus)
    }
    val usage = AttentionAction(
        stringResource(R.string.account_usage_link),
        { openLink(context, AccountWords.USAGE_URL) },
        glyph = Glyph.Globe,
        description = stringResource(R.string.a11y_account_usage_link),
    )
    val check = AttentionAction(stringResource(R.string.account_check), { doer.go({ hub.checkAccount() }) })

    val signingIn = a.login != null
    val choosing = way != WAY_NONE
    val kept = accountCardKept(signingIn, choosing)

    var action: AttentionAction? = null
    var links: List<AttentionAction> = emptyList()
    when {
        kept -> Unit
        a.state == Account.LOGGED_OUT -> {
            action = AttentionAction(stringResource(R.string.account_sign_in), { way = WAY_HERE })
            val mac = if (hub.mac.has(Mac.FEATURE_OPEN_WINDOW)) {
                AttentionAction(stringResource(R.string.account_sign_in_mac), { way = WAY_WINDOW }, glyph = Glyph.Laptop)
            } else null
            links = listOfNotNull(mac, goOn)
        }
        a.state == Account.LIMITED && limit!!.usingCredits -> links = listOf(usage)
        a.state == Account.LIMITED && limit!!.window == "llm_window" -> {
            if (hit != null) {
                val swapTo = if (AccountWords.model(limit).equals("sonnet", ignoreCase = true)) "opus" else "sonnet"
                action = AttentionAction(
                    stringResource(R.string.account_switch_model, swapTo.replaceFirstChar { it.titlecase() }),
                    { doer.go({ hub.send(hit.id, "/model " + swapTo) }) { onOpen(it) } },
                )
            }
            links = listOf(usage)
        }
        a.state == Account.LIMITED -> {
            action = goOn
            links = listOf(usage)
        }
        a.state == Account.NO_CREDIT -> {
            val url = if (a.reason == "prepaid_credit") AccountWords.API_BILLING_URL else AccountWords.USAGE_URL
            action = AttentionAction(stringResource(R.string.account_add_funds), { openLink(context, url) })
            links = listOf(goOn)
        }
        a.state == Account.NO_SUBSCRIPTION -> {
            action = AttentionAction(
                stringResource(R.string.account_renew_short),
                { openLink(context, AccountWords.RENEW_URL) },
                glyph = Glyph.Globe,
                description = stringResource(R.string.account_renew),
            )
            links = listOf(goOn, AttentionAction(stringResource(R.string.account_sign_in_again), { way = WAY_HERE }))
        }
        a.state == Account.ON_HOLD -> {
            action = AttentionAction(
                stringResource(R.string.account_view_details),
                { openLink(context, AccountWords.link(a.text, AccountWords.HOLD_URL)) },
            )
            links = listOf(goOn, check)
        }
        else -> action = check
    }

    val glyph = when (a.state) {
        Account.NO_CREDIT -> Glyph.Note
        Account.LOGGED_OUT, Account.NO_SUBSCRIPTION, Account.ON_HOLD -> Glyph.Person
        else -> null
    }
    val name = hub.mac.name
    val content: (@Composable ColumnScope.() -> Unit)? = if (!kept) null else {
        {
            SignInPanel(
                hub, name,
                Modifier.padding(top = LineGap),
                choosing = choosing,
                onMac = way == WAY_WINDOW,
                onCancel = { way = WAY_NONE },
            )
        }
    }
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
        dismissible = !kept,
        content = content,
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
    val account = hub.account
    val login = account.login
    var asked by rememberSaveable { mutableIntStateOf(if (!choosing) WAY_NONE else if (onMac) WAY_WINDOW else WAY_HERE) }
    // The code is a live, single-use credential: kept in memory only, never in saved state.
    var code by remember { mutableStateOf("") }
    val doer = rememberOneAtATime()
    val context = LocalContext.current
    val toast = LocalToast.current
    val nothingToPaste = stringResource(R.string.signin_nothing_to_paste)

    fun start(window: Boolean, console: Boolean) {
        doer.go({ hub.signIn(onMac = window, console = console, again = hub.account.ok) })
    }

    fun sendCode() {
        val c = code.trim()
        if (c.isEmpty()) return
        doer.go({ hub.sendSignInCode(c) }) { code = "" }
    }

    val cancelLater: () -> Unit = {
        onCancel()
        doer.go({ hub.cancelSignIn() })
    }

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(LineGap)) {
        when {
            login == null && asked != WAY_NONE -> {
                QuietLine(stringResource(R.string.signin_choice_title))
                val window = asked == WAY_WINDOW
                ListRow(
                    stringResource(R.string.signin_subscription),
                    detail = stringResource(R.string.signin_subscription_detail),
                    onClick = { start(window, console = false) },
                    chevron = false,
                )
                ListRow(
                    stringResource(R.string.signin_console),
                    detail = stringResource(R.string.signin_console_detail),
                    onClick = { start(window, console = true) },
                    chevron = false,
                )
                WrappingButtons {
                    Button(stringResource(R.string.cancel), {
                        asked = WAY_NONE
                        onCancel()
                    }, kind = ButtonKind.Quiet)
                }
            }
            login == null -> {
                WrappingButtons {
                    Button(stringResource(R.string.account_sign_in), { asked = WAY_HERE }, kind = ButtonKind.Main)
                    if (hub.mac.has(Mac.FEATURE_OPEN_WINDOW)) {
                        Button(stringResource(R.string.account_sign_in_mac), { asked = WAY_WINDOW }, kind = ButtonKind.Quiet, glyph = Glyph.Laptop)
                    }
                    more?.invoke()
                }
            }
            login.state == "launching" -> LoadingLine(stringResource(R.string.signin_starting, mac))
            login.state == "wrapping_up" -> LoadingLine(stringResource(R.string.signin_finishing))
            login.state == "broke" -> {
                ErrorLine(login.error?.takeIf { it.isNotBlank() } ?: stringResource(R.string.signin_failed))
                WrappingButtons {
                    Button(stringResource(R.string.try_again), { start(login.onMac, login.console) })
                    Button(stringResource(R.string.cancel), cancelLater, kind = ButtonKind.Quiet)
                }
            }
            login.onMac -> {
                LoadingLine(stringResource(R.string.signin_on_mac))
                WrappingButtons {
                    Button(stringResource(R.string.cancel), cancelLater, kind = ButtonKind.Quiet)
                }
            }
            else -> {
                val error = login.error?.takeIf { it.isNotBlank() }
                if (error != null) ErrorLine(error) else QuietLine(stringResource(R.string.signin_steps))
                val url = login.url
                if (url != null) {
                    Spacer(Modifier.height(ButtonsGap))
                    Button(
                        stringResource(R.string.signin_open_page),
                        { openLink(context, url) },
                        Modifier.fillMaxWidth(),
                        kind = ButtonKind.Main,
                        glyph = Glyph.Globe,
                    )
                }
                val hint = stringResource(R.string.signin_code_hint)
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(ButtonGap),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextInput(
                        code,
                        { code = it },
                        Modifier.weight(1f),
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
                    if (code.isBlank()) {
                        Button(stringResource(R.string.signin_paste), {
                            val clip = clipboardText(context)?.trim()
                            if (clip.isNullOrEmpty() || clip.any { it == '\n' || it == '\r' }) toast(nothingToPaste) else code = clip
                        })
                    } else {
                        Button(stringResource(R.string.send), { sendCode() }, kind = ButtonKind.Main)
                    }
                }
                WrappingButtons {
                    Button(stringResource(R.string.cancel), cancelLater, kind = ButtonKind.Quiet)
                }
            }
        }
    }
}

// ─── A provider in trouble ──────────────────────────────────────────────────

@Composable
internal fun ProviderCard(t: Troubled, modifier: Modifier = Modifier) {
    val p = t.provider
    val st = p.status ?: return
    val now = rememberCountdownNow(st.resetsAt)
    val context = LocalContext.current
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
            title = stringResource(if (st.budget) R.string.provider_card_budget else R.string.provider_card_no_credit, p.name)
            line = stringResource(R.string.provider_card_no_credit_body)
            glyph = Glyph.Note
        }
        ProviderStatus.LIMITED -> {
            title = stringResource(R.string.provider_card_limited, p.name)
            line = st.resetsAt?.takeIf { it > now }
                ?.let { stringResource(R.string.provider_card_limited_body, AccountWords.atClock(context.strings, it, now)) }
                ?: stringResource(R.string.provider_no_reset)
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
    val action = when {
        st.state == ProviderStatus.BAD_KEY -> AttentionAction(stringResource(R.string.provider_fix_key), openSettings)
        st.state == ProviderStatus.NO_CREDIT && !st.budget && p.kind == "openrouter" -> AttentionAction(
            stringResource(R.string.provider_add_credits),
            { openLink(context, "https://openrouter.ai/settings/credits") },
            glyph = Glyph.Globe,
        )
        ProviderWords.needsYou(st) -> AttentionAction(stringResource(R.string.provider_fix), openSettings)
        else -> null
    }
    AttentionCard(
        id = "provider:" + p.id,
        state = providerAttention(st),
        tone = if (ProviderWords.needsYou(st)) HN.amber else HN.accentDim,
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
    val id = w.waitingId ?: return
    val doer = rememberOneAtATime()
    AttentionCard(
        id = "gone:" + id,
        state = "gone",
        tone = HN.amber,
        title = stringResource(R.string.waiting_orphan_title),
        line = w.text,
        modifier = modifier,
        glyph = Glyph.Laptop,
        action = AttentionAction(stringResource(R.string.waiting_start_new), {
            doer.go({ hub.startFromWaiting(id) }) { onOpen(it) }
        }),
        links = listOf(AttentionAction(stringResource(R.string.waiting_remove), { hub.removeWaiting(id) })),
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
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(LineGap)) {
                when {
                    hub.link.state == LinkState.Connecting -> LoadingLine(stringResource(R.string.connecting_to, hub.mac.name))
                    anyEnded -> {
                        HeadingLine(stringResource(R.string.empty_quiet_title))
                        QuietLine(stringResource(R.string.empty_quiet_body))
                        AttentionLinks(listOf(AttentionAction(stringResource(R.string.empty_open_history), onHistory)))
                    }
                    else -> {
                        HeadingLine(stringResource(R.string.empty_title))
                        val claude = AgentLead.claudeAvailable(hub.claude)
                        val codex = AgentLead.codexInUse(hub.codex)
                        val body = when {
                            claude && codex -> R.string.empty_body_both
                            claude -> R.string.empty_body
                            codex -> R.string.empty_body_codex
                            hub.codex?.available == true -> R.string.empty_body_codex_off
                            else -> R.string.empty_body
                        }
                        QuietLine(stringResource(body))
                    }
                }
            }
        }
    }
}

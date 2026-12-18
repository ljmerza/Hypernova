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
import androidx.compose.runtime.staticCompositionLocalOf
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
import com.prudnikweb.hypernova.data.Identity
import com.prudnikweb.hypernova.data.IdentityText
import com.prudnikweb.hypernova.data.EngineLead
import com.prudnikweb.hypernova.ui.components.CalloutAction
import com.prudnikweb.hypernova.ui.components.CalloutCard
import com.prudnikweb.hypernova.ui.components.CalloutLinks
import com.prudnikweb.hypernova.ui.components.Button
import com.prudnikweb.hypernova.ui.components.ButtonKind
import com.prudnikweb.hypernova.ui.components.Card
import com.prudnikweb.hypernova.ui.components.Mark
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.ui.theme.Prose
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.data.Post
import com.prudnikweb.hypernova.ui.components.KitScreen
import com.prudnikweb.hypernova.data.ReachState
import com.prudnikweb.hypernova.ui.components.ListRow
import com.prudnikweb.hypernova.ui.components.BusyLine
import com.prudnikweb.hypernova.ui.LocalLifeScope
import com.prudnikweb.hypernova.ui.LocalLauncher
import com.prudnikweb.hypernova.ui.LocalFlash
import com.prudnikweb.hypernova.data.Computer
import com.prudnikweb.hypernova.data.ChatStage
import com.prudnikweb.hypernova.data.BackendInfo
import com.prudnikweb.hypernova.data.BackendStatus
import com.prudnikweb.hypernova.data.BackendText
import com.prudnikweb.hypernova.ui.settings.LaneTriedRow
import com.prudnikweb.hypernova.data.Chat
import com.prudnikweb.hypernova.ui.components.TextInput
import com.prudnikweb.hypernova.ui.theme.Lettering
import com.prudnikweb.hypernova.ui.link.VersionGap
import com.prudnikweb.hypernova.ui.link.VersionGapNote
import com.prudnikweb.hypernova.ui.fx.durationWords
import com.prudnikweb.hypernova.data.sparePick
import com.prudnikweb.hypernova.data.reachIssueText
import com.prudnikweb.hypernova.ui.platform.pluralStringResource
import com.prudnikweb.hypernova.ui.fx.rememberTimeLeftNow
import com.prudnikweb.hypernova.ui.platform.stringResource
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.data.Plural
import com.prudnikweb.hypernova.ui.platform.SharedUi
import com.prudnikweb.hypernova.ui.platform.UiDevice
import com.prudnikweb.hypernova.ui.platform.wordsNow

// ─── Shared pieces ──────────────────────────────────────────────────────────

/** Room between a line and what follows it. */
private val LineGap = 6.dp

/** Extra room before a group of buttons. */
private val ButtonsGap = 6.dp

/** Room between buttons side by side, and between their rows when they wrap. */
private val ButtonGap = 8.dp

/**
 * The device the notices ask for a web page, the clipboard and the app's update: the shared platform's. Nothing in the
 * app provides another; it is a seam for tests (a device that doesn't install its own update).
 */
private val LocalNoticeDevice = staticCompositionLocalOf<UiDevice> { SharedUi.platform.device }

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
    doer.scope = LocalLifeScope.current
    doer.toast = LocalFlash.current
    return doer
}

/** Explanations: small and muted. */
@Composable
private fun QuietLine(text: String, modifier: Modifier = Modifier) {
    Prose(text, modifier.fillMaxWidth(), style = Lettering.fine, color = Hue.textMuted)
}

/** An error's words: small, in danger. */
@Composable
private fun ErrorLine(text: String, modifier: Modifier = Modifier) {
    Prose(text, modifier.fillMaxWidth(), style = Lettering.fine, color = Hue.alarm)
}

/** A heading's words, in ink. */
@Composable
private fun HeadingLine(text: String, modifier: Modifier = Modifier) {
    Prose(text, modifier.fillMaxWidth(), style = Lettering.headline, color = Hue.text)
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
internal fun UnreachableCard(hub: Station, modifier: Modifier = Modifier) {
    val link = hub.reach
    val words = wordsNow()
    val gap = VersionGap.of(link.issue)
    if (gap != null) {
        // The server and this app don't speak the same protocol: the host's note is the whole card. Where the system
        // lets the app install its own update, the button takes the server's offer; elsewhere the note says the step.
        val offer = link.offer
        val update = LocalNoticeDevice.current.appUpdate()
        val begin = update.begin
        val app = gap == VersionGap.AppBehind
        val onUpdate: (() -> Unit)? =
            if (app && offer != null && begin != null) { { begin(offer) } } else null
        VersionGapNote(gap, hub.computer.name, modifier, appStep = if (app) update.step else null, onUpdate = onUpdate)
        return
    }
    val opener = LocalLauncher.current
    var now by remember(link) { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(link) {
        while (true) {
            now = System.currentTimeMillis()
            delay(1000)
        }
    }
    val retryAt = link.nextTryTime
    val stamp = when {
        link.tryingAgain -> stringResource(Str.reattempting_now)
        retryAt != null && retryAt - now >= 1000 -> stringResource(Str.reattempting_in, durationWords(words, retryAt - now))
        retryAt != null -> stringResource(Str.reattempting_now)
        else -> null
    }
    val tried = link.attempts
    CalloutCard(
        id = "offline",
        state = unreachableCallout(link),
        tone = Hue.alarm,
        title = stringResource(Str.unable_contact, hub.computer.name),
        line = reachIssueText(words, link),
        modifier = modifier,
        glyph = Mark.Detach,
        stamp = stamp,
        action = CalloutAction(stringResource(Str.redo_now), { hub.tryAgain() }),
        links = listOf(CalloutAction(stringResource(Str.diallog_view), opener.connectionLog)),
        content = if (tried == null) null else {
            { LaneTriedRow(tried, showBase = hub.computer.over == Computer.OVER_REMOTE) }
        },
    )
}

// ─── The account ────────────────────────────────────────────────────────────

/** The account notice stays (can't be swiped away) while a sign-in is under way or one is being chosen. */
private fun accountCardKept(signingIn: Boolean, choosing: Boolean): Boolean = signingIn || choosing

@Composable
fun proceedLabel(p: BackendInfo): String =
    if (p.shipped) stringResource(Str.identity_proceed_subscription)
    else stringResource(Str.identity_proceed_on, p.name)

@Composable
internal fun IdentityCard(hub: Station, onOpen: (String) -> Unit, onNewSession: () -> Unit, modifier: Modifier = Modifier) {
    val a = hub.identity
    val now = rememberTimeLeftNow(a.cap?.refillTime)
    var way by rememberSaveable { mutableIntStateOf(WAY_NONE) }
    val doer = rememberOneAtATime()
    val words = wordsNow()
    val browser = LocalNoticeDevice.current.browser()
    val opener = LocalLauncher.current

    val limit = a.capNow(now)
    if (a.condition == Identity.CAPPED && limit == null) return

    val hit: Chat? = a.chatRef?.let { hub.chat(it) }?.takeIf { it.stopNow(a, hub.backends, now) != null }
    val other: BackendInfo? = hub.backends.sparePick(a, hit?.backendRef, now)
    val until: Long? = limit?.refillTime
    val left: String? = until?.let { durationWords(words, max(0L, it - now)) }
    val resetsIn: String? = left?.let { stringResource(Str.clears_in, it) }

    var title: String
    var line: String? = null
    var stamp: String? = null
    when (a.condition) {
        Identity.CAPPED -> {
            val l = limit!!
            val label = IdentityText.caption(words, l)
            val restTitle = until?.let { stringResource(Str.identity_breather_heading, IdentityText.timeText(words, it, now)) } ?: label
            stamp = resetsIn
            when {
                l.onCredits -> {
                    title = stringResource(Str.identity_on_funds_heading)
                    line = until?.let { stringResource(Str.identity_on_funds_detail, IdentityText.timeText(words, it, now)) }
                }
                l.bucket == "weekly_window" -> {
                    stamp = left?.let { stringResource(Str.identity_comes_in, it) }
                    title = stringResource(Str.identity_sevenday_heading)
                    line = until?.let { stringResource(Str.identity_sevenday_detail, IdentityText.atTimeText(words, it, now)) }
                }
                l.bucket == "llm_window" -> {
                    val model = IdentityText.llm(l)
                    title = if (model != null && until != null) {
                        stringResource(Str.identity_llm_heading, model, IdentityText.timeText(words, until, now))
                    } else {
                        stringResource(Str.identity_llm_heading_bare, label)
                    }
                    line = stringResource(Str.identity_llm_detail)
                }
                l.bucket == "prepaid" -> {
                    title = restTitle
                    line = stringResource(Str.identity_funds_cap_detail)
                }
                else -> {
                    title = restTitle
                    val auto = l.wakeTime
                    line = if (auto != null && auto > now) {
                        stringResource(Str.identity_breather_detail_auto, IdentityText.atTimeText(words, auto, now))
                    } else {
                        stringResource(Str.identity_breather_detail)
                    }
                }
            }
        }
        Identity.CREDIT_OUT -> {
            stamp = resetsIn
            title = stringResource(Str.identity_funds_heading)
            line = stringResource(
                when (a.cause) {
                    "spend_limit" -> Str.identity_funds_detail_cap
                    "prepaid_credit" -> Str.identity_funds_detail_client
                    else -> Str.identity_funds_detail
                }
            )
        }
        Identity.SIGNED_OUT -> {
            title = stringResource(Str.identity_logged_out_heading, hub.computer.name)
            line = stringResource(
                when (a.cause) {
                    "lapsed" -> Str.identity_logged_out_lapsed
                    "withdrawn" -> Str.identity_logged_out_revoked
                    "turned_down" -> Str.identity_logged_out_rejected
                    else -> Str.identity_logged_out_detail
                }
            )
        }
        Identity.PLAN_ABSENT -> {
            title = stringResource(
                when (a.cause) {
                    "over", "trial_over" -> Str.identity_no_plan_concluded
                    "lowered", "org_blocked" -> Str.identity_no_plan_cover
                    else -> Str.identity_no_plan_maybe
                }
            )
            line = stringResource(if (a.cause == "org_blocked") Str.identity_no_plan_org else Str.identity_no_plan_detail)
        }
        Identity.PAUSED_NOW -> {
            title = stringResource(Str.identity_on_freeze_heading)
            line = stringResource(Str.identity_on_freeze_detail)
        }
        else -> {
            title = stringResource(Str.identity_unclear_heading)
            line = a.content
        }
    }

    // Going on elsewhere.
    val goOn: CalloutAction = when {
        other != null && hit != null -> CalloutAction(proceedLabel(other), {
            doer.go({ hub.moveBackend(hit.ref, other.ref) }) { onOpen(it) }
        })
        other != null -> CalloutAction(stringResource(Str.identity_fresh_on, other.name), onNewSession)
        else -> CalloutAction(stringResource(Str.identity_put_backend), opener.providers, mark = Mark.Add)
    }
    val usage = CalloutAction(
        stringResource(Str.identity_allowance_tether),
        { browser.open(IdentityText.ALLOWANCE_URL) {} },
        mark = Mark.World,
        spoken = stringResource(Str.reader_identity_allowance_tether),
    )
    val check = CalloutAction(stringResource(Str.identity_verify), { doer.go({ hub.checkIdentity() }) })

    val signingIn = a.signinFlow != null
    val choosing = way != WAY_NONE
    val kept = accountCardKept(signingIn, choosing)

    var action: CalloutAction? = null
    var links: List<CalloutAction> = emptyList()
    when {
        kept -> Unit
        a.condition == Identity.SIGNED_OUT -> {
            action = CalloutAction(stringResource(Str.identity_log_in), { way = WAY_HERE })
            val mac = if (hub.computer.offers(Computer.FEATURE_RAISE_WINDOW)) {
                CalloutAction(stringResource(Str.identity_log_in_computer), { way = WAY_WINDOW }, mark = Mark.Notebook)
            } else null
            links = listOfNotNull(mac, goOn)
        }
        a.condition == Identity.CAPPED && limit!!.onCredits -> links = listOf(usage)
        a.condition == Identity.CAPPED && limit!!.bucket == "llm_window" -> {
            if (hit != null) {
                val swapTo = if (IdentityText.llm(limit).equals("sonnet", ignoreCase = true)) "opus" else "sonnet"
                action = CalloutAction(
                    stringResource(Str.identity_move_llm, swapTo.replaceFirstChar { it.titlecase() }),
                    { doer.go({ hub.deliver(hit.ref, "/model " + swapTo) }) { onOpen(it) } },
                )
            }
            links = listOf(usage)
        }
        a.condition == Identity.CAPPED -> {
            action = goOn
            links = listOf(usage)
        }
        a.condition == Identity.CREDIT_OUT -> {
            val url = if (a.cause == "prepaid_credit") IdentityText.CONSOLE_BILLING_URL else IdentityText.ALLOWANCE_URL
            action = CalloutAction(stringResource(Str.identity_put_money), { browser.open(url) {} })
            links = listOf(goOn)
        }
        a.condition == Identity.PLAN_ABSENT -> {
            action = CalloutAction(
                stringResource(Str.identity_renew_brief),
                { browser.open(IdentityText.UPGRADE_URL) {} },
                mark = Mark.World,
                spoken = stringResource(Str.identity_renew),
            )
            links = listOf(goOn, CalloutAction(stringResource(Str.identity_log_in_again), { way = WAY_HERE }))
        }
        a.condition == Identity.PAUSED_NOW -> {
            action = CalloutAction(
                stringResource(Str.identity_see_details),
                { browser.open(IdentityText.safeUrl(a.content, IdentityText.RESTRICTED_URL)) {} },
            )
            links = listOf(goOn, check)
        }
        else -> action = check
    }

    val glyph = when (a.condition) {
        Identity.CREDIT_OUT -> Mark.Memo
        Identity.SIGNED_OUT, Identity.PLAN_ABSENT, Identity.PAUSED_NOW -> Mark.Figure
        else -> null
    }
    val name = hub.computer.name
    val content: (@Composable ColumnScope.() -> Unit)? = if (!kept) null else {
        {
            AuthPanel(
                hub, name,
                Modifier.padding(top = LineGap),
                choosing = choosing,
                onMac = way == WAY_WINDOW,
                onCancel = { way = WAY_NONE },
            )
        }
    }
    CalloutCard(
        id = IDENTITY_CARD,
        state = identityCallout(a, now),
        tone = if (a.yourMove) Hue.caution else Hue.highlightDim,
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
fun AuthPanel(
    hub: Station,
    mac: String,
    modifier: Modifier = Modifier,
    choosing: Boolean = false,
    onMac: Boolean = false,
    onCancel: () -> Unit = {},
    more: (@Composable () -> Unit)? = null,
) {
    val account = hub.identity
    val login = account.signinFlow
    var asked by rememberSaveable { mutableIntStateOf(if (!choosing) WAY_NONE else if (onMac) WAY_WINDOW else WAY_HERE) }
    // The code is a live, single-use credential: kept in memory only, never in saved state.
    var code by remember { mutableStateOf("") }
    val doer = rememberOneAtATime()
    val device = LocalNoticeDevice.current
    val browser = device.browser()
    val copier = device.copier()
    val toast = LocalFlash.current
    val nothingToPaste = stringResource(Str.logon_nothing_to_insert)

    fun start(window: Boolean, console: Boolean) {
        doer.go({ hub.logIn(onMac = window, console = console, again = hub.identity.success) })
    }

    fun sendCode() {
        val c = code.trim()
        if (c.isEmpty()) return
        doer.go({ hub.sendLogInCode(c) }) { code = "" }
    }

    val cancelLater: () -> Unit = {
        onCancel()
        doer.go({ hub.abandonLogIn() })
    }

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(LineGap)) {
        when {
            login == null && asked != WAY_NONE -> {
                QuietLine(stringResource(Str.signin_choice_title))
                val window = asked == WAY_WINDOW
                ListRow(
                    stringResource(Str.signin_subscription),
                    detail = stringResource(Str.signin_subscription_detail),
                    onClick = { start(window, console = false) },
                    chevron = false,
                )
                ListRow(
                    stringResource(Str.signin_console),
                    detail = stringResource(Str.signin_console_detail),
                    onClick = { start(window, console = true) },
                    chevron = false,
                )
                WrappingButtons {
                    Button(stringResource(Str.abort), {
                        asked = WAY_NONE
                        onCancel()
                    }, kind = ButtonKind.Quiet)
                }
            }
            login == null -> {
                WrappingButtons {
                    Button(stringResource(Str.identity_log_in), { asked = WAY_HERE }, kind = ButtonKind.Main)
                    if (hub.computer.offers(Computer.FEATURE_RAISE_WINDOW)) {
                        Button(stringResource(Str.identity_log_in_computer), { asked = WAY_WINDOW }, kind = ButtonKind.Quiet, glyph = Mark.Notebook)
                    }
                    more?.invoke()
                }
            }
            login.condition == "launching" -> BusyLine(stringResource(Str.logon_booting, mac))
            login.condition == "wrapping_up" -> BusyLine(stringResource(Str.logon_finishing))
            login.condition == "broke" -> {
                ErrorLine(login.trouble?.takeIf { it.isNotBlank() } ?: stringResource(Str.logon_broke))
                WrappingButtons {
                    Button(stringResource(Str.redo_attempt), { start(login.onComputer, login.console) })
                    Button(stringResource(Str.abort), cancelLater, kind = ButtonKind.Quiet)
                }
            }
            login.onComputer -> {
                BusyLine(stringResource(Str.logon_on_computer))
                WrappingButtons {
                    Button(stringResource(Str.abort), cancelLater, kind = ButtonKind.Quiet)
                }
            }
            else -> {
                val error = login.trouble?.takeIf { it.isNotBlank() }
                if (error != null) ErrorLine(error) else QuietLine(stringResource(Str.logon_steps))
                val url = login.link
                if (url != null) {
                    Spacer(Modifier.height(ButtonsGap))
                    Button(
                        stringResource(Str.logon_view_page),
                        { browser.open(url) {} },
                        Modifier.fillMaxWidth(),
                        kind = ButtonKind.Main,
                        glyph = Mark.World,
                    )
                }
                val hint = stringResource(Str.logon_passcode_cue)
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
                        Button(stringResource(Str.logon_insert), {
                            val clip = copier.pasted()?.trim()
                            if (clip.isNullOrEmpty() || clip.any { it == '\n' || it == '\r' }) toast(nothingToPaste) else code = clip
                        })
                    } else {
                        Button(stringResource(Str.deliver), { sendCode() }, kind = ButtonKind.Main)
                    }
                }
                WrappingButtons {
                    Button(stringResource(Str.abort), cancelLater, kind = ButtonKind.Quiet)
                }
            }
        }
    }
}

// ─── A provider in trouble ──────────────────────────────────────────────────

@Composable
internal fun BackendCard(t: Struggling, modifier: Modifier = Modifier) {
    val p = t.backend
    val st = p.standing ?: return
    val now = rememberTimeLeftNow(st.refillTime)
    val words = wordsNow()
    val browser = LocalNoticeDevice.current.browser()
    val opener = LocalLauncher.current
    val openSettings = { opener.provider(p.ref, p.category) }

    val title: String
    val line: String?
    val glyph: Mark?
    when (st.condition) {
        BackendStatus.KEY_REFUSED -> {
            title = stringResource(Str.backend_panel_invalid_secret, p.name)
            line = stringResource(Str.backend_panel_invalid_secret_detail)
            glyph = Mark.Secret
        }
        BackendStatus.CREDIT_OUT -> {
            title = stringResource(if (st.spendCap) Str.backend_panel_allotment else Str.backend_panel_no_funds, p.name)
            line = stringResource(Str.backend_panel_no_funds_detail)
            glyph = Mark.Memo
        }
        BackendStatus.CAPPED -> {
            title = stringResource(Str.backend_panel_capped, p.name)
            line = st.refillTime?.takeIf { it > now }
                ?.let { stringResource(Str.backend_panel_capped_detail, IdentityText.atTimeText(words, it, now)) }
                ?: stringResource(Str.backend_no_reset)
            glyph = Mark.Hourglass
        }
        BackendStatus.UNREACHABLE_NOW -> {
            title = stringResource(Str.backend_panel_unresponsive, p.name)
            line = stringResource(Str.backend_unresponsive_note)
            glyph = Mark.Detach
        }
        else -> {
            title = stringResource(Str.backend_panel_misc, p.name)
            line = st.content.takeIf { it.isNotBlank() }
            glyph = null
        }
    }
    val action = when {
        st.condition == BackendStatus.KEY_REFUSED -> CalloutAction(stringResource(Str.backend_repair_secret), openSettings)
        st.condition == BackendStatus.CREDIT_OUT && !st.spendCap && p.category == "openrouter" -> CalloutAction(
            stringResource(Str.backend_put_funds),
            { browser.open("https://openrouter.ai/settings/credits") {} },
            mark = Mark.World,
        )
        BackendText.yourMove(st) -> CalloutAction(stringResource(Str.backend_repair), openSettings)
        else -> null
    }
    CalloutCard(
        id = "provider:" + p.ref,
        state = backendCallout(st),
        tone = if (BackendText.yourMove(st)) Hue.caution else Hue.highlightDim,
        title = title,
        line = line,
        modifier = modifier,
        glyph = glyph,
        stamp = if (t.chats > 0) pluralStringResource(Plural.backend_panel_suspended, t.chats, t.chats) else null,
        stampGlyph = null,
        action = action,
        onClick = openSettings,
    )
}

// ─── A deleted provider ─────────────────────────────────────────────────────

@Composable
internal fun RemovedBackendCard(sessions: List<Chat>, onOpen: (String) -> Unit, modifier: Modifier = Modifier) {
    val n = sessions.size
    val only = sessions.singleOrNull()
    CalloutCard(
        id = DROPPED_CARD,
        state = n.toString(),
        tone = Hue.caution,
        title = stringResource(Str.backend_dropped_heading),
        line = pluralStringResource(Plural.backend_dropped_note, n, n),
        modifier = modifier,
        glyph = Mark.Secret,
        action = only?.let { s -> CalloutAction(stringResource(Str.view_chat_brief), { onOpen(s.ref) }) },
    )
}

// ─── A prompt whose session is gone ─────────────────────────────────────────

@Composable
internal fun LostPromptCard(hub: Station, w: Post.Mine, onOpen: (String) -> Unit, modifier: Modifier = Modifier) {
    val id = w.pendingId ?: return
    val doer = rememberOneAtATime()
    CalloutCard(
        id = "gone:" + id,
        state = "gone",
        tone = Hue.caution,
        title = stringResource(Str.pending_stray_heading),
        line = w.content,
        modifier = modifier,
        glyph = Mark.Notebook,
        action = CalloutAction(stringResource(Str.pending_begin_fresh), {
            doer.go({ hub.startFromPending(id) }) { onOpen(it) }
        }),
        links = listOf(CalloutAction(stringResource(Str.pending_drop), { hub.removePending(id) })),
        dismissible = false,
    )
}

// ─── Nothing on Home ────────────────────────────────────────────────────────

@Composable
internal fun BlankCard(hub: Station, onHistory: () -> Unit, modifier: Modifier = Modifier) {
    val sessions = hub.chats
    val anyEnded = remember(sessions) { sessions.any { it.stage == ChatStage.Over } }
    KitScreen {
        Card(modifier.fillMaxWidth()) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(LineGap)) {
                when {
                    hub.reach.condition == ReachState.Opening -> BusyLine(stringResource(Str.dialing_to, hub.computer.name))
                    anyEnded -> {
                        HeadingLine(stringResource(Str.blank_calm_heading))
                        QuietLine(stringResource(Str.blank_calm_detail))
                        CalloutLinks(listOf(CalloutAction(stringResource(Str.blank_view_past), onHistory)))
                    }
                    else -> {
                        HeadingLine(stringResource(Str.blank_heading))
                        val claude = EngineLead.hasClaude(hub.claude)
                        val codex = EngineLead.codexOn(hub.codex)
                        val body = when {
                            claude && codex -> Str.blank_detail_both
                            claude -> Str.blank_detail
                            codex -> Str.blank_detail_codex
                            hub.codex?.present == true -> Str.blank_detail_codex_off
                            else -> Str.blank_detail
                        }
                        QuietLine(stringResource(body))
                    }
                }
            }
        }
    }
}

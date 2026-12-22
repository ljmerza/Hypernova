package com.prudnikweb.hypernova.desktop.ui

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.data.Kernel
import com.prudnikweb.hypernova.data.Plural
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.data.hasClaude
import com.prudnikweb.hypernova.data.providers.BackendKind
import com.prudnikweb.hypernova.data.providers.BackendWords
import com.prudnikweb.hypernova.data.providers.ModelPicks
import com.prudnikweb.hypernova.data.providers.backendKindOf
import com.prudnikweb.hypernova.data.providers.overviewFacts
import com.prudnikweb.hypernova.data.providers.pageBackend
import com.prudnikweb.hypernova.desktop.Shell
import com.prudnikweb.hypernova.desktop.Ui
import com.prudnikweb.hypernova.ui.Launcher
import com.prudnikweb.hypernova.ui.components.Capsule
import com.prudnikweb.hypernova.ui.components.CapsuleKind
import com.prudnikweb.hypernova.ui.components.FrostedCard
import com.prudnikweb.hypernova.ui.components.ListRow
import com.prudnikweb.hypernova.ui.home.rememberSignInBody
import com.prudnikweb.hypernova.ui.platform.pluralStringResource
import com.prudnikweb.hypernova.ui.platform.stringResource
import com.prudnikweb.hypernova.ui.providers.AgentsAndBackendsPage
import com.prudnikweb.hypernova.ui.providers.BackendEditorPage
import com.prudnikweb.hypernova.ui.providers.BackendEditorState
import com.prudnikweb.hypernova.ui.providers.rememberBackendEditor
import com.prudnikweb.hypernova.ui.settings.providerEditorHost
import com.prudnikweb.hypernova.ui.settings.providersLook
import com.prudnikweb.hypernova.ui.settings.providersOverviewHost
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.ui.theme.Lettering
import com.prudnikweb.hypernova.ui.theme.Prose
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// Settings' providers and account for the server on screen: the phone's shared pages (`ui.providers`) and sign-in, fed by the same shared code
// as the phone's, laid out for a window: the list, and beside it where there's room the one thing chosen from it.

/** The page's name in [Shell.settingsPage]; a session's way here adds [FROM_SESSION], and may name what to open. */
internal const val PROVIDERS_PAGE = "providers"
private const val FROM_SESSION = "@session"

/** From this width of the page on, the list and what's chosen stand beside each other. */
private val PROVIDERS_TWO_PANES = 900.dp
private val PROVIDERS_MAX = 1200.dp
private val LIST_WIDTH = 400.dp

/** What's open beside (or over) the list; null: the list alone. */
private sealed interface Beside {
    /** A provider's editor: [id] is null for a new one, [kind] is the wire's. */
    data class Editor(val id: String?, val kind: String) : Beside
    data object SignIn : Beside
    data class Agent(val agent: String) : Beside
}

/** What a page's name asks for: what's open as it arrives, and whether leaving goes back to a session. */
private data class ProvidersArrival(val beside: Beside?, val fromSession: Boolean)

private fun read(page: String): ProvidersArrival {
    val rest = page.removePrefix(PROVIDERS_PAGE)
    val from = rest.startsWith(FROM_SESSION)
    val what = rest.removePrefix(FROM_SESSION).removePrefix(":")
    val beside = when {
        what == "signin" -> Beside.SignIn
        what.startsWith("edit:") -> what.removePrefix("edit:").let { Beside.Editor(it.substringAfter(':'), it.substringBefore(':')) }
        else -> null
    }
    return ProvidersArrival(beside, from)
}

/** Settings' row for [hub]'s providers, in the phone's words. */
@Composable
internal fun ProvidersRow(shell: Shell, hub: Station) {
    val count = hub.backends.size
    val detail = if (hub.codex != null) pluralStringResource(Plural.engines_settings_blurb, count, count) else stringResource(Str.backends_blurb, count)
    FrostedCard(Modifier.fillMaxWidth()) {
        ListRow(stringResource(Str.backends), Modifier.padding(horizontal = 16.dp, vertical = 4.dp), detail = detail, onClick = { shell.settingsPage = PROVIDERS_PAGE })
    }
}

/** A session's ways to a provider and to the sign-in, opening this window's pages; leaving them goes back to the session. */
internal fun Launcher.withProviderPages(shell: Shell): Launcher {
    fun open(what: String) {
        shell.rulesAgent = null
        shell.isolatedPage = false
        shell.settingsPage = PROVIDERS_PAGE + FROM_SESSION + what
        shell.settings = true
    }
    return Launcher(
        chat = chat,
        moveChat = moveChat,
        documents = documents,
        document = document,
        peek = peek,
        browse = browse,
        tty = tty,
        agent = agent,
        providers = { open("") },
        provider = { id, kind -> open(":edit:$kind:$id") },
        connectionLog = connectionLog,
        settings = settings,
        signIn = { open(":signin") },
        mcpServers = mcpServers,
        opensFiles = opensFiles,
        pickFiles = pickFiles,
        tips = tips,
        isolatedSettings = isolatedSettings,
    )
}

/** Whether something in the editor would be lost by leaving it. */
private fun BackendEditorState.typed(): Boolean {
    val was = existing
    val openRouter = kind == BackendKind.OpenRouter
    return hasKeyTyped ||
        name != (was?.name ?: if (openRouter) BackendWords.defaultOpenRouterName else "") ||
        address != (was?.address ?: if (openRouter) BackendWords.defaultOpenRouterAddress else "") ||
        picks != (was?.picks ?: ModelPicks())
}

@Composable
internal fun ProvidersPage(shell: Shell, hub: Station, page: String, onBack: () -> Unit) {
    val asked = remember(page) { read(page) }
    var beside by remember(hub, page) { mutableStateOf(asked.beside) }
    /** What to do once leaving what was typed is agreed to. */
    var leaving by remember(hub, page) { mutableStateOf<(() -> Unit)?>(null) }

    fun toSession() {
        shell.settingsPage = null
        shell.settings = false
    }
    // What a session asked for goes back to it when it's done with; anything opened from the list goes back to the list.
    fun closeBeside() {
        if (asked.fromSession && beside == asked.beside) toSession() else beside = null
    }

    val openPage: (String) -> Boolean = { url ->
        Kernel.jobs.launch {
            if (!withContext(Dispatchers.IO) { shell.desk.browse(url) }) shell.say(BackendWords.noBrowser)
        }
        true
    }
    val finish by rememberUpdatedState<(String) -> Unit> { note ->
        shell.say(note)
        closeBeside()
    }
    val editor = (beside as? Beside.Editor)?.let { open ->
        key(open) {
            val host = providerEditorHost(hub, open.kind, openPage) { finish(it) }
            rememberBackendEditor(open.id, backendKindOf(open.kind), hub.backends.map { it.pageBackend() }, host)
        }
    }

    fun step(then: () -> Unit) {
        if (editor?.typed() == true) leaving = then else then()
    }
    fun show(next: Beside) {
        if (next != beside) step { beside = next }
    }
    fun back() {
        when {
            editor?.pickingFor != null -> editor.closePicker()
            beside == null -> if (asked.fromSession) toSession() else onBack()
            else -> step(::closeBeside)
        }
    }

    // Escape is heard while something on the page has the keys: they come back to it when what had them goes.
    val keys = remember { FocusRequester() }
    var held by remember { mutableStateOf(false) }
    LaunchedEffect(held, beside, editor?.pickingFor, leaving == null) {
        if (!held && leaving == null) {
            withFrameNanos { }
            runCatching { keys.requestFocus() }
        }
    }
    val page0 = Modifier.fillMaxSize().focusRequester(keys).onFocusChanged { held = it.hasFocus }.focusable().onKeyEvent { e ->
        if (e.type != KeyEventType.KeyDown || e.key != Key.Escape) return@onKeyEvent false
        back()
        true
    }

    Box(page0) {
        val agent = beside as? Beside.Agent
        if (agent != null) {
            AgentFormPane(hub, agent.agent, onBack = ::back)
        } else {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val wide = maxWidth >= PROVIDERS_TWO_PANES
                val signInTitle = stringResource(Str.signin_sheet_title)
                val title = when {
                    wide || beside == null -> stringResource(Str.backends)
                    else -> editor?.title ?: signInTitle
                }
                DeskPageFrame(title, ::back, null, PROVIDERS_MAX) { _, _ ->
                    Row(Modifier.fillMaxSize().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        if (wide || beside == null) {
                            ProvidersList(
                                shell, hub, openPage, show = ::show,
                                modifier = if (wide) Modifier.width(LIST_WIDTH).fillMaxHeight() else Modifier.weight(1f).fillMaxHeight(),
                            )
                        }
                        if (wide || beside != null) {
                            Box(Modifier.weight(1f).fillMaxHeight()) {
                                when {
                                    editor != null -> Column(Modifier.widthIn(max = 640.dp).fillMaxSize()) {
                                        if (wide) SideTitle(editor.title)
                                        BackendEditorPage(editor, remember { providersLook() }, Modifier.weight(1f), PaddingValues(bottom = 24.dp))
                                    }
                                    beside == Beside.SignIn -> {
                                        val body = rememberSignInBody(hub, onDismiss = ::closeBeside)
                                        Column(Modifier.widthIn(max = 640.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = providersLook().side)) {
                                            if (wide) SideTitle(signInTitle, inset = false)
                                            Spacer(Modifier.height(8.dp))
                                            body()
                                        }
                                    }
                                    else -> Prose(Ui.desk_providers_pick.text(), Modifier.padding(horizontal = providersLook().side, vertical = 16.dp), style = Lettering.fine, color = Hue.textDim)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    leaving?.let { then ->
        ConfirmModal(
            title = stringResource(Str.raw_discard_title),
            body = stringResource(Str.raw_discard_body),
            confirm = stringResource(Str.raw_discard_action),
            onConfirm = {
                leaving = null
                then()
            },
            onDismiss = { leaving = null },
            danger = true,
        )
    }
}

@Composable
private fun SideTitle(words: String, inset: Boolean = true) =
    Prose(words, Modifier.padding(horizontal = if (inset) providersLook().side else 0.dp, vertical = 6.dp).semantics { heading() }, style = Lettering.banner, color = Hue.text)

/** The overview, with the way to Claude Code's sign-in over it: the phone's account card has that one, and this window has no such card here. */
@Composable
private fun ProvidersList(shell: Shell, hub: Station, openPage: (String) -> Boolean, show: (Beside) -> Unit, modifier: Modifier) {
    val now = System.currentTimeMillis()
    val look = remember { providersLook() }
    val host = providersOverviewHost(
        hub, now,
        openEditor = { id, kind -> show(Beside.Editor(id, kind)) },
        openAgentSettings = { show(Beside.Agent(it)) },
        openPage = openPage,
        copy = { shell.desk.copy(it) },
    )
    Column(modifier) {
        if (hub.hasClaude) {
            Capsule(stringResource(Str.signin_sheet_title), onClick = { show(Beside.SignIn) }, modifier = Modifier.padding(start = look.side), kind = CapsuleKind.Neutral, height = 32.dp)
            Spacer(Modifier.height(10.dp))
        }
        AgentsAndBackendsPage(overviewFacts(hub, now), look, host, now, Modifier.weight(1f), PaddingValues(bottom = 24.dp))
    }
}

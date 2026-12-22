package com.prudnikweb.hypernova.ui.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.CodexIdentity
import com.prudnikweb.hypernova.data.Identity
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.data.providers.AccountSummary
import com.prudnikweb.hypernova.data.providers.BackendWords
import com.prudnikweb.hypernova.data.providers.accountState
import com.prudnikweb.hypernova.data.providers.backendKindOf
import com.prudnikweb.hypernova.data.providers.overviewFacts
import com.prudnikweb.hypernova.data.providers.pageBackend
import com.prudnikweb.hypernova.data.providers.signInFacts
import com.prudnikweb.hypernova.ui.LocalFlash
import com.prudnikweb.hypernova.ui.components.ScreenFrame
import com.prudnikweb.hypernova.ui.components.screenBottom
import com.prudnikweb.hypernova.ui.platform.rememberCopier
import com.prudnikweb.hypernova.ui.providers.AgentsAndBackendsPage
import com.prudnikweb.hypernova.ui.providers.BackendEditorPage
import com.prudnikweb.hypernova.ui.providers.CommandToCopy
import com.prudnikweb.hypernova.ui.providers.rememberBackendEditor
import com.prudnikweb.hypernova.ui.theme.Spacing

// The phone's frame for the shared agents-and-providers pages (`ui/providers` in `:sharedui`): the top bar and the back gesture. The hub's calls
// and models in the pages' words are shared with the desktop (`ProvidersHosts.kt`, `ProviderFeed.kt`).

internal fun claudeAccountSummary(a: Identity, server: String): AccountSummary =
    BackendWords.claudeAccountWords(a.accountState(System.currentTimeMillis()), a.tier, server)

internal fun codexSignIn(a: CodexIdentity) = a.signInFacts()

private fun open(context: android.content.Context, url: String): Boolean =
    runCatching { context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url))) }.isSuccess

/**
 * A command to run on the server, as the agents' pages show it, for the phone's other pages. [side]: where its words start,
 * the screen's side margin unless it sits in a card, where it's the card's own padding.
 */
@Composable
internal fun PhoneCommandRow(label: String, command: String, modifier: Modifier = Modifier, side: Dp = Spacing.side) {
    val copier = rememberCopier()
    val toast = LocalFlash.current
    CommandToCopy(label, command, remember(side) { providersLook(side) }, { copier.copy("Hypernova", it) }, { toast(it) }, modifier)
}

@Composable
fun BackendsScreen(hub: Station, onBack: () -> Unit, onEdit: (id: String?, kind: String) -> Unit, onAgentSettings: (agent: String) -> Unit = {}) {
    val context = LocalContext.current
    val copier = rememberCopier()
    val look = remember { providersLook() }
    val bottom = screenBottom()
    val nowMs = System.currentTimeMillis()
    val facts = overviewFacts(hub, nowMs)
    val host = providersOverviewHost(
        hub, nowMs,
        openEditor = onEdit,
        openAgentSettings = onAgentSettings,
        openPage = { open(context, it) },
        copy = { copier.copy("Hypernova", it) },
    )
    ScreenFrame(sourceKey = "providers", title = stringResource(R.string.backends), onBack = onBack) { top, source ->
        AgentsAndBackendsPage(facts, look, host, nowMs, Modifier.then(source), PaddingValues(top = top, bottom = bottom + 32.dp))
    }
}

@Composable
fun BackendEditScreen(hub: Station, id: String?, kind: String, onBack: () -> Unit) {
    val context = LocalContext.current
    val toast = LocalFlash.current
    val look = remember { providersLook() }
    val bottom = screenBottom()
    val host = providerEditorHost(hub, kind, openPage = { open(context, it) }, finish = { note ->
        toast(note)
        onBack()
    })
    val state = rememberBackendEditor(id, backendKindOf(kind), hub.backends.map { it.pageBackend() }, host)
    BackHandler(enabled = state.pickingFor != null) { state.closePicker() }
    ScreenFrame(sourceKey = "provider:${id ?: kind}", title = state.title, onBack = { if (state.pickingFor != null) state.closePicker() else onBack() }) { top, source ->
        BackendEditorPage(state, look, Modifier.then(source), PaddingValues(top = top, bottom = bottom + 32.dp))
    }
}

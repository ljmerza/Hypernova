package com.prudnikweb.hypernova.ui.home

import com.prudnikweb.hypernova.ui.components.PopupSheet
import com.prudnikweb.hypernova.ui.components.Button
import com.prudnikweb.hypernova.ui.components.ButtonKind
import com.prudnikweb.hypernova.ui.components.consoleCase
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.data.Plural
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.prudnikweb.hypernova.ui.platform.pluralStringResource
import com.prudnikweb.hypernova.ui.platform.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.data.AgentSettingsFile
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.data.Chat
import com.prudnikweb.hypernova.data.SessionMcpReply
import com.prudnikweb.hypernova.data.SessionMcpServer
import com.prudnikweb.hypernova.data.SessionMcpTooOld
import com.prudnikweb.hypernova.ui.components.ThinRule
import com.prudnikweb.hypernova.ui.components.BusyLine
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.ui.theme.Prose
import com.prudnikweb.hypernova.ui.theme.Lettering

/**
 * The Home card's menu › MCP servers (owner, 2026-11-01):
 * what's set up for this session's folder, not the ones for all projects (a count of those, as a line).
 * Each with what the server lets leave. Whether one is connected isn't known here, and the note says so.
 */
@Composable
internal fun SessionMcpSheet(hub: Station, s: Chat, onDismiss: () -> Unit) {
    var attempt by remember { mutableIntStateOf(0) }
    var reply by remember { mutableStateOf<Result<SessionMcpReply>?>(null) }
    LaunchedEffect(s.ref, attempt) {
        reply = null
        reply = hub.sessionMcp(s.ref)
    }
    PopupSheet(s.name, onDismiss) {
        Prose(consoleCase(stringResource(Str.sm_label, s.workspace)), style = Lettering.caption, color = Hue.textDim)
        Spacer(Modifier.height(6.dp))
        Prose(s.name, style = Lettering.fine, color = Hue.textMuted, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(12.dp))
        val r = reply
        when {
            r == null -> BusyLine(stringResource(Str.pulling), Modifier.padding(vertical = 8.dp))
            r.isFailure -> {
                val e = r.exceptionOrNull()
                Prose(e?.message?.takeIf { it.isNotBlank() } ?: stringResource(Str.sm_err), style = Lettering.fine, color = Hue.caution)
                // Trying again can't make an older server newer.
                if (e !is SessionMcpTooOld) {
                    Spacer(Modifier.height(10.dp))
                    Button(stringResource(Str.redo_attempt), { attempt++ })
                }
            }
            else -> McpList(r.getOrThrow())
        }
        Spacer(Modifier.height(14.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            Button(stringResource(Str.thread_dismiss), onDismiss, kind = ButtonKind.Quiet)
        }
    }
}

@Composable
private fun McpList(r: SessionMcpReply) {
    if (r.servers.isEmpty()) Prose(stringResource(Str.sm_empty), style = Lettering.main, color = Hue.textMuted)
    r.servers.forEachIndexed { i, server ->
        if (i > 0) ThinRule(Modifier.fillMaxWidth())
        McpServerLine(server)
    }
    if (r.state == AgentSettingsFile.MALFORMED || r.state == AgentSettingsFile.UNREADABLE) Line(stringResource(Str.as_mcp_trouble), amber = true)
    if (r.hidden > 0) Line(pluralStringResource(Plural.as_hidden, r.hidden, r.hidden))
    if (r.foldersNotRead > 0) Line(pluralStringResource(Plural.as_mcp_not_read, r.foldersNotRead, r.foldersNotRead))
    if (r.forAllProjects > 0) Line(pluralStringResource(Plural.sm_for_all, r.forAllProjects, r.forAllProjects))
    if (r.servers.isNotEmpty()) Line(stringResource(Str.sm_note))
}

@Composable
private fun Line(text: String, amber: Boolean = false) {
    Spacer(Modifier.height(10.dp))
    Prose(text, style = Lettering.fine, color = if (amber) Hue.caution else Hue.textDim)
}

/** Its name and scope, then how it runs: "stdio · npx", "http · mcp.example.com". */
@Composable
private fun McpServerLine(server: SessionMcpServer) {
    Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.padding(vertical = 8.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Prose(server.name, style = Lettering.main, color = Hue.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Spacer(Modifier.width(12.dp))
            Prose(stringResource(if (server.scope == SessionMcpReply.LOCAL) Str.sm_local else Str.sm_project), style = Lettering.codeSmall, color = Hue.textMuted, maxLines = 1)
        }
        Spacer(Modifier.height(2.dp))
        val how = listOfNotNull(server.transport ?: stringResource(Str.sm_other), server.command, server.host).joinToString(" · ")
        Prose(how, style = Lettering.codeSmall, color = Hue.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        server.from?.let { Prose(stringResource(Str.sm_from, it), style = Lettering.fine, color = Hue.textDim) }
    }
}

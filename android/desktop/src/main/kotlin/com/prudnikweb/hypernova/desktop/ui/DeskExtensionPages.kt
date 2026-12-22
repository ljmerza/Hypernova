package com.prudnikweb.hypernova.desktop.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.desktop.Ui
import com.prudnikweb.hypernova.ui.settings.McpEditScreen
import com.prudnikweb.hypernova.ui.settings.McpServerScreen
import com.prudnikweb.hypernova.ui.settings.McpServersScreen
import com.prudnikweb.hypernova.ui.settings.PluginBrowseScreen
import com.prudnikweb.hypernova.ui.settings.PluginScreen
import com.prudnikweb.hypernova.ui.settings.PluginsScreen
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.ui.theme.Lettering
import com.prudnikweb.hypernova.ui.theme.Prose

/*
 * An agent's MCP servers and plugins in this window: the phone's own pages (ui/settings in :sharedui). From [WIDE] of the
 * page's width the list stays with what's chosen beside it, narrower one takes the other's place; Back and Escape go one
 * step.
 */

/** What stands beside the list of MCP servers. */
private sealed interface McpAt {
    data class Server(val name: String, val scope: String, val folder: String?) : McpAt
    data object Add : McpAt
    data class Edit(val from: Server) : McpAt
}

/** What stands beside the list of plugins. */
private sealed interface PluginAt {
    data class One(val id: String, val scope: String, val folder: String?, val enabled: Boolean) : PluginAt
    data class Browse(val folder: String?) : PluginAt
}

@Composable
internal fun DeskMcpPages(hub: Station, agent: String, onBack: () -> Unit) {
    var at by remember { mutableStateOf<McpAt?>(null) }
    val step = { at = (at as? McpAt.Edit)?.from }
    ListAndChosen(
        at,
        onStep = { if (at != null) step() else onBack() },
        pick = Ui.desk_mcp_pick.text(),
        list = {
            McpServersScreen(hub, agent, onBack, onOpen = { name, scope, folder -> at = McpAt.Server(name, scope, folder) }, onAdd = { at = McpAt.Add })
        },
    ) { chosen ->
        when (chosen) {
            is McpAt.Server -> McpServerScreen(hub, agent, chosen.name, chosen.scope, chosen.folder, step, onEdit = { at = McpAt.Edit(chosen) })
            McpAt.Add -> McpEditScreen(hub, agent, null, null, null, step)
            is McpAt.Edit -> McpEditScreen(hub, agent, chosen.from.name, chosen.from.scope, chosen.from.folder, step)
        }
    }
}

@Composable
internal fun DeskPluginPages(hub: Station, agent: String, onBack: () -> Unit) {
    var at by remember { mutableStateOf<PluginAt?>(null) }
    val step = { at = null }
    ListAndChosen(
        at,
        onStep = { if (at != null) step() else onBack() },
        pick = Ui.desk_plugin_pick.text(),
        list = {
            PluginsScreen(
                hub, agent, onBack,
                onOpen = { id, scope, folder, enabled -> at = PluginAt.One(id, scope, folder, enabled) },
                onBrowse = { folder -> at = PluginAt.Browse(folder) },
            )
        },
    ) { chosen ->
        when (chosen) {
            is PluginAt.One -> PluginScreen(hub, agent, chosen.id, chosen.scope, chosen.folder, chosen.enabled, step)
            is PluginAt.Browse -> PluginBrowseScreen(hub, agent, chosen.folder, step)
        }
    }
}

/** [list] with [detail] of [chosen] beside it where there's room, else in its place. [onStep] is Escape. */
@Composable
private fun <T : Any> ListAndChosen(chosen: T?, onStep: () -> Unit, pick: String, list: @Composable () -> Unit, detail: @Composable (T) -> Unit) {
    EscapeSteps(onStep) {
        if (maxWidth >= WIDE) {
            Row(Modifier.fillMaxSize()) {
                Box(Modifier.weight(1f).fillMaxHeight()) { list() }
                Box(Modifier.weight(1f).fillMaxHeight()) {
                    // Each choice starts anew: nothing read or typed of one shows under another.
                    if (chosen != null) key(chosen) { detail(chosen) }
                    else Prose(pick, Modifier.align(Alignment.TopCenter).padding(top = 80.dp), Lettering.fine, Hue.textDim)
                }
            }
        } else if (chosen != null) {
            key(chosen) { detail(chosen) }
        } else {
            list()
        }
    }
}

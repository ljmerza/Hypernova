package io.github.ljmerza.nebrio.ui.home

import io.github.ljmerza.nebrio.ui.components.PopupSheet
import io.github.ljmerza.nebrio.ui.components.SelectRow
import io.github.ljmerza.nebrio.ui.components.consoleCase
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.ljmerza.nebrio.R
import io.github.ljmerza.nebrio.data.ReachState
import io.github.ljmerza.nebrio.data.Issue
import io.github.ljmerza.nebrio.data.ServerStatus
import io.github.ljmerza.nebrio.data.Servers
import io.github.ljmerza.nebrio.ui.components.ReachChip
import io.github.ljmerza.nebrio.ui.components.Mark
import io.github.ljmerza.nebrio.ui.components.ThinRule
import io.github.ljmerza.nebrio.ui.components.Emblem
import io.github.ljmerza.nebrio.ui.components.ConditionChip
import io.github.ljmerza.nebrio.ui.theme.Hue
import io.github.ljmerza.nebrio.ui.theme.Prose
import io.github.ljmerza.nebrio.ui.theme.Lettering

/** What Home's chip needs for the switcher: the paired computers (the active one first), and what a row does. */
class ServerChoice(
    val servers: List<ServerStatus>,
    val onSwitch: (String) -> Unit,
    val onPair: () -> Unit,
    /** "All servers" is chosen: Home shows every computer's sessions together. */
    val all: Boolean = false,
    /** The switcher's "All servers" row. */
    val onAll: () -> Unit = {},
    /** Holding the chip: one step to the next computer ("All servers" isn't a stop). */
    val onNext: () -> Unit = {},
) {
    /** The chip names the computer in every state once there are several. */
    val several: Boolean get() = servers.size > 1
    /** The chip's amber count: the other computers' sessions that need the owner. */
    val elsewhere: Int get() = Servers.elsewhere(servers)
}

/**
 * The Home chip's sheet (data/Servers.kt): each paired computer with its link (the connection
 * chip's word and mark) and how many of its sessions need the owner, the one on screen ticked; a tap
 * on another shows it. The last row pairs another
 * computer without forgetting these. It opens with one computer too, for that row.
 *
 * With two or more paired, "All servers" comes first ([all]: chosen, ticked in place of the one on
 * screen): Home shows every computer's sessions together (AllHome.kt), the other tabs the one picked last.
 */
@Composable
internal fun ServerSwitcher(
    servers: List<ServerStatus>,
    onSwitch: (String) -> Unit,
    onPair: () -> Unit,
    onDismiss: () -> Unit,
    all: Boolean = false,
    onAll: () -> Unit = {},
) {
    PopupSheet(stringResource(R.string.servers_title), onDismiss) {
        Prose(consoleCase(stringResource(R.string.servers_title)), style = Lettering.caption, color = Hue.textDim)
        Spacer(Modifier.height(8.dp))
        if (servers.size > 1) {
            // Its link the worst of theirs, its count all of theirs.
            ServerRow(
                stringResource(R.string.servers_all), Servers.worst(servers.map { it.state }), servers.sumOf { it.needsYou }, ticked = all,
                label = stringResource(R.string.servers_all_label),
            ) {
                onAll()
                onDismiss()
            }
        }
        for (s in servers) {
            ServerRow(s.name, s.state, s.needsYou, ticked = s.active && !all, problem = s.problem) {
                onSwitch(s.id)
                onDismiss()
            }
        }
        Spacer(Modifier.height(6.dp))
        ThinRule(Modifier.fillMaxWidth())
        Spacer(Modifier.height(6.dp))
        SelectRow(onClick = { onDismiss(); onPair() }, min = 56.dp) {
            Box(Modifier.size(22.dp), contentAlignment = Alignment.Center) { Emblem(Mark.Add, size = 16.dp, color = Hue.highlightDim) }
            Spacer(Modifier.width(12.dp))
            Prose(stringResource(R.string.servers_pair_another), style = Lettering.main, color = Hue.text, maxLines = 1, modifier = Modifier.weight(1f))
        }
    }
}

/** One computer: the tick (or room for it), its name, its needs-you count in amber (the number alone), and its link as the chip says it
 * (with its [problem], so a server out of step with this app says which side to update).
 */
@Composable
private fun ServerRow(
    name: String, state: ReachState, needsYou: Int, ticked: Boolean, label: String? = null, problem: Issue? = null, onClick: () -> Unit,
) {
    SelectRow(
        onClick = onClick,
        onClickLabel = if (ticked) stringResource(R.string.servers_on_screen) else label ?: stringResource(R.string.servers_switch_label, name),
        chosen = ticked,
        min = 56.dp,
    ) {
        Box(Modifier.size(22.dp), contentAlignment = Alignment.Center) {
            if (ticked) Emblem(Mark.Tick, size = 16.dp, color = Hue.highlight, stroke = 2.dp)
        }
        Spacer(Modifier.width(12.dp))
        Prose(name, style = Lettering.main, color = if (ticked) Hue.text else Hue.textMuted, maxLines = 2, modifier = Modifier.weight(1f))
        if (needsYou > 0) {
            // Only the number (owner, 2026-10-31: "4 NEED YOU" pushed the names out); TalkBack still hears the words.
            val words = pluralStringResource(R.plurals.shade_wants_you, needsYou, needsYou)
            Spacer(Modifier.width(8.dp))
            ConditionChip("$needsYou", Hue.caution, Modifier.semantics { contentDescription = words }, filled = true)
        }
        Spacer(Modifier.width(8.dp))
        // The state in a word, as Settings' chip: the name is already the row's.
        ReachChip(state, problem = problem)
    }
}

/**
 * New session while Home shows "All servers": which computer it starts on, before the New session
 * sheet opens for it (its folders, models and providers are that one's). Every paired computer with
 * its link as the chip says it; one that isn't linked can't be picked.
 */
@Composable
internal fun ServerPicker(picks: List<ServerPick>, onPick: (String) -> Unit, onDismiss: () -> Unit) {
    PopupSheet(stringResource(R.string.servers_new_on), onDismiss) {
        Prose(consoleCase(stringResource(R.string.servers_new_on)), style = Lettering.caption, color = Hue.textDim)
        Spacer(Modifier.height(8.dp))
        ServerPickRows(picks, onPick = { id ->
            onDismiss()
            onPick(id)
        })
    }
}

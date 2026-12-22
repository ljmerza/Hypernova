package io.github.ljmerza.nebrio.ui.home

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.ljmerza.nebrio.data.Str
import io.github.ljmerza.nebrio.ui.components.Button
import io.github.ljmerza.nebrio.ui.components.Emblem
import io.github.ljmerza.nebrio.ui.components.Mark
import io.github.ljmerza.nebrio.ui.components.choiceShape
import io.github.ljmerza.nebrio.ui.components.consoleCase
import io.github.ljmerza.nebrio.ui.components.frostChoice
import io.github.ljmerza.nebrio.ui.platform.pillFocusRing
import io.github.ljmerza.nebrio.ui.platform.pillPointer
import io.github.ljmerza.nebrio.ui.platform.rememberHaptics
import io.github.ljmerza.nebrio.ui.platform.stringResource
import io.github.ljmerza.nebrio.ui.theme.Hue
import io.github.ljmerza.nebrio.ui.theme.Lettering
import io.github.ljmerza.nebrio.ui.theme.Prose

/** A state's word in the filter and on the chip: the owner's words, "Ready for review", "Needs you", "Working", "Completed". */
@Composable
internal fun filterGroupWord(g: HomeGroup): String = stringResource(
    when (g) {
        HomeGroup.ReadyForReview -> Str.filter_review
        HomeGroup.NeedsInput -> Str.filter_needs_you
        HomeGroup.Working -> Str.filter_working
        HomeGroup.Completed -> Str.filter_completed
    },
)

@Composable
internal fun filterAgentWord(a: FilterAgent): String = stringResource(
    when (a) {
        FilterAgent.Claude -> Str.filter_agent_claude
        FilterAgent.Codex -> Str.filter_agent_codex
    },
)

/** A sort's words where the shared drawing says them: "Name, A to Z". (The phone's sheet has its own, HomeSortSheet.kt's `sortWord`.) */
@Composable
internal fun homeSortWord(sort: HomeSort): String = stringResource(
    when (sort) {
        HomeSort.Name -> Str.sort_name
        HomeSort.Recent -> Str.sort_recent
        HomeSort.Project -> Str.sort_project
        HomeSort.Server -> Str.sort_server
    },
)

/**
 * What Home's filter offers, drawn by the phone's sheet (HomeFilterSheet.kt) and the desktop's box (owner, 2026-11-01): "Active:
 * Needs you + Working" in one tap, then STATE (each of Home's four groups on or off; never all off), AGENT ([agents]: only while
 * both agents are in use, or one is chosen), PROJECT ([projects]: only with two or more, or one chosen) and SERVER ([servers], id
 * and name: only with "All servers"), each All or one. Every tap applies at once ([onChange]); Clear shows everything again
 * ([onClear]: the one-project filter too), with [trailing] beside it at the end of the line.
 *
 * [dense] is for a pointer: choices in a 36 dp target, not 48. Many projects scroll inside, past [projectsHeight]. Without [canFocus]
 * a click on a choice leaves the keyboard focus where it was (a box the mouse opened must not take the cursor out of the search box).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ColumnScope.HomeFilterChoices(
    filter: HomeFilter,
    onChange: (HomeFilter) -> Unit,
    onClear: () -> Unit,
    projects: List<String>,
    agents: Boolean,
    servers: List<Pair<String, String>>?,
    dense: Boolean = false,
    projectsHeight: Dp = Dp.Unspecified,
    canFocus: Boolean = true,
    trailing: (@Composable () -> Unit)? = null,
) {
    FilterChoice(stringResource(Str.filter_active), filter.active, check = true, dense = dense, canFocus = canFocus) { onChange(filter.toggleActive()) }
    FilterPart(stringResource(Str.filter_state)) {
        for (g in HomeGroup.entries) {
            FilterChoice(filterGroupWord(g), g in filter.shownGroups, check = true, dense = dense, canFocus = canFocus) { onChange(filter.toggle(g)) }
        }
    }
    if (agents || filter.agent != null) {
        FilterPart(stringResource(Str.filter_agent)) {
            FilterChoice(stringResource(Str.filter_all), filter.agent == null, dense = dense, canFocus = canFocus) { onChange(filter.copy(agent = null)) }
            for (a in FilterAgent.entries) {
                FilterChoice(filterAgentWord(a), filter.agent == a, dense = dense, canFocus = canFocus) { onChange(filter.copy(agent = a)) }
            }
        }
    }
    if (projects.size > 1 || filter.project != null) {
        FilterPart(stringResource(Str.filter_project), maxHeight = projectsHeight) {
            FilterChoice(stringResource(Str.filter_all), filter.project == null, dense = dense, canFocus = canFocus) { onChange(filter.copy(project = null)) }
            for (p in projects) {
                FilterChoice(p, filter.project == p, dense = dense, canFocus = canFocus) { onChange(filter.copy(project = p)) }
            }
        }
    }
    if (servers != null) {
        FilterPart(stringResource(Str.filter_server)) {
            FilterChoice(stringResource(Str.filter_all), filter.server == null, dense = dense, canFocus = canFocus) { onChange(filter.copy(server = null)) }
            for ((id, name) in servers) {
                FilterChoice(name, filter.server == id, dense = dense, canFocus = canFocus) { onChange(filter.copy(server = id)) }
            }
        }
    }
    Spacer(Modifier.height(14.dp))
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Button(stringResource(Str.filter_clear), onClear, Modifier.focusProperties { this.canFocus = canFocus }, enabled = filter.on)
        Spacer(Modifier.weight(1f))
        trailing?.invoke()
    }
}

/** A heading in the filter's label style, and its choices wrapping under it (scrolling inside past [maxHeight], when it's set). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ColumnScope.FilterPart(label: String, maxHeight: Dp = Dp.Unspecified, choices: @Composable () -> Unit) {
    Spacer(Modifier.height(14.dp))
    Prose(consoleCase(label), style = Lettering.caption, color = Hue.textDim)
    Spacer(Modifier.height(2.dp))
    val scrolls = if (maxHeight == Dp.Unspecified) Modifier else Modifier.heightIn(max = maxHeight).verticalScroll(rememberScrollState())
    FlowRow(Modifier.fillMaxWidth().then(scrolls), horizontalArrangement = Arrangement.spacedBy(8.dp)) { choices() }
}

/**
 * One choice: a glass capsule (frostChoice, lit when on) in a 48 dp target ([dense]: 36). [check]: a switch of its own (a
 * state, the preset), with a tick while on; else one of a row, All or a single pick.
 */
@Composable
private fun FilterChoice(text: String, on: Boolean, check: Boolean = false, dense: Boolean = false, canFocus: Boolean = true, onClick: () -> Unit) {
    val haptics = rememberHaptics()
    val interaction = remember { MutableInteractionSource() }
    val tap = {
        haptics.tick()
        onClick()
    }
    Box(
        Modifier
            .heightIn(min = if (dense) 36.dp else 48.dp)
            .pillPointer(interaction, true)
            .focusProperties { this.canFocus = canFocus }
            .then(
                if (check) Modifier.toggleable(on, interaction, indication = null, role = Role.Checkbox) { tap() }
                else Modifier.selectable(on, interaction, indication = null, role = Role.RadioButton) { tap() },
            ),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            Modifier.choiceShape(null).frostChoice(on).then(pillFocusRing(interaction, RectangleShape)).heightIn(min = 36.dp).padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (check && on) {
                Emblem(Mark.Tick, size = 12.dp, color = Hue.highlight, stroke = 1.6.dp)
                Spacer(Modifier.width(6.dp))
            }
            Prose(text, style = Lettering.fine, color = if (on) Hue.highlight else Hue.textMuted, maxLines = 1)
        }
    }
}

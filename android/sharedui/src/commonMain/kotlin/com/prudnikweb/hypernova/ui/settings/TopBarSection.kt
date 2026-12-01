package com.prudnikweb.hypernova.ui.settings

import com.prudnikweb.hypernova.data.Str
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.prudnikweb.hypernova.ui.platform.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.ui.components.Button
import com.prudnikweb.hypernova.ui.components.Mark
import com.prudnikweb.hypernova.ui.components.IconKey
import com.prudnikweb.hypernova.ui.components.SwitchRow
import com.prudnikweb.hypernova.ui.components.kitLook
import com.prudnikweb.hypernova.ui.console.body
import com.prudnikweb.hypernova.ui.session.TopBarChoice
import com.prudnikweb.hypernova.ui.session.TopBarItem
import com.prudnikweb.hypernova.ui.session.TopBarPref
import com.prudnikweb.hypernova.ui.theme.Prose

/**
 * Settings → Session top bar, its own page (owner, 2026-10-31): which parts the chat's top bar shows
 * (ui/session/TopBar.kt), each with a switch, in the order of the list; up and down arrows move a
 * part (arrows rather than dragging: the list sits in the page's own scrolling list, and arrows are
 * TalkBack's too). Kept on this phone and applied at once. **Reset to default** while it differs.
 */
@Composable
internal fun TopBarSection() {
    val choice by remember { TopBarPref.state() }
    fun set(c: TopBarChoice) = TopBarPref.set(c)
    val look = kitLook()
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Prose(stringResource(Str.st_top_bar_desc), style = look.body, color = look.muted)
        val order = choice.order
        order.forEachIndexed { i, item ->
            TopBarRow(
                item, item in choice.shown, first = i == 0, last = i == order.lastIndex,
                onToggle = { set(choice.set(item, it)) },
                onMove = { set(choice.move(item, it)) },
            )
        }
        if (!choice.isDefault) Button(stringResource(Str.st_top_bar_reset), { set(TopBarChoice.DEFAULT) })
    }
}

/** One part: its switch row (its name and what it is), then up and down keys beside it. */
@Composable
private fun TopBarRow(item: TopBarItem, on: Boolean, first: Boolean, last: Boolean, onToggle: (Boolean) -> Unit, onMove: (Int) -> Unit) {
    val name = stringResource(itemName(item))
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        SwitchRow(name, on, onToggle, Modifier.weight(1f), detail = stringResource(itemBody(item)))
        MoveArrow(up = true, enabled = !first, name = name) { onMove(-1) }
        MoveArrow(up = false, enabled = !last, name = name) { onMove(1) }
    }
}

@Composable
private fun MoveArrow(up: Boolean, enabled: Boolean, name: String, onClick: () -> Unit) {
    val said = stringResource(if (up) Str.st_top_bar_up else Str.st_top_bar_down, name)
    val off = stringResource(Str.st_top_bar_end)
    IconKey(
        Mark.Rise, said, onClick, Modifier.semantics { if (!enabled) stateDescription = off },
        enabled = enabled, turn = if (up) 0f else 180f,
    )
}

private fun itemName(item: TopBarItem): Str = when (item) {
    TopBarItem.CONTEXT -> Str.st_top_bar_context
    TopBarItem.MODE -> Str.st_top_bar_mode
    TopBarItem.EFFORT -> Str.st_top_bar_effort
    TopBarItem.FIVE_HOUR -> Str.st_top_bar_five
    TopBarItem.SEVEN_DAY -> Str.st_top_bar_seven
    TopBarItem.MODEL -> Str.st_top_bar_model
    TopBarItem.TOKENS -> Str.st_top_bar_tokens
    TopBarItem.COST -> Str.st_top_bar_cost
    TopBarItem.AGENTS -> Str.st_top_bar_agents
    TopBarItem.TURN -> Str.st_top_bar_turn
    TopBarItem.WEEK_PACE -> Str.st_top_bar_week_pace
    TopBarItem.GIT -> Str.st_top_bar_git
    TopBarItem.MODEL_WEEK -> Str.st_top_bar_model_week
}

private fun itemBody(item: TopBarItem): Str = when (item) {
    TopBarItem.CONTEXT -> Str.st_top_bar_context_desc
    TopBarItem.MODE -> Str.st_top_bar_mode_desc
    TopBarItem.EFFORT -> Str.st_top_bar_effort_desc
    TopBarItem.FIVE_HOUR -> Str.st_top_bar_five_desc
    TopBarItem.SEVEN_DAY -> Str.st_top_bar_seven_desc
    TopBarItem.MODEL -> Str.st_top_bar_model_desc
    TopBarItem.TOKENS -> Str.st_top_bar_tokens_desc
    TopBarItem.COST -> Str.st_top_bar_cost_desc
    TopBarItem.AGENTS -> Str.st_top_bar_agents_desc
    TopBarItem.TURN -> Str.st_top_bar_turn_desc
    TopBarItem.WEEK_PACE -> Str.st_top_bar_week_pace_desc
    TopBarItem.GIT -> Str.st_top_bar_git_desc
    TopBarItem.MODEL_WEEK -> Str.st_top_bar_model_week_desc
}

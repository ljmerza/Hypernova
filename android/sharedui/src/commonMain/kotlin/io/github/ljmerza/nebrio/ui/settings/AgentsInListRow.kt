package io.github.ljmerza.nebrio.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import io.github.ljmerza.nebrio.data.AgentsInList
import io.github.ljmerza.nebrio.data.Kernel
import io.github.ljmerza.nebrio.data.Str
import io.github.ljmerza.nebrio.ui.platform.stringResource
import io.github.ljmerza.nebrio.ui.components.SwitchRow

/**
 * "Show agents in the session list" (the owner, 2026-12-20, in place of the fold's button): one switch for every card,
 * kept on this phone and applied to Home at once. On, each session's isolated sessions and agents in progress are
 * listed under it; off, none are, and its mark still says how many.
 *
 * On a computer it is off until turned on, and off leaves each row to its own click (data/AgentFold.kt).
 */
@Composable
internal fun AgentsInListRow(modifier: Modifier = Modifier) {
    val agentsInList = remember { AgentsInList.of(Kernel.platform.storage, Kernel.platform.agentsFollowSetting) }
    SwitchRow(
        stringResource(Str.st_agents_in_list), agentsInList.on, { agentsInList.set(it) }, modifier,
        detail = stringResource(Str.st_agents_in_list_desc),
    )
}

package com.prudnikweb.hypernova.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.AgentsInList
import com.prudnikweb.hypernova.data.storage
import com.prudnikweb.hypernova.ui.components.SwitchRow

/**
 * "Show agents in the session list" (the owner, 2026-12-20, in place of the fold's button): one switch for every card,
 * kept on this phone and applied to Home at once. On, each session's isolated sessions and agents in progress are
 * listed under it; off, none are, and its mark still says how many.
 */
@Composable
internal fun AgentsInListRow(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val agentsInList = remember { AgentsInList.of(context.storage) }
    SwitchRow(
        stringResource(R.string.st_agents_in_list), agentsInList.on, { agentsInList.set(it) }, modifier,
        detail = stringResource(R.string.st_agents_in_list_desc),
    )
}

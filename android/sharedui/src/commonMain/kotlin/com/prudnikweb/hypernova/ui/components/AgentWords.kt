// Modified by Leonardo Merza, 2026. See NOTICE.
package com.prudnikweb.hypernova.ui.components

import androidx.compose.runtime.Composable
import com.prudnikweb.hypernova.data.AgentLead
import com.prudnikweb.hypernova.data.ClaudeState
import com.prudnikweb.hypernova.data.CodexState
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.data.Strings
import com.prudnikweb.hypernova.ui.platform.stringResource

/** The key naming one of the two agents. */
private fun agentKey(codex: Boolean): Str = if (codex) Str.cx_agent_codex else Str.claude

/** The name of the agent a session runs, in the app's words: Codex when [codex], else Claude. */
@Composable
fun agentName(codex: Boolean): String = stringResource(agentKey(codex))

/** The agent's name from [res], for words built outside composition (notifications, widgets). */
fun agentName(res: Strings, codex: Boolean): String = res.getString(agentKey(codex))

/**
 * Picks one of three wordings by which agents are in use on the paired computer: [both] when both are, [codex] when
 * Codex leads (Claude Code isn't there and Codex is), else [claude].
 */
fun <T> byAgents(claudeState: ClaudeState?, codexState: CodexState?, claude: T, codex: T, both: T): T = when {
    AgentLead.both(claudeState, codexState) -> both
    AgentLead.codexLeads(claudeState, codexState) -> codex
    else -> claude
}

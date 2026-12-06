package com.prudnikweb.hypernova.ui.components

import androidx.compose.runtime.Composable
import com.prudnikweb.hypernova.data.EngineLead
import com.prudnikweb.hypernova.data.ClaudeFacts
import com.prudnikweb.hypernova.data.CodexFacts
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.data.Strings
import com.prudnikweb.hypernova.ui.platform.stringResource

/** The key naming one of the two agents. */
private fun agentKey(codex: Boolean): Str = if (codex) Str.engine_worker_codex else Str.anthropic_agent

/** The name of the agent a session runs, in the app's words: Codex when [codex], else Claude. */
@Composable
fun engineName(codex: Boolean): String = stringResource(agentKey(codex))

/** The agent's name from [res], for words built outside composition (notifications, widgets). */
fun engineName(res: Strings, codex: Boolean): String = res.getString(agentKey(codex))

/**
 * Picks one of three wordings by which agents are in use on the paired computer: [both] when both are, [codex] when
 * Codex leads (Claude Code isn't there and Codex is), else [claude].
 */
fun <T> byEngines(claudeState: ClaudeFacts?, codexState: CodexFacts?, claude: T, codex: T, both: T): T = when {
    EngineLead.twoEngines(claudeState, codexState) -> both
    EngineLead.codexFirst(claudeState, codexState) -> codex
    else -> claude
}

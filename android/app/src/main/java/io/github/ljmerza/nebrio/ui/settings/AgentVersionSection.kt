package io.github.ljmerza.nebrio.ui.settings

import androidx.compose.runtime.Composable
import io.github.ljmerza.nebrio.data.Station

/** An agent's Settings › Version, with the phone's own row for a fact (AgentVersionPart.kt in `:sharedui`). */
@Composable
internal fun AgentVersionSection(hub: Station, agent: String) {
    AgentVersionPart(hub, agent) { label, value, color, body -> ReadOnlyRow(label, value, color, body) }
}

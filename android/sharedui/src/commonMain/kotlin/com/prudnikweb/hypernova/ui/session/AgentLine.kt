package com.prudnikweb.hypernova.ui.session

import com.prudnikweb.hypernova.ui.components.consoleCase
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.ui.platform.wordsNow
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import com.prudnikweb.hypernova.ui.platform.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.prudnikweb.hypernova.data.AgentKind
import com.prudnikweb.hypernova.data.CodexModel
import com.prudnikweb.hypernova.data.Hub
import com.prudnikweb.hypernova.data.Session
import com.prudnikweb.hypernova.ui.LocalAppScope
import com.prudnikweb.hypernova.ui.LocalToast
import com.prudnikweb.hypernova.ui.components.agentName
import com.prudnikweb.hypernova.ui.components.ListRow
import com.prudnikweb.hypernova.ui.components.TagChip
import com.prudnikweb.hypernova.ui.home.CodexModelSheet
import com.prudnikweb.hypernova.ui.home.codexModelName
import kotlinx.coroutines.launch

/**
 * The agent [s] can switch to from its panel: Claude from any Codex session; Codex from a Claude one
 * once Codex is in use on this Mac; none once the conversation went on elsewhere.
 */
internal fun switchTarget(hub: Hub, s: Session): String? = when {
    s.switchedTo != null -> null
    s.codex -> AgentKind.CLAUDE
    hub.codex?.canSwitchTo == true -> AgentKind.CODEX
    else -> null
}

/**
 * The status line's panel, after the model and the mode: the agent the session runs on, as its
 * chip, and the way to the other one. TalkBack hears "Switch to Codex".
 */
@Composable
internal fun AgentLine(codex: Boolean, onClick: () -> Unit) {
    val target = stringResource(if (codex) Str.cx_switch_to_claude else Str.cx_switch_to_codex)
    // The kit's row, as the model's line above it: the part's name over the way to the other agent, the one it runs on as its chip.
    ListRow(
        consoleCase(stringResource(Str.cx_agent)),
        Modifier.semantics { contentDescription = target },
        detail = target,
        onClick = onClick, onClickLabel = target,
        trailing = { TagChip(agentName(codex)) },
    )
}

/**
 * A Codex session's model and reasoning effort, from the session sheet: Codex's own list (the one it
 * runs marked), its effort under it, and Done switches it ([Hub.setCodexModel]; from its next turn
 * while one runs).
 */
@Composable
internal fun CodexModelPicker(hub: Hub, s: Session, onDismiss: () -> Unit) {
    val appScope = LocalAppScope.current
    val toast = LocalToast.current
    val res = wordsNow()
    var models by remember { mutableStateOf<List<CodexModel>?>(null) }
    var note by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(hub) { hub.codexModels().onSuccess { models = it }.onFailure { models = emptyList(); note = it.message } }
    CodexModelSheet(
        models, note, model = s.model, effort = null, withEffort = true,
        onDone = { m, e ->
            onDismiss()
            if (m != s.model || e != null) {
                val name = codexModelName(models, m, res.getString(Str.model_label_default))
                appScope.launch {
                    hub.setCodexModel(s.id, m, e)
                        .onSuccess { sw -> if (sw.nextTurn) toast(res.getString(Str.model_next_turn, name)) }
                        .onFailure { toast(it.message.orEmpty()) }
                }
            }
        },
        onDismiss = onDismiss,
    )
}


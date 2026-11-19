package com.prudnikweb.hypernova.ui.session

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import kotlinx.coroutines.launch
import com.prudnikweb.hypernova.ui.home.CodexModelSheet
import com.prudnikweb.hypernova.ui.home.codexModelName
import com.prudnikweb.hypernova.data.AgentKind
import com.prudnikweb.hypernova.data.CodexModel
import com.prudnikweb.hypernova.data.Hub
import com.prudnikweb.hypernova.ui.components.ListRow
import com.prudnikweb.hypernova.ui.LocalAppScope
import com.prudnikweb.hypernova.ui.LocalToast
import com.prudnikweb.hypernova.data.Session
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.ui.components.TagChip
import com.prudnikweb.hypernova.ui.components.agentName
import com.prudnikweb.hypernova.ui.components.consoleCase
import com.prudnikweb.hypernova.ui.platform.stringResource
import com.prudnikweb.hypernova.ui.platform.wordsNow

internal fun switchTarget(hub: Hub, s: Session): String? = when {
    s.switchedTo != null -> null
    s.codex -> AgentKind.CLAUDE
    hub.codex?.canSwitchTo == true -> AgentKind.CODEX
    else -> null
}

@Composable
internal fun AgentLine(codex: Boolean, onClick: () -> Unit) {
    val way = stringResource(if (codex) Str.cx_switch_to_claude else Str.cx_switch_to_codex)
    ListRow(
        title = consoleCase(stringResource(Str.cx_agent)),
        modifier = Modifier.semantics { contentDescription = way },
        detail = way,
        onClick = onClick,
        onClickLabel = way,
        trailing = { TagChip(agentName(codex)) },
    )
}

@Composable
internal fun CodexModelPicker(hub: Hub, s: Session, onDismiss: () -> Unit) {
    var models by remember { mutableStateOf<List<CodexModel>?>(null) }
    var note by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        hub.codexModels().fold(
            onSuccess = { models = it },
            onFailure = { note = it.message; models = emptyList() },
        )
    }
    val scope = LocalAppScope.current
    val toast = LocalToast.current
    val words = wordsNow()
    // A session whose model isn't known yet runs Codex's default.
    val running = s.model.ifEmpty { null }
    CodexModelSheet(
        models = models,
        note = note,
        model = running,
        effort = null,
        withEffort = true,
        onDone = { model, effort ->
            onDismiss()
            if (model != running || effort != null) {
                val list = models
                scope.launch {
                    hub.setCodexModel(s.id, model, effort).fold(
                        onSuccess = { answer ->
                            if (answer.nextTurn) {
                                val name = codexModelName(list, model, words.getString(Str.model_label_default))
                                toast(words.getString(Str.model_next_turn, name))
                            }
                        },
                        onFailure = { toast(it.message ?: "") },
                    )
                }
            }
        },
        onDismiss = onDismiss,
    )
}

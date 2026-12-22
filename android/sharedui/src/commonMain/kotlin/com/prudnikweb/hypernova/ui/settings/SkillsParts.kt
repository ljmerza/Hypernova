package com.prudnikweb.hypernova.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.data.AgentSettingsReply
import com.prudnikweb.hypernova.data.Mcp
import com.prudnikweb.hypernova.data.SkillRow
import com.prudnikweb.hypernova.data.SkillsReply
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.data.Strings
import com.prudnikweb.hypernova.data.skillState
import com.prudnikweb.hypernova.data.skills
import com.prudnikweb.hypernova.ui.LocalFlash
import com.prudnikweb.hypernova.ui.components.Card
import com.prudnikweb.hypernova.ui.components.Emblem
import com.prudnikweb.hypernova.ui.components.Mark
import com.prudnikweb.hypernova.ui.components.Ribbon
import com.prudnikweb.hypernova.ui.components.ThinRule
import com.prudnikweb.hypernova.ui.platform.stringResource
import com.prudnikweb.hypernova.ui.platform.wordsNow
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.ui.theme.Lettering
import com.prudnikweb.hypernova.ui.theme.Prose
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

fun skillStateWord(state: String): Str = when (state) {
    SkillsReply.NAME_ONLY -> Str.sk_name_only
    SkillsReply.USER_ONLY -> Str.sk_user_only
    SkillsReply.OFF -> Str.sk_off
    else -> Str.sk_on
}

private fun skillStateLine(state: String): Str = when (state) {
    SkillsReply.NAME_ONLY -> Str.sk_name_only_body
    SkillsReply.USER_ONLY -> Str.sk_user_only_body
    SkillsReply.OFF -> Str.sk_off_body
    else -> Str.sk_on_body
}

private fun lockWords(by: String): Str = when (by) {
    "author" -> Str.sk_lock_author
    "plugin" -> Str.sk_lock_plugin
    "policy" -> Str.sk_lock_policy
    "flag" -> Str.sk_lock_flag
    else -> Str.sk_lock_other
}

/**
 * An agent's skills on [hub]'s server, for the page each app lays out its own way: what was fetched, the folder looked from,
 * and a change on its way. Claude Code's states are per folder, as in `/skills`; Codex's have none.
 */
@Stable
class SkillsState internal constructor(private val hub: Station, val agent: String, private val scope: CoroutineScope) {
    val codex = agent == AgentSettingsReply.CODEX
    internal var attempt by mutableIntStateOf(0)
    var folder by mutableStateOf(Mcp.HOME)
    var reply by mutableStateOf<Result<SkillsReply>?>(null)
        internal set
    var saving by mutableStateOf<String?>(null)
        private set
    var trouble by mutableStateOf<String?>(null)
    internal lateinit var words: Strings
    internal lateinit var toast: (String) -> Unit

    fun again() {
        attempt++
    }

    /** Lists [s] as [state]; what the server refuses is said in [trouble]. */
    fun pick(s: SkillRow, state: String) {
        saving = s.name
        scope.launch {
            hub.skillState(agent, s.name, if (codex) null else folder, state)
                .onSuccess { toast(words.getString(Str.as_saved, hub.computer.name)); attempt++ }
                .onFailure { e -> trouble = e.message?.takeIf { it.isNotBlank() } ?: words.getString(Str.as_edit_err) }
            saving = null
        }
    }
}

@Composable
fun rememberSkillsState(hub: Station, agent: String): SkillsState {
    val scope = rememberCoroutineScope()
    val state = remember(agent) { SkillsState(hub, agent, scope) }
    state.words = wordsNow()
    state.toast = LocalFlash.current
    LaunchedEffect(state.attempt, state.folder, hub.agentSettingsVersion) {
        if (state.reply?.isSuccess != true) state.reply = null
        state.reply = hub.skills(agent, if (state.codex) null else state.folder)
    }
    return state
}

/** What skills are, at the top of the list. */
@Composable
fun SkillsIntro(codex: Boolean) {
    Prose(stringResource(if (codex) Str.sk_intro_codex else Str.sk_intro_claude), style = Lettering.fine, color = Hue.textMuted, modifier = Modifier.padding(vertical = 4.dp))
}

/** A source's name, over its card. */
@Composable
fun SkillSource(from: String) {
    Ribbon(from.ifEmpty { stringResource(Str.sk_elsewhere) }, modifier = Modifier.padding(top = 8.dp, bottom = 2.dp))
}

/** One source's skills. [chosen] is the one whose details stand beside the list, if any do. */
@Composable
fun SkillCard(state: SkillsState, rows: List<SkillRow>, chosen: String?, onOpen: (SkillRow) -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column {
            rows.forEachIndexed { i, s ->
                if (i > 0) ThinRule(Modifier.fillMaxWidth())
                SkillRowView(s, state.saving == s.name, chosen == s.name) { state.trouble = null; onOpen(s) }
            }
        }
    }
}

@Composable
private fun SkillRowView(s: SkillRow, busy: Boolean, chosen: Boolean, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(remember { MutableInteractionSource() }, indication = null, role = Role.Button, onClick = onClick)
            .then(if (chosen) Modifier.background(Hue.highlight.copy(alpha = 0.08f)).semantics { selected = true } else Modifier)
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Prose(s.displayName ?: s.name, style = Lettering.main, color = Hue.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            s.description?.let {
                Spacer(Modifier.height(2.dp))
                Prose(it, style = Lettering.fine, color = Hue.textDim, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        Spacer(Modifier.width(12.dp))
        Prose(if (busy) stringResource(Str.as_saving) else stringResource(skillStateWord(s.state)), style = Lettering.codeSmall, color = if (s.state == SkillsReply.ON) Hue.highlight else Hue.textDim, maxLines = 1)
        Spacer(Modifier.width(8.dp))
        Emblem(Mark.Caret, size = 12.dp, color = Hue.textDim)
    }
}

/**
 * A skill in full, and how to list it: what the phone's sheet holds and what stands beside the list on a computer. A locked
 * one says who holds it. The state it already has calls [onSame].
 */
@Composable
fun ColumnScope.SkillDetail(s: SkillRow, states: List<String>, onSame: () -> Unit, onPick: (String) -> Unit) {
    Prose(s.displayName ?: s.name, style = Lettering.banner, color = Hue.text)
    if (s.displayName != null && s.displayName != s.name) Prose(s.name, style = Lettering.codeSmall, color = Hue.textMuted)
    s.description?.let {
        Spacer(Modifier.height(6.dp))
        Prose(it, style = Lettering.fine, color = Hue.textMuted)
    }
    s.tokens?.let {
        Spacer(Modifier.height(4.dp))
        Prose(stringResource(Str.sk_tokens, it), style = Lettering.fine, color = Hue.textDim)
    }
    Spacer(Modifier.height(10.dp))
    if (s.lockedBy != null) {
        Prose(stringResource(skillStateWord(s.state)), style = Lettering.main, color = Hue.text)
        Prose(stringResource(lockWords(s.lockedBy!!)), style = Lettering.fine, color = Hue.caution, modifier = Modifier.padding(top = 2.dp))
    } else states.forEach { st ->
        val now = st == s.state
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp)
                .selectable(now, interactionSource = remember { MutableInteractionSource() }, indication = null, role = Role.RadioButton) { if (now) onSame() else onPick(st) }
                .padding(vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Prose(stringResource(skillStateWord(st)), style = Lettering.main, color = if (now) Hue.text else Hue.textMuted)
                Prose(stringResource(skillStateLine(st)), style = Lettering.fine, color = Hue.textDim)
            }
            Spacer(Modifier.width(12.dp))
            if (now) Emblem(Mark.Tick, size = 14.dp, color = Hue.highlight)
        }
    }
}

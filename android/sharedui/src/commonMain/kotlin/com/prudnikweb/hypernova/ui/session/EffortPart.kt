package com.prudnikweb.hypernova.ui.session

import com.prudnikweb.hypernova.ui.components.choiceShape
import com.prudnikweb.hypernova.ui.components.consoleCase
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.ui.platform.wordsNow
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import com.prudnikweb.hypernova.ui.platform.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.data.ClaudeEffort
import com.prudnikweb.hypernova.data.Hub
import com.prudnikweb.hypernova.data.Phase
import com.prudnikweb.hypernova.data.Session
import com.prudnikweb.hypernova.data.SwitchAsked
import com.prudnikweb.hypernova.ui.LocalAppScope
import com.prudnikweb.hypernova.ui.LocalToast
import com.prudnikweb.hypernova.ui.components.Glyph
import com.prudnikweb.hypernova.ui.components.Icon
import com.prudnikweb.hypernova.ui.components.TagChip
import com.prudnikweb.hypernova.ui.components.glassChoice
import com.prudnikweb.hypernova.ui.home.EffortSheet
import com.prudnikweb.hypernova.ui.home.claudeEffortTitle
import com.prudnikweb.hypernova.ui.theme.HN
import com.prudnikweb.hypernova.ui.theme.HText
import com.prudnikweb.hypernova.ui.theme.Type
import kotlinx.coroutines.launch

/**
 * The session sheet's Effort part, on Overview (a Claude Code session's; Codex's effort goes with
 * its model): the effort it runs at, as the Mac knows it (Claude Code's status line, else what it
 * was started with or last set to), and, while it can be changed from here, a way to another one:
 * the effort picker, and the Mac types `/effort` into its terminal ([Hub.setEffort]). The picker
 * waits for the Mac's answer: where Claude Code asked "Change effort level?", its own words with
 * Switch and Keep ([ChangeAskedPart]); a refusal, said there. Where it can't be changed, why, as for
 * the mode.
 */
@Composable
internal fun EffortPart(hub: Hub, s: Session) {
    val toast = LocalToast.current
    val appScope = LocalAppScope.current
    val res = wordsNow()
    val nextTurn = stringResource(Str.effort_next_turn)
    val change = ClaudeEffort.changeable(s, canChangeMode(s))
    // What was picked, until the Mac says otherwise (its answer, or the status line later).
    var shown by remember(s.id, s.effort) { mutableStateOf(s.effort) }
    var picking by rememberSaveable { mutableStateOf(false) }
    val name = claudeEffortTitle(shown)
    val said = res.getString(Str.ns_effort_said, name)
    Row(
        Modifier
            .heightIn(min = 44.dp)
            .choiceShape(12.dp)
            .glassChoice(false, 12.dp)
            .then(
                if (change) Modifier.clickable(remember { MutableInteractionSource() }, indication = null, role = Role.Button, onClickLabel = stringResource(Str.ns_change)) { picking = true }
                else Modifier,
            )
            .semantics(mergeDescendants = true) { contentDescription = said }
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        HText(consoleCase(stringResource(Str.effort)), style = Type.label, color = HN.inkDim, maxLines = 1)
        Spacer(Modifier.width(10.dp))
        TagChip(name)
        if (change) {
            Spacer(Modifier.width(10.dp))
            Icon(Glyph.Chevron, size = 11.dp, color = HN.inkDim)
        }
    }
    // Not said yet (Claude Code's default until its status line says), and why it can't change here.
    val lines = listOfNotNull(
        Str.session_sheet_effort_unknown.takeIf { shown == null },
        when {
            change -> null
            s.phase == Phase.Ended -> Str.session_sheet_mode_ended
            else -> Str.session_sheet_mode_watched
        },
    )
    for (line in lines) {
        Spacer(Modifier.height(6.dp))
        HText(stringResource(line), style = Type.small, color = HN.inkDim, modifier = Modifier.padding(start = 4.dp))
    }
    // The change the open picker waits on: the level on its way, Claude Code's question about it, or why it was refused.
    var going by remember(s.id) { mutableStateOf<String?>(null) }
    var asked by remember(s.id) { mutableStateOf<Pair<String, SwitchAsked>?>(null) }
    var refused by remember(s.id) { mutableStateOf<String?>(null) }
    val close = { picking = false; going = null; asked = null; refused = null }
    fun change(level: String, confirm: Boolean) {
        going = level
        asked = null
        refused = null
        appScope.launch {
            hub.setEffort(s.id, level, confirmSwitch = confirm)
                .onSuccess { later ->
                    shown = level
                    if (going == level) close()
                    if (later) toast(nextTurn)
                }
                .onFailure { e ->
                    if (going == level) going = null
                    when {
                        e is SwitchAsked && !confirm -> asked = level to e
                        picking -> refused = e.message.orEmpty()
                        else -> toast(e.message.orEmpty())
                    }
                }
        }
    }
    if (picking) EffortSheet(
        shown,
        // It stays open for the Mac's answer, as the model picker does: Claude Code may ask "Change effort level?" first.
        onPick = { level -> if (level != null && level != shown) change(level, confirm = false) else close() },
        onDismiss = close,
        // A running session has no "default" to go back to: the levels alone.
        withDefault = false,
        top = if (going != null || asked != null || refused != null) ({
            ChangeAskedPart(
                asked?.second?.let { it.title to it.warning },
                going = going?.let { claudeEffortTitle(it) },
                refused = refused,
                onSwitch = { asked?.first?.let { change(it, confirm = true) } },
                onKeep = close,
            )
        }) else null,
    )
}

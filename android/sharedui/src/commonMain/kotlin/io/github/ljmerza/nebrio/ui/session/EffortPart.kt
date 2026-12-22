package io.github.ljmerza.nebrio.ui.session

import io.github.ljmerza.nebrio.ui.components.consoleCase
import io.github.ljmerza.nebrio.data.Str
import io.github.ljmerza.nebrio.ui.platform.wordsNow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import io.github.ljmerza.nebrio.ui.platform.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.ljmerza.nebrio.data.ClaudeEffort
import io.github.ljmerza.nebrio.data.Station
import io.github.ljmerza.nebrio.data.Chat
import io.github.ljmerza.nebrio.data.SwitchAsked
import io.github.ljmerza.nebrio.ui.LocalLifeScope
import io.github.ljmerza.nebrio.ui.LocalFlash
import io.github.ljmerza.nebrio.ui.components.ListRow
import io.github.ljmerza.nebrio.ui.components.LabelChip
import io.github.ljmerza.nebrio.ui.home.EffortSheet
import io.github.ljmerza.nebrio.ui.home.claudeEffortTitle
import io.github.ljmerza.nebrio.ui.theme.Hue
import io.github.ljmerza.nebrio.ui.theme.Prose
import io.github.ljmerza.nebrio.ui.theme.Lettering
import kotlinx.coroutines.launch

/**
 * The session sheet's Effort part, on Overview (a Claude Code session's; Codex's effort goes with
 * its model): the effort it runs at, as the Mac knows it (Claude Code's status line, else what it
 * was started with or last set to), and, while it can be changed from here, a way to another one:
 * the effort picker, and the Mac types `/effort` into its terminal ([Station.setEffort]). The picker
 * waits for the Mac's answer: where Claude Code asked "Change effort level?", its own words with
 * Switch and Keep ([ChangeAskedPart]); a refusal, said there. Where it can't be changed, why, as for
 * the mode.
 */
@Composable
internal fun EffortPart(hub: Station, s: Chat) {
    val res = wordsNow()
    val change = ClaudeEffort.changeable(s, canChangeMode(s))
    // What was picked, until the Mac says otherwise (its answer, or the status line later).
    var shown by remember(s.ref, s.effort) { mutableStateOf(s.effort) }
    var picking by rememberSaveable { mutableStateOf(false) }
    val name = claudeEffortTitle(shown)
    val said = res.getString(Str.ns_effort_said, name)
    // The kit's row, as the model's line above it: the part's name, the effort's chip, and a chevron where it can change.
    ListRow(
        consoleCase(stringResource(Str.effort)),
        Modifier.semantics { contentDescription = said },
        onClick = if (change) ({ picking = true }) else null, onClickLabel = stringResource(Str.starter_alter),
        trailing = { LabelChip(name) },
    )
    // Not said yet (Claude Code's default until its status line says), and why it can't change here.
    val lines = listOfNotNull(
        Str.session_sheet_effort_unknown.takeIf { shown == null },
        if (change) null else modeFixedWhy(s),
    )
    for (line in lines) {
        Spacer(Modifier.height(6.dp))
        Prose(stringResource(line), style = Lettering.fine, color = Hue.textDim, modifier = Modifier.padding(start = 4.dp))
    }
    if (picking) EffortPicker(hub, s, shown, onShown = { shown = it }, onClose = { picking = false })
}

/**
 * The effort picker for a running Claude Code session, as the session sheet's Effort row and Home's long-press menu open it
 * (owner, 2026-11-13): the levels, [shown] marked, and a pick types `/effort` ([Station.setEffort]). It stays open for the
 * Mac's answer: where Claude Code asked "Change effort level?", its own words with Switch and Keep ([ChangeAskedPart]); a
 * refusal, said there. Done, [onShown] has the new level and it closes ([onClose]); an answer after it closed is a toast.
 * [frame] draws the levels, the one chosen, what a pick calls, the way out and what goes above them: the sheet, unless a system draws them another way.
 */
@Composable
internal fun EffortPicker(
    hub: Station, s: Chat, shown: String?, onShown: (String) -> Unit, onClose: () -> Unit,
    frame: @Composable (chosen: String?, onPick: (String?) -> Unit, onDismiss: () -> Unit, top: (@Composable () -> Unit)?) -> Unit =
        { chosen, onPick, onDismiss, top -> EffortSheet(chosen, onPick, onDismiss, withDefault = false, top = top) },
) {
    val toast = LocalFlash.current
    val appScope = LocalLifeScope.current
    val nextTurn = stringResource(Str.effort_next_turn)
    val nowShown by rememberUpdatedState(onShown)
    val closed by rememberUpdatedState(onClose)
    // Whether it's still open when the Mac answers: a refusal is said in it, else in a toast.
    val open = remember { mutableStateOf(true) }
    DisposableEffect(Unit) { onDispose { open.value = false } }
    // The change it waits on: the level on its way, Claude Code's question about it, or why it was refused.
    var going by remember(s.ref) { mutableStateOf<String?>(null) }
    var asked by remember(s.ref) { mutableStateOf<Pair<String, SwitchAsked>?>(null) }
    var refused by remember(s.ref) { mutableStateOf<String?>(null) }
    val close = { going = null; asked = null; refused = null; closed() }
    fun change(level: String, confirm: Boolean) {
        going = level
        asked = null
        refused = null
        appScope.launch {
            hub.setEffort(s.ref, level, confirmSwitch = confirm)
                .onSuccess { later ->
                    nowShown(level)
                    if (going == level) close()
                    if (later) toast(nextTurn)
                }
                .onFailure { e ->
                    if (going == level) going = null
                    when {
                        e is SwitchAsked && !confirm -> asked = level to e
                        open.value -> refused = e.message.orEmpty()
                        else -> toast(e.message.orEmpty())
                    }
                }
        }
    }
    // A running session has no "default" to go back to: the levels alone.
    frame(
        shown,
        // It stays open for the Mac's answer, as the model picker does: Claude Code may ask "Change effort level?" first.
        { level -> if (level != null && level != shown) change(level, confirm = false) else close() },
        close,
        if (going != null || asked != null || refused != null) ({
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

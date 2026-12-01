package com.prudnikweb.hypernova.ui.home

import com.prudnikweb.hypernova.data.Str
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.prudnikweb.hypernova.ui.components.SelectRow
import com.prudnikweb.hypernova.ui.platform.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.data.ClaudeEffort
import com.prudnikweb.hypernova.ui.session.ChatDrawer
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.ui.theme.Prose
import com.prudnikweb.hypernova.ui.theme.Lettering

// Claude Code's reasoning effort (data/Effort.kt): the new-session sheet's Effort chip opens this
// picker, and so does the session sheet's Overview. Codex's efforts stay in its model picker
// (CodexPickers.kt).

/** A Claude Code effort as a chip and the picker say it: "Default" for none, else as Codex's are said ("Extra high", "Max"). */
@Composable
internal fun claudeEffortTitle(level: String?): String = if (level == null) stringResource(Str.effort_default) else effortName(level)

/** What an effort does, in one line. */
@Composable
internal fun claudeEffortLine(level: String?): String = stringResource(
    when (level) {
        "low" -> Str.effort_low_desc
        "medium" -> Str.effort_medium_desc
        "high" -> Str.effort_high_desc
        "xhigh" -> Str.effort_xhigh_desc
        "max" -> Str.effort_max_desc
        else -> Str.effort_default_desc
    },
)

/**
 * Claude Code's efforts as rows, lowest first, each with what it does, the chosen one marked; a tap
 * is the choice. [withDefault]: "Default" first (a new session: nothing passed); a running session
 * has none to go back to, so it lists the levels alone. [top]: said over the rows, under the title (a
 * running session's change on its way, Claude Code's question about it, or its refusal: EffortPart.kt).
 */
@Composable
internal fun EffortSheet(effort: String?, onPick: (String?) -> Unit, onDismiss: () -> Unit, withDefault: Boolean = true, top: (@Composable () -> Unit)? = null) {
    val title = stringResource(Str.effort)
    ChatDrawer(title, onDismiss) {
        Prose(title, style = Lettering.banner, color = Hue.text)
        if (top != null) {
            Spacer(Modifier.height(10.dp))
            top()
        }
        Spacer(Modifier.height(10.dp))
        val levels: List<String?> = if (withDefault) listOf(null) + ClaudeEffort.LEVELS else ClaudeEffort.LEVELS
        for (level in levels) EffortRow(level, level == effort) { onPick(level) }
    }
}

@Composable
private fun EffortRow(level: String?, selected: Boolean, onClick: () -> Unit) {
    val name = claudeEffortTitle(level)
    val line = claudeEffortLine(level)
    SelectRow(onClick, chosen = selected, radio = true, said = "$name. $line", min = 56.dp) {
        Column(Modifier.weight(1f).clearAndSetSemantics { }) {
            Prose(name, style = Lettering.main, color = Hue.text, maxLines = 1)
            Prose(line, style = Lettering.fine, color = Hue.textDim, maxLines = 2)
        }
        PickedMark(selected)
    }
}

package com.prudnikweb.hypernova.ui.session

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.ui.theme.Lettering
import com.prudnikweb.hypernova.ui.theme.Prose
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.data.Strings
import com.prudnikweb.hypernova.ui.fx.durationWords
import com.prudnikweb.hypernova.ui.platform.stringResource
import com.prudnikweb.hypernova.ui.platform.wordsNow

/** A row's least height: a comfortable list row. */
private val ShellRowHeight = 44.dp

/** The dot's size. */
private val ShellDot = 8.dp

/** How faded a stopped command's dot is. */
private const val ShellDotFaded = 0.35f

/** How often the running times are brought up to date. */
private const val ShellTick = 1_000L

/**
 * The session's background commands, one read-only row per shell in the given order, drawn straight into the caller's
 * column: what each runs, how it stands, and how long it has run (counting up each second while it runs).
 */
@Composable
internal fun ShellsPart(shells: List<SheetShell>) {
    if (shells.isEmpty()) return
    val now by produceState(System.currentTimeMillis()) {
        while (true) {
            delay(ShellTick)
            value = System.currentTimeMillis()
        }
    }
    val strings = wordsNow()
    for (shell in shells) {
        key(shell.id) {
            ShellRow(shell, now, strings)
        }
    }
}

/** Whether a shell is still going. */
private fun SheetShell.going(): Boolean = say == ShellSay.Running || say == ShellSay.MonitorRunning

/** One background command: its dot, its command and how it stands, and its time; heard as one sentence. */
@Composable
private fun ShellRow(shell: SheetShell, now: Long, strings: Strings) {
    val going = shell.going()
    val command = shell.text ?: stringResource(Str.session_sheet_shell_no_command)
    val words = when (shell.say) {
        ShellSay.Running -> stringResource(Str.session_sheet_shell_running)
        ShellSay.MonitorRunning -> stringResource(Str.session_sheet_shell_monitor_running)
        ShellSay.Finished -> stringResource(Str.session_sheet_shell_finished)
        ShellSay.Failed -> stringResource(Str.session_sheet_shell_failed)
        ShellSay.FailedCode -> stringResource(Str.session_sheet_shell_failed_code, shell.exitCode ?: 0)
        ShellSay.Stopped -> stringResource(Str.session_sheet_shell_stopped)
        ShellSay.Unknown -> stringResource(Str.session_sheet_shell_unknown, durationWords(strings, now - shell.startedAt))
    }
    val time = if (shell.say == ShellSay.Unknown) {
        null
    } else {
        durationWords(strings, ((shell.endedAt ?: now) - shell.startedAt).coerceAtLeast(0L))
    }
    val said = stringResource(Str.session_sheet_shell_said, command, words, time ?: "")
        .trimEnd { it == ' ' || it == ',' }

    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = ShellRowHeight)
            .semantics(mergeDescendants = true) { contentDescription = said }
            .padding(horizontal = 4.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(ShellDot)
                .clearAndSetSemantics {}
                .background(if (going) Hue.highlight else Hue.textDim.copy(alpha = ShellDotFaded), CircleShape),
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f).clearAndSetSemantics {}) {
            Prose(
                command,
                style = Lettering.codeSmall,
                color = if (going) Hue.text else Hue.textMuted,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Prose(
                words,
                style = Lettering.fine,
                color = Hue.textDim,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (time != null) {
            Spacer(Modifier.width(12.dp))
            Prose(
                time,
                Modifier.clearAndSetSemantics {},
                style = Lettering.codeSmall,
                color = Hue.textDim,
                maxLines = 1,
            )
        }
    }
}

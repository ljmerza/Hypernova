package com.prudnikweb.hypernova.ui.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.data.Post
import com.prudnikweb.hypernova.data.Plural
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.ui.platform.pluralStringResource
import com.prudnikweb.hypernova.ui.platform.stringResource
import com.prudnikweb.hypernova.ui.reply.NoteTone
import com.prudnikweb.hypernova.ui.reply.ToolLine
import com.prudnikweb.hypernova.ui.reply.ToolState

/**
 * Fork: a folded run of Claude's work (ToolRuns.kt) as one tool row: "● Used 8 tools Read ×3 · Bash ×2 ·
 * home-assistant ×3". While Claude is still in it ([live]): "Using", its dot blinking, and the latest call under the
 * line ("ha_get_state · light.kitchen"). A tap opens it to the rows themselves ([item] draws each, as the chat would),
 * under its words.
 */
@Composable
internal fun ToolRunRow(run: ChatRow.Run, open: Boolean, live: Boolean, onToggle: () -> Unit, modifier: Modifier = Modifier, item: @Composable (Post) -> Unit) {
    ToolLine(
        pluralStringResource(if (live) Plural.run_calls_now else Plural.run_calls_done, run.calls, run.calls),
        run.verbs.joinToString(" · ") { (verb, n) -> if (n > 1) "$verb ×$n" else verb },
        chatLook(), modifier,
        state = if (live) ToolState.Running else ToolState.Done,
        call = false,
        stateWords = if (live) stringResource(Str.condition_active) else null,
        onClick = onToggle,
        clickLabel = stringResource(if (open) Str.shrink else Str.display_all),
        note = run.hint?.takeIf { live && !open },
        noteTone = NoteTone.Quiet,
        children = if (!open) null else {
            {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (it in run.items) key(it.rowId) { item(it) }
                }
            }
        },
    )
}

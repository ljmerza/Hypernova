package io.github.ljmerza.nebrio.ui.home

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.ljmerza.nebrio.data.AgentJoin
import io.github.ljmerza.nebrio.data.Str
import io.github.ljmerza.nebrio.data.WorkerState
import io.github.ljmerza.nebrio.data.WorkerView
import io.github.ljmerza.nebrio.ui.components.diamond
import io.github.ljmerza.nebrio.ui.components.hollowDiamond
import io.github.ljmerza.nebrio.ui.components.struckDiamond
import io.github.ljmerza.nebrio.ui.console.ConsoleRow
import io.github.ljmerza.nebrio.ui.fx.durationWords
import io.github.ljmerza.nebrio.ui.platform.stringResource
import io.github.ljmerza.nebrio.ui.platform.wordsNow
import io.github.ljmerza.nebrio.ui.theme.atlasConsoleLook

/*
 * One of Claude Code's or Codex's agents under its session's row, when the row is open (owner, 2026-12-17; docs/DESIGN.md,
 * "The agents mark"): its name, what state it's in (it runs: only agents in progress are listed, 2026-12-20) and how long it
 * has run. Which agents a row has is data/AgentFold.kt's.
 */

/**
 * [a] as a row of the list: a diamond for its state (solid and lit while it runs, hollow when it's done, struck when it
 * didn't finish or was stopped), its name, over how it ended once it has, and at the end how long it has run (to [now])
 * or took. No "sub-agent" tag is drawn (the owner, 2026-12-20: "I know it is from the indent, it takes up too much
 * space"); a screen reader still hears it. One target of at least 48dp calling [onOpen]; heard as "name, sub-agent,
 * state, time". [indent]: how far in from the row's edge. [join]: the thin line that hangs it on the row above, as an isolated
 * session hangs on its starter ([familyJoin]; `FoldedRow.agentJoin` says how); none by default. [gap]: what the list leaves
 * between two rows, which the line crosses.
 */
@Composable
fun AgentFoldRow(a: WorkerView, now: Long, onOpen: () -> Unit, modifier: Modifier = Modifier, indent: Dp = 16.dp, join: AgentJoin? = null, gap: Dp = 8.dp) {
    val look = atlasConsoleLook()
    val res = wordsNow()
    val state = when {
        a.inFlight -> a.busyWith?.takeIf { it.isNotBlank() } ?: stringResource(Str.session_sheet_agent_working)
        a.condition == WorkerState.Broke -> stringResource(Str.worker_broke_brief)
        a.condition == WorkerState.Halted -> stringResource(Str.action_halted)
        else -> stringResource(Str.status_agent_done)
    }
    val time = durationWords(res, ((a.closeTime ?: now) - a.launchTime).coerceAtLeast(0L))
    val tag = stringResource(Str.agents_fold_tag)
    val said = stringResource(Str.session_sheet_agent_said, a.caption, "$tag, $state", time)
    val tint = when {
        a.inFlight -> look.live
        a.condition == WorkerState.Broke -> look.stop
        else -> look.dim
    }
    ConsoleRow(
        a.caption, look,
        modifier.fillMaxWidth().agentJoin(join, look, gap).padding(start = indent).semantics { contentDescription = said },
        // What it's doing isn't drawn while it works (the owner, 2026-12-21: smaller cards for agents); it's still heard.
        detail = state.takeIf { !a.inFlight }, end = time,
        lead = {
            Canvas(Modifier.size(12.dp)) {
                val c = Offset(size.width / 2f, size.height / 2f)
                val r = size.width / 2f - 1f
                when {
                    a.inFlight -> diamond(c, r, tint)
                    a.condition == WorkerState.Finished -> hollowDiamond(c, r, tint, 1f)
                    else -> struckDiamond(c, r, tint, 1f)
                }
            }
        },
        onClick = onOpen, onClickLabel = stringResource(Str.session_sheet_open_agent),
    )
}

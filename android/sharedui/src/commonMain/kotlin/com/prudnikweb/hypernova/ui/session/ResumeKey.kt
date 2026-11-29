package com.prudnikweb.hypernova.ui.session

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.data.Reopen
import com.prudnikweb.hypernova.data.Chat
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.ui.LocalAppScope
import com.prudnikweb.hypernova.ui.components.Button
import com.prudnikweb.hypernova.ui.components.ButtonKind
import com.prudnikweb.hypernova.ui.components.Glyph
import com.prudnikweb.hypernova.ui.components.kitLook
import com.prudnikweb.hypernova.ui.platform.stringResource
import com.prudnikweb.hypernova.ui.platform.wordsNow
import com.prudnikweb.hypernova.ui.theme.HText
import com.prudnikweb.hypernova.ui.theme.Type
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/*
 * Resume with nothing sent (owner, 2026-11-16; docs/DECISIONS.md, "Resume from History, idle"): the key on an ended
 * session's screen, History's long-press menu (ui/home/HistoryMenu.kt) and the desktop's session pane all start it through
 * one [ReopenRun], so each shows it busy while the server starts it and says the server's own words when it refuses.
 */

/** Whether an ended session's screen offers Resume ([Reopen.offered]). */
internal fun reopenOffered(s: Chat): Boolean = Reopen.offered(s)

/**
 * One Resume of one session: [busy] while the server starts it (the key can't be pressed again meanwhile), [refused] the
 * server's words when it said no, until the next try. It runs on the app's scope, so leaving the screen doesn't cut it off.
 */
@Stable
class ReopenRun internal constructor(private val hub: Station, private val id: String, private val scope: CoroutineScope, private val fallback: String) {
    var busy by mutableStateOf(false)
        private set
    var refused by mutableStateOf<String?>(null)
        private set

    /** Asks the server to start it; [onResumed] gets the id of the session that now runs. A second press while busy does nothing. */
    fun go(onResumed: (String) -> Unit) {
        if (busy) return
        busy = true
        refused = null
        scope.launch {
            hub.reopen(id)
                .onSuccess { runsAs ->
                    busy = false
                    onResumed(runsAs)
                }
                .onFailure { e ->
                    refused = e.message?.takeIf { it.isNotBlank() } ?: fallback
                    busy = false
                }
        }
    }
}

/** A [ReopenRun] for session [id] on [hub], kept while the screen shows that session. */
@Composable
fun rememberReopen(hub: Station, id: String): ReopenRun {
    val scope = LocalAppScope.current
    val fallback = wordsNow().getString(Str.err_reopen)
    return remember(hub, id) { ReopenRun(hub, id, scope, fallback) }
}

/** The Resume button: "Resuming…" and not pressable while [run] is busy. */
@Composable
fun ReopenButton(run: ReopenRun, onResumed: (String) -> Unit, modifier: Modifier = Modifier, kind: ButtonKind = ButtonKind.Main) {
    Button(
        stringResource(if (run.busy) Str.reopen_busy else Str.reopen), { run.go(onResumed) }, modifier,
        kind = kind, enabled = !run.busy, glyph = Glyph.Play,
    )
}

/** Under the button: that nothing is sent, or the server's words when it refused (read out as they come). */
@Composable
fun ReopenWords(run: ReopenRun, modifier: Modifier = Modifier) {
    val look = kitLook()
    val refused = run.refused
    HText(
        refused ?: stringResource(Str.reopen_line),
        modifier.semantics { liveRegion = LiveRegionMode.Polite },
        style = Type.small, color = if (refused != null) look.stop else look.dim,
    )
}

/**
 * The key on an ended session's screen, just above the box, where writing would resume it: Resume, and under it that
 * nothing is sent (or why it couldn't). Once the server has started it the session isn't ended and the screen drops the
 * key; [onResumed] gets the id that now runs.
 */
@Composable
internal fun ResumeKey(hub: Station, s: Chat, onResumed: (String) -> Unit) {
    val run = rememberReopen(hub, s.ref)
    Column(Modifier.fillMaxWidth()) {
        ReopenButton(run, onResumed, Modifier.fillMaxWidth())
        ReopenWords(run, Modifier.padding(start = 6.dp, end = 6.dp, top = 6.dp))
    }
}

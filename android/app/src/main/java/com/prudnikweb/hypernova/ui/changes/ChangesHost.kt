// Modified by Leonardo Merza, 2026. See NOTICE.
package com.prudnikweb.hypernova.ui.changes

import com.prudnikweb.hypernova.ui.theme.Spacing
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.prudnikweb.hypernova.data.ChangesRepo
import com.prudnikweb.hypernova.data.Hub
import com.prudnikweb.hypernova.data.Phase
import com.prudnikweb.hypernova.data.Session
import com.prudnikweb.hypernova.data.changes.Answer
import com.prudnikweb.hypernova.ui.LocalAppScope
import com.prudnikweb.hypernova.ui.LocalOpener
import com.prudnikweb.hypernova.ui.LocalToast
import com.prudnikweb.hypernova.ui.components.LocalHaze
import com.prudnikweb.hypernova.ui.components.ScreenScaffold
import com.prudnikweb.hypernova.ui.components.agentName
import com.prudnikweb.hypernova.ui.components.screenBottom
import com.prudnikweb.hypernova.ui.fx.Grain
import com.prudnikweb.hypernova.ui.theme.HN
import com.prudnikweb.hypernova.ui.theme.Type
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.launch

/** The phone's frame for the shared Changes pages (`ui/changes` in `:sharedui`): the window over the session, the top bar, the routes and the send. */
internal fun phoneChangesLook() = ChangesLook(
    ink = HN.ink, muted = HN.inkMuted, faint = HN.inkDim, accent = HN.accent, warning = HN.amber, danger = HN.danger, rule = HN.line,
    band = HN.ink.copy(alpha = 0.09f),
    addedWash = HN.accent.copy(alpha = 0.10f), removedWash = HN.danger.copy(alpha = 0.10f),
    codeKeyword = HN.accentBright, codeText = HN.amber, codeNumber = HN.amber.copy(alpha = 0.7f), codeComment = HN.inkDim,
    heading = Type.body, body = Type.small, small = Type.small.copy(fontSize = 12.sp, lineHeight = 16.sp), code = Type.monoSmall,
    side = Spacing.side,
)

private fun <T> Result<T>.toAnswer(): Answer<T> = fold({ Answer.Got(it) }, { Answer.Failed(it.message) })

/** The agent is in a turn, or waits on an answer. */
private fun Session.agentAtWork(): Boolean = phase == Phase.Working || phase == Phase.Starting || phase == Phase.NeedsYou

/** The session's changes, in their own window over it. The session sheet's git line opens it. */
@Composable
internal fun ChangesDialog(hub: Hub, session: Session, onDismiss: () -> Unit) {
    val appScope = LocalAppScope.current
    val opener = LocalOpener.current
    val toast = LocalToast.current
    val folder = session.cwd?.trimEnd('/')?.substringAfterLast('/') ?: session.project
    val calls = remember(session.id) {
        ChangesCalls(
            loadList = { everything -> ChangesRepo.load(session.id, everything).toAnswer() },
            loadDelta = { path -> ChangesRepo.diff(session.id, path).toAnswer() },
            send = { request ->
                appScope.launch {
                    hub.send(session.id, request)
                        .onSuccess { id -> if (id != session.id) opener.switchSession(id) }
                        .onFailure { toast(it.message.orEmpty()) }
                }
            },
            close = onDismiss,
        )
    }
    val state = rememberChangesState(session.id, folder, session.agentAtWork(), agentName(session.codex), calls)
    val back = { if (!state.back()) onDismiss() }
    Dialog(onDismissRequest = back, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        val haze = remember { HazeState() }
        val look = remember { phoneChangesLook() }
        CompositionLocalProvider(LocalHaze provides haze) {
            Box(Modifier.fillMaxSize().background(HN.bg)) {
                ScreenScaffold(sourceKey = "changes:${session.id}", title = state.title, subtitle = state.subtitle, onBack = back) { top, source ->
                    ChangesView(state, look, Modifier.then(source), PaddingValues(top = top, bottom = screenBottom()))
                }
                Grain(Modifier.fillMaxSize())
            }
        }
    }
}

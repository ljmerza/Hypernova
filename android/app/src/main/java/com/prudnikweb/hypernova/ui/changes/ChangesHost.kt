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
import com.prudnikweb.hypernova.data.EditsRepo
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.data.ChatStage
import com.prudnikweb.hypernova.data.Chat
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
private fun Chat.agentAtWork(): Boolean = stage == ChatStage.Working || stage == ChatStage.Starting || stage == ChatStage.NeedsYou

/** The session's changes, in their own window over it. The session sheet's git line opens it. */
@Composable
internal fun ChangesDialog(hub: Station, session: Chat, onDismiss: () -> Unit) {
    val appScope = LocalAppScope.current
    val opener = LocalOpener.current
    val toast = LocalToast.current
    val folder = session.workFolder?.trimEnd('/')?.substringAfterLast('/') ?: session.workspace
    val calls = remember(session.ref) {
        ChangesCalls(
            loadList = { everything -> EditsRepo.fetch(session.ref, everything).toAnswer() },
            loadDelta = { path -> EditsRepo.patch(session.ref, path).toAnswer() },
            send = { request ->
                appScope.launch {
                    hub.deliver(session.ref, request)
                        .onSuccess { id -> if (id != session.ref) opener.switchSession(id) }
                        .onFailure { toast(it.message.orEmpty()) }
                }
            },
            close = onDismiss,
        )
    }
    val state = rememberChangesState(session.ref, folder, session.agentAtWork(), agentName(session.codex), calls)
    val back = { if (!state.back()) onDismiss() }
    Dialog(onDismissRequest = back, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        val haze = remember { HazeState() }
        val look = remember { phoneChangesLook() }
        CompositionLocalProvider(LocalHaze provides haze) {
            Box(Modifier.fillMaxSize().background(HN.bg)) {
                ScreenScaffold(sourceKey = "changes:${session.ref}", title = state.title, subtitle = state.subtitle, onBack = back) { top, source ->
                    ChangesView(state, look, Modifier.then(source), PaddingValues(top = top, bottom = screenBottom()))
                }
                Grain(Modifier.fillMaxSize())
            }
        }
    }
}

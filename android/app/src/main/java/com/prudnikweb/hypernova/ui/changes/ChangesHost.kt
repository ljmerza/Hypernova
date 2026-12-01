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
import com.prudnikweb.hypernova.ui.LocalLifeScope
import com.prudnikweb.hypernova.ui.LocalLauncher
import com.prudnikweb.hypernova.ui.LocalFlash
import com.prudnikweb.hypernova.ui.components.LocalFrost
import com.prudnikweb.hypernova.ui.components.ScreenFrame
import com.prudnikweb.hypernova.ui.components.engineName
import com.prudnikweb.hypernova.ui.components.screenBottom
import com.prudnikweb.hypernova.ui.fx.FilmNoise
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.ui.theme.Lettering
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.launch

/** The phone's frame for the shared Changes pages (`ui/changes` in `:sharedui`): the window over the session, the top bar, the routes and the send. */
internal fun phoneChangesLook() = ChangesLook(
    ink = Hue.text, muted = Hue.textMuted, faint = Hue.textDim, accent = Hue.highlight, warning = Hue.caution, danger = Hue.alarm, rule = Hue.rule,
    band = Hue.text.copy(alpha = 0.09f),
    addedWash = Hue.highlight.copy(alpha = 0.10f), removedWash = Hue.alarm.copy(alpha = 0.10f),
    codeKeyword = Hue.highlightBright, codeText = Hue.caution, codeNumber = Hue.caution.copy(alpha = 0.7f), codeComment = Hue.textDim,
    heading = Lettering.main, body = Lettering.fine, small = Lettering.fine.copy(fontSize = 12.sp, lineHeight = 16.sp), code = Lettering.codeSmall,
    side = Spacing.side,
)

private fun <T> Result<T>.toAnswer(): Answer<T> = fold({ Answer.Got(it) }, { Answer.Failed(it.message) })

/** The agent is in a turn, or waits on an answer. */
private fun Chat.agentAtWork(): Boolean = stage == ChatStage.Busy || stage == ChatStage.Launching || stage == ChatStage.YourTurn

/** The session's changes, in their own window over it. The session sheet's git line opens it. */
@Composable
internal fun EditsDialog(hub: Station, session: Chat, onDismiss: () -> Unit) {
    val appScope = LocalLifeScope.current
    val opener = LocalLauncher.current
    val toast = LocalFlash.current
    val folder = session.workFolder?.trimEnd('/')?.substringAfterLast('/') ?: session.workspace
    val calls = remember(session.ref) {
        ChangesCalls(
            loadList = { everything -> EditsRepo.fetch(session.ref, everything).toAnswer() },
            loadDelta = { path -> EditsRepo.patch(session.ref, path).toAnswer() },
            send = { request ->
                appScope.launch {
                    hub.deliver(session.ref, request)
                        .onSuccess { id -> if (id != session.ref) opener.moveChat(id) }
                        .onFailure { toast(it.message.orEmpty()) }
                }
            },
            close = onDismiss,
        )
    }
    val state = rememberChangesState(session.ref, folder, session.agentAtWork(), engineName(session.codex), calls)
    val back = { if (!state.back()) onDismiss() }
    Dialog(onDismissRequest = back, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        val haze = remember { HazeState() }
        val look = remember { phoneChangesLook() }
        CompositionLocalProvider(LocalFrost provides haze) {
            Box(Modifier.fillMaxSize().background(Hue.ground)) {
                ScreenFrame(sourceKey = "changes:${session.ref}", title = state.title, subtitle = state.subtitle, onBack = back) { top, source ->
                    ChangesView(state, look, Modifier.then(source), PaddingValues(top = top, bottom = screenBottom()))
                }
                FilmNoise(Modifier.fillMaxSize())
            }
        }
    }
}

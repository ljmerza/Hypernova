package com.prudnikweb.hypernova.ui.changes

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import com.prudnikweb.hypernova.data.changes.Answer
import com.prudnikweb.hypernova.data.Chat
import com.prudnikweb.hypernova.data.ChatStage
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.prudnikweb.hypernova.data.EditsRepo
import com.prudnikweb.hypernova.ui.fx.FilmNoise
import dev.chrisbanes.haze.HazeState
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.ui.theme.Lettering
import com.prudnikweb.hypernova.ui.LocalFlash
import com.prudnikweb.hypernova.ui.components.LocalFrost
import com.prudnikweb.hypernova.ui.LocalLauncher
import com.prudnikweb.hypernova.ui.LocalLifeScope
import com.prudnikweb.hypernova.ui.components.ScreenFrame
import com.prudnikweb.hypernova.ui.theme.Spacing
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.ui.components.engineName
import com.prudnikweb.hypernova.ui.components.screenBottom

/**
 * The Changes pages' colours and type on the phone, in the app's own palette. The phone's file viewer borrows it too,
 * so both read alike.
 */
internal fun phoneChangesLook(): ChangesLook = ChangesLook(
    ink = Hue.text,
    muted = Hue.textMuted,
    faint = Hue.textDim,
    accent = Hue.highlight,
    warning = Hue.caution,
    danger = Hue.alarm,
    rule = Hue.rule,
    band = Hue.text.copy(alpha = 0.09f),
    addedWash = Hue.highlight.copy(alpha = 0.10f),
    removedWash = Hue.alarm.copy(alpha = 0.10f),
    codeKeyword = Hue.highlightBright,
    codeText = Hue.caution,
    codeNumber = Hue.caution.copy(alpha = 0.7f),
    codeComment = Hue.textDim,
    heading = Lettering.main,
    body = Lettering.fine,
    small = Lettering.fine.copy(fontSize = 12.sp, lineHeight = 16.sp),
    code = Lettering.codeSmall,
    side = Spacing.side,
)

/**
 * A session's changes, in a full-screen window of their own over the session: the changed files and one file's
 * differences. Back (or any request to dismiss) steps back one page; from the list it calls [onDismiss].
 * Commit requests go to [hub] in the app's own scope, so they finish even after the window has gone.
 */
@Composable
internal fun EditsDialog(hub: Station, session: Chat, onDismiss: () -> Unit) {
    val dismiss by rememberUpdatedState(onDismiss)
    val station by rememberUpdatedState(hub)
    val launcher by rememberUpdatedState(LocalLauncher.current)
    val flash by rememberUpdatedState(LocalFlash.current)
    val life = LocalLifeScope.current
    val ref = session.ref

    val calls = remember(ref) {
        ChangesCalls(
            loadList = { everything -> EditsRepo.fetch(ref, everything).asAnswer() },
            loadDelta = { path -> EditsRepo.patch(ref, path).asAnswer() },
            send = { request ->
                handToAgent(life, station, ref, request, moveTo = { launcher.moveChat(it) }, say = { flash(it) })
            },
            close = { dismiss() },
        )
    }
    val state = rememberChangesState(
        key = ref,
        folder = folderShown(session),
        agentAtWork = session.stage in agentWorking,
        agent = engineName(session.codex),
        calls = calls,
    )
    val stepBack: () -> Unit = { if (!state.back()) dismiss() }

    Dialog(
        onDismissRequest = stepBack,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        val frost = remember { HazeState() }
        CompositionLocalProvider(LocalFrost provides frost) {
            Box(Modifier.fillMaxSize().background(Hue.ground)) {
                ScreenFrame(
                    sourceKey = "changes:${session.ref}",
                    title = state.title,
                    subtitle = state.subtitle,
                    onBack = stepBack,
                ) { top, source ->
                    ChangesView(
                        state,
                        phoneChangesLook(),
                        source,
                        contentPadding = PaddingValues(top = top, bottom = screenBottom()),
                    )
                }
                FilmNoise(Modifier.fillMaxSize())
            }
        }
    }
}

/** The stages in which the agent is in a turn, or waiting on an answer. */
private val agentWorking = setOf(ChatStage.Busy, ChatStage.Launching, ChatStage.YourTurn)

/** The work folder's last part (a trailing slash ignored), else the session's project name. */
private fun folderShown(session: Chat): String =
    session.workFolder?.trimEnd('/')?.substringAfterLast('/')?.takeIf { it.isNotEmpty() } ?: session.workspace

/** A server's result as the pages' answer. */
private fun <T> Result<T>.asAnswer(): Answer<T> = fold(
    onSuccess = { Answer.Got(it) },
    onFailure = { Answer.Failed(it.message) },
)

/**
 * Delivers a commit [request] into session [ref] on [hub], in [life]. When the words went on in another session,
 * that one is shown ([moveTo]); a failure is said ([say]).
 */
private fun handToAgent(
    life: CoroutineScope,
    hub: Station,
    ref: String,
    request: String,
    moveTo: (String) -> Unit,
    say: (String) -> Unit,
) {
    life.launch {
        val result = try {
            hub.deliver(ref, request)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
        result.fold(
            onSuccess = { landed -> if (landed != ref) moveTo(landed) },
            onFailure = { say(it.message.orEmpty()) },
        )
    }
}

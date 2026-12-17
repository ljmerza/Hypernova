package com.prudnikweb.hypernova.ui.changes

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import com.prudnikweb.hypernova.data.Chat
import com.prudnikweb.hypernova.data.ChatStage
import com.prudnikweb.hypernova.data.EditsRepo
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.data.changes.Answer
import com.prudnikweb.hypernova.ui.LocalFlash
import com.prudnikweb.hypernova.ui.LocalLauncher
import com.prudnikweb.hypernova.ui.LocalLifeScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * What the Changes pages ask of their host, for [session] on [hub]: the server's two requests, and a commit request
 * handed to the session's agent in the app's own scope, so it finishes even after the pages have gone. [close] is
 * what the pages call when the window should go away.
 */
@Composable
fun rememberChangesCalls(hub: Station, session: Chat, close: () -> Unit): ChangesCalls {
    val dismiss by rememberUpdatedState(close)
    val station by rememberUpdatedState(hub)
    val launcher by rememberUpdatedState(LocalLauncher.current)
    val flash by rememberUpdatedState(LocalFlash.current)
    val life = LocalLifeScope.current
    val ref = session.ref
    return remember(ref) {
        ChangesCalls(
            loadList = { everything -> EditsRepo.fetch(ref, everything).asAnswer() },
            loadDelta = { path -> EditsRepo.patch(ref, path).asAnswer() },
            send = { request -> handToAgent(life, station, ref, request, moveTo = { launcher.moveChat(it) }, say = { flash(it) }) },
            close = { dismiss() },
        )
    }
}

/** Whether the session's agent is in a turn, or waiting on an answer: committing waits for it. */
fun agentAtWork(session: Chat): Boolean = session.stage in agentWorking

/** The work folder's last part (a trailing slash ignored), else the session's project name. */
fun changesFolder(session: Chat): String =
    session.workFolder?.trimEnd('/')?.substringAfterLast('/')?.takeIf { it.isNotEmpty() } ?: session.workspace

private val agentWorking = setOf(ChatStage.Busy, ChatStage.Launching, ChatStage.YourTurn)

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

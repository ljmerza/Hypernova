package com.prudnikweb.hypernova.ui.session

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.prudnikweb.hypernova.data.BlockedCall
import com.prudnikweb.hypernova.ui.components.BusyLine
import com.prudnikweb.hypernova.ui.components.Button
import com.prudnikweb.hypernova.ui.components.ButtonKind
import com.prudnikweb.hypernova.ui.components.Card
import com.prudnikweb.hypernova.data.Chat
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.ui.theme.Lettering
import com.prudnikweb.hypernova.ui.theme.LocalConsole
import com.prudnikweb.hypernova.ui.LocalFlash
import com.prudnikweb.hypernova.ui.LocalLifeScope
import com.prudnikweb.hypernova.ui.theme.Prose
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.ui.components.choiceShape
import com.prudnikweb.hypernova.ui.components.kitLook
import com.prudnikweb.hypernova.ui.platform.rememberHaptics
import com.prudnikweb.hypernova.ui.platform.stringResource

/** The gap between each two pieces of the list. */
private val BlockedGap = 10.dp

/** How far the intro and the empty words sit in from the side edges. */
private val BlockedInset = 4.dp

/** The corner rounding of the command's box in the older look. */
private val TargetRadius = 6.dp

/** How much wider Allow & retry is than Dismiss. */
private const val RetryWeight = 1.25f

/** How often the cards' ages are brought up to date. */
private const val AgeTick = 30_000L

/** The mark before a `Bash` command. */
private const val BashTool = "Bash"
private const val BashMark = "$ "
private const val OtherMark = "› "
private const val McpSplit = "__"

/**
 * The session sheet's list of [session]'s tool calls that were refused while the owner was away, newest first, each
 * with Dismiss and Allow & retry. Loads from [hub] when it first shows and whenever the session's blocked count
 * changes; [onLoaded] once after the first answer, [onRetried] after a successful Allow & retry, and [onEmptied]
 * whenever an action leaves the list empty.
 */
@Composable
internal fun BlockedCalls(
    hub: Station,
    session: Chat,
    onRetried: () -> Unit,
    onLoaded: () -> Unit = {},
    onEmptied: () -> Unit = {},
) {
    key(session.ref) {
        BlockedOfOne(hub, session, onRetried, onLoaded, onEmptied)
    }
}

/** What happens after an answer: the failure's words, or none. */
private fun failureWords(error: Throwable): String = error.message ?: ""

/** Asks [ask], turning a thrown error into a failure (but letting cancellation through). */
private suspend fun askSafely(ask: suspend () -> Result<List<BlockedCall>>): Result<List<BlockedCall>> =
    try {
        ask()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        Result.failure(e)
    }

/** [BlockedCalls] for one session: everything remembered here starts over with another session. */
@Composable
private fun BlockedOfOne(
    hub: Station,
    session: Chat,
    onRetried: () -> Unit,
    onLoaded: () -> Unit,
    onEmptied: () -> Unit,
) {
    val ref = session.ref
    var calls by remember { mutableStateOf(emptyList<BlockedCall>()) }
    var failure by remember { mutableStateOf<String?>(null) }
    var answered by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var asks by remember { mutableIntStateOf(0) }

    val latestLoaded by rememberUpdatedState(onLoaded)
    val latestRetried by rememberUpdatedState(onRetried)
    val latestEmptied by rememberUpdatedState(onEmptied)
    val latestHub by rememberUpdatedState(hub)

    val life = LocalLifeScope.current
    val flash by rememberUpdatedState(LocalFlash.current)
    val haptics = rememberHaptics()
    val retriedWords = stringResource(Str.blocked_retried)

    LaunchedEffect(session.blockedCalls, asks) {
        val answer = askSafely { latestHub.blocked(ref) }
        answer.fold(
            onSuccess = { calls = it; failure = null },
            onFailure = { failure = failureWords(it) },
        )
        if (!answered) {
            answered = true
            latestLoaded()
        }
    }

    val now by produceState(System.currentTimeMillis()) {
        while (true) {
            delay(AgeTick)
            value = System.currentTimeMillis()
        }
    }

    fun act(retry: Boolean, call: BlockedCall) {
        if (busy) return
        busy = true
        if (retry) haptics.confirm()
        life.launch {
            try {
                val answer = askSafely {
                    if (retry) latestHub.retryBlocked(ref, call.id) else latestHub.dismissBlocked(ref, call.id)
                }
                answer.fold(
                    onSuccess = {
                        calls = it
                        failure = null
                        if (retry) {
                            flash(retriedWords)
                            latestRetried()
                        }
                        if (it.isEmpty()) latestEmptied()
                    },
                    onFailure = { flash(failureWords(it)) },
                )
            } finally {
                busy = false
            }
        }
    }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(BlockedGap)) {
        val failed = failure
        when {
            !answered -> BusyLine(stringResource(Str.blocked_loading))
            failed != null && calls.isEmpty() -> Column {
                Prose(failed, style = Lettering.main, color = Hue.alarm)
                Spacer(Modifier.height(8.dp))
                Button(stringResource(Str.redo_attempt), onClick = { asks++ })
            }
            calls.isEmpty() -> Prose(
                stringResource(Str.blocked_empty),
                Modifier.padding(start = BlockedInset),
                style = Lettering.fine,
                color = Hue.textDim,
            )
            else -> Prose(
                stringResource(Str.blocked_intro),
                Modifier.padding(horizontal = BlockedInset),
                style = Lettering.fine,
                color = Hue.textDim,
            )
        }
        for (call in calls) {
            key(call.id) {
                RefusedCallCard(
                    call = call,
                    now = now,
                    busy = busy,
                    onDismiss = { act(retry = false, call) },
                    onRetry = { act(retry = true, call) },
                )
            }
        }
    }
}

/** The short tag of a tool's name: an MCP tool's own name, its underscores as spaces, upper-cased. */
private fun toolTag(tool: String): String {
    val words = tool.substringAfterLast(McpSplit).replace('_', ' ')
    return (if (words.isBlank()) tool else words).uppercase()
}

/** One blocked call as a card: its tag and age, why it was refused, what it would run, and its two buttons. */
@Composable
private fun RefusedCallCard(
    call: BlockedCall,
    now: Long,
    busy: Boolean,
    onDismiss: () -> Unit,
    onRetry: () -> Unit,
) {
    Card(Modifier.fillMaxWidth(), edge = kitLook().ask) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Prose(
                toolTag(call.tool),
                Modifier.weight(1f),
                style = Lettering.caption,
                color = Hue.caution,
                maxLines = 1,
            )
            Spacer(Modifier.width(8.dp))
            Prose(agoShort(call.at, now), style = Lettering.codeSmall, color = Hue.textDim, maxLines = 1)
        }
        Spacer(Modifier.height(4.dp))
        val why = call.why
        val reason = when {
            call.reason == BlockedCall.AWAY -> stringResource(Str.blocked_reason_away)
            !why.isNullOrBlank() -> stringResource(Str.blocked_reason_auto_why, why)
            else -> stringResource(Str.blocked_reason_auto)
        }
        Prose(reason, style = Lettering.fine, color = Hue.textMuted)
        if (call.target.isNotBlank()) {
            Spacer(Modifier.height(8.dp))
            BlockedTarget(call.tool, call.target)
        }
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                stringResource(Str.blocked_dismiss),
                onClick = onDismiss,
                modifier = Modifier.weight(1f),
                kind = ButtonKind.Quiet,
                enabled = !busy,
            )
            Button(
                stringResource(Str.blocked_retry),
                onClick = onRetry,
                modifier = Modifier.weight(RetryWeight),
                kind = ButtonKind.Main,
                enabled = !busy,
            )
        }
    }
}

/** The whole of what the call would run, never cut, in a dark box, as the approval card draws a command. */
@Composable
private fun BlockedTarget(tool: String, target: String) {
    val mark = if (tool == BashTool) BashMark else OtherMark
    val text = buildAnnotatedString {
        withStyle(SpanStyle(color = Hue.caution)) { append(mark) }
        append(target)
    }
    val outline = if (LocalConsole.current == null) RoundedCornerShape(TargetRadius) else RectangleShape
    Box(
        Modifier
            .fillMaxWidth()
            .choiceShape(TargetRadius)
            .background(Hue.ground.copy(alpha = 0.92f), outline)
            .border(1.dp, Hue.rule, outline)
            .padding(10.dp),
    ) {
        BasicText(
            text,
            style = Lettering.code.copy(color = Hue.text),
            overflow = TextOverflow.Clip,
            softWrap = true,
        )
    }
}

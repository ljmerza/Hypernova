// Modified by Leonardo Merza, 2026. See NOTICE.
package com.prudnikweb.hypernova.ui.session

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import com.prudnikweb.hypernova.ui.theme.HN
import com.prudnikweb.hypernova.ui.theme.HText
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.data.Post
import com.prudnikweb.hypernova.ui.LocalAppScope
import com.prudnikweb.hypernova.ui.LocalOpener
import com.prudnikweb.hypernova.ui.LocalToast
import com.prudnikweb.hypernova.data.Delivery
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.ui.theme.Type
import com.prudnikweb.hypernova.data.WaitingEdit
import com.prudnikweb.hypernova.data.WaitingTooLate
import com.prudnikweb.hypernova.ui.components.consoleCase
import com.prudnikweb.hypernova.ui.platform.rememberCopier
import com.prudnikweb.hypernova.ui.platform.stringResource
import com.prudnikweb.hypernova.ui.chat.WaitingEditBody
import com.prudnikweb.hypernova.ui.platform.wordsNow

/** A hub call's answer, with a thrown failure taken as a failed answer (a cancellation still cancels). */
private suspend fun <T> answerOf(call: suspend () -> Result<T>): Result<T> = try {
    call()
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    Result.failure(e)
}

/** Toasts a failure's message, except a [WaitingTooLate]: the chat already says the message went. */
private fun toastUnlessTooLate(toast: (String) -> Unit, failure: Throwable) {
    if (failure !is WaitingTooLate) toast(failure.message ?: "")
}

@Composable
internal fun WaitingMenu(hub: Station, item: Post.Mine, onDismiss: () -> Unit, sessionId: String? = null, onEdit: (WaitingEdit) -> Unit = {}) {
    val scope = LocalAppScope.current
    val toast = LocalToast.current
    val opener = LocalOpener.current
    val strings = wordsNow()
    val copier = rememberCopier()
    val edited by rememberUpdatedState(onEdit)
    val session = sessionId ?: ""

    ChatSheet(title = stringResource(Str.chat_menu_title), onDismiss = onDismiss) {
        HText(consoleCase(stringResource(Str.you)), style = Type.label, color = HN.inkDim)
        HText(item.content, style = Type.small, color = HN.inkMuted, maxLines = 3, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(12.dp))

        val waitingId = item.pendingId
        if (item.delivery == Delivery.ChatGone && waitingId != null) {
            SheetAction(ChatGlyph.NewSession, stringResource(Str.waiting_start_new), onClick = {
                onDismiss()
                scope.launch {
                    answerOf { hub.startFromPending(waitingId) }.fold(
                        onSuccess = { opener.switchSession(it) },
                        onFailure = { toast(it.message ?: "") },
                    )
                }
            })
        }
        SheetAction(ChatGlyph.Edit, stringResource(Str.waiting_edit), onClick = {
            onDismiss()
            scope.launch {
                answerOf { hub.openWaitingEdit(session, item) }.fold(
                    onSuccess = { edited(it) },
                    onFailure = { toastUnlessTooLate(toast, it) },
                )
            }
        })
        SheetAction(ChatGlyph.Copy, stringResource(Str.chat_copy), onClick = {
            copier.copy(strings.getString(Str.chat_copy), item.content)
            if (!copier.saysCopied) toast(strings.getString(Str.chat_copied))
            onDismiss()
        })
        SheetAction(ChatGlyph.Remove, stringResource(Str.waiting_remove), color = HN.danger, onClick = {
            onDismiss()
            scope.launch {
                answerOf { hub.removeWaitingMessage(session, item) }.onFailure { toastUnlessTooLate(toast, it) }
            }
        })
    }
}

/** Whether an edit's sheet has settled it (saved or put back): then nothing more goes to the hub for it. */
private class EditSettled { var done = false }

@Composable
internal fun WaitingEditSheet(hub: Station, edit: WaitingEdit, onClose: () -> Unit) {
    // A new edit is a new sheet: nothing of the last one's carries over.
    key(edit) {
        val scope = LocalAppScope.current
        val toast = LocalToast.current
        val currentHub by rememberUpdatedState(hub)
        val close by rememberUpdatedState(onClose)
        val settled = remember { EditSettled() }

        // Taken off the screen without a Save or a Cancel: the message goes back as it was.
        DisposableEffect(Unit) {
            onDispose {
                if (!settled.done) {
                    settled.done = true
                    currentHub.cancelWaitingEdit(edit)
                }
            }
        }

        val cancel = {
            if (!settled.done) {
                settled.done = true
                currentHub.cancelWaitingEdit(edit)
                close()
            }
        }
        val save = { words: String ->
            if (!settled.done) {
                settled.done = true
                close()
                val hubNow = currentHub
                scope.launch {
                    answerOf { hubNow.saveWaitingEdit(edit, words) }.onFailure { toastUnlessTooLate(toast, it) }
                }
            }
        }

        ChatSheet(title = stringResource(Str.waiting_edit), onDismiss = cancel) {
            WaitingEditBody(edit, onSave = save, onCancel = cancel)
        }
    }
}

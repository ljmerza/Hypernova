package com.prudnikweb.hypernova.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import com.prudnikweb.hypernova.ui.components.Capsule
import com.prudnikweb.hypernova.ui.components.CapsuleKind
import com.prudnikweb.hypernova.data.Chat
import com.prudnikweb.hypernova.data.DeleteKind
import com.prudnikweb.hypernova.ui.components.FrostedCard
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.data.Kernel
import com.prudnikweb.hypernova.ui.theme.Lettering
import com.prudnikweb.hypernova.data.MenuOffer
import com.prudnikweb.hypernova.ui.theme.Prose
import com.prudnikweb.hypernova.ui.session.ReopenButton
import com.prudnikweb.hypernova.ui.session.ReopenWords
import com.prudnikweb.hypernova.data.Reopen
import com.prudnikweb.hypernova.data.SESSION_NAME_MAX
import com.prudnikweb.hypernova.desktop.Shell
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.desktop.Ui
import com.prudnikweb.hypernova.desktop.offersRename
import com.prudnikweb.hypernova.ui.session.rememberReopen
import com.prudnikweb.hypernova.desktop.removeBody
import com.prudnikweb.hypernova.ui.platform.wordsNow

/** The test tag of the session pane's own actions card (the status bar has another Stop). */
const val ACTIONS_TAG = "session-actions"

/** The rename box's fill strength. */
private const val NAME_FILL_ALPHA = 0.9f

/**
 * The phone's session menu as buttons in the desktop's session pane, for session [s] on [hub]: Resume first for an
 * ended one, then Rename, Stop and Remove from list as the menu offers them. Stop goes at once; Remove asks first and
 * says what it closes; the server's own words go to [shell] when it can't. Draws nothing at all when nothing is offered.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SessionActions(hub: Station, s: Chat, shell: Shell, modifier: Modifier = Modifier) {
    val offer = MenuOffer.of(s)
    val rename = offersRename(s, offer)
    val stop = offer.stop
    val remove = offer.delete
    val resume = Reopen.offered(s)
    if (!rename && !stop && !remove && !resume) return

    var renaming by remember(s.ref) { mutableStateOf(false) }
    var asking by remember(s.ref) { mutableStateOf(false) }

    FrostedCard(modifier.testTag(ACTIONS_TAG)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp)) {
            if (resume) {
                val run = rememberReopen(hub, s.ref)
                val words = wordsNow()
                val name = s.name
                // The callback is given the id the session runs as once it's back, not words: say the session's own name.
                ReopenButton(run, onResumed = { _ -> shell.say(words.getString(Str.reopen_done, name)) })
                ReopenWords(run, Modifier.padding(top = 6.dp, bottom = 8.dp))
            }
            if (renaming && rename) {
                NameForm(hub, s, onClose = { renaming = false })
            } else if (rename || stop || remove) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (rename) {
                        Capsule(Ui.session_rename.text(), onClick = { renaming = true }, kind = CapsuleKind.Neutral, height = 36.dp)
                    }
                    if (stop) {
                        Capsule(
                            Ui.session_stop.text(),
                            onClick = {
                                val id = s.ref
                                Kernel.jobs.launch {
                                    hub.stopSession(id).onFailure { shell.say(it.ownWords() ?: Ui.err_stop_session.text()) }
                                }
                            },
                            kind = CapsuleKind.Neutral,
                            height = 36.dp,
                        )
                    }
                    if (remove) {
                        Capsule(Ui.session_remove.text(), onClick = { asking = true }, kind = CapsuleKind.Risky, height = 36.dp)
                    }
                }
            }
        }
    }

    if (asking) {
        val kind = DeleteKind.of(s)
        if (kind == DeleteKind.OpenElsewhere) {
            ConfirmModal(
                title = Ui.session_delete_cant_q.format(s.name),
                body = Ui.session_delete_cant_body.text(),
                confirm = Ui.documents_ok.text(),
                onConfirm = { asking = false },
                onDismiss = { asking = false },
                cancel = null,
            )
        } else {
            ConfirmModal(
                title = Ui.session_delete_q.format(s.name),
                body = removeBody(kind),
                confirm = Ui.session_remove_short.text(),
                onConfirm = {
                    asking = false
                    val id = s.ref
                    Kernel.jobs.launch {
                        hub.deleteSession(id).onFailure { shell.say(it.ownWords() ?: Ui.err_delete_session.text()) }
                    }
                },
                onDismiss = { asking = false },
                danger = true,
            )
        }
    }
}

/** A failure's own words, when it has any. */
private fun Throwable.ownWords(): String? = message?.takeIf { it.isNotBlank() }

/** The rename form's state for one session: the box's words, whether it's saving, an error, and the box's focus. */
private class NameDraft(val oldName: String) {
    var value by mutableStateOf(TextFieldValue(oldName, TextRange(0, oldName.length)))
    var saving by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    var focused by mutableStateOf(false)

    val canSave: Boolean
        get() = value.text.isNotBlank() && value.text.trim() != oldName && !saving
}

/**
 * The rename form: the new name, starting from the old one chosen whole; it stays open while the server renames and
 * says why when it can't. [onClose] closes it.
 */
@Composable
private fun NameForm(hub: Station, s: Chat, onClose: () -> Unit) {
    val draft = remember(s.ref) { NameDraft(s.name) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(focus) {
        try {
            focus.requestFocus()
        } catch (_: IllegalStateException) {
            // Not attached yet or not focusable: the person can click it.
        }
    }
    val label = Ui.session_name.text()

    fun save() {
        if (!draft.canSave) return
        draft.saving = true
        draft.error = null
        val id = s.ref
        val words = draft.value.text
        Kernel.jobs.launch {
            hub.renameSession(id, words)
                .onSuccess { onClose() }
                .onFailure {
                    draft.error = it.ownWords() ?: Ui.err_rename.text()
                    draft.saving = false
                }
        }
    }

    Column(Modifier.fillMaxWidth()) {
        Prose(label.uppercase(), style = Lettering.caption, color = Hue.textDim)
        Spacer(Modifier.height(6.dp))
        val edge = when {
            draft.error != null -> Hue.alarm
            draft.focused -> Hue.highlightDim
            else -> Hue.rule
        }
        Box(
            Modifier
                .fillMaxWidth()
                .background(Hue.ground900.copy(alpha = NAME_FILL_ALPHA))
                .border(1.dp, edge)
                .padding(horizontal = 12.dp, vertical = 10.dp),
        ) {
            BasicTextField(
                value = draft.value,
                onValueChange = { v ->
                    val kept = if (v.text.length > SESSION_NAME_MAX) {
                        val text = v.text.take(SESSION_NAME_MAX)
                        v.copy(
                            text = text,
                            selection = TextRange(v.selection.start.coerceAtMost(text.length), v.selection.end.coerceAtMost(text.length)),
                        )
                    } else {
                        v
                    }
                    if (kept.text != draft.value.text) draft.error = null
                    draft.value = kept
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(focus)
                    .onFocusChanged { draft.focused = it.isFocused }
                    .onPreviewKeyEvent { e ->
                        if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                        when (e.key) {
                            Key.Enter, Key.NumPadEnter -> {
                                save()
                                true
                            }
                            Key.Escape -> {
                                onClose()
                                true
                            }
                            else -> false
                        }
                    }
                    .semantics { contentDescription = label },
                textStyle = Lettering.main.copy(color = Hue.text),
                singleLine = true,
                cursorBrush = SolidColor(Hue.highlight),
            )
        }
        draft.error?.let { words ->
            Spacer(Modifier.height(6.dp))
            Prose(words, Modifier.semantics { liveRegion = LiveRegionMode.Assertive }, style = Lettering.fine, color = Hue.alarm)
        }
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
            Capsule(Ui.abort.text(), onClick = onClose, kind = CapsuleKind.Faint, height = 36.dp)
            Capsule(Ui.store.text(), onClick = { save() }, kind = CapsuleKind.Main, height = 36.dp, enabled = draft.canSave)
        }
    }
}

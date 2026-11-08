package com.prudnikweb.hypernova.ui.later

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.data.later.LaterStatus
import com.prudnikweb.hypernova.data.later.LaterWords
import com.prudnikweb.hypernova.data.later.LocalLaterTime
import com.prudnikweb.hypernova.data.later.SendWhen
import com.prudnikweb.hypernova.data.later.WaitingItem
import com.prudnikweb.hypernova.data.later.canSendNow
import com.prudnikweb.hypernova.data.later.whenLine
import com.prudnikweb.hypernova.data.later.whenTone

/** One compact row in the chat's list of waiting messages. The whole row is a single button. */
@Composable
fun WaitingRow(item: WaitingItem, look: LaterLook, nowMs: Long, onOpen: () -> Unit, modifier: Modifier = Modifier) {
    val t = LocalLaterTime.current
    Column(
        modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(role = Role.Button, onClickLabel = LaterWords.open(), onClick = onOpen)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        LText(item.text, look.body, look.ink, maxLines = 1)
        LText(whenLine(item, nowMs, t), look.small, look.toneColor(whenTone(item)), maxLines = 1)
    }
}

/** The opened item: its text to edit, when it goes, and what can be done with it. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WaitingDetail(
    item: WaitingItem,
    look: LaterLook,
    nowMs: Long,
    onSaveText: (String) -> Unit,
    onChangeWhen: () -> Unit,
    onCancelIt: () -> Unit,
    onTryAgain: () -> Unit,
    onClose: () -> Unit,
) {
    val t = LocalLaterTime.current
    var draft by remember(item.id, item.text) { mutableStateOf(item.text) }
    var confirming by remember(item.id) { mutableStateOf(false) }
    val sent = item.status == LaterStatus.Sent
    val changed = draft != item.text && draft.isNotBlank()

    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        LText(LaterWords.waitingMessage(), look.title, look.ink, Modifier.semantics { heading() })
        if (sent) {
            LText(item.text, look.body, look.ink)
        } else {
            BasicTextField(
                value = draft,
                onValueChange = { draft = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clip(ChoiceShape)
                    .background(look.raised)
                    .padding(horizontal = 12.dp, vertical = 12.dp)
                    .semantics { contentDescription = LaterWords.messageText() },
                textStyle = look.body.merge(TextStyle(color = look.ink)),
                cursorBrush = SolidColor(look.accent),
            )
        }
        LText(whenLine(item, nowMs, t), look.small, look.toneColor(whenTone(item)))
        if (item.whenToSend is SendWhen.Repeat && item.timesSent > 0) {
            LText(LaterWords.sentSoFar(item.timesSent), look.small, look.muted)
        }

        if (!sent) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                LaterButton(LaterWords.changeWhen(), look, onClick = onChangeWhen)
                if (changed) {
                    LaterButton(LaterWords.save(), look, onClick = { onSaveText(draft) }, color = look.accent)
                }
                if (canSendNow(item)) {
                    val words = when (item.status) {
                        LaterStatus.Waiting, LaterStatus.Ready -> LaterWords.sendNow()
                        else -> LaterWords.sendIt()
                    }
                    LaterButton(words, look, onClick = {
                        // Send what the person sees: keep an unsaved edit first.
                        if (changed) onSaveText(draft)
                        onTryAgain()
                    })
                }
            }
            LaterSwitch(confirming, look) { asking ->
                if (asking) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        LText(LaterWords.cancelThisMessage(), look.body, look.ink)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            LaterButton(LaterWords.keepIt(), look, onClick = { confirming = false })
                            LaterButton(LaterWords.cancelIt(), look, onClick = {
                                confirming = false
                                onCancelIt()
                            }, color = look.danger)
                        }
                    }
                } else {
                    LaterButton(LaterWords.cancelIt(), look, onClick = { confirming = true }, color = look.danger, filled = false)
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
            LaterButton(LaterWords.close(), look, onClick = onClose, filled = false, color = look.muted)
        }
    }
}

package com.prudnikweb.hypernova.ui.files

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.data.files.FileTransfer
import com.prudnikweb.hypernova.data.files.FilesWords
import com.prudnikweb.hypernova.data.files.ReadyFile
import com.prudnikweb.hypernova.data.files.TransferState

/** Tag on the progress bar, for tests. */
const val TransferProgressTag = "files.transferProgress"

internal fun handOffLabel(kind: HandOff): String = when (kind) {
    HandOff.Send -> FilesWords.sendTo
    HandOff.Save -> FilesWords.saveACopy
    HandOff.OpenWith -> FilesWords.openIn
}

/** A bar for a download begun elsewhere (such as from a web page). The same bar FileView shows. */
@Composable
fun TransferBar(
    transfer: FileTransfer,
    look: FilesLook,
    note: HandOffNote?,
    offers: Set<HandOff>,
    onHandOff: (HandOff, ReadyFile) -> Unit,
    onOpenSaved: (HandOffNote.Saved) -> Unit,
    onClearNote: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state = transfer.state
    Column(modifier.fillMaxWidth().padding(horizontal = look.side, vertical = RowRoom)) {
        when {
            state is TransferState.Running -> {
                PlainWords(FilesWords.getting(transfer.fileName), look.small, look.ink, Modifier.semantics { heading() })
                ProgressLine(state.done, state.total, look, Modifier.padding(vertical = 6.dp))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    PlainWords(
                        if (state.total > 0) FilesWords.progressKnown(state.done, state.total) else FilesWords.progressSoFar(state.done),
                        look.code, look.faint, Modifier.weight(1f),
                    )
                    QuietButton(FilesWords.stop, look, { transfer.stop() })
                }
            }
            state is TransferState.Failed -> {
                PlainWords(FilesWords.failure(state.trouble, state.done), look.small, look.muted)
                ButtonRow {
                    QuietButton(FilesWords.dismiss, look, { transfer.dismissFailure() })
                    if (state.trouble.canRetry) QuietButton(FilesWords.retry, look, { transfer.start() })
                }
            }
            note is HandOffNote.Saved -> {
                PlainWords(FilesWords.copySaved, look.small, look.muted)
                ButtonRow {
                    QuietButton(FilesWords.done, look, onClearNote)
                    QuietButton(FilesWords.viewIt, look, { onOpenSaved(note) })
                }
            }
            else -> {
                when {
                    note is HandOffNote.SaveFailed -> PlainWords(FilesWords.saveFailed, look.small, look.muted)
                    note is HandOffNote.NoAppForIt -> PlainWords(FilesWords.noAppForIt, look.small, look.muted)
                    state is TransferState.Done && note == null -> PlainWords(FilesWords.downloaded(state.bytes), look.code, look.faint)
                }
                val kinds = HandOff.entries.filter { it in offers }
                if (kinds.isNotEmpty()) {
                    ButtonRow {
                        for (kind in kinds) {
                            QuietButton(handOffLabel(kind), look, {
                                onClearNote()
                                transfer.start { onHandOff(kind, it) }
                            })
                        }
                    }
                }
            }
        }
    }
}

/** 3 dp tall, rounded, accent on a rule track; a quarter-width accent at 60% when the total is unknown. */
@Composable
private fun ProgressLine(done: Long, total: Long, look: FilesLook, modifier: Modifier = Modifier) {
    val known = total > 0
    val fraction = if (known) (done.toDouble() / total).toFloat().coerceIn(0f, 1f) else 0.25f
    val label = FilesWords.progressLabel
    Box(
        modifier
            .fillMaxWidth()
            .height(3.dp)
            .clip(RoundedCornerShape(1.5.dp))
            .background(look.rule)
            .semantics {
                contentDescription = label
                progressBarRangeInfo = if (known) ProgressBarRangeInfo(fraction, 0f..1f) else ProgressBarRangeInfo.Indeterminate
            }
            .testTag(TransferProgressTag),
    ) {
        Box(
            Modifier
                .fillMaxWidth(fraction)
                .fillMaxHeight()
                .alpha(if (known) 1f else 0.6f)
                .clip(RoundedCornerShape(1.5.dp))
                .background(look.accent),
        )
    }
}

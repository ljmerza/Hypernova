package com.prudnikweb.hypernova.desktop.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.awtTransferable
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.desktop.Ui
import com.prudnikweb.hypernova.ui.components.Emblem
import com.prudnikweb.hypernova.ui.components.Mark
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.ui.theme.Lettering
import com.prudnikweb.hypernova.ui.theme.Prose
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.Transferable
import java.io.File

/** The tag of the frame that shows where held files will go, for the tests. */
const val DROP_TAG = "drop-frame"

/** How much of what's under the frame still shows. */
private const val FRAME_FILL_ALPHA = 0.78f

/**
 * [content] as a place to drop files from this computer. [onFiles] is null where files can't go: then nothing is taken
 * and nothing shows. While files are held over it, a frame says they'll go here.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun FileDrop(onFiles: ((List<File>) -> Unit)?, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val take by rememberUpdatedState(onFiles)
    var over by remember { mutableStateOf(false) }
    val target = remember {
        object : DragAndDropTarget {
            override fun onEntered(event: DragAndDropEvent) {
                over = true
            }

            override fun onExited(event: DragAndDropEvent) {
                over = false
            }

            override fun onEnded(event: DragAndDropEvent) {
                over = false
            }

            override fun onDrop(event: DragAndDropEvent): Boolean {
                over = false
                val into = take ?: return false
                val files = filesOf(event)
                if (files.isEmpty()) return false
                into(files)
                return true
            }
        }
    }
    Box(
        modifier.dragAndDropTarget(shouldStartDragAndDrop = { e -> take != null && transferableOf(e)?.isDataFlavorSupported(DataFlavor.javaFileListFlavor) == true }, target = target),
        propagateMinConstraints = true,
    ) {
        content()
        if (over && onFiles != null) DropFrame()
    }
}

/** AWT's event carries the files; a test hands them over as they are. */
@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
private fun transferableOf(event: DragAndDropEvent): Transferable? =
    event.nativeEvent as? Transferable ?: runCatching { event.awtTransferable }.getOrNull()

private fun filesOf(event: DragAndDropEvent): List<File> = runCatching {
    (transferableOf(event)?.getTransferData(DataFlavor.javaFileListFlavor) as? List<*>).orEmpty().filterIsInstance<File>()
}.getOrDefault(emptyList())

/** Dropped files, as the attach button takes them ([take] says what's too large or too many); a folder says it can't go. */
internal fun attachDropped(files: List<File>, take: (List<File>) -> Unit, say: (String) -> Unit) {
    val (folders, plain) = files.partition { it.isDirectory }
    folders.firstOrNull()?.let { say(Ui.desk_drop_folder.text().format(it.name)) }
    if (plain.isNotEmpty()) take(plain)
}

/** A dashed frame just inside the pane, the paper clip and the button's own words in its middle. It takes no clicks. */
@Composable
private fun BoxScope.DropFrame() {
    Box(
        Modifier.matchParentSize().padding(8.dp).testTag(DROP_TAG)
            .background(Hue.ground900.copy(alpha = FRAME_FILL_ALPHA))
            .drawBehind {
                drawRoundRect(
                    Hue.highlight,
                    cornerRadius = CornerRadius(16.dp.toPx()),
                    style = Stroke(2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(10.dp.toPx(), 7.dp.toPx()))),
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        val plate = RoundedCornerShape(12.dp)
        // Solid, so the words never cross what's underneath.
        Column(
            Modifier.background(Hue.ground900, plate).border(1.dp, Hue.ruleStrong, plate).padding(horizontal = 28.dp, vertical = 18.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
        ) {
            Emblem(Mark.Paperclip, size = 28.dp, color = Hue.highlight)
            Spacer(Modifier.height(10.dp))
            Prose(Ui.enclose.text(), style = Lettering.main, color = Hue.text)
        }
    }
}

package com.prudnikweb.hypernova.ui.files

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.unit.Dp
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.data.Storage
import com.prudnikweb.hypernova.data.ViewerTextStore
import com.prudnikweb.hypernova.data.files.FileTransfer
import com.prudnikweb.hypernova.data.files.ReadyFile
import com.prudnikweb.hypernova.data.files.cacheFolderName
import com.prudnikweb.hypernova.data.files.tidyFetched
import com.prudnikweb.hypernova.ui.changes.ChangesLook
import com.prudnikweb.hypernova.ui.changes.colourCode
import com.prudnikweb.hypernova.ui.chat.chatLook
import com.prudnikweb.hypernova.ui.chat.markdownDocument
import com.prudnikweb.hypernova.ui.chat.rememberChatCalls
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.ui.viewer.readingRows
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * One file on the server, read in the shared [FileView] with everything a host would otherwise repeat: its download ([downloads]
 * is the folder every fetched copy goes under, tidied of what's a day old), Markdown read as the chat draws a reply, code in the
 * Changes pages' colours, and the text's zoom and wrapping kept for the next file. The host brings what's its system's: how a
 * picture is decoded ([decodePicture]), what a finished download is handed to ([note] and the three that follow), the frame's
 * [side] margin and its padding. A file named with a [line] is scrolled to it once its text is up.
 */
@Composable
fun FileViewHost(
    hub: Station,
    path: String,
    line: Int?,
    look: FilesLook,
    steps: TroubleSteps,
    colours: ChangesLook,
    storage: Storage,
    downloads: File,
    decodePicture: suspend (ByteArray) -> ImageBitmap?,
    side: Dp,
    note: HandOffNote?,
    onHandOff: (HandOff, ReadyFile) -> Unit,
    onOpenSaved: (HandOffNote.Saved) -> Unit,
    onClearNote: () -> Unit,
    onOpenAsPage: (() -> Unit)?,
    onOpenOther: ((String) -> Unit)?,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(),
) {
    val scope = rememberCoroutineScope()
    val name = path.takeLastWhile { it != '/' }
    val transfer = remember(path) {
        FileTransfer(scope, name, null, File(downloads, cacheFolderName(path)), { t, r, s, p -> hub.fetch(path, t, r, s, p) })
    }
    LaunchedEffect(path) { withContext(Dispatchers.IO) { tidyFetched(downloads, System.currentTimeMillis()) } }
    // Reading draws Markdown as the chat draws a reply, with wide tables and code scrolling sideways.
    val chat = chatLook()
    val chatCalls = rememberChatCalls()
    val state = rememberFileViewState(
        path = path,
        read = { hub.document(it) },
        decodePicture = decodePicture,
        prepareReading = { text ->
            val document = markdownDocument(text);
            { readingRows(document, chat, chatCalls, side = side, tone = Hue.textMuted) }
        },
        transfer = transfer,
    )
    // Code in the Changes screen's colours; the text's zoom and wrapping kept for the next file.
    val colourLine = remember(path, colours) { { line: String -> colourCode(line, path, colours) } }
    val text by remember(storage) { ViewerTextStore.state(storage) }
    val shown = state.content
    LaunchedEffect(shown, line) {
        if (line != null && shown is FileContent.Text) state.sourceList.scrollToItem((line - 1).coerceIn(0, maxOf(0, shown.preview.lines.size - 1)))
    }
    FileView(
        state = state,
        transfer = transfer,
        look = look,
        steps = steps,
        note = note,
        onHandOff = onHandOff,
        onOpenSaved = onOpenSaved,
        onClearNote = onClearNote,
        onOpenAsPage = onOpenAsPage,
        onOpenOther = onOpenOther,
        modifier = modifier,
        contentPadding = contentPadding,
        colourLine = colourLine,
        textZoom = text.zoom,
        onTextZoom = { ViewerTextStore.set(storage, text.copy(zoom = it)) },
        wrap = text.wrap,
        onWrap = { ViewerTextStore.set(storage, text.copy(wrap = it)) },
    )
}

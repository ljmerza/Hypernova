package com.prudnikweb.hypernova.ui.files

import com.prudnikweb.hypernova.ui.theme.Spacing
import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.Hub
import com.prudnikweb.hypernova.data.Route
import com.prudnikweb.hypernova.data.files.FileTransfer
import com.prudnikweb.hypernova.data.files.cacheFolderName
import com.prudnikweb.hypernova.data.files.sweepDownloads
import com.prudnikweb.hypernova.ui.LocalOpener
import com.prudnikweb.hypernova.ui.Opener
import com.prudnikweb.hypernova.ui.chat.isWebPage
import com.prudnikweb.hypernova.ui.chat.chatLook
import com.prudnikweb.hypernova.ui.chat.markdownDocument
import com.prudnikweb.hypernova.ui.chat.rememberChatCalls
import com.prudnikweb.hypernova.data.ViewerTextStore
import com.prudnikweb.hypernova.data.storage
import com.prudnikweb.hypernova.ui.changes.colourCode
import com.prudnikweb.hypernova.ui.changes.phoneChangesLook
import com.prudnikweb.hypernova.ui.viewer.readingRows
import com.prudnikweb.hypernova.ui.components.Glyph
import com.prudnikweb.hypernova.ui.components.GlyphButton
import com.prudnikweb.hypernova.ui.components.ScreenScaffold
import com.prudnikweb.hypernova.ui.home.tilde
import com.prudnikweb.hypernova.ui.settings.SettingsJump
import com.prudnikweb.hypernova.ui.theme.HN
import com.prudnikweb.hypernova.ui.theme.Type
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** The phone's frame for the shared folder browser and file view (`ui/files` in `:sharedui`): top bar, back gesture, the system's parts. */
internal fun phoneFilesLook() = FilesLook(
    ink = HN.ink, muted = HN.inkMuted, faint = HN.inkDim, accent = HN.accent, warning = HN.amber, danger = HN.danger, rule = HN.line,
    heading = Type.body, body = Type.small, small = Type.small.copy(fontSize = 12.sp, lineHeight = 16.sp), code = Type.monoSmall,
    side = Spacing.side,
)

private fun troubleSteps(hub: Hub, opener: Opener) = TroubleSteps(
    projectsRoot = hub.projectsRoot,
    shortenPath = ::tilde,
    openProjects = { root -> opener.files(root, root.trimEnd('/').substringAfterLast('/').ifEmpty { root }) },
    turnOnBrowsing = if (hub.mac.browseOutsideProjects == false) ({ opener.settings(SettingsJump.FILES) }) else null,
)

@Composable
fun FilesScreen(hub: Hub, route: Route.Files, onBack: () -> Unit) {
    val opener = LocalOpener.current
    var saved by rememberSaveable(route.key) { mutableStateOf(route.start) }
    val state = rememberFolderState(route.root, saved) { hub.files(it) }
    LaunchedEffect(state) { snapshotFlow { state.path }.collect { saved = it } }
    BackHandler(enabled = !state.atRoot) { state.up() }
    val bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val nowMs = remember { System.currentTimeMillis() }
    val look = remember { phoneFilesLook() }
    ScreenScaffold(
        sourceKey = route.key,
        title = route.title,
        subtitle = tilde(state.path),
        onBack = onBack,
        actions = { if (!state.atRoot) GlyphButton(Glyph.Up, stringResource(R.string.up_one), { state.up() }) },
    ) { top, source ->
        FilesBrowser(state, look, nowMs, troubleSteps(hub, opener), { opener.file(it) }, Modifier.then(source), PaddingValues(top = top, bottom = bottom + 24.dp))
    }
}

@Composable
fun FileViewer(hub: Hub, path: String, onBack: () -> Unit) {
    val opener = LocalOpener.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val name = path.substringAfterLast('/')
    val transfer = remember(path) { FileTransfer(scope, name, null, downloadFolder(context.cacheDir, path), { t, r, s, p -> hub.download(path, t, r, s, p) }) }
    val handOff = rememberPhoneHandOff()
    LaunchedEffect(path) { withContext(Dispatchers.IO) { sweepDownloads(File(context.cacheDir, DOWNLOADS), System.currentTimeMillis()) } }
    // Reading draws Markdown as the chat draws a reply, with wide tables and code scrolling sideways.
    val chat = chatLook()
    val chatCalls = rememberChatCalls()
    val state = rememberFileViewState(
        path = path,
        read = { hub.file(it) },
        decodePicture = ::decodeForScreen,
        prepareReading = { text ->
            val document = markdownDocument(text);
            { readingRows(document, chat, chatCalls, side = Spacing.side, tone = HN.inkMuted) }
        },
        transfer = transfer,
    )
    val look = remember { phoneFilesLook() }
    // Code in the Changes screen's colours; the text's zoom and wrapping kept for the next file.
    val colours = remember { phoneChangesLook() }
    val colourLine = remember(path, colours) { { line: String -> colourCode(line, path, colours) } }
    val storage = remember(context) { context.storage }
    val text by remember(storage) { ViewerTextStore.state(storage) }
    ScreenScaffold(
        sourceKey = "file:$path",
        title = name,
        subtitle = if ("/Hypernova/attachments/" in path) stringResource(R.string.attach_subtitle) else tilde(path.substringBeforeLast('/')),
        onBack = onBack,
    ) { top, source ->
        FileView(
            state = state,
            transfer = transfer,
            look = look,
            steps = troubleSteps(hub, opener),
            note = handOff.note,
            onHandOff = handOff::run,
            onOpenSaved = handOff::openSaved,
            onClearNote = handOff::clear,
            onOpenAsPage = if (isWebPage(path)) ({ opener.preview(path, null, name) }) else null,
            onOpenOther = { opener.files(it, it.substringAfterLast('/')) },
            modifier = Modifier.then(source),
            contentPadding = PaddingValues(top = top, bottom = bottom),
            colourLine = colourLine,
            textZoom = text.zoom,
            onTextZoom = { ViewerTextStore.set(storage, text.copy(zoom = it)) },
            wrap = text.wrap,
            onWrap = { ViewerTextStore.set(storage, text.copy(wrap = it)) },
        )
    }
}

/** The cache folder a download goes in: `FileProvider` lends what's under `shared/`, and the viewer tidies it. */
private const val DOWNLOADS = "shared/dl"

internal fun downloadFolder(cacheDir: File, source: String) = File(File(cacheDir, DOWNLOADS), cacheFolderName(source))

/** A picture at no more than 2560 pixels a side, so a big photo fits in memory. */
private suspend fun decodeForScreen(bytes: ByteArray): ImageBitmap? = withContext(Dispatchers.Default) {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 2560) sample *= 2
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })?.asImageBitmap()
}

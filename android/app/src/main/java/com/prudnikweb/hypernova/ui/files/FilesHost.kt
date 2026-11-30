package com.prudnikweb.hypernova.ui.files

import com.prudnikweb.hypernova.ui.theme.Spacing
import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.ui.Alignment
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import com.prudnikweb.hypernova.data.EncloseDrafts
import com.prudnikweb.hypernova.data.ServerFiles
import com.prudnikweb.hypernova.ui.LocalToast
import com.prudnikweb.hypernova.ui.components.BlurredBottom
import com.prudnikweb.hypernova.ui.components.Button
import com.prudnikweb.hypernova.ui.components.ButtonKind
import com.prudnikweb.hypernova.ui.components.CheckBox
import com.prudnikweb.hypernova.ui.components.LocalHaze
import com.prudnikweb.hypernova.ui.theme.HText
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
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.data.Screen
import com.prudnikweb.hypernova.data.files.FileTransfer
import com.prudnikweb.hypernova.data.files.cacheFolderName
import com.prudnikweb.hypernova.data.files.tidyFetched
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
import com.prudnikweb.hypernova.ui.settings.SettingsLink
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

private fun troubleSteps(hub: Station, opener: Opener) = TroubleSteps(
    projectsRoot = hub.workspacesRoot,
    shortenPath = ::tilde,
    openProjects = { root -> opener.files(root, root.trimEnd('/').substringAfterLast('/').ifEmpty { root }) },
    turnOnBrowsing = if (hub.computer.browseOutsideWorkspaces == false) ({ opener.settings(SettingsLink.FILES) }) else null,
)

@Composable
fun FilesScreen(hub: Station, route: Screen.Documents, onBack: () -> Unit) {
    val pickFor = route.pickFor
    if (pickFor != null) {
        PickServerFiles(hub, route, pickFor, onBack)
        return
    }
    val opener = LocalOpener.current
    var saved by rememberSaveable(route.slot) { mutableStateOf(route.openAt) }
    val state = rememberFolderState(route.topFolder, saved) { hub.documents(it) }
    LaunchedEffect(state) { snapshotFlow { state.path }.collect { saved = it } }
    BackHandler(enabled = !state.atRoot) { state.up() }
    val bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val nowMs = remember { System.currentTimeMillis() }
    val look = remember { phoneFilesLook() }
    ScreenScaffold(
        sourceKey = route.slot,
        title = route.heading,
        subtitle = tilde(state.path),
        onBack = onBack,
        actions = { if (!state.atRoot) GlyphButton(Glyph.Up, stringResource(R.string.up_one), { state.up() }) },
    ) { top, source ->
        FilesBrowser(state, look, nowMs, troubleSteps(hub, opener), { opener.file(it) }, Modifier.then(source), PaddingValues(top = top, bottom = bottom + 24.dp))
    }
}

/** The ticked files as saved state: each path, then its size. */
private val TickedSaver = listSaver<List<Pair<String, Long>>, String>(
    save = { ticked -> ticked.flatMap { (path, size) -> listOf(path, size.toString()) } },
    restore = { saved -> saved.chunked(2).map { (path, size) -> path to size.toLong() } },
)

/**
 * The server's folders opened from Attach, Files, On the server (owner, 2026-11-16: "Pick into the message"): the shared
 * browser at the session's folder, with its limits, in pick mode. A tap on a file ticks or unticks it and folders open; Add
 * puts what's ticked in the message box [key] as chips (data/ServerFiles.kt), and Back or Cancel adds nothing. Nothing is
 * read, fetched or sent but the folders' listings. A name the mention can't quote, and more than the box holds, say why.
 */
@Composable
private fun PickServerFiles(hub: Station, route: Screen.Documents, key: String, onBack: () -> Unit) {
    val opener = LocalOpener.current
    val toast = LocalToast.current
    val context = LocalContext.current
    val haze = LocalHaze.current
    val density = LocalDensity.current
    var saved by rememberSaveable(route.slot) { mutableStateOf(route.openAt) }
    val state = rememberFolderState(route.topFolder, saved) { hub.documents(it) }
    LaunchedEffect(state) { snapshotFlow { state.path }.collect { saved = it } }
    BackHandler(enabled = !state.atRoot) { state.up() }
    var ticked by rememberSaveable(route.slot, stateSaver = TickedSaver) { mutableStateOf(emptyList<Pair<String, Long>>()) }
    val tick = { path: String ->
        val row = state.page?.rows?.firstOrNull { it.path == path }
        val room = EncloseDrafts.LIMIT - EncloseDrafts.forKey(key).size
        when {
            ticked.any { it.first == path } -> ticked = ticked.filterNot { it.first == path }
            !ServerFiles.mentionable(path) -> toast(context.getString(R.string.attach_pick_unsafe, row?.name ?: path.substringAfterLast('/')))
            ticked.size >= room -> toast(context.getString(R.string.attach_limit, EncloseDrafts.LIMIT))
            else -> ticked = ticked + (path to (row?.size ?: 0L))
        }
    }
    val bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val nowMs = remember { System.currentTimeMillis() }
    val look = remember { phoneFilesLook() }
    var barPx by remember { mutableIntStateOf(0) }
    ScreenScaffold(
        sourceKey = route.slot,
        title = stringResource(R.string.attach_pick_title),
        subtitle = tilde(state.path),
        onBack = onBack,
        actions = { if (!state.atRoot) GlyphButton(Glyph.Up, stringResource(R.string.up_one), { state.up() }) },
    ) { top, source ->
        val pickedPaths = remember(ticked) { ticked.map { it.first }.toSet() }
        FilesBrowser(
            state, look, nowMs, troubleSteps(hub, opener), tick, Modifier.then(source),
            PaddingValues(top = top, bottom = with(density) { barPx.toDp() } + 16.dp),
            picked = pickedPaths,
            pickMark = { on -> CheckBox(on) },
        )
        BlurredBottom(haze, route.slot, Modifier.align(Alignment.BottomCenter).fillMaxWidth().onSizeChanged { barPx = it.height }) {
            Column(
                Modifier.fillMaxWidth().padding(start = Spacing.side, end = Spacing.side, top = 16.dp, bottom = bottom + 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                val count = if (ticked.isEmpty()) stringResource(R.string.attach_pick_none)
                else pluralStringResource(R.plurals.attach_pick_count, ticked.size, ticked.size)
                HText(count, style = Type.small, color = if (ticked.isEmpty()) HN.inkMuted else HN.ink)
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    val share = Modifier.weight(1f).fillMaxHeight()
                    Button(stringResource(R.string.cancel), onBack, share, kind = ButtonKind.Quiet)
                    Button(
                        stringResource(R.string.attach_pick_add),
                        { ServerFiles.add(key, ticked); onBack() },
                        share, kind = ButtonKind.Main, enabled = ticked.isNotEmpty(), glyph = Glyph.Clip,
                    )
                }
            }
        }
    }
}

@Composable
fun FileViewer(hub: Station, path: String, onBack: () -> Unit) {
    val opener = LocalOpener.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val name = path.substringAfterLast('/')
    val transfer = remember(path) { FileTransfer(scope, name, null, downloadFolder(context.cacheDir, path), { t, r, s, p -> hub.fetch(path, t, r, s, p) }) }
    val handOff = rememberPhoneHandOff()
    LaunchedEffect(path) { withContext(Dispatchers.IO) { tidyFetched(File(context.cacheDir, DOWNLOADS), System.currentTimeMillis()) } }
    // Reading draws Markdown as the chat draws a reply, with wide tables and code scrolling sideways.
    val chat = chatLook()
    val chatCalls = rememberChatCalls()
    val state = rememberFileViewState(
        path = path,
        read = { hub.document(it) },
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
        subtitle = viewerSubtitle(path, stringResource(R.string.attach_subtitle), ::tilde),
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

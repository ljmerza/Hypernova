package io.github.ljmerza.nebrio.desktop.ui

import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.FocusInteraction
import androidx.compose.foundation.interaction.HoverInteraction
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.ljmerza.nebrio.data.Chat
import io.github.ljmerza.nebrio.data.Kernel
import io.github.ljmerza.nebrio.data.Station
import io.github.ljmerza.nebrio.data.Str
import io.github.ljmerza.nebrio.data.WorkspacePick
import io.github.ljmerza.nebrio.data.files.FilesWords
import io.github.ljmerza.nebrio.desktop.DeskHandOff
import io.github.ljmerza.nebrio.desktop.DesktopStrings
import io.github.ljmerza.nebrio.desktop.LocalShell
import io.github.ljmerza.nebrio.desktop.RealDesk
import io.github.ljmerza.nebrio.desktop.Ui
import io.github.ljmerza.nebrio.ui.LocalLauncher
import io.github.ljmerza.nebrio.ui.changes.atlasChangesLook
import io.github.ljmerza.nebrio.ui.chat.looksLikeWeb
import io.github.ljmerza.nebrio.ui.components.Capsule
import io.github.ljmerza.nebrio.ui.components.CapsuleKind
import io.github.ljmerza.nebrio.ui.files.FileViewHost
import io.github.ljmerza.nebrio.ui.files.FilesPaneState
import io.github.ljmerza.nebrio.ui.files.FilesPaneView
import io.github.ljmerza.nebrio.ui.files.TroubleSteps
import io.github.ljmerza.nebrio.ui.files.atlasFilesLook
import io.github.ljmerza.nebrio.ui.files.rememberFilesPane
import io.github.ljmerza.nebrio.ui.theme.Hue
import io.github.ljmerza.nebrio.ui.theme.Lettering
import io.github.ljmerza.nebrio.ui.theme.Prose
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** The tag of the files' panel, for the tests. */
const val FILES_TAG = "files-pane"

/**
 * The project's files in the side pane ([SidePane]): its title and the folder it's in, a way back, a way up and a way out, and
 * the phone's own folder browser and file view (`ui.files`), the folder beside the file where the pane has the room. [inPlace]:
 * the pane is in the chat's place, so there's a way back to the chat as well.
 *
 * A file's download and what's done with it are this computer's: Save in the system's dialog, Open with only for what can't run
 * ([DeskHandOff]). The arrows walk the folder, Enter opens a row, Backspace goes up; Escape's step back is [SidePane.back].
 */
@Composable
internal fun FilesSide(hub: Station, s: Chat, at: Side.Files, inPlace: Boolean) {
    key(at.serial) { FilesBody(hub, at, inPlace) }
}

@Composable
private fun FilesBody(hub: Station, at: Side.Files, inPlace: Boolean) {
    val pane = rememberFilesPane(at.root, at.start, at.openAt, at.line) { hub.documents(it) }
    val shell = LocalShell.current
    val opener = LocalLauncher.current
    val scope = rememberCoroutineScope()
    val handOff = remember(scope) { DeskHandOff({ shell?.desk ?: RealDesk }, scope, FilesWords.saveACopy) }
    val look = remember { atlasFilesLook() }
    val colours = remember { atlasChangesLook() }
    val storage = remember { Kernel.platform.storage }
    val downloads = remember { File(storage.filesDir, "fetched") }
    val steps = remember(hub, at) {
        TroubleSteps(
            projectsRoot = hub.workspacesRoot,
            shortenPath = WorkspacePick::homeShort,
            openProjects = { root -> SidePane.openFiles(root, root.trimEnd('/').substringAfterLast('/').ifEmpty { root }) },
        )
    }
    DisposableEffect(pane) {
        val step = { pane.back() }
        SidePane.back = step
        onDispose { if (SidePane.back === step) SidePane.back = null }
    }
    val keys = remember { FocusRequester() }
    val focus = LocalFocusManager.current
    var onSelf by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (SidePane.takeKeys) {
            SidePane.takeKeys = false
            runCatching { keys.requestFocus() }
        }
    }
    // Opening a folder or a file takes the row that had the focus out of the window: the pane has the keys again.
    LaunchedEffect(pane.folder.path, pane.openPath) { runCatching { keys.requestFocus() } }
    CompositionLocalProvider(LocalIndication provides RowWash) {
        Column(
            Modifier.fillMaxSize()
                .focusRequester(keys)
                // A press anywhere in the pane gives it the keys, and still goes on to what's under it.
                .pointerInput(Unit) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        runCatching { keys.requestFocus() }
                    }
                }
                .onKeyEvent { e ->
                    if (e.type != KeyEventType.KeyDown || e.isCtrlPressed || e.isAltPressed || e.isMetaPressed) return@onKeyEvent false
                    when (e.key) {
                        // With the keys on the pane itself the first arrow goes into it; on a row, to the next one.
                        Key.DirectionDown -> focus.moveFocus(if (onSelf) FocusDirection.Enter else FocusDirection.Down).let { true }
                        Key.DirectionUp -> focus.moveFocus(if (onSelf) FocusDirection.Enter else FocusDirection.Up).let { true }
                        Key.Backspace -> pane.up()
                        else -> false
                    }
                }
                .onFocusChanged { onSelf = it.isFocused }
                .focusable(),
        ) {
            FilesHeader(pane, at.title, inPlace)
            Spacer(Modifier.height(8.dp))
            FilesPaneView(pane, look, steps, Ui.desk_files_pick.text(), Modifier.weight(1f).fillMaxWidth()) { path, line, modifier ->
                val name = path.substringAfterLast('/')
                FileViewHost(
                    hub = hub,
                    path = path,
                    line = line,
                    look = look,
                    steps = steps,
                    colours = colours,
                    storage = storage,
                    downloads = downloads,
                    decodePicture = ::decodePicture,
                    side = look.side,
                    note = handOff.note,
                    onHandOff = handOff::run,
                    onOpenSaved = handOff::openSaved,
                    onClearNote = handOff::clear,
                    // A web page the session serves is still the phone's: the window's own words say so.
                    onOpenAsPage = if (looksLikeWeb(path)) ({ opener.peek(path, null, name) }) else null,
                    onOpenOther = { opener.documents(it, it.substringAfterLast('/')) },
                    modifier = modifier,
                )
            }
        }
    }
}

/** The title and the folder it's showing, with Back (from a file, or where the pane is the chat's place), the parent folder and Hide this. */
@Composable
private fun FilesHeader(pane: FilesPaneState, title: String, inPlace: Boolean) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        // Back is a step: from a file to the folder, and from the folder (where the pane is the chat's place) to the chat.
        if (inPlace || pane.openPath != null) Capsule(Ui.go_previous.text(), { if (!pane.back()) SidePane.close() }, kind = CapsuleKind.Faint, height = 32.dp)
        Column(Modifier.weight(1f)) {
            Prose(title, Modifier.semantics { heading() }, style = Lettering.headline, maxLines = 1)
            Prose(WorkspacePick.homeShort(pane.folder.path), style = Lettering.fine, color = Hue.textDim, maxLines = 1)
        }
        if (!pane.folder.atRoot) Capsule(DesktopStrings.getString(Str.parent_folder), { pane.up() }, kind = CapsuleKind.Faint, height = 32.dp)
        Capsule(DesktopStrings.getString(Str.thread_dismiss), { SidePane.close() }, kind = CapsuleKind.Faint, height = 32.dp)
    }
}

/** A picture as the system's own decoder reads it: null where it can't be, and the file view says so. */
private suspend fun decodePicture(bytes: ByteArray): ImageBitmap? = withContext(Dispatchers.Default) {
    runCatching { org.jetbrains.skia.Image.makeFromEncoded(bytes).toComposeImageBitmap() }.getOrNull()
}

/**
 * What lights a row of the pane under a pointer or with the keys on it: a faint wash of the text colour while hovered, the
 * accent while it has the focus. The pane's rows are the shared browser's, which have no look of their own for either.
 */
private object RowWash : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode = WashNode(interactionSource)
    override fun equals(other: Any?): Boolean = other === RowWash
    override fun hashCode(): Int = 7
}

private class WashNode(private val source: InteractionSource) : Modifier.Node(), DrawModifierNode {
    private var hovered by mutableStateOf(false)
    private var focused by mutableStateOf(false)

    override fun onAttach() {
        coroutineScope.launch {
            source.interactions.collect { e ->
                when (e) {
                    is HoverInteraction.Enter -> hovered = true
                    is HoverInteraction.Exit -> hovered = false
                    is FocusInteraction.Focus -> focused = true
                    is FocusInteraction.Unfocus -> focused = false
                }
            }
        }
    }

    override fun ContentDrawScope.draw() {
        drawContent()
        if (focused) drawRect(Hue.highlight.copy(alpha = 0.16f)) else if (hovered) drawRect(Hue.text.copy(alpha = 0.06f))
    }
}

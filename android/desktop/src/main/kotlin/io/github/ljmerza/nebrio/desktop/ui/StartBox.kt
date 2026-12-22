package io.github.ljmerza.nebrio.desktop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.dp
import io.github.ljmerza.nebrio.data.DraftDocument
import io.github.ljmerza.nebrio.data.EncloseDrafts
import io.github.ljmerza.nebrio.data.Enclosure
import io.github.ljmerza.nebrio.data.Kernel
import io.github.ljmerza.nebrio.data.ReadState
import io.github.ljmerza.nebrio.data.Shortcut
import io.github.ljmerza.nebrio.data.Station
import io.github.ljmerza.nebrio.desktop.DeskAttach
import io.github.ljmerza.nebrio.desktop.Shell
import io.github.ljmerza.nebrio.desktop.Ui
import io.github.ljmerza.nebrio.ui.session.EncloseButton
import io.github.ljmerza.nebrio.ui.session.EncloseState
import io.github.ljmerza.nebrio.ui.session.ShortcutHint
import io.github.ljmerza.nebrio.ui.session.ShortcutSuggestions
import io.github.ljmerza.nebrio.ui.session.ShortcutsState
import io.github.ljmerza.nebrio.ui.session.StagedStrip
import io.github.ljmerza.nebrio.ui.session.picked
import io.github.ljmerza.nebrio.ui.session.rememberShortcuts
import io.github.ljmerza.nebrio.ui.session.shortcutQuery
import io.github.ljmerza.nebrio.ui.session.shownShortcuts
import java.io.File

// What the New session form's box has beside its words: files, and the "/" list. The form itself is NewSessionPane.kt (sealed), which
// gives each its place; what does the work is the session box's own (EncloseState, Shortcuts.kt).

/**
 * The files in the New session form's box for one server: a file goes up to the server it's picked for, so another's form has its own.
 * They stay when the form is closed, as its words do.
 */
@Stable
internal class StartFiles(private val slot: String, private val shell: Shell, private val attach: EncloseState) {
    internal val drafts: List<DraftDocument> get() = attach.documents
    val any: Boolean get() = drafts.isNotEmpty()
    /** Every file is on the server: none going up, none failed. */
    val allSet: Boolean get() = attach.allSet
    val uploads: List<Enclosure> get() = drafts.mapNotNull { it.upload }
    val locations: List<String> get() = uploads.map { it.location }

    /** Takes them out of the box as they go with a start; [putBack] when the start doesn't happen. */
    fun claim(): Claimed = Claimed(EncloseDrafts.claim(slot))
    fun putBack(c: Claimed) {
        if (c.files.isNotEmpty()) EncloseDrafts.putBack(slot, c.files)
    }

    /** Attaches the clipboard's picture; false where it holds none, and the box pastes as ever. */
    fun pastePicture(): Boolean {
        val picture = shell.desk.clipboardImage() ?: return false
        attach.take(listOf(picture), temporary = true)
        return true
    }

    internal fun take(sources: List<Any>) = attach.take(sources)

    /** The computer's own file dialog holds the window until it's put away. */
    internal fun pick(title: String) = attach.take(shell.desk.pickFiles(title))
    internal fun drop(f: DraftDocument) = attach.drop(f)
    internal fun again(f: DraftDocument) = attach.tryAgain(f)

    class Claimed(internal val files: List<DraftDocument>) {
        val uploads: List<Enclosure> get() = files.mapNotNull { it.upload }
    }
}

/** The box's key among the drafts: no session's id has a NUL. */
internal fun startFilesSlot(server: String): String = "\u0000new-session $server"

@Composable
internal fun rememberStartFiles(shell: Shell, hub: Station): StartFiles = remember(hub) {
    val slot = startFilesSlot(ReadState.server(hub) ?: hub.computer.name)
    StartFiles(slot, shell, EncloseState(slot, hub, DeskAttach, Kernel.platform.strings, Kernel.jobs, shell::say))
}

@Composable
internal fun StartFilesStrip(files: StartFiles) {
    if (files.any) StagedStrip(files.drafts, files::drop, side = 0.dp, onRetry = files::again)
}

@Composable
internal fun StartFilesButton(files: StartFiles) {
    // Where the form offers the button, a drop may go; where it doesn't (an isolated start, the folder page), it can't.
    LocalStartDrop.current?.let { drop ->
        DisposableEffect(drop, files) {
            drop.files = files
            onDispose { if (drop.files === files) drop.files = null }
        }
    }
    val title = Ui.enclose.text()
    EncloseButton(false, { files.pick(title) })
}

/** The "/" list of the form's box, and the keys that walk it. */
@Stable
internal class StartSlash {
    internal var query by mutableStateOf<String?>(null)
    internal var state by mutableStateOf(ShortcutsState(null, null))
    internal var words = ""
    internal var onWords: (String) -> Unit = {}
    private var put by mutableStateOf<String?>(null)
    private var at by mutableStateOf<Shortcut?>(null)

    val open: Boolean get() = query != null && put != words
    internal val rows: List<Shortcut> get() = query?.let { shownShortcuts(state, it) }.orEmpty()
    /** The row the keys are on: the first until they move, so Enter takes the best match, as Tab does in a session's box. */
    internal val on: Shortcut? get() = rows.let { all -> all.firstOrNull { it == at } ?: all.firstOrNull() }

    /** The picked command goes in the box, nothing is sent. */
    internal fun pick(c: Shortcut) {
        at = null
        onWords("/${c.name} ")
    }

    /** A key press for the box, asked before the box and before Start: true when the list took it. */
    fun key(e: KeyEvent): Boolean {
        if (!open) return false
        val step = when (e.key) {
            Key.DirectionDown -> 1
            Key.DirectionUp -> -1
            Key.Enter, Key.NumPadEnter, Key.Tab, Key.Escape -> 0
            else -> return false
        }
        val all = rows
        // Nothing to pick (still being fetched, failed, no match): Enter and Tab are the box's own again, so "/" words can still be sent.
        if (step == 0 && e.key != Key.Escape && all.isEmpty()) return false
        if (e.type == KeyEventType.KeyDown) when {
            e.key == Key.Escape -> put = words
            step == 0 -> on?.let(::pick)
            all.isNotEmpty() -> at = all[(all.indexOf(on) + step).coerceIn(0, all.lastIndex)]
        }
        return true
    }
}

@Composable
internal fun rememberStartSlash(hub: Station, project: String?, words: String, offered: Boolean, onWords: (String) -> Unit): StartSlash {
    val slash = remember(hub) { StartSlash() }
    val query = if (offered) shortcutQuery(words) else null
    slash.state = rememberShortcuts(hub, project, query != null)
    slash.query = query
    slash.words = words
    slash.onWords = onWords
    return slash
}

@Composable
internal fun StartSlashList(slash: StartSlash) {
    val hint = slash.state.picked(slash.words)?.takeIf { it.argsHint.isNotBlank() }
    val query = slash.query.takeIf { slash.open }
    if (query == null && hint == null) return
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (query != null) ShortcutSuggestions(slash.state, query, onPick = slash::pick, highlighted = slash.on)
        if (hint != null) ShortcutHint(hint, Modifier.padding(horizontal = 14.dp))
    }
}

/** What a drop on the form goes to: the form's files while it offers to attach, else null. */
@Stable
internal class StartDrop {
    var files by mutableStateOf<StartFiles?>(null)
}

private val LocalStartDrop = compositionLocalOf<StartDrop?> { null }

/** The New session pane as a place to drop files, from outside it: [content] is the pane, given this box's own size. */
@Composable
internal fun StartDropTarget(shell: Shell, modifier: Modifier, content: @Composable () -> Unit) {
    val drop = remember { StartDrop() }
    val files = drop.files
    FileDrop(files?.let { f -> { dropped: List<File> -> attachDropped(dropped, f::take, shell::say) } }, modifier) {
        CompositionLocalProvider(LocalStartDrop provides drop, content = content)
    }
}

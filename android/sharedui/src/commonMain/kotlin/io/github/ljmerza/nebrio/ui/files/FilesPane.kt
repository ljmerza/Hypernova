package io.github.ljmerza.nebrio.ui.files

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.ljmerza.nebrio.data.files.FolderPage
import io.github.ljmerza.nebrio.data.files.FolderState

/**
 * A project's files for a host with room to put the folder and a file side by side: the folder ([folder], the shared browser's
 * state) and the file chosen from it. A file may be opened from outside the folder's rows (the chat names one), so [openPath]
 * is its own: the folder is where it was asked to start. The state is the browser's and the file's, not their drawing.
 */
@Stable
class FilesPaneState internal constructor(val folder: FolderState, openAt: String?, line: Int?) {
    /** The file being read, or null. */
    var openPath: String? by mutableStateOf(openAt)
        private set

    /** The line the file was asked to show first, when it was named with one. */
    var openLine: Int? by mutableStateOf(if (openAt != null) line else null)
        private set

    /** Whether the folder and the file are side by side now; set by [FilesPaneView] as it draws. */
    internal var beside: Boolean by mutableStateOf(false)

    fun open(path: String, line: Int? = null) {
        openPath = path
        openLine = line
    }

    /** True when it went from a file back to the folder; false when no file was open. */
    fun back(): Boolean {
        if (openPath == null) return false
        openPath = null
        openLine = null
        return true
    }

    /**
     * A step up: with the folder hidden behind a file, back to it; otherwise to the folder's parent. False where there is
     * nowhere to go.
     */
    fun up(): Boolean {
        if (openPath != null && !beside) return back()
        if (folder.atRoot) return false
        folder.up()
        return true
    }
}

/**
 * The state of [FilesPaneView] for one request: [root] is the top folder it can climb to, [start] the folder it shows first and
 * [openAt] the file read at once, at [line] when one was named. A host starts another request under a `key`.
 */
@Composable
fun rememberFilesPane(
    root: String,
    start: String,
    openAt: String?,
    line: Int?,
    list: suspend (String) -> Result<FolderPage>,
): FilesPaneState {
    val folder = rememberFolderState(root, start, list)
    return remember(folder) { FilesPaneState(folder, openAt, line) }
}

/** From this width the folder is on the left and the file on its right. */
val FilesBesideAt: Dp = 900.dp

private const val FOLDER_SHARE = 0.4f

/**
 * The folder and the file, filling the space given. From [FilesBesideAt] wide the folder is on the left and the file on its
 * right ([none] while none is open); narrower, one after the other as on the phone. [file] draws the open one: the host
 * decides how a file is fetched and handed on.
 */
@Composable
fun FilesPaneView(
    pane: FilesPaneState,
    look: FilesLook,
    steps: TroubleSteps,
    none: String,
    modifier: Modifier = Modifier,
    file: @Composable (path: String, line: Int?, modifier: Modifier) -> Unit,
) {
    val nowMs = remember { System.currentTimeMillis() }
    BoxWithConstraints(modifier) {
        val beside = maxWidth >= FilesBesideAt
        SideEffect { pane.beside = beside }
        val open = pane.openPath
        val folder: @Composable (Modifier) -> Unit = { m ->
            FilesBrowser(pane.folder, look, nowMs, steps, { pane.open(it) }, m)
        }
        if (!beside) {
            if (open == null) folder(Modifier) else file(open, pane.openLine, Modifier)
        } else {
            Row(Modifier.fillMaxSize()) {
                Box(Modifier.weight(FOLDER_SHARE).fillMaxHeight()) { folder(Modifier) }
                Box(Modifier.width(1.dp).fillMaxHeight().background(look.rule))
                Box(Modifier.weight(1f - FOLDER_SHARE).fillMaxHeight()) {
                    if (open != null) file(open, pane.openLine, Modifier)
                    else BasicText(none, Modifier.padding(horizontal = look.side, vertical = 16.dp), style = look.small.copy(color = look.faint))
                }
            }
        }
    }
}

package io.github.ljmerza.nebrio.ui.changes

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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.ljmerza.nebrio.ui.platform.SharedUi

/**
 * A session's changes for a host with room to put the list and a file's lines side by side. The pages' own state
 * ([ChangesState]) holds one page at a time, so this keeps two of them over one choice of file: [listState] is always
 * on the list, and [fileState] is on the chosen file. A click on a row of the list chooses the file (it goes through
 * [fileState]), so the list stays where it is and scrolls where it was.
 */
@Stable
class ChangesPaneState internal constructor(
    internal val listState: ChangesState,
    internal val fileState: ChangesState,
) {
    /** The file whose lines are shown, or null. */
    val openPath: String? get() = fileState.openPath

    /** The pages' title and its second line (the branch and the folder). */
    val title: String get() = listState.title
    val subtitle: String? get() = listState.subtitle

    /** True when it went from a file back to the list; false when no file was chosen. */
    fun back(): Boolean = fileState.back()

    /**
     * The next file ([step] 1) or the one before it (-1), the first or the last when none is chosen. False where
     * there are no files to walk, true as soon as a key had something to do, even at the end of the list.
     */
    fun walk(step: Int): Boolean {
        val files = listState.list?.files.orEmpty()
        if (files.isEmpty()) return false
        val at = files.indexOfFirst { it.path == openPath }
        val to = if (at < 0) (if (step > 0) 0 else files.lastIndex) else (at + step).coerceIn(0, files.lastIndex)
        if (to != at) fileState.open(files[to].path)
        return true
    }
}

/**
 * The state of [ChangesPaneView] for one session; a different [key] is a different session's. [calls] are the host's
 * ([rememberChangesCalls]). The chosen file survives a restored screen.
 */
@Composable
fun rememberChangesPane(
    key: String,
    folder: String,
    agentAtWork: Boolean,
    agent: String,
    calls: ChangesCalls,
): ChangesPaneState {
    val chosen = rememberSaveable(key) { mutableStateOf<String?>(null) }
    val everything = rememberSaveable(key) { mutableStateOf(false) }
    val fileState = remember(key) { ChangesState(chosen, everything, folder, agentAtWork, agent, calls) }
    val listState = remember(key) { ChangesState(Chooses { fileState.open(it) }, everything, folder, agentAtWork, agent, calls) }
    for (state in listOf(listState, fileState)) {
        state.folder = folder
        state.agentAtWork = agentAtWork
        state.agent = agent
        state.calls = calls
    }
    LaunchedEffect(listState, listState.everything, agentAtWork, listState.listRetries) { listState.loadList() }
    val path = chosen.value
    LaunchedEffect(fileState, path, fileState.deltaAsks) { if (path != null) fileState.loadDelta(path) }
    // The file's band says its counts from the list.
    LaunchedEffect(listState.list) { fileState.list = listState.list }
    return remember(key) { ChangesPaneState(listState, fileState) }
}

/** What a list's choice of a file is written to: it keeps no choice of its own, so its list stays a list. */
private class Chooses(private val choose: (String) -> Unit) : MutableState<String?> {
    override var value: String?
        get() = null
        set(value) {
            if (value != null) choose(value)
        }

    override fun component1(): String? = null
    override fun component2(): (String?) -> Unit = { value = it }
}

/** From this width the list is on the left and the chosen file's lines on its right. */
val ChangesBesideAt: Dp = 900.dp

/**
 * The pages, filling the space given. From [ChangesBesideAt] wide the list is on the left and the chosen file's lines
 * on the right ([none] while none is chosen); narrower, one page after the other as on the phone. Where the system
 * lets a mouse select text, the lines can be selected and copied.
 */
@Composable
fun ChangesPaneView(pane: ChangesPaneState, look: ChangesLook, none: String, modifier: Modifier = Modifier) {
    BoxWithConstraints(modifier) {
        val file = pane.openPath
        if (maxWidth < ChangesBesideAt) {
            if (file == null) ChangesView(pane.listState, look)
            else SharedUi.platform.input.SelectableOutput { ChangesView(pane.fileState, look) }
        } else {
            Row(Modifier.fillMaxSize()) {
                Box(Modifier.weight(LIST_SHARE).fillMaxHeight()) { ChangesView(pane.listState, look) }
                Box(Modifier.width(1.dp).fillMaxHeight().background(look.rule))
                Box(Modifier.weight(1f - LIST_SHARE).fillMaxHeight()) {
                    if (file != null) SharedUi.platform.input.SelectableOutput { ChangesView(pane.fileState, look) }
                    else PickWords(none, look.small, look)
                }
            }
        }
    }
}

private const val LIST_SHARE = 0.4f

@Composable
private fun PickWords(text: String, style: TextStyle, look: ChangesLook) {
    BasicText(text, Modifier.padding(horizontal = look.side, vertical = 16.dp), style = style.copy(color = look.faint))
}

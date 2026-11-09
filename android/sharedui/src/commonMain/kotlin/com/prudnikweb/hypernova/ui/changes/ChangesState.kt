package com.prudnikweb.hypernova.ui.changes

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.prudnikweb.hypernova.data.changes.Answer
import com.prudnikweb.hypernova.data.changes.ChangeList
import com.prudnikweb.hypernova.data.changes.ChangesWords
import com.prudnikweb.hypernova.data.changes.FileDelta

/** What the pages ask of their host. */
class ChangesCalls(
    /** everything: the whole working tree instead of this session's own files. */
    val loadList: suspend (everything: Boolean) -> Answer<ChangeList>,
    val loadDelta: suspend (path: String) -> Answer<FileDelta>,
    /** Hands the commit request to the session's agent. The host does this outside these pages' own lifetime and reports any failure itself. */
    val send: (request: String) -> Unit,
    /** The window goes away. */
    val close: () -> Unit,
)

/** A failure on a page: present means it failed; message is the server's own sentence, if any. */
@Stable
internal class Failure(val message: String?)

/**
 * The state of both pages for one session. Which file is open and whether everything was asked for survive a
 * restored screen; the rest is ordinary state.
 */
@Stable
class ChangesState internal constructor(
    private val openSaved: MutableState<String?>,
    private val everythingSaved: MutableState<Boolean>,
    folder: String,
    agentAtWork: Boolean,
    agent: String,
    calls: ChangesCalls,
) {
    internal var folder by mutableStateOf(folder)
    internal var agentAtWork by mutableStateOf(agentAtWork)
    internal var agent by mutableStateOf(agent)
    internal var calls by mutableStateOf(calls)

    /** The file whose differences are open, or null on the list. */
    val openPath: String? get() = openSaved.value

    /** Whether the whole working tree was asked for instead of this session's own files. */
    internal var everything: Boolean
        get() = everythingSaved.value
        set(value) { everythingSaved.value = value }

    // The list.
    internal var list by mutableStateOf<ChangeList?>(null)
    internal var listFailure by mutableStateOf<Failure?>(null)
    internal var listRetries by mutableIntStateOf(0)
    private var listAsk = 0

    // The open file.
    internal var delta by mutableStateOf<FileDelta?>(null)
    internal var deltaFailure by mutableStateOf<Failure?>(null)
    internal var deltaAsks by mutableIntStateOf(0)
    private var deltaAsk = 0

    /** The page's title, kept current. */
    val title: String get() = ChangesWords.title

    /** The page's second line, kept current. */
    val subtitle: String?
        get() {
            val branch = list?.branch
            return if (branch.isNullOrBlank()) folder else ChangesWords.subtitle(branch, folder)
        }

    /** True when it went from a file back to the list; false when already on the list. */
    fun back(): Boolean {
        if (openSaved.value == null) return false
        openSaved.value = null
        delta = null
        deltaFailure = null
        return true
    }

    internal fun open(path: String) {
        delta = null
        deltaFailure = null
        openSaved.value = path
        deltaAsks++
    }

    internal fun retryList() {
        listFailure = null
        listRetries++
    }

    internal fun retryDelta() {
        deltaFailure = null
        delta = null
        deltaAsks++
    }

    internal fun askToCommit() {
        val shown = list ?: return
        if (agentAtWork) return
        calls.send(ChangesWords.commitRequest(shown))
        calls.close()
    }

    internal suspend fun loadList() {
        val ask = ++listAsk
        if (list == null) listFailure = null
        val answer = calls.loadList(everything)
        if (ask != listAsk) return
        when (answer) {
            is Answer.Got -> {
                list = answer.value
                listFailure = null
            }
            is Answer.Failed -> if (list == null) listFailure = Failure(answer.message)
        }
    }

    internal suspend fun loadDelta(path: String) {
        val ask = ++deltaAsk
        val answer = calls.loadDelta(path)
        if (ask != deltaAsk || openSaved.value != path) return
        when (answer) {
            is Answer.Got -> {
                delta = answer.value
                deltaFailure = null
            }
            is Answer.Failed -> {
                delta = null
                deltaFailure = Failure(answer.message)
            }
        }
    }
}

/**
 * key: one per session; a different key is a different window's worth of state.
 * folder: the folder's name, for the subtitle. agentAtWork: the session's agent is in the middle of a turn.
 * agent: the agent's name for the words, such as "Claude".
 */
@Composable
fun rememberChangesState(
    key: String,
    folder: String,
    agentAtWork: Boolean,
    agent: String,
    calls: ChangesCalls,
): ChangesState {
    val openSaved = rememberSaveable(key) { mutableStateOf<String?>(null) }
    val everythingSaved = rememberSaveable(key) { mutableStateOf(false) }
    val state = remember(key) { ChangesState(openSaved, everythingSaved, folder, agentAtWork, agent, calls) }
    state.folder = folder
    state.agentAtWork = agentAtWork
    state.agent = agent
    state.calls = calls

    val openPath = state.openPath
    val onList = openPath == null
    LaunchedEffect(state, onList, state.everything, agentAtWork, state.listRetries) {
        if (onList) state.loadList()
    }
    LaunchedEffect(state, openPath, state.deltaAsks) {
        if (openPath != null) state.loadDelta(openPath)
    }
    return state
}

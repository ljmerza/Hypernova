package com.prudnikweb.hypernova.ui.changes

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.saveable.SaveableStateRegistry
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CompletableDeferred
import com.prudnikweb.hypernova.data.changes.Answer
import com.prudnikweb.hypernova.data.changes.ChangeList
import com.prudnikweb.hypernova.data.changes.ChangedPath
import com.prudnikweb.hypernova.data.changes.FileDelta
import com.prudnikweb.hypernova.data.changes.FileState

val testLook = ChangesLook(
    ink = Color(0xFF111111), muted = Color(0xFF555555), faint = Color(0xFF999999), accent = Color(0xFF0066CC),
    warning = Color(0xFFAA6600), danger = Color(0xFFCC0000), rule = Color(0xFFDDDDDD), band = Color(0xFFEEEEF4),
    addedWash = Color(0xFF00FF00), removedWash = Color(0xFFFF00FF),
    codeKeyword = Color(0xFF7700AA), codeText = Color(0xFF007700), codeNumber = Color(0xFF0000AA),
    codeComment = Color(0xFF777777),
    heading = TextStyle(fontSize = 20.sp), body = TextStyle(fontSize = 16.sp), small = TextStyle(fontSize = 13.sp),
    code = TextStyle(fontSize = 13.sp, fontFamily = FontFamily.Monospace),
    side = 16.dp,
)

fun path(p: String, state: FileState = FileState.Edited, add: Int? = 3, del: Int? = 1, binary: Boolean = false) =
    ChangedPath(p, state, untracked = state == FileState.New, added = add, removed = del, binary = binary, bySession = true)

fun changeList(
    vararg files: ChangedPath,
    git: Boolean = true,
    branch: String? = "main",
    session: Boolean = true,
    others: Int = 0,
    hidden: Int = 0,
    more: Boolean = false,
    added: Int = 10,
    removed: Int = 2,
) = ChangeList(git, branch, session, files.toList(), others, hidden, more, added, removed)

/** A host whose answers the test hands out one by one. */
class FakeHost {
    val listAsks = mutableListOf<Pair<Boolean, CompletableDeferred<Answer<ChangeList>>>>()
    val deltaAsks = mutableListOf<Pair<String, CompletableDeferred<Answer<FileDelta>>>>()
    val events = mutableListOf<String>()
    val sent = mutableListOf<String>()

    val calls = ChangesCalls(
        loadList = { everything ->
            val d = CompletableDeferred<Answer<ChangeList>>()
            listAsks += everything to d
            d.await()
        },
        loadDelta = { p ->
            val d = CompletableDeferred<Answer<FileDelta>>()
            deltaAsks += p to d
            d.await()
        },
        send = { sent += it; events += "send" },
        close = { events += "close" },
    )

    fun answerList(list: ChangeList) = listAsks.last().second.complete(Answer.Got(list))
    fun failList(message: String?) = listAsks.last().second.complete(Answer.Failed(message))
    fun answerDelta(delta: FileDelta) = deltaAsks.last().second.complete(Answer.Got(delta))
    fun failDelta(message: String?) = deltaAsks.last().second.complete(Answer.Failed(message))
}

/** The inputs a test can change while the pages are up. */
class Inputs {
    var key by mutableStateOf("session-1")
    var folder by mutableStateOf("proj")
    var agentAtWork by mutableStateOf(false)
    var agent by mutableStateOf("Claude")
    var width by mutableStateOf<Dp?>(null)
    var look by mutableStateOf(testLook)

    // A stand-in for a restored screen: everything is thrown away except what was saved.
    private var saved: Map<String, List<Any?>>? = null
    private var visible by mutableStateOf(true)
    private var registry: SaveableStateRegistry? = null

    lateinit var state: ChangesState

    /** Takes the pages away, keeping only what was saved, and brings them back. */
    @OptIn(ExperimentalTestApi::class)
    fun recreate(test: ComposeUiTest) {
        test.runOnIdle {
            saved = registry!!.performSave()
            visible = false
        }
        test.waitForIdle()
        test.runOnIdle { visible = true }
        test.waitForIdle()
    }

    @Composable
    fun Content(host: FakeHost) {
        if (visible) {
            val reg = remember { SaveableStateRegistry(saved) { true } }
            registry = reg
            CompositionLocalProvider(LocalSaveableStateRegistry provides reg) {
                val s = rememberChangesState(key, folder, agentAtWork, agent, host.calls)
                state = s
                val w = width
                Box(if (w == null) Modifier.fillMaxSize() else Modifier.width(w)) {
                    ChangesView(s, look)
                }
            }
        }
    }
}

@OptIn(ExperimentalTestApi::class)
fun ComposeUiTest.show(host: FakeHost, inputs: Inputs = Inputs()): Inputs {
    setContent { inputs.Content(host) }
    waitForIdle()
    return inputs
}

/** Every piece of text in a node, merged. */
fun SemanticsNodeInteraction.texts(): List<String> =
    fetchSemanticsNode().config.getOrNull(SemanticsProperties.Text)?.map { it.text }.orEmpty()

fun SemanticsNode.texts(): List<String> = config.getOrNull(SemanticsProperties.Text)?.map { it.text }.orEmpty()

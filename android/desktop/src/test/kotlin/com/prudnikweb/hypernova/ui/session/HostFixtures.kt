package com.prudnikweb.hypernova.ui.session

import com.prudnikweb.hypernova.data.AgentBoard
import com.prudnikweb.hypernova.data.AgentKind
import com.prudnikweb.hypernova.data.Hub
import com.prudnikweb.hypernova.data.Phase
import com.prudnikweb.hypernova.data.Session
import com.prudnikweb.hypernova.data.SessionState
import com.prudnikweb.hypernova.data.Strings
import com.prudnikweb.hypernova.data.TermLink
import com.prudnikweb.hypernova.data.TermMenu
import com.prudnikweb.hypernova.data.TurnNow
import com.prudnikweb.hypernova.data.WWorkflow
import com.prudnikweb.hypernova.desktop.DesktopRig
import com.prudnikweb.hypernova.desktop.DesktopStrings
import com.prudnikweb.hypernova.ui.Opener
import java.lang.reflect.Proxy

/*
 * The host's side of the sealed status panel's test fixtures (nebrio-clean status-panel, CHANGE-1): the functions its
 * tests build the host's bigger types through, against the real ones. Written here by hand; the tests that call it
 * came in from the sealed folder.
 */

/** The desktop's core and shared drawing, as every desktop test has them (DesktopRig). */
fun testSetUp() {
    DesktopRig.shell
}

fun testWords(): Strings {
    testSetUp()
    return DesktopStrings
}

fun testSession(
    id: String, state: SessionState, activity: String = "", phase: Phase? = null, origin: String? = null,
    shared: Boolean = false, menu: Boolean = false, agentsRunning: Int = 0, monitorsRunning: Int = 0,
    questionText: String? = null, turnStartedAt: Long = 0L, turn: TurnNow? = null, codex: Boolean = false,
): Session = Session(
    hex = id.take(2), id = id, name = "Session $id", project = "/tmp/project", state = state, model = "claude-opus-5-5",
    mode = "default", activity = activity, updatedAt = 0L,
    phase = phase ?: Phase.of(state),
    origin = origin,
    term = if (shared) TermLink("t-$id", 80, 40) else null,
    menu = if (menu) TermMenu("m-$id", null, emptyList(), emptyList(), 0, false, false, null) else null,
    agentsRunning = agentsRunning, monitorsRunning = monitorsRunning, questionText = questionText,
    turnStartedAt = turnStartedAt, turn = turn,
    agent = if (codex) AgentKind.CODEX else AgentKind.CLAUDE,
)

/** Only [Hub.agents] and [Hub.interrupt] answer; the panel calls nothing else, and anything else fails loudly. */
fun testHub(board: () -> AgentBoard = { AgentBoard.Empty }, onInterrupt: (String) -> Unit = {}): Hub =
    Proxy.newProxyInstance(Hub::class.java.classLoader, arrayOf(Hub::class.java)) { self, method, args ->
        when (method.name) {
            "agents" -> board()
            "interrupt" -> { onInterrupt(args!![0] as String); Unit }
            "hashCode" -> System.identityHashCode(self)
            "equals" -> self === args?.get(0)
            "toString" -> "testHub"
            else -> throw UnsupportedOperationException("testHub has no ${method.name}")
        }
    } as Hub

fun testOpener(onAgent: (String, String) -> Unit = { _, _ -> }): Opener = Opener(
    session = {}, switchSession = {}, files = { _, _ -> }, file = {}, preview = { _, _, _ -> }, web = { _, _ -> },
    agent = onAgent,
)

fun testWorkflow(id: String, name: String, status: String, agentCount: Int = 0, done: Int = 0, failed: Int = 0, startedAt: Long = 0L): WWorkflow =
    WWorkflow(id, "s", null, name, null, status, emptyList(), agentCount, done, failed, startedAt, null, null, null)

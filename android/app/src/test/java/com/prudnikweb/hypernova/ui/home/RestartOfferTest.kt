package com.prudnikweb.hypernova.ui.home

import com.prudnikweb.hypernova.data.OutdatedClaude
import com.prudnikweb.hypernova.data.ChatStage
import com.prudnikweb.hypernova.data.Chat
import com.prudnikweb.hypernova.data.ChatState
import com.prudnikweb.hypernova.data.Decode
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Restart session ([RestartKind]; docs/PROTOCOL.md, "Session menu"; DECISIONS, 2026-11-01): wherever
 * something runs that Hypernova can restart, a job on an older Claude Code included.
 */
class RestartOfferTest {
    private val old = OutdatedClaude("2.1.312", "2.1.314")

    private fun session(state: ChatState, phase: ChatStage, job: String?, outdated: OutdatedClaude? = null, running: Boolean? = null, agent: String = com.prudnikweb.hypernova.data.EngineKind.CLAUDE) =
        Chat("s1", "s1", "t", "alpha", state, "opus", "default", "", 0L, stage = phase, agentJob = job, agentOutdated = outdated, agentRunning = running, engine = agent)
    private val link = com.prudnikweb.hypernova.data.TtyLine("t1", computerCols = 0, handsetCols = 0)

    @Test fun anOutdatedJobIsOfferedRestart() {
        assertTrue(MenuOffer.of(session(ChatState.Busy, ChatStage.Busy, "j1", old)).restart)
        assertTrue(MenuOffer.of(session(ChatState.Resting, ChatStage.Resting, "j1", old)).restart)
        // Restart alone is enough for a long-press menu.
        assertTrue(MenuOffer(rename = false, stop = false, delete = false, restart = true).any)
    }

    @Test fun restartIsOfferedWhereItCanBeDone() {
        // A job whose process runs, on the installed Claude Code too.
        assertEquals(RestartKind.Job, RestartKind.of(session(ChatState.Busy, ChatStage.Busy, "j1")))
        assertEquals(RestartKind.Job, RestartKind.of(session(ChatState.YourTurn, ChatStage.YourTurn, "j1")))
        assertEquals(RestartKind.Job, RestartKind.of(session(ChatState.Resting, ChatStage.Resting, "j1", running = true)))
        assertEquals(RestartKind.Job, RestartKind.of(session(ChatState.Resting, ChatStage.Resting, "j1", old)))
        // A shared terminal, at rest or at work, however it was started.
        assertEquals(RestartKind.Terminal, RestartKind.of(session(ChatState.Resting, ChatStage.Resting, null).copy(tty = link, startedIn = "tty")))
        assertEquals(RestartKind.Terminal, RestartKind.of(session(ChatState.Busy, ChatStage.Busy, null).copy(tty = link, startedIn = "this_app")))
        // A terminal it doesn't hold: there, and it says why.
        assertEquals(RestartKind.OpenElsewhere, RestartKind.of(session(ChatState.Resting, ChatStage.Resting, null).copy(startedIn = "tty")))
        assertTrue(MenuOffer.of(session(ChatState.Resting, ChatStage.Resting, null).copy(startedIn = "tty")).restart)
    }

    @Test fun noRestartWhereNothingRuns() {
        // A job with no process: its next start loads them.
        assertEquals(RestartKind.None, RestartKind.of(session(ChatState.Resting, ChatStage.Resting, "j1", running = false)))
        assertEquals(RestartKind.None, RestartKind.of(session(ChatState.Resting, ChatStage.Resting, "j1")))
        // Ended, whatever it says; a phone's session with no terminal, whose next prompt starts a claude.
        assertEquals(RestartKind.None, RestartKind.of(session(ChatState.Resting, ChatStage.Over, "j1", running = true)))
        assertEquals(RestartKind.None, RestartKind.of(session(ChatState.Resting, ChatStage.Over, null).copy(tty = link, startedIn = "tty")))
        assertEquals(RestartKind.None, RestartKind.of(session(ChatState.Resting, ChatStage.Resting, null).copy(startedIn = "this_app")))
        // Codex, terminal or not.
        val codex = session(ChatState.Resting, ChatStage.Resting, null, agent = com.prudnikweb.hypernova.data.EngineKind.CODEX)
        assertEquals(RestartKind.None, RestartKind.of(codex))
        assertEquals(RestartKind.None, RestartKind.of(codex.copy(tty = link)))
        assertFalse(MenuOffer.of(codex.copy(tty = link)).restart)
    }

    @Test fun itAsksFirstOnlyWhereSomethingWouldStop() {
        assertTrue(RestartKind.asksFirst(session(ChatState.Busy, ChatStage.Busy, null)))
        // An approval waiting.
        assertTrue(RestartKind.asksFirst(session(ChatState.YourTurn, ChatStage.YourTurn, null)))
        // Its main agent idle, agents still running.
        assertTrue(RestartKind.asksFirst(session(ChatState.Resting, ChatStage.Resting, null).copy(busyWorkerCount = 1)))
        // A terminal open on it on the server.
        assertTrue(RestartKind.asksFirst(session(ChatState.Resting, ChatStage.Resting, null).copy(tty = link.copy(computerCols = 1))))
        // At rest and unwatched: it just goes. The phone's own view doesn't count, it comes back.
        assertFalse(RestartKind.asksFirst(session(ChatState.Resting, ChatStage.Resting, null).copy(tty = link)))
        assertFalse(RestartKind.asksFirst(session(ChatState.Resting, ChatStage.Resting, null).copy(tty = link.copy(handsetCols = 1))))
        assertFalse(RestartKind.asksFirst(session(ChatState.Resting, ChatStage.Resting, "j1", running = true)))
    }

    @Test fun readsBothVersions() {
        fun wire(extra: String) = Decode.chat(JSONObject("""{"ref":"s1","heading":"t","workFolder":"/p/alpha","condition":"resting","runsAsJob":"j1"$extra}"""))
        assertEquals(old, wire(""","engineOutdated":{"tally":"2.1.312","present":"2.1.314"}""").agentOutdated)
        assertNull(wire("").agentOutdated)
        assertNull(wire(""","engineOutdated":null""").agentOutdated)
        assertNull(wire(""","engineOutdated":{"tally":"2.1.312"}""").agentOutdated)
    }
}

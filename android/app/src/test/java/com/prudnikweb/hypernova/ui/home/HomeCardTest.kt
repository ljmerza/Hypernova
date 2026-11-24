package com.prudnikweb.hypernova.ui.home

import com.prudnikweb.hypernova.data.AgentKind
import com.prudnikweb.hypernova.data.Phase
import com.prudnikweb.hypernova.data.Session
import com.prudnikweb.hypernova.data.TermLink
import com.prudnikweb.hypernova.data.SessionState
import com.prudnikweb.hypernova.data.Wire
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A Home card answers its session's approval by the widget's rule (Allow only beside the exact
 * command, whole), and its long-press menu offers what the Mac can do (docs/PROTOCOL.md, "Session menu").
 */
class HomeCardTest {
    private fun ask(kind: String, tool: String, input: String) = Wire.approval(
        JSONObject("""{"ref":"ap1","chatRef":"s1","category":"$kind","function":"$tool","gist":"$tool: …","toolArgs":$input}"""),
    )

    private fun session(state: SessionState, phase: Phase, job: String?, agent: String = AgentKind.CLAUDE, running: Boolean? = null) =
        Session("s1", "s1", "t", "alpha", state, "opus", "default", "", 0L, phase = phase, agentJob = job, agent = agent, agentRunning = running)

    @Test fun aWholeCommandCanBeAllowedOnTheCard() {
        assertEquals(CardAsk.Exact("ap1", "Bash", "git push origin main"), CardAsk.of(ask("call", "Bash", """{"command":"git push origin main"}""")))
        assertEquals(CardAsk.Exact("ap1", "Read", "/p/a.kt"), CardAsk.of(ask("call", "Read", """{"file_path":"/p/a.kt"}""")))
        assertEquals(true, CardAsk.of(ask("call", "Bash", """{"command":"git push origin main"}"""))!!.allow)
    }

    @Test fun aCommandTooLongForTheSummaryStillHasAllow() {
        // The card shows it cut to its two lines, with Deny and Allow: every alert offers Allow (owner, 2026-11-18,
        // "Alerts always offer Allow"), however the command shows.
        val cmd = "cd /srv/app && ./gradlew --no-daemon clean assembleRelease && ./scripts/upload.sh --all --verbose"
        assertEquals(CardAsk.Exact("ap1", "Bash", cmd), CardAsk.of(ask("call", "Bash", """{"command":"$cmd"}""")))
        assertEquals(true, CardAsk.of(ask("call", "Bash", """{"command":"$cmd"}"""))!!.allow)
        val three = CardAsk.of(ask("call", "Bash", """{"command":"cd app\nmake\nmake install"}"""))
        assertEquals(true, three!!.allow)
        assertEquals(true, CardAsk.Partial("ap1").allow)
        assertEquals(false, CardAsk.Open("ap1").allow)
    }

    @Test fun whatCantShowWholeIsItsSummary() {
        // Too long to show whole, a secret that would be masked, an edit (only its path shows): the card shows the
        // session's summary in place of the command, and still offers Allow (CardAsk.Partial).
        val long = "echo " + "x".repeat(500)
        assertEquals(CardAsk.Partial("ap1"), CardAsk.of(ask("call", "Bash", """{"command":"$long"}""")))
        assertEquals(CardAsk.Partial("ap1"), CardAsk.of(ask("call", "Bash", """{"command":"curl -H 'Authorization: Bearer sk-ant-api03-abcdefghijklmnopqrstuvwxyz0123456789'"}""")))
        assertEquals(CardAsk.Partial("ap1"), CardAsk.of(ask("call", "Edit", """{"file_path":"/p/a.kt","old_string":"a","new_string":"b"}""")))
    }

    @Test fun questionsAndPlansOpenTheSession() {
        assertEquals(CardAsk.Open("ap1"), CardAsk.of(ask("inquiry", "AskUserQuestion", "{}")))
        assertEquals(CardAsk.Open("ap1"), CardAsk.of(ask("proposal", "ExitPlanMode", "{}")))
        assertNull(CardAsk.of(null))
    }

    @Test fun theMenuOffersWhatTheMacCanDo() {
        // A claude agents job at work: all of them.
        assertEquals(MenuOffer(rename = true, stop = true, delete = true, restart = true), MenuOffer.of(session(SessionState.Working, Phase.Working, "j1")))
        assertTrue(MenuOffer.of(session(SessionState.NeedsYou, Phase.NeedsYou, "j1")).stop)
        // Idle with its process still running: Stop too (owner, 2026-10-30), and the rest.
        assertEquals(MenuOffer(rename = true, stop = true, delete = true, restart = true), MenuOffer.of(session(SessionState.Idle, Phase.Idle, "j1", running = true)))
        // Done or stopped already (no process): nothing to stop, still deleted from here.
        assertEquals(MenuOffer(rename = true, stop = false, delete = true), MenuOffer.of(session(SessionState.Idle, Phase.Idle, "j1", running = false)))
        // An older Mac doesn't say: idle offers no Stop, as before.
        assertFalse(MenuOffer.of(session(SessionState.Idle, Phase.Idle, "j1")).stop)
        // Ended: never, whatever it says.
        assertFalse(MenuOffer.of(session(SessionState.Idle, Phase.Ended, "j1", running = true)).stop)
        // Not a claude agents job, at work: only a rename.
        assertEquals(MenuOffer(rename = true, stop = false, delete = false), MenuOffer.of(session(SessionState.Working, Phase.Working, null)))
        assertEquals(MenuOffer(rename = true, stop = false, delete = false), MenuOffer.of(session(SessionState.NeedsYou, Phase.NeedsYou, null)))
        // At rest: Delete too, nothing to stop (owner, 2026-11-01: he got only Rename).
        assertEquals(MenuOffer(rename = true, stop = false, delete = true), MenuOffer.of(session(SessionState.Idle, Phase.Idle, null)))
        // Already in History: nothing to take it off.
        assertEquals(MenuOffer(rename = true, stop = false, delete = false), MenuOffer.of(session(SessionState.Idle, Phase.Ended, null)))
    }

    @Test fun deleteSaysWhatItWillDoForEveryKindOfSession() {
        fun plain(state: SessionState, phase: Phase, origin: String?, term: TermLink? = null, agents: Int = 0) =
            session(state, phase, null).copy(origin = origin, term = term, agentsRunning = agents)
        val link = TermLink("t1", mac = 1, phone = 0)
        // The card in the owner's report: idle in a shared terminal, no job.
        assertEquals(DeleteKind.Terminal, DeleteKind.of(plain(SessionState.Idle, Phase.Idle, "terminal", link)))
        assertEquals(DeleteKind.Terminal, DeleteKind.of(plain(SessionState.Idle, Phase.Idle, "hypernova", link)))
        // Idle in a terminal Hypernova doesn't hold: offered. An older server can't, and it says why;
        // a newer one takes it to History and leaves that terminal open (owner, 2026-11-10).
        assertEquals(DeleteKind.OpenElsewhere, DeleteKind.of(plain(SessionState.Idle, Phase.Idle, "terminal")))
        assertEquals(DeleteKind.LeaveOpen, DeleteKind.of(plain(SessionState.Idle, Phase.Idle, "terminal").copy(removeLeavesOpen = true)))
        assertEquals(DeleteKind.None, DeleteKind.of(plain(SessionState.Working, Phase.Working, "terminal").copy(removeLeavesOpen = true)))
        assertTrue(MenuOffer.of(plain(SessionState.Idle, Phase.Idle, "terminal").copy(removeLeavesOpen = true)).delete)
        // Nothing runs: a phone's session at rest, one a restart cut short (on Home still), one that failed.
        assertEquals(DeleteKind.Forget, DeleteKind.of(plain(SessionState.Idle, Phase.Idle, "hypernova")))
        assertEquals(DeleteKind.Forget, DeleteKind.of(plain(SessionState.Idle, Phase.Ended, "terminal").copy(endedBy = "computer_restart")))
        // Ended, in History already: nothing to take it off.
        assertEquals(DeleteKind.None, DeleteKind.of(plain(SessionState.Idle, Phase.Ended, "terminal")))
        assertEquals(DeleteKind.None, DeleteKind.of(plain(SessionState.Idle, Phase.Ended, "hypernova")))
        assertEquals(DeleteKind.None, DeleteKind.of(session(SessionState.Idle, Phase.Ended, null, AgentKind.CODEX)))
        assertEquals(DeleteKind.Forget, DeleteKind.of(plain(SessionState.Idle, Phase.Error, "hypernova")))
        // At work, however it shows it: none.
        assertEquals(DeleteKind.None, DeleteKind.of(plain(SessionState.Working, Phase.Working, "terminal", link)))
        assertEquals(DeleteKind.None, DeleteKind.of(plain(SessionState.NeedsYou, Phase.NeedsYou, "terminal", link)))
        assertEquals(DeleteKind.None, DeleteKind.of(plain(SessionState.Idle, Phase.Idle, "terminal", link, agents = 2)))
        // A job, at rest or not, whose process runs or doesn't; ended, it can't be running.
        assertEquals(DeleteKind.RunningJob, DeleteKind.of(session(SessionState.Idle, Phase.Idle, "j1", running = true)))
        assertEquals(DeleteKind.RunningJob, DeleteKind.of(session(SessionState.Working, Phase.Working, "j1", running = true)))
        assertEquals(DeleteKind.Job, DeleteKind.of(session(SessionState.Idle, Phase.Idle, "j1", running = false)))
        assertEquals(DeleteKind.Job, DeleteKind.of(session(SessionState.Idle, Phase.Idle, "j1")))
        assertEquals(DeleteKind.Job, DeleteKind.of(session(SessionState.Idle, Phase.Ended, "j1", running = true)))
        // Codex's, whatever else it has.
        assertEquals(DeleteKind.Codex, DeleteKind.of(session(SessionState.Working, Phase.Working, null, AgentKind.CODEX)))
        assertEquals(DeleteKind.Codex, DeleteKind.of(session(SessionState.Idle, Phase.Idle, null, AgentKind.CODEX).copy(term = link)))
    }

    @Test fun theMenuOffersRenameStopAndDeleteForCodex() {
        fun codex(state: SessionState, phase: Phase) = session(state, phase, null, AgentKind.CODEX)
        // At work or waiting on the owner: Stop (its turn's interrupt) with the rest.
        assertEquals(MenuOffer(rename = true, stop = true, delete = true), MenuOffer.of(codex(SessionState.Working, Phase.Working)))
        assertTrue(MenuOffer.of(codex(SessionState.NeedsYou, Phase.NeedsYou)).stop)
        // At rest: nothing to stop; renamed and taken off the list all the same. In History: renamed.
        assertEquals(MenuOffer(rename = true, stop = false, delete = true), MenuOffer.of(codex(SessionState.Idle, Phase.Idle)))
        assertEquals(MenuOffer(rename = true, stop = false, delete = false), MenuOffer.of(codex(SessionState.Idle, Phase.Ended)))
        // Never Restart: that's claude agents' own.
        assertFalse(MenuOffer.of(codex(SessionState.Working, Phase.Working)).restart)
        // A Completed Codex card swipes to it: removing is no longer for good.
        assertEquals(CardSwipe.Delete, CardSwipe.of(HomeGroup.Completed, codex(SessionState.Idle, Phase.Idle)))
        assertEquals(CardSwipe.Delete, CardSwipe.of(HomeGroup.Completed, session(SessionState.Idle, Phase.Idle, "j1", running = false)))
    }

    @Test fun readsTheJob() {
        fun wire(extra: String) = Wire.session(JSONObject("""{"ref":"s1","heading":"t","workFolder":"/p/alpha","condition":"resting"$extra}"""))
        assertEquals("j1", wire(""","runsAsJob":"j1"""").agentJob)
        assertNull(wire("").agentJob)
        assertNull(wire(""","runsAsJob":""""").agentJob)
        assertEquals(true, wire(""","runsAsJob":"j1","engineBusy":true""").agentRunning)
        assertEquals(false, wire(""","runsAsJob":"j1","engineBusy":false""").agentRunning)
        assertNull(wire(""","runsAsJob":"j1"""").agentRunning)
    }
}

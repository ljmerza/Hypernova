package com.prudnikweb.hypernova.ui.home

import com.prudnikweb.hypernova.data.EngineKind
import com.prudnikweb.hypernova.data.ChatStage
import com.prudnikweb.hypernova.data.Chat
import com.prudnikweb.hypernova.data.TtyLine
import com.prudnikweb.hypernova.data.ChatState
import com.prudnikweb.hypernova.data.Decode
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
    private fun ask(kind: String, tool: String, input: String) = Decode.permit(
        JSONObject("""{"ref":"ap1","chatRef":"s1","category":"$kind","function":"$tool","gist":"$tool: …","toolArgs":$input}"""),
    )

    private fun session(state: ChatState, phase: ChatStage, job: String?, agent: String = EngineKind.CLAUDE, running: Boolean? = null) =
        Chat("s1", "s1", "t", "alpha", state, "opus", "default", "", 0L, stage = phase, agentJob = job, engine = agent, agentRunning = running)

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
        assertEquals(MenuOffer(rename = true, stop = true, delete = true, restart = true), MenuOffer.of(session(ChatState.Busy, ChatStage.Busy, "j1")))
        assertTrue(MenuOffer.of(session(ChatState.YourTurn, ChatStage.YourTurn, "j1")).stop)
        // Idle with its process still running: Stop too (owner, 2026-10-30), and the rest.
        assertEquals(MenuOffer(rename = true, stop = true, delete = true, restart = true), MenuOffer.of(session(ChatState.Resting, ChatStage.Resting, "j1", running = true)))
        // Done or stopped already (no process): nothing to stop, still deleted from here.
        assertEquals(MenuOffer(rename = true, stop = false, delete = true), MenuOffer.of(session(ChatState.Resting, ChatStage.Resting, "j1", running = false)))
        // An older Mac doesn't say: idle offers no Stop, as before.
        assertFalse(MenuOffer.of(session(ChatState.Resting, ChatStage.Resting, "j1")).stop)
        // Ended: never, whatever it says.
        assertFalse(MenuOffer.of(session(ChatState.Resting, ChatStage.Over, "j1", running = true)).stop)
        // Not a claude agents job, at work: only a rename.
        assertEquals(MenuOffer(rename = true, stop = false, delete = false), MenuOffer.of(session(ChatState.Busy, ChatStage.Busy, null)))
        assertEquals(MenuOffer(rename = true, stop = false, delete = false), MenuOffer.of(session(ChatState.YourTurn, ChatStage.YourTurn, null)))
        // At rest: Delete too, nothing to stop (owner, 2026-11-01: he got only Rename).
        assertEquals(MenuOffer(rename = true, stop = false, delete = true), MenuOffer.of(session(ChatState.Resting, ChatStage.Resting, null)))
        // Already in History: nothing to take it off.
        assertEquals(MenuOffer(rename = true, stop = false, delete = false), MenuOffer.of(session(ChatState.Resting, ChatStage.Over, null)))
    }

    @Test fun deleteSaysWhatItWillDoForEveryKindOfSession() {
        fun plain(state: ChatState, phase: ChatStage, origin: String?, term: TtyLine? = null, agents: Int = 0) =
            session(state, phase, null).copy(startedIn = origin, tty = term, busyWorkerCount = agents)
        val link = TtyLine("t1", computerCols = 1, handsetCols = 0)
        // The card in the owner's report: idle in a shared terminal, no job.
        assertEquals(DeleteKind.Terminal, DeleteKind.of(plain(ChatState.Resting, ChatStage.Resting, "tty", link)))
        assertEquals(DeleteKind.Terminal, DeleteKind.of(plain(ChatState.Resting, ChatStage.Resting, "this_app", link)))
        // Idle in a terminal Hypernova doesn't hold: offered. An older server can't, and it says why;
        // a newer one takes it to History and leaves that terminal open (owner, 2026-11-10).
        assertEquals(DeleteKind.OpenElsewhere, DeleteKind.of(plain(ChatState.Resting, ChatStage.Resting, "tty")))
        assertEquals(DeleteKind.LeaveOpen, DeleteKind.of(plain(ChatState.Resting, ChatStage.Resting, "tty").copy(removeLeavesOpen = true)))
        assertEquals(DeleteKind.None, DeleteKind.of(plain(ChatState.Busy, ChatStage.Busy, "tty").copy(removeLeavesOpen = true)))
        assertTrue(MenuOffer.of(plain(ChatState.Resting, ChatStage.Resting, "tty").copy(removeLeavesOpen = true)).delete)
        // Nothing runs: a phone's session at rest, one a restart cut short (on Home still), one that failed.
        assertEquals(DeleteKind.Forget, DeleteKind.of(plain(ChatState.Resting, ChatStage.Resting, "this_app")))
        assertEquals(DeleteKind.Forget, DeleteKind.of(plain(ChatState.Resting, ChatStage.Over, "tty").copy(closedBy = "computer_restart")))
        // Ended, in History already: nothing to take it off.
        assertEquals(DeleteKind.None, DeleteKind.of(plain(ChatState.Resting, ChatStage.Over, "tty")))
        assertEquals(DeleteKind.None, DeleteKind.of(plain(ChatState.Resting, ChatStage.Over, "this_app")))
        assertEquals(DeleteKind.None, DeleteKind.of(session(ChatState.Resting, ChatStage.Over, null, EngineKind.CODEX)))
        assertEquals(DeleteKind.Forget, DeleteKind.of(plain(ChatState.Resting, ChatStage.Broke, "this_app")))
        // At work, however it shows it: none.
        assertEquals(DeleteKind.None, DeleteKind.of(plain(ChatState.Busy, ChatStage.Busy, "tty", link)))
        assertEquals(DeleteKind.None, DeleteKind.of(plain(ChatState.YourTurn, ChatStage.YourTurn, "tty", link)))
        assertEquals(DeleteKind.None, DeleteKind.of(plain(ChatState.Resting, ChatStage.Resting, "tty", link, agents = 2)))
        // A job, at rest or not, whose process runs or doesn't; ended, it can't be running.
        assertEquals(DeleteKind.RunningJob, DeleteKind.of(session(ChatState.Resting, ChatStage.Resting, "j1", running = true)))
        assertEquals(DeleteKind.RunningJob, DeleteKind.of(session(ChatState.Busy, ChatStage.Busy, "j1", running = true)))
        assertEquals(DeleteKind.Job, DeleteKind.of(session(ChatState.Resting, ChatStage.Resting, "j1", running = false)))
        assertEquals(DeleteKind.Job, DeleteKind.of(session(ChatState.Resting, ChatStage.Resting, "j1")))
        assertEquals(DeleteKind.Job, DeleteKind.of(session(ChatState.Resting, ChatStage.Over, "j1", running = true)))
        // Codex's, whatever else it has.
        assertEquals(DeleteKind.Codex, DeleteKind.of(session(ChatState.Busy, ChatStage.Busy, null, EngineKind.CODEX)))
        assertEquals(DeleteKind.Codex, DeleteKind.of(session(ChatState.Resting, ChatStage.Resting, null, EngineKind.CODEX).copy(tty = link)))
    }

    @Test fun theMenuOffersRenameAndDeleteForCodexButNoEndSession() {
        fun codex(state: ChatState, phase: ChatStage) = session(state, phase, null, EngineKind.CODEX)
        // At work or waiting on the owner: no End session, which would only stop its turn (owner, 2026-12-07: the panel's
        // Stop does that).
        assertEquals(MenuOffer(rename = true, stop = false, delete = true), MenuOffer.of(codex(ChatState.Busy, ChatStage.Busy)))
        assertFalse(MenuOffer.of(codex(ChatState.YourTurn, ChatStage.YourTurn)).stop)
        // At rest: nothing to stop; renamed and taken off the list all the same. In History: renamed.
        assertEquals(MenuOffer(rename = true, stop = false, delete = true), MenuOffer.of(codex(ChatState.Resting, ChatStage.Resting)))
        assertEquals(MenuOffer(rename = true, stop = false, delete = false), MenuOffer.of(codex(ChatState.Resting, ChatStage.Over)))
        // Never Restart: that's claude agents' own.
        assertFalse(MenuOffer.of(codex(ChatState.Busy, ChatStage.Busy)).restart)
        // A Completed Codex card swipes to it: removing is no longer for good.
        assertEquals(CardSwipe.Delete, CardSwipe.of(HomeGroup.Completed, codex(ChatState.Resting, ChatStage.Resting)))
        assertEquals(CardSwipe.Delete, CardSwipe.of(HomeGroup.Completed, session(ChatState.Resting, ChatStage.Resting, "j1", running = false)))
    }

    @Test fun readsTheJob() {
        fun wire(extra: String) = Decode.chat(JSONObject("""{"ref":"s1","heading":"t","workFolder":"/p/alpha","condition":"resting"$extra}"""))
        assertEquals("j1", wire(""","runsAsJob":"j1"""").agentJob)
        assertNull(wire("").agentJob)
        assertNull(wire(""","runsAsJob":""""").agentJob)
        assertEquals(true, wire(""","runsAsJob":"j1","engineBusy":true""").agentRunning)
        assertEquals(false, wire(""","runsAsJob":"j1","engineBusy":false""").agentRunning)
        assertNull(wire(""","runsAsJob":"j1"""").agentRunning)
    }
}

package com.prudnikweb.hypernova.widget

import com.prudnikweb.hypernova.data.EngineKind
import com.prudnikweb.hypernova.data.ReachState
import com.prudnikweb.hypernova.data.ChatStage
import com.prudnikweb.hypernova.data.Inquiry
import com.prudnikweb.hypernova.data.Chat
import com.prudnikweb.hypernova.data.ChatState
import com.prudnikweb.hypernova.data.TtyLine
import com.prudnikweb.hypernova.data.Dialog
import com.prudnikweb.hypernova.data.PermitRecord
import com.prudnikweb.hypernova.widget.WidgetState.Replying
import com.prudnikweb.hypernova.widget.WidgetState.Kind
import com.prudnikweb.hypernova.widget.WidgetState.Source
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The home screen widget's "Needs you" list (widget/WidgetState.kt): every session that needs the
 * owner on every paired computer, grouped by computer in the switcher's order, computers with
 * nothing waiting left out, the oldest wait first, what each waits on, and which rows get Deny and
 * Allow (a tool's request on a computer that can take the answer; Allow only beside its whole command).
 */
class WidgetModelTest {
    private fun session(
        id: String,
        name: String = id,
        state: ChatState = ChatState.Resting,
        createdAt: Long = 0L,
        menu: Dialog? = null,
        term: Boolean = menu != null,
        phase: ChatStage = ChatStage.from(state),
        agent: String = EngineKind.CLAUDE,
        activity: String = "",
    ) = Chat(
        tag = id.take(2), ref = id, name = name, workspace = "proj-$id", condition = state, llm = "opus", permissionLevel = "default",
        busyWith = activity, touchedTime = createdAt, stage = phase, tty = if (term) TtyLine("t-$id", 0, 1) else null,
        dialog = menu, madeTime = createdAt, engine = agent,
    )

    private fun tool(id: String, sessionId: String, createdAt: Long, command: String, toolName: String = "Bash", expiresAt: Long? = null) = PermitRecord(
        ref = id, chatRef = sessionId, madeTime = createdAt, lapseTime = expiresAt, category = "call", function = toolName,
        gist = "$toolName: $command", toolArgs = mapOf("command" to command), cause = null, canRemember = true,
        inquiries = emptyList(), proposal = null,
    )

    private fun edit(id: String, sessionId: String, createdAt: Long, path: String) = PermitRecord(
        ref = id, chatRef = sessionId, madeTime = createdAt, lapseTime = null, category = "call", function = "Edit",
        gist = "Edit: $path", toolArgs = mapOf("file_path" to path), cause = null, canRemember = true,
        inquiries = emptyList(), proposal = null,
    )

    private fun question(id: String, sessionId: String, createdAt: Long, text: String) = PermitRecord(
        ref = id, chatRef = sessionId, madeTime = createdAt, lapseTime = null, category = "inquiry", function = "AskUserQuestion",
        gist = text, toolArgs = emptyMap(), cause = null, canRemember = false,
        inquiries = listOf(Inquiry(text, "Colour", false, emptyList())), proposal = null,
    )

    private fun plan(id: String, sessionId: String, createdAt: Long, text: String) = PermitRecord(
        ref = id, chatRef = sessionId, madeTime = createdAt, lapseTime = null, category = "proposal", function = "ExitPlanMode",
        gist = "Plan", toolArgs = emptyMap(), cause = null, canRemember = false, inquiries = emptyList(), proposal = text,
    )

    /** Claude Code's own permission dialog in a terminal, as TerminalAskTest has it. */
    private fun dialog(id: String, command: String?) = Dialog(
        id, "Bash command", listOf("Do you want to proceed?"),
        listOf(Dialog.Choice("Yes", null, false), Dialog.Choice("Yes, and don't ask again", null, false), Dialog.Choice("No", null, false)),
        0, false, true, null, Dialog.Permission("Bash command", command, "Do you want to proceed?"),
    )

    private fun source(
        id: String,
        sessions: List<Chat> = emptyList(),
        approvals: List<PermitRecord> = emptyList(),
        link: ReachState = ReachState.Open,
        synced: Boolean = true,
        name: String = id,
    ) = Source(id, name, link, synced, sessions, approvals)

    @Test fun groupsByComputerInTheSwitchersOrderAndLeavesOutTheQuietOnes() {
        val vega = source("vega", listOf(session("a", state = ChatState.YourTurn)), listOf(tool("q1", "a", 10, "git push")))
        val quiet = source("pico", listOf(session("b", state = ChatState.Busy)))
        val atlas = source("atlas", listOf(session("c", state = ChatState.YourTurn)), listOf(tool("q2", "c", 5, "ls")))
        val m = WidgetState.build(listOf(vega, quiet, atlas), live = true)
        assertEquals(listOf("vega", "atlas"), m.groups.map { it.server })
        assertEquals(listOf("vega", "atlas"), m.groups.map { it.name })
        assertEquals(2, m.count)
        assertEquals(listOf("a"), m.groups[0].rows.map { it.sessionId })
        assertTrue(m.known)
        assertTrue(m.paired)
    }

    @Test fun oneRowPerSessionItsOldestApprovalFirstOldestWaitOnTop() {
        val s = source(
            "vega",
            listOf(session("late", state = ChatState.YourTurn), session("early", state = ChatState.YourTurn)),
            listOf(tool("q3", "late", 300, "make"), tool("q2", "late", 200, "npm test"), tool("q1", "early", 100, "git status")),
        )
        val rows = WidgetState.build(listOf(s), live = true).groups.single().rows
        assertEquals(listOf("early", "late"), rows.map { it.sessionId })
        // The later session's oldest approval, with the other behind it.
        assertEquals("q2", rows[1].askId)
        assertEquals("npm test", rows[1].detail)
        assertEquals(1, rows[1].more)
        assertEquals(0, rows[0].more)
    }

    @Test fun nothingAnywhereIsAQuietEmptyList() {
        val m = WidgetState.build(listOf(source("vega", listOf(session("a", state = ChatState.Busy)))), live = true)
        assertEquals(emptyList<WidgetState.Group>(), m.groups)
        assertEquals(0, m.count)
        assertTrue(m.known)
        assertTrue(m.paired)
        // No computer at all (or every one forgot this phone): not paired.
        assertFalse(WidgetState.build(emptyList(), live = true).paired)
        assertFalse(WidgetState.build(listOf(source("vega", link = ReachState.Unenrolled)), live = true).paired)
        // Nothing heard from any computer yet, nothing kept: not known (it's connecting).
        assertFalse(WidgetState.build(listOf(source("vega", synced = false)), live = true).known)
    }

    @Test fun eachKindSaysWhatItWaitsOn() {
        val s = source(
            "vega",
            listOf(
                session("t", state = ChatState.YourTurn, createdAt = 1),
                session("q", state = ChatState.YourTurn, createdAt = 2),
                session("p", state = ChatState.YourTurn, createdAt = 3),
                session("d", state = ChatState.YourTurn, createdAt = 4, menu = dialog("m1", "rm -rf build")),
                session("w", state = ChatState.YourTurn, createdAt = 5, activity = "Waiting for you to come back"),
            ),
            listOf(
                tool("a1", "t", 1, "git push origin main"),
                question("a2", "q", 2, "Which colour for the header?"),
                plan("a3", "p", 3, "# Ship the widget\n\n1. Remove the sun"),
            ),
        )
        val rows = WidgetState.build(listOf(s), live = true).groups.single().rows.associateBy { it.sessionId }
        assertEquals(Kind.Tool, rows.getValue("t").kind)
        assertEquals("Bash", rows.getValue("t").tool)
        assertEquals("git push origin main", rows.getValue("t").detail)
        assertEquals(Kind.Question, rows.getValue("q").kind)
        assertEquals("Which colour for the header?", rows.getValue("q").detail)
        assertEquals(Kind.Plan, rows.getValue("p").kind)
        assertEquals("Ship the widget", rows.getValue("p").detail)
        val d = rows.getValue("d")
        assertEquals(Kind.Terminal, d.kind)
        assertEquals("Bash command", d.tool)
        assertEquals("rm -rf build", d.detail)
        assertEquals("m1", d.askId)
        assertEquals(0, d.allowChoice)
        assertEquals(2, d.denyChoice)
        val w = rows.getValue("w")
        assertEquals(Kind.Waiting, w.kind)
        assertNull(w.askId)
        assertEquals("Waiting for you to come back", w.detail)
        assertEquals("t", rows.getValue("t").heading)
        assertEquals("proj-t", rows.getValue("t").workspace)
    }

    @Test fun denyAndAllowOnEveryToolAndDialogRow() {
        val s = source(
            "vega",
            listOf(
                session("exact", state = ChatState.YourTurn, createdAt = 1),
                session("masked", state = ChatState.YourTurn, createdAt = 2),
                session("edit", state = ChatState.YourTurn, createdAt = 3),
                session("q", state = ChatState.YourTurn, createdAt = 4),
                session("dlg", state = ChatState.YourTurn, createdAt = 5, menu = dialog("m1", "touch /tmp/ok")),
                session("dlg2", state = ChatState.YourTurn, createdAt = 6, menu = dialog("m2", null)),
                session("w", state = ChatState.YourTurn, createdAt = 7),
            ),
            listOf(
                tool("a1", "exact", 1, "git push origin main"),
                tool("a2", "masked", 2, "curl -u admin:hunter2 https://x.com"),
                edit("a3", "edit", 3, "/p/src/App.kt"),
                question("a4", "q", 4, "Which one?"),
            ),
        )
        val rows = WidgetState.build(listOf(s), live = true).groups.single().rows.associateBy { it.sessionId }
        fun both(id: String) = rows.getValue(id).let { it.deny to it.allow }
        // The whole command: Deny and Allow.
        assertEquals(true to true, both("exact"))
        // Masked, or only a summary (an edit's path): Deny and Allow too (owner, 2026-11-18, "Alerts always offer Allow").
        assertEquals(true to true, both("masked"))
        assertEquals("curl -u ••• https://x.com", rows.getValue("masked").detail)
        assertEquals(false, rows.getValue("masked").whole)
        assertEquals(true to true, both("edit"))
        // A question opens.
        assertEquals(false to false, both("q"))
        // The terminal's dialog: Deny and Allow, with its command or without one.
        assertEquals(true to true, both("dlg"))
        assertEquals(true to true, both("dlg2"))
        assertEquals(false to false, both("w"))
    }

    @Test fun anOfflineComputersRowsOnlyOpen() {
        val s = source(
            "vega", listOf(session("a", state = ChatState.YourTurn)), listOf(tool("q1", "a", 1, "ls")), link = ReachState.Cut, name = "Studio",
        )
        val m = WidgetState.build(listOf(s), live = true)
        val g = m.groups.single()
        assertTrue(g.offline)
        assertFalse(g.rows.single().deny)
        assertFalse(g.rows.single().allow)
        assertEquals(listOf("Studio"), m.offline)
    }

    @Test fun answeredHereHidesTheRowAndAnsweringShowsOnIt() {
        val s = source(
            "vega",
            listOf(session("a", state = ChatState.YourTurn, createdAt = 1), session("b", state = ChatState.YourTurn, createdAt = 2, menu = dialog("m1", "ls"))),
            listOf(tool("q1", "a", 1, "ls")),
        )
        val going = WidgetState.build(listOf(s), live = true, answering = mapOf("q1" to Replying.Granting, "m1" to Replying.Broke))
        assertEquals(listOf(Replying.Granting, Replying.Broke), going.groups.single().rows.map { it.answering })
        // Answered from the widget: gone before the computer's word arrives (not shown as just "waiting").
        val gone = WidgetState.build(listOf(s), live = true, done = setOf("q1", "m1"))
        assertEquals(emptyList<WidgetState.Group>(), gone.groups)
    }

    @Test fun endedSessionsAndCodexTerminalsAreLeftOut() {
        val s = source(
            "vega",
            listOf(
                session("ended", state = ChatState.YourTurn, phase = ChatStage.Over),
                // Codex's terminal has no Claude Code dialog: a session that needs you, to open.
                session("codex", state = ChatState.YourTurn, menu = dialog("m1", "ls"), agent = EngineKind.CODEX),
            ),
        )
        val rows = WidgetState.build(listOf(s), live = true).groups.single().rows
        assertEquals(listOf("codex"), rows.map { it.sessionId })
        assertEquals(Kind.Waiting, rows.single().kind)
    }

    @Test fun aComputerNotHeardFromYetShowsWhatWasKeptToOpenOnly() {
        val before = WidgetState.build(listOf(source("vega", listOf(session("a", state = ChatState.YourTurn)), listOf(tool("q1", "a", 1, "ls")))), live = true)
        assertTrue(before.groups.single().rows.single().allow)
        val kept = WidgetState.read(JSONObject(before.copy(drawnAt = 42L).write().toString()))!!
        assertEquals(42L, kept.drawnAt)
        val m = WidgetState.build(listOf(source("vega", synced = false, link = ReachState.Opening), source("pico", synced = false)), live = false, kept = kept)
        val g = m.groups.single()
        assertTrue(g.kept)
        assertEquals("q1", g.rows.single().askId)
        assertEquals("ls", g.rows.single().detail)
        assertFalse(g.rows.single().deny)
        assertFalse(g.rows.single().allow)
        assertTrue(m.known)
    }

    @Test fun aStalePictureDropsApprovalsThatLeftThePhone() {
        val s = source("vega", listOf(session("a", state = ChatState.YourTurn)), listOf(tool("q1", "a", 1, "ls", expiresAt = 1_000L)))
        val live = WidgetState.build(listOf(s), live = true)
        assertEquals(1, live.asOf(2_000L).count)
        val stale = WidgetState.build(listOf(s), live = false)
        assertEquals(1, stale.asOf(500L).count)
        assertEquals(0, stale.asOf(2_000L).count)
    }

    @Test fun aMultiLineCommandIsWholeWithItsLineBreaks() {
        val cmd = "git add -A\ngit commit -m wip"
        val s = source("vega", listOf(session("a", state = ChatState.YourTurn)), listOf(tool("q1", "a", 1, cmd)))
        val r = WidgetState.build(listOf(s), live = true).groups.single().rows.single()
        assertTrue(r.whole)
        assertEquals(cmd, r.detail)
        // Too long to show whole: on one line, cut, and still Allow.
        val long = "echo " + "x".repeat(500)
        val t = source("vega", listOf(session("a", state = ChatState.YourTurn)), listOf(tool("q1", "a", 1, long)))
        val r2 = WidgetState.build(listOf(t), live = true).groups.single().rows.single()
        assertFalse(r2.whole)
        assertTrue(r2.allow)
        assertTrue(r2.deny)
        assertTrue(r2.detail.length <= WidgetState.DETAIL_CAP)
    }
}

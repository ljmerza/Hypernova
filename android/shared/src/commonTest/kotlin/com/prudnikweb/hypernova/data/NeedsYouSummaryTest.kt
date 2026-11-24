package com.prudnikweb.hypernova.data

import com.prudnikweb.hypernova.data.NeedsYouSummary.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The short "Needs you" alert (owner, 2026-11-17; docs/DECISIONS.md, "Short Needs-you alerts"): the head's parts, the
 * line held to two lines, and Allow's command only when it shows whole there.
 */
class NeedsYouSummaryTest {
    private val untitled = "Untitled session"

    private fun bash(command: String, summary: String = "Bash: $command") = WApproval(
        id = "a1", sessionId = "s1", createdAt = 0L, expiresAt = null, kind = "call", toolName = "Bash", summary = summary,
        input = mapOf("command" to command), reason = "Runs the tests", canAlways = false, questions = emptyList(), plan = null,
    )

    private fun session(name: String, project: String = "hypernova") = Session(
        hex = "#fff", id = "s1", name = name, project = project, state = SessionState.NeedsYou, model = "opus", mode = "default",
        activity = "", updatedAt = 0L,
    )

    @Test fun aShortCommandIsExactAndItsToolIsNamed() {
        val s = NeedsYouSummary.of(bash("npm test"), session("Nebrio"), untitled)
        assertEquals("Nebrio", s.session)
        assertEquals(Kind.Tool, s.kind)
        assertEquals("Bash", s.tool)
        assertEquals("npm test", s.line)
        assertEquals("npm test", s.exact)
        assertEquals("npm test", s.shortLine)
    }

    @Test fun twoShortLinesAreStillExact() {
        val cmd = "cd daemon\nnpm test"
        assertEquals(cmd, NeedsYouSummary.of(bash(cmd), session("Nebrio"), untitled).exact)
    }

    @Test fun threeLinesAreNotExactAndReadOnOneLine() {
        val s = NeedsYouSummary.of(bash("cd daemon\nnpm ci\nnpm test"), session("Nebrio"), untitled)
        assertNull(s.exact)
        assertEquals("cd daemon npm ci npm test", s.line)
    }

    @Test fun aCommandOfExactlyTheLimitIsExactAndOneMoreIsNot() {
        val fits = "echo" + " hi".repeat(25) + "x"
        assertEquals(NeedsYouSummary.LINE_MAX, fits.length)
        assertEquals(fits, NeedsYouSummary.of(bash(fits), null, untitled).exact)
        assertNull(NeedsYouSummary.of(bash(fits + "y"), null, untitled).exact)
    }

    @Test fun aLongCommandIsCutWithAnEllipsisAndHasNoExact() {
        val long = "cd /media/owner/projects/app && git merge --no-edit feature-branch 2>&1 | tail -1 && npm test --prefix daemon"
        val s = NeedsYouSummary.of(bash(long), session("Nebrio"), untitled)
        assertNull(s.exact)
        assertEquals(long, s.line)
        assertTrue(s.shortLine.endsWith("…"))
        assertTrue(s.shortLine.length <= NeedsYouSummary.LINE_MAX)
        assertTrue("cut after a whole word", long.startsWith(s.shortLine.removeSuffix("…") + " "))
    }

    @Test fun aSecretIsMaskedAndNeverExact() {
        val s = NeedsYouSummary.of(bash("DB_PASSWORD=letmein ./migrate"), session("Nebrio"), untitled)
        assertNull(s.exact)
        assertFalse(s.line.contains("letmein"))
        assertFalse(s.shortLine.contains("letmein"))
        assertTrue(s.line.contains("•••"))
    }

    @Test fun aQuestionSaysItsFirstQuestionAndHasNoTool() {
        val a = bash("x").copy(
            kind = "inquiry", toolName = "AskUserQuestion", summary = "AskUserQuestion: Which version scheme?",
            questions = listOf(Question("Which version scheme?", "Version", false, listOf(Question.Option("Semver", null)))),
        )
        val s = NeedsYouSummary.of(a, session("Nebrio"), untitled)
        assertEquals(Kind.Question, s.kind)
        assertNull(s.tool)
        assertEquals("Which version scheme?", s.line)
        assertNull(s.exact)
    }

    @Test fun aPlanSaysItsFirstLineAndHasNoTool() {
        val a = bash("x").copy(kind = "proposal", toolName = "ExitPlanMode", summary = "ExitPlanMode", plan = "## Move the banner\n\nThen the rest.")
        val s = NeedsYouSummary.of(a, session("Nebrio"), untitled)
        assertEquals(Kind.Plan, s.kind)
        assertNull(s.tool)
        assertEquals("Move the banner", s.line)
        assertNull(s.exact)
    }

    @Test fun anMcpToolIsNamedByItsOwnPart() {
        assertEquals("create_issue", NeedsYouSummary.shortTool("mcp__github__create_issue"))
        assertEquals("ha_call_service", NeedsYouSummary.shortTool("mcp__home-assistant__ha_call_service"))
        assertEquals("Edit", NeedsYouSummary.shortTool("Edit"))
        assertEquals("odd", NeedsYouSummary.shortTool("mcp__odd"))
    }

    @Test fun theSessionIsItsNameElseItsProjectElseNone() {
        assertEquals("Nebrio", NeedsYouSummary.sessionName(session("Nebrio"), untitled))
        assertEquals("hypernova", NeedsYouSummary.sessionName(session(untitled), untitled))
        assertEquals("hypernova", NeedsYouSummary.sessionName(session("  "), untitled))
        assertNull(NeedsYouSummary.sessionName(session("", project = ""), untitled))
        assertNull(NeedsYouSummary.sessionName(null, untitled))
    }

    @Test fun aNoticeWithoutItsAskIsMaskedOnOneLineAndNeverExact() {
        val n = Notice("a:a1", Notice.Kind.Approval, "s1", "Nebrio", "Bash: curl -u a:b https://example.test\n&& echo done")
        val s = NeedsYouSummary.of(n, session("Nebrio"), untitled)
        assertEquals(Kind.Tool, s.kind)
        assertNull(s.tool)
        assertNull(s.exact)
        assertFalse(s.line.contains("a:b"))
        assertFalse(s.line.contains("\n"))
        assertEquals(Kind.Question, NeedsYouSummary.of(n.copy(kind = Notice.Kind.Question), null, untitled).kind)
        assertEquals(Kind.Plan, NeedsYouSummary.of(n.copy(kind = Notice.Kind.Plan), null, untitled).kind)
    }

    @Test fun cutKeepsShortTextAndFallsBackInsideALongWord() {
        assertEquals("short", NeedsYouSummary.cut("short", 10))
        assertEquals("abcdefghi…", NeedsYouSummary.cut("abcdefghijklmnop", 10))
        assertEquals("one two…", NeedsYouSummary.cut("one two three four", 10))
        // Never between the two halves of a character outside the basic plane.
        val cut = NeedsYouSummary.cut("abcdefgh😀xyz", 10)
        assertFalse(cut.removeSuffix("…").last().isHighSurrogate())
    }
}

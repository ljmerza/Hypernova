package com.prudnikweb.hypernova.data

import com.prudnikweb.hypernova.data.NeedsYouSummary.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The short "Needs you" summary of Claude Code's own permission dialog in a terminal, and [NeedsYouSummary.wholeCommand],
 * the one test for Allow beside a command away from its chat (owner, 2026-11-18: "just do all the follow-ups you
 * recommend"; docs/DECISIONS.md, "Allow beside the whole command, everywhere away from the chat").
 */
class NeedsYouTerminalSummaryTest {
    private val yesNo = listOf("Yes", "Yes, and don't ask again for git commands in this folder", "No")

    private fun dialog(command: String?, tool: String? = "Bash command", question: String = "Do you want to proceed?", options: List<String> = yesNo) =
        TermMenu(
            "m7", tool, listOf("Runs the build"), options.map { TermMenu.Option(it, null, false) }, 0, false, true, null,
            permission = TermMenu.Permission(tool, command, question), shownAt = 42L,
        )

    @Test fun aShortCommandIsExactWithTheDialogsTitleAsItsTool() {
        val s = NeedsYouSummary.of(dialog("git status"), "Nebrio")!!
        assertEquals("Nebrio", s.session)
        assertEquals(Kind.Tool, s.kind)
        assertEquals("Bash command", s.tool)
        assertEquals("git status", s.exact)
        assertEquals("git status", s.shortLine)
    }

    @Test fun aLongCommandIsCutAndHasNoExact() {
        val long = "cd /srv/app && ./gradlew --no-daemon clean assembleRelease bundleRelease && ./scripts/upload.sh --all"
        val s = NeedsYouSummary.of(dialog(long), "Nebrio")!!
        assertNull(s.exact)
        assertTrue(s.shortLine.endsWith("…"))
        assertTrue(s.shortLine.length <= NeedsYouSummary.LINE_MAX)
    }

    @Test fun threeLinesHaveNoExactAndReadOnOneLine() {
        val s = NeedsYouSummary.of(dialog("cd app\nmake\nmake install"), "Nebrio")!!
        assertNull(s.exact)
        assertEquals("cd app make make install", s.line)
    }

    @Test fun aMaskedSecretHasNoExactAndNeverShows() {
        val s = NeedsYouSummary.of(dialog("PGPASSWORD=Vq8sLr2Tz6Nw psql -h db"), "Nebrio")!!
        assertNull(s.exact)
        assertFalse(s.shortLine.contains("Vq8sLr2Tz6Nw"))
        assertFalse(s.line.contains("Vq8sLr2Tz6Nw"))
    }

    @Test fun withNoCommandTheQuestionIsTheLine() {
        val s = NeedsYouSummary.of(dialog(null, tool = "Fetch"), "Nebrio")!!
        assertNull(s.exact)
        assertEquals("Do you want to proceed?", s.line)
        assertEquals("Fetch", s.tool)
    }

    @Test fun optionsTheTerminalAskCantAnswerHaveNoExact() {
        assertNull(NeedsYouSummary.of(dialog("ls", options = listOf("No", "Yes")), "Nebrio")!!.exact)
    }

    @Test fun aBlankSessionOrTitleIsNull() {
        val s = NeedsYouSummary.of(dialog("ls", tool = "  "), "  ")!!
        assertNull(s.session)
        assertNull(s.tool)
    }

    @Test fun anyOtherMenuHasNoSummary() {
        val pick = TermMenu("m8", "Pick one", emptyList(), listOf(TermMenu.Option("A", null, false)), 0, false, true, null)
        assertNull(NeedsYouSummary.of(pick, "Nebrio"))
    }

    @Test fun theTerminalsExactIsTheSameRuleAsTheNotificationsYes() {
        for (cmd in listOf("ls", "cd daemon\nnpm test", "a\nb\nc", "x".repeat(80), "x".repeat(81), "TOKEN=Zq9xLm2Pw8Kd ./go")) {
            val yes = NotifyButtons.forMenu(dialog(cmd), NeedsYouSummary.LINE_MAX, NeedsYouSummary.LINES).any { it.word == NotifyButtons.Word.Yes }
            assertEquals(cmd, yes, NeedsYouSummary.of(dialog(cmd), "Nebrio")!!.exact != null)
        }
    }

    @Test fun wholeCommandHoldsTheLimitsAndTrims() {
        assertEquals("npm test", NeedsYouSummary.wholeCommand("  npm test \n"))
        assertEquals("a\nb", NeedsYouSummary.wholeCommand("a\nb"))
        assertNull(NeedsYouSummary.wholeCommand("a\nb\nc"))
        assertEquals("y".repeat(80), NeedsYouSummary.wholeCommand("y".repeat(80)))
        assertNull(NeedsYouSummary.wholeCommand("y".repeat(81)))
        assertNull(NeedsYouSummary.wholeCommand("  "))
        assertNull(NeedsYouSummary.wholeCommand(null))
        assertNull(NeedsYouSummary.wholeCommand("curl -H 'Authorization: Bearer sk-ant-api03-abcdefghijklmnopqrstuvwxyz0123'"))
    }
}

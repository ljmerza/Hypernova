package io.github.ljmerza.nebrio.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What a card shows of an ask, cut and whole ([AskDetail]): the phone's text and change, masked, never cut by the masker's window. */
class AskDetailTest {
    private val secret = "sk-ant-api03-abcdefghijklmnopqrstuvwxyz0123456789"

    private fun ask(tool: String, input: Map<String, String>, summary: String = "$tool: …", pairs: List<Pair<String, String>> = emptyList()) = PermitRecord(
        ref = "a1", chatRef = "s1", madeTime = 0L, lapseTime = null, category = "call", function = tool, gist = summary,
        toolArgs = input, cause = null, canRemember = false, inquiries = emptyList(), proposal = null, changePairs = pairs,
    )

    private fun bash(command: String) = ask("Bash", mapOf("command" to command))

    @Test fun aShortCommandIsNotCut() {
        val d = AskDetail.of(bash("git status"))
        assertEquals("git status", d.text)
        assertNull(d.change)
        assertFalse(d.isCut)
        assertEquals(1, d.lines)
    }

    @Test fun aCommandPastFourHundredCharactersIsCutShortAndWholeAfter() {
        val long = "echo " + (1..200).joinToString(" ") { "w$it" }
        val d = AskDetail.of(bash(long))
        assertTrue(d.isCut)
        assertEquals("all of it, past the masker's 600", long, d.text)
        assertTrue(d.short.text.length <= AskDetail.SHORT_TEXT + 1)
        assertTrue(d.short.text.endsWith("…"))
    }

    @Test fun moreThanThreeLinesIsCut() {
        val d = AskDetail.of(bash("a\nb\nc\nd\ne"))
        assertTrue(d.isCut)
        assertEquals("a\nb\nc…", d.short.text)
        assertEquals(5, d.lines)
        assertFalse(AskDetail.of(bash("a\nb\nc")).isCut)
    }

    @Test fun aSecretIsMaskedShortAndWhole() {
        val d = AskDetail.of(bash("curl -H 'Authorization: Bearer $secret' https://x " + "y".repeat(700)))
        assertFalse(d.text, d.text.contains("sk-ant"))
        assertTrue(d.text.contains("•••"))
        assertFalse(d.short.text.contains("sk-ant"))
        assertTrue("the whole of it past 600 characters", d.text.length > 700)
    }

    @Test fun anEditHasItsPathAndWhatChanges() {
        val d = AskDetail.of(ask("Edit", mapOf("file_path" to "/p/a.kt", "old_string" to "val a = 3", "new_string" to "val a = 5"), summary = "Edit: /p/a.kt"))
        assertEquals("/p/a.kt", d.text)
        assertEquals(listOf(PatchLine('-', "val a = 3"), PatchLine('+', "val a = 5")), d.change)
        assertFalse(d.isCut)
    }

    @Test fun aNewFileIsCutAfterEightLinesAndWholeAfter() {
        val body = (1..40).joinToString("\n") { "line $it" }
        val d = AskDetail.of(ask("Write", mapOf("file_path" to "/p/new.txt", "content" to body), summary = "Write: /p/new.txt"))
        assertEquals(40, d.lines)
        assertEquals(40, d.change!!.size)
        assertTrue(d.isCut)
        assertEquals(AskDetail.SHORT_CHANGE, d.short.change!!.size)
        assertEquals("/p/new.txt", d.short.text)
    }

    @Test fun aLongChangedLineIsCutShortAndWhole() {
        val d = AskDetail.of(ask("Write", mapOf("file_path" to "/p/min.js", "content" to "x".repeat(900))))
        assertTrue(d.isCut)
        assertEquals(900, d.change!!.single().content.length)
        assertEquals(AskDetail.SHORT_LINE + 1, d.short.change!!.single().content.length)
    }

    @Test fun aSecretInAChangeIsMasked() {
        val d = AskDetail.of(ask("Edit", mapOf("file_path" to "/p/.env", "old_string" to "KEY=", "new_string" to "API_KEY=$secret"), summary = "Edit: /p/.env"))
        assertFalse(d.change.toString().contains("sk-ant"))
        assertTrue(d.change.toString().contains("•••"))
    }

    @Test fun anMcpToolIsWhatTheServerSaid() {
        val d = AskDetail.of(ask("mcp__github__create_issue", mapOf("title" to "Crash"), summary = "mcp__github__create_issue: {\"title\":\"Crash\"}"))
        assertEquals("{\"title\":\"Crash\"}", d.text)
        assertNull(d.change)
    }

    @Test fun whatHidesOrReordersIsWrittenOutAndWhatShowsIsLeftAlone() {
        val d = AskDetail.of(bash("rm -rf \u202E/ safe\u200B\tcafé 🙂\nnext"))
        assertFalse(d.text, d.text.contains('\u202E') || d.text.contains('\u200B'))
        assertEquals("rm -rf ⟦U+202E⟧/ safe⟦U+200B⟧\tcafé 🙂\nnext", d.text)
        assertEquals("⟦U+202E⟧", AskDetail.ofCommand("\u202E").text)
        val edit = AskDetail.of(ask("Edit", mapOf("file_path" to "/p/a", "old_string" to "a", "new_string" to "b\u202Ec"), summary = "Edit: /p/a"))
        assertEquals(listOf(PatchLine('-', "a"), PatchLine('+', "b⟦U+202E⟧c")), edit.change)
    }

    @Test fun aTerminalsCommandIsMaskedAndWhole() {
        val d = AskDetail.ofCommand("  echo hi $secret  ")
        assertTrue(d.text.startsWith("echo hi "))
        assertFalse(d.text.contains("sk-ant"))
    }
}

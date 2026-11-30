package com.prudnikweb.hypernova.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Security rule 1 (Allow only beside the whole command) and every row of the detail and answerable tables. */
class AllowRuleDetailTest {
    private fun ask(
        kind: String = "call",
        tool: String = "Bash",
        input: Map<String, String> = emptyMap(),
        summary: String = "",
        questions: List<Inquiry> = emptyList(),
        plan: String? = null,
    ) = PermitRecord(
        ref = "a1", chatRef = "s1", madeTime = 0L, lapseTime = null,
        category = kind, function = tool, gist = summary, toolArgs = input, cause = null,
        canRemember = false, inquiries = questions, proposal = plan,
    )

    private fun bash(command: String) = ask(input = mapOf("command" to command), summary = "Bash: $command")
    private fun question(text: String) = Inquiry(text, "h", false, listOf(Inquiry.Choice("Yes", null)))

    // ---- detail's rows ----

    @Test
    fun detailQuestionIsItsFirstQuestionNotWhole() {
        val a = ask(kind = "inquiry", tool = "", questions = listOf(question("Proceed?"), question("Second?")))
        assertEquals("Proceed?" to false, AllowRule.detail(a))
    }

    @Test
    fun detailQuestionWithoutQuestionsFallsToSummary() {
        assertEquals("asks" to false, AllowRule.detail(ask(kind = "inquiry", tool = "", summary = "asks")))
    }

    @Test
    fun detailPlanIsItsFirstLineWithTextCleaned() {
        val a = ask(kind = "proposal", tool = "", plan = "\n   \n  ##   \n## Plan: fix it\nthen more")
        assertEquals("Plan: fix it" to false, AllowRule.detail(a))
        assertEquals("Do it" to false, AllowRule.detail(ask(kind = "proposal", tool = "", plan = "  # # Do it  ")))
    }

    @Test
    fun detailPlanWithoutTextFallsToSummary() {
        val a = ask(kind = "proposal", tool = "ExitPlanMode", plan = "##\n  \n", summary = "ExitPlanMode: a plan")
        assertEquals("a plan" to false, AllowRule.detail(a))
        assertEquals("p" to false, AllowRule.detail(ask(kind = "proposal", tool = "", plan = null, summary = "p")))
    }

    @Test
    fun detailBashIsItsCommandWhole() {
        assertEquals("  ls -la  " to true, AllowRule.detail(bash("  ls -la  ")))
    }

    @Test
    fun detailBashBlankCommandIsNotWhole() {
        assertEquals("   " to false, AllowRule.detail(bash("   ")))
        assertEquals("x" to false, AllowRule.detail(ask(summary = "Bash: x")))
    }

    @Test
    fun detailReadIsItsPathWhole() {
        val a = ask(tool = "Read", input = mapOf("file_path" to "/p/src/App.kt"), summary = "Read: /p/src/App.kt")
        assertEquals("/p/src/App.kt" to true, AllowRule.detail(a))
        val blank = ask(tool = "Read", input = mapOf("file_path" to " "), summary = "Read: something")
        assertEquals("something" to false, AllowRule.detail(blank))
    }

    @Test
    fun detailGlobIsItsPatternAndPath() {
        assertEquals("**/*.kt" to true, AllowRule.detail(ask(tool = "Glob", input = mapOf("pattern" to "**/*.kt"))))
        assertEquals(
            "**/*.kt in src" to true,
            AllowRule.detail(ask(tool = "Glob", input = mapOf("pattern" to "**/*.kt", "path" to "src"))),
        )
    }

    @Test
    fun detailGlobBlankPatternOrPathIsNotWhole() {
        assertEquals(" " to false, AllowRule.detail(ask(tool = "Glob", input = mapOf("pattern" to " "))))
        assertEquals(
            "*.kt in  " to false,
            AllowRule.detail(ask(tool = "Glob", input = mapOf("pattern" to "*.kt", "path" to " "))),
        )
        assertEquals("Glob" to false, AllowRule.detail(ask(tool = "Glob", input = mapOf("path" to "src"), summary = "Glob")))
    }

    @Test
    fun detailGrepIsItsPatternInCurlyQuotes() {
        assertEquals("“TODO” in src" to true, AllowRule.detail(ask(tool = "Grep", input = mapOf("pattern" to "TODO", "path" to "src"))))
        assertEquals("“TODO”" to true, AllowRule.detail(ask(tool = "Grep", input = mapOf("pattern" to "TODO"))))
    }

    @Test
    fun detailWebFetchIsItsAddress() {
        val a = ask(tool = "WebFetch", input = mapOf("url" to "https://example.org/a", "prompt" to "sum up"))
        assertEquals("https://example.org/a" to true, AllowRule.detail(a))
        assertEquals("f" to false, AllowRule.detail(ask(tool = "WebFetch", input = mapOf("url" to ""), summary = "f")))
    }

    @Test
    fun detailWebSearchIsItsQuery() {
        assertEquals("kotlin regex" to true, AllowRule.detail(ask(tool = "WebSearch", input = mapOf("query" to "kotlin regex"))))
        assertEquals("q" to false, AllowRule.detail(ask(tool = "WebSearch", input = mapOf("query" to "\t"), summary = "q")))
    }

    @Test
    fun detailOtherToolWithCommandIsTheCommandNotWhole() {
        val a = ask(tool = "BashOutput", input = mapOf("command" to " make "), summary = "BashOutput: make")
        assertEquals(" make " to false, AllowRule.detail(a))
        val other = ask(kind = "elicit", tool = "", input = mapOf("command" to "rm -rf /"))
        assertEquals("rm -rf /" to false, AllowRule.detail(other))
    }

    @Test
    fun detailOtherwiseSummaryWithoutToolPrefix() {
        val edit = ask(tool = "Edit", input = mapOf("file_path" to "/p/src/App.kt"), summary = "Edit: /p/src/App.kt")
        assertEquals("/p/src/App.kt" to false, AllowRule.detail(edit))
        assertEquals("Edits: x" to false, AllowRule.detail(ask(tool = "Edit", summary = "Edits: x")))
        assertEquals("Write a file" to false, AllowRule.detail(ask(tool = "Edit", summary = "Write a file")))
        assertEquals("Fix the build" to false, AllowRule.detail(ask(tool = "Task", summary = "Task: Fix the build")))
    }

    // ---- security rule 1 and the answerable table ----

    @Test
    fun securityRule1AllowOnlyBesideTheWholeCommandTable() {
        assertEquals("git push origin main", AllowRule.answerable(bash("git push origin main")))
        assertEquals("ls -la", AllowRule.answerable(bash("  ls -la  ")))
        assertEquals("git add -A\ngit commit -m wip", AllowRule.answerable(bash("git add -A\ngit commit -m wip")))
        assertNull(AllowRule.answerable(bash("curl -u admin:hunter2 https://x.com")))
        assertNull(AllowRule.answerable(bash("echo " + "x".repeat(500))))
        assertNull(AllowRule.answerable(bash("echo hi\u202Etxt.exe")))
        assertEquals("/p/src/App.kt", AllowRule.answerable(ask(tool = "Read", input = mapOf("file_path" to "/p/src/App.kt"))))
        assertEquals("“API_KEY=” in src", AllowRule.answerable(ask(tool = "Grep", input = mapOf("pattern" to "API_KEY=", "path" to "src"))))
        assertNull(AllowRule.answerable(ask(tool = "Edit", input = mapOf("file_path" to "/p/src/App.kt"), summary = "Edit: /p/src/App.kt")))
        assertNull(AllowRule.answerable(ask(kind = "inquiry", tool = "", questions = listOf(question("ls?")))))
        assertNull(AllowRule.answerable(ask(kind = "proposal", tool = "", plan = "# ls")))
    }

    @Test
    fun securityRule1GrepWithMaskedValueIsNotAnswerable() {
        assertNull(AllowRule.answerable(ask(tool = "Grep", input = mapOf("pattern" to "TOKEN=abc12345"))))
        assertEquals("“TOKEN=” in src", AllowRule.answerable(ask(tool = "Grep", input = mapOf("pattern" to "TOKEN=", "path" to "src"))))
    }

    @Test
    fun securityRule1OtherWholeToolsAreAnswerable() {
        assertEquals("**/*.kt in src", AllowRule.answerable(ask(tool = "Glob", input = mapOf("pattern" to "**/*.kt", "path" to "src"))))
        assertEquals("https://example.org/a", AllowRule.answerable(ask(tool = "WebFetch", input = mapOf("url" to "https://example.org/a"))))
        assertEquals("kotlin regex", AllowRule.answerable(ask(tool = "WebSearch", input = mapOf("query" to "kotlin regex"))))
    }

    @Test
    fun securityRule1QuestionsPlansAndUnknownKindsNeverAnswerableEvenWithCommand() {
        val command = mapOf("command" to "ls")
        assertNull(AllowRule.answerable(ask(kind = "inquiry", input = command, questions = listOf(question("ls")))))
        assertNull(AllowRule.answerable(ask(kind = "inquiry", input = command)))
        assertNull(AllowRule.answerable(ask(kind = "proposal", input = command, plan = "ls")))
        assertNull(AllowRule.answerable(ask(kind = "proposal", input = command)))
        assertNull(AllowRule.answerable(ask(kind = "elicit", input = command)))
        assertNull(AllowRule.answerable(ask(kind = "Call", input = command)))
        assertNull(AllowRule.answerable(ask(kind = "", input = command)))
    }

    @Test
    fun securityRule1SummarisedToolsNeverAnswerable() {
        assertNull(AllowRule.answerable(ask(tool = "Write", input = mapOf("file_path" to "/a", "content" to "x"), summary = "Write: /a")))
        assertNull(AllowRule.answerable(ask(tool = "Task", input = mapOf("description" to "fix"), summary = "Task: fix")))
        assertNull(AllowRule.answerable(ask(tool = "mcp__x__y", summary = "mcp__x__y")))
        // A command in another tool's input is not what that tool runs as shown.
        assertNull(AllowRule.answerable(ask(tool = "BashOutput", input = mapOf("command" to "ls"))))
        // A blank Bash command falls to the not-whole row.
        assertNull(AllowRule.answerable(ask(input = mapOf("command" to "  "), summary = "Bash: ls")))
        // A blank glob pattern or path is not whole.
        assertNull(AllowRule.answerable(ask(tool = "Glob", input = mapOf("pattern" to "*.kt", "path" to ""))))
    }

    @Test
    fun securityRule1AllowGivenExactlyTheTrimmedText() {
        assertEquals("make test", AllowRule.answerable(bash("\n\t make test \n")))
        // The inside is never changed: inner runs of spaces and line breaks stay as they are.
        assertEquals("a  b\n\nc", AllowRule.answerable(bash("  a  b\n\nc  ")))
        // Never a changed (masked) text: null instead.
        assertNull(AllowRule.answerable(bash("export GITHUB_TOKEN=abc")))
        assertNull(AllowRule.answerable(bash("git clone https://bob:t0k3n@git.example.org/r.git")))
    }

    @Test
    fun securityRule1CustomMaxIsPassedThrough() {
        assertEquals("ls", AllowRule.answerable(bash("  ls  "), max = 2))
        assertNull(AllowRule.answerable(bash("ls -l"), max = 4))
    }

    // ---- protocol 2: the old kind words are no longer read ----

    @Test
    fun securityRule1OldWireKindWordsNoLongerMatch() {
        // "tool" (now "call"): not a tool's ask any more, so never answerable and never whole.
        val oldTool = ask(kind = "tool", input = mapOf("command" to "git status"), summary = "Bash: git status")
        assertNull(AllowRule.answerable(oldTool))
        assertEquals("git status" to false, AllowRule.detail(oldTool))
        // "question" (now "inquiry"): its first question is no longer taken; the summary is.
        val oldQuestion = ask(kind = "question", tool = "", questions = listOf(question("Proceed?")), summary = "asks")
        assertEquals("asks" to false, AllowRule.detail(oldQuestion))
        // "plan" (now "proposal"): its headline is no longer taken; the summary is.
        val oldPlan = ask(kind = "plan", tool = "", plan = "## Plan: fix it", summary = "p")
        assertEquals("p" to false, AllowRule.detail(oldPlan))
    }
}

package com.prudnikweb.hypernova.data

import com.prudnikweb.hypernova.data.ChatRowsFixtures.CWD
import com.prudnikweb.hypernova.data.ChatRowsFixtures.assistant
import com.prudnikweb.hypernova.data.ChatRowsFixtures.keys
import com.prudnikweb.hypernova.data.ChatRowsFixtures.notice
import com.prudnikweb.hypernova.data.ChatRowsFixtures.rows
import com.prudnikweb.hypernova.data.ChatRowsFixtures.thinking
import com.prudnikweb.hypernova.data.ChatRowsFixtures.tool
import com.prudnikweb.hypernova.data.ChatRowsFixtures.user
import org.junit.Assert.*
import org.junit.Test

class ChatRowsEventsTest {

    private fun one(e: WEvent, active: Boolean = true, now: Long = 100_000): Item = rows(listOf(e), active = active, now = now).single()

    // each kind on its own

    @Test fun userRow() {
        val files = listOf(Attachment("/tmp/p.png", "p.png", "image/png", 99))
        val run = CommandRun("compact", "", "stock")
        val row = one(WEvent.User("u-1", 10, "hello moss", files = files, command = run))
        assertEquals(Item.User("u-1", "hello moss", files = files, command = run), row)
    }

    @Test fun assistantRow() {
        assertEquals(
            Item.Assistant("a-1", "see localhost:5173", false, listOf(5173)),
            one(assistant("a-1", "see localhost:5173")),
        )
    }

    @Test fun blankAssistantNotStreamingGivesNothing() {
        assertEquals(emptyList<Item>(), rows(listOf(assistant("a-2", "  \n "))))
    }

    @Test fun blankStreamingAssistantGivesRow() {
        assertEquals(Item.Assistant("a-3", "", true, emptyList()), one(assistant("a-3", "", streaming = true)))
    }

    @Test fun resultRow() {
        val e = WEvent.Result("r-1", 50, false, 1234, 0.25, 3, "boom")
        assertEquals(Item.Result("r-1", false, 1234, 0.25, 3, "boom"), one(e))
    }

    @Test fun noticeRowsAndTones() {
        assertEquals(Item.Notice("n-1", "careful", Tone.Warn, null, "quota"), one(notice("n-1", "careful", "alert", blocker = "quota")))
        assertEquals(Tone.Error, (one(notice("n-2", "bad", "broke")) as Item.Notice).tone)
        assertEquals(Tone.Info, (one(notice("n-3", "fyi", "chirpy")) as Item.Notice).tone)
        assertEquals(Tone.Info, (one(notice("n-4", "fyi", "plain")) as Item.Notice).tone)
    }

    @Test fun unknownRows() {
        assertEquals(Item.Notice("k-1", "odd thing", Tone.Info), one(WEvent.Unknown("k-1", 5, "weird", "odd thing")))
        assertEquals(emptyList<Item>(), rows(listOf(WEvent.Unknown("k-2", 5, "weird", null))))
        assertEquals(emptyList<Item>(), rows(listOf(WEvent.Unknown("k-3", 5, "weird", "   "))))
    }

    // thinking

    @Test fun thinkingOngoingOnlyWhenLastAndActive() {
        val t1 = thinking("t-1", 2_000)
        val t2 = thinking("t-2", 3_000)
        val active = rows(listOf(t1, t2))
        assertFalse((active[0] as Item.Thinking).ongoing)
        assertTrue((active[1] as Item.Thinking).ongoing)
        assertFalse((rows(listOf(t1, t2), active = false)[1] as Item.Thinking).ongoing)
        val after = rows(listOf(t2, assistant("a-9", "ok")))
        assertFalse((after[0] as Item.Thinking).ongoing)
    }

    private fun took(gap: Long): Long? {
        val u = user("u-5", ts = 10_000)
        return (rows(listOf(u, thinking("t-5", 10_000 + gap), assistant("a-5", "x")))[1] as Item.Thinking).tookMs
    }

    @Test fun thinkingTookMsBounds() {
        assertEquals(1_000L, took(1_000))
        assertNull(took(999))
        assertEquals(1_800_000L, took(1_800_000))
        assertNull(took(1_800_001))
        assertEquals(42_000L, took(42_000))
    }

    @Test fun thinkingAfterNonUserHasNoTook() {
        val r = rows(listOf(user("u-6", ts = 0), assistant("a-6", "hm", ts = 1), thinking("t-6", 5_000)))
        assertNull((r[2] as Item.Thinking).tookMs)
        assertEquals(Item.Thinking("t-6", 42, true, null), r[2])
    }

    // command output

    @Test fun commandOutputFoldedInOrder() {
        val u = user("u-7", command = CommandRun("cost", "", "stock"))
        val r = rows(listOf(u, notice("n-7a", "first", "plain", command = "u-7"), assistant("a-7", "between"), notice("n-7b", "second", "broke", command = "u-7")))
        assertEquals(listOf("u-7", "a-7"), keys(r))
        assertEquals(
            listOf(CommandOutput("n-7a", "first", Tone.Info), CommandOutput("n-7b", "second", Tone.Error)),
            (r[0] as Item.User).output,
        )
    }

    @Test fun noticeNamingAbsentUserStays() {
        val r = rows(listOf(user("u-8"), notice("n-8", "orphan output", command = "u-gone")))
        assertEquals(listOf("u-8", "n-8"), keys(r))
        assertEquals("u-gone", (r[1] as Item.Notice).command)
        assertEquals(emptyList<CommandOutput>(), (r[0] as Item.User).output)
    }

    // tool rows

    private fun toolRow(e: WEvent.Tool, active: Boolean = true) = one(e, active) as Item.Tool

    @Test fun toolTargetFromPath() {
        val row = toolRow(tool("x-1", "Read", path = "$CWD/src/a.kt", summary = "Read: whatever"))
        assertEquals("src/a.kt", row.target)
        assertEquals("$CWD/src/a.kt", row.path)
        assertEquals("Read", row.verb)
        assertNull(row.server)
    }

    @Test fun toolTargetMcpSummary() {
        val row = toolRow(tool("x-2", "mcp__notes__search", summary = "  pine cones  "))
        assertEquals("pine cones", row.target)
        assertEquals("search", row.verb)
        assertEquals("notes", row.server)
    }

    @Test fun toolTargetMcpEqualToServerIsEmpty() {
        assertEquals("", toolRow(tool("x-3", "mcp__notes__search", summary = "notes")).target)
    }

    @Test fun toolTargetMcpEqualToSpelledNameIsEmpty() {
        assertEquals("", toolRow(tool("x-4", "mcp__notes__search", summary = "notes · search")).target)
        assertEquals("", toolRow(tool("x-5", "mcp__a_b__c__d", summary = " a_b · c · d ")).target)
        assertEquals("a_b · c", toolRow(tool("x-6", "mcp__a_b__c__d", summary = "a_b · c")).target)
    }

    @Test fun toolTargetMcpNoSummaryIsEmptyEvenWithInputs() {
        assertEquals("", toolRow(tool("x-7", "mcp__notes__search", input = mapOf("query" to "q"))).target)
    }

    @Test fun toolTargetSummaryPrefixes() {
        assertEquals("*.kt", toolRow(tool("x-8", "Glob", summary = "Glob: *.kt")).target)
        assertEquals("plain words", toolRow(tool("x-9", "Glob", summary = "plain words")).target)
        // a name with "__" that isn't MCP: name prefix then verb prefix
        assertEquals("z", toolRow(tool("x-10", "my__tool", summary = "my__tool: tool: z")).target)
        assertEquals("z", toolRow(tool("x-11", "my__tool", summary = "tool: z")).target)
    }

    @Test fun toolTargetFromInputs() {
        assertEquals("/f", toolRow(tool("x-12", "Grep", summary = " ", input = mapOf("pattern" to "p", "file_path" to "/f"))).target)
        assertEquals("p", toolRow(tool("x-13", "Grep", input = mapOf("pattern" to "p", "url" to "u"))).target)
        assertEquals("u", toolRow(tool("x-14", "WebFetch", input = mapOf("url" to "u", "query" to "q"))).target)
        assertEquals("q", toolRow(tool("x-15", "WebSearch", input = mapOf("query" to "q", "description" to "d"))).target)
        assertEquals("d", toolRow(tool("x-16", "Other", input = mapOf("description" to "d"))).target)
        assertEquals("", toolRow(tool("x-17", "Other", input = mapOf("zzz" to "d"))).target)
    }

    @Test fun toolRunningAndFailed() {
        assertTrue(toolRow(tool("x-18", "Read", status = "in_flight")).running)
        assertFalse(toolRow(tool("x-19", "Read", status = "in_flight"), active = false).running)
        val failed = toolRow(tool("x-20", "Read", status = "broke", output = "…\n\n  one\n\n two \nthree\nfour\n"))
        assertTrue(failed.failed)
        assertEquals("one\n two \nthree", failed.error)
    }

    @Test fun toolErrorOnlyWhenFailedWithOutput() {
        assertNull(toolRow(tool("x-21", "Read", status = "finished", output = "fine")).error)
        assertNull(toolRow(tool("x-22", "Read", status = "broke")).error)
        assertEquals("only", toolRow(tool("x-23", "Read", status = "broke", output = "only")).error)
    }

    @Test fun failedToolWithBlankOutputHasEmptyError() {
        assertEquals("", toolRow(tool("x-26", "Read", status = "broke", output = "")).error)
        assertEquals("", toolRow(tool("x-27", "Read", status = "broke", output = "…\n  \n\t\n")).error)
        assertNull(toolRow(tool("x-28", "Read", status = "finished", output = "  ")).error)
    }

    @Test fun toolPorts() {
        assertEquals(listOf(8000), toolRow(tool("x-24", "Read", output = "served at localhost:8000")).ports)
    }

    @Test fun failedToolWithDiffIsToolRow() {
        val d = WDiff("/srv/garden/a", 1, 0, listOf(WHunk(1, 0, 1, 1, listOf("+x"))))
        assertTrue(one(tool("x-25", "Edit", status = "broke", diff = d)) is Item.Tool)
    }

    // terminal rows

    private fun term(e: WEvent.Tool, active: Boolean = true, now: Long = 100_000) = one(e, active, now) as Item.Terminal

    @Test fun terminalRunning() {
        val t = term(tool("b-1", "Bash", status = "in_flight", input = mapOf("command" to "npm run dev"), output = "at localhost:3000\n\n", ts = 90_000))
        assertEquals("npm run dev", t.command)
        assertTrue(t.running)
        assertFalse(t.stopped)
        assertNull(t.exitCode)
        assertEquals(10_000L, t.elapsedMs)
        assertEquals(90_000L, t.startedAt)
        assertEquals(listOf("at localhost:3000"), t.lines)
        assertEquals(listOf(3000), t.ports)
    }

    @Test fun terminalRunningClockBehind() {
        assertEquals(0L, term(tool("b-2", "Bash", status = "in_flight", ts = 200_000)).elapsedMs)
        assertEquals(77L, term(tool("b-3", "Bash", status = "in_flight", durationMs = 77, ts = 1)).elapsedMs)
    }

    @Test fun terminalStopped() {
        val t = term(tool("b-4", "Bash", status = "in_flight", summary = "Bash: ls -la", ts = 1), active = false)
        assertEquals("ls -la", t.command)
        assertFalse(t.running)
        assertTrue(t.stopped)
        assertNull(t.exitCode)
        assertEquals(0L, t.elapsedMs)
        assertNull(t.startedAt)
        assertEquals(emptyList<String>(), t.lines)
    }

    @Test fun terminalEmptyOrBlankOutputGivesOneEmptyLine() {
        assertEquals(listOf(""), term(tool("b-30", "Bash", output = "")).lines)
        assertEquals(listOf(""), term(tool("b-31", "Bash", output = "  \n\t\n ")).lines)
        assertEquals(emptyList<String>(), term(tool("b-32", "Bash", output = null)).lines)
    }

    @Test fun terminalDone() {
        val t = term(tool("b-5", "Bash", status = "finished", summary = "echo", durationMs = 1500, output = "ok"))
        assertEquals("echo", t.command)
        assertEquals(0, t.exitCode)
        assertEquals(1500L, t.elapsedMs)
        assertNull(t.startedAt)
        assertFalse(t.running)
        assertFalse(t.stopped)
    }

    @Test fun terminalFailedWithAndWithoutCode() {
        assertEquals(1, term(tool("b-6", "Bash", status = "broke")).exitCode)
        assertEquals(127, term(tool("b-7", "Bash", status = "broke", exitCode = 127)).exitCode)
        assertEquals(3, term(tool("b-8", "Bash", status = "finished", exitCode = 3)).exitCode)
        assertEquals("", term(tool("b-9", "Bash")).command)
    }

    @Test fun terminalKeepsLast400Lines() {
        val out = (1..450).joinToString("\n") { "line $it" } + "\n  \n"
        val t = term(tool("b-10", "Bash", output = out))
        assertEquals(400, t.lines.size)
        assertEquals("line 51", t.lines.first())
        assertEquals("line 450", t.lines.last())
    }

    // diff rows

    @Test fun diffRow() {
        val d = WDiff(
            "$CWD/lib/b.kt", 2, 1,
            listOf(WHunk(1, 2, 1, 3, listOf(" keep", "-old", "+new", "", "plain")), WHunk(9, 1, 10, 1, listOf("+more"))),
        )
        val row = one(tool("d-1", "Edit", diff = d, path = "/elsewhere")) as Item.Diff
        assertEquals("lib/b.kt", row.file)
        assertEquals("$CWD/lib/b.kt", row.path)
        assertEquals(2, row.added)
        assertEquals(1, row.removed)
        assertEquals("Edit", row.verb)
        assertEquals(
            listOf(
                DiffLine(' ', "keep"), DiffLine('-', "old"), DiffLine('+', "new"), DiffLine(' ', ""), DiffLine(' ', "plain"),
                DiffLine('~', ""), DiffLine('+', "more"),
            ),
            row.lines,
        )
    }

    @Test fun diffPathFallbacks() {
        val blank = WDiff(" ", 0, 0, listOf(WHunk(1, 1, 1, 1, listOf("+a"))))
        val fromEvent = one(tool("d-2", "mcp__fs__write", diff = blank, path = "$CWD/c.txt")) as Item.Diff
        assertEquals("c.txt", fromEvent.file)
        assertEquals("$CWD/c.txt", fromEvent.path)
        assertEquals("write", fromEvent.verb)
        val neither = one(tool("d-3", "Write", diff = blank, path = "")) as Item.Diff
        assertEquals("", neither.file)
        assertNull(neither.path)
    }

    @Test fun diffOver120Lines() {
        val hunkA = WHunk(1, 0, 1, 100, (1..100).map { "+a$it" })
        val hunkB = WHunk(200, 0, 200, 30, (1..30).map { "+b$it" })
        val row = one(tool("d-4", "Write", diff = WDiff("$CWD/big", 130, 0, listOf(hunkA, hunkB)))) as Item.Diff
        // 100 + 1 gap + 30 = 131 lines: 120 kept, 11 left out
        assertEquals(121, row.lines.size)
        assertEquals(DiffLine('+', "b19"), row.lines[119])
        assertEquals(DiffLine('…', "11"), row.lines[120])
        val exact = one(tool("d-5", "Write", diff = WDiff("$CWD/big", 120, 0, listOf(WHunk(1, 0, 1, 120, (1..120).map { "+$it" }))))) as Item.Diff
        assertEquals(120, exact.lines.size)
    }
}

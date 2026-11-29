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

    private fun one(e: PostRecord, active: Boolean = true, now: Long = 100_000): Post = rows(listOf(e), active = active, now = now).single()

    // each kind on its own

    @Test fun userRow() {
        val files = listOf(Enclosure("/tmp/p.png", "p.png", "image/png", 99))
        val run = ShortcutCall("compact", "", "stock")
        val row = one(PostRecord.Mine("u-1", 10, "hello moss", documents = files, slashCall = run))
        assertEquals(Post.Mine("u-1", "hello moss", documents = files, invocation = run), row)
    }

    @Test fun assistantRow() {
        assertEquals(
            Post.Reply("a-1", "see localhost:5173", false, listOf(5173)),
            one(assistant("a-1", "see localhost:5173")),
        )
    }

    @Test fun blankAssistantNotStreamingGivesNothing() {
        assertEquals(emptyList<Post>(), rows(listOf(assistant("a-2", "  \n "))))
    }

    @Test fun blankStreamingAssistantGivesRow() {
        assertEquals(Post.Reply("a-3", "", true, emptyList()), one(assistant("a-3", "", streaming = true)))
    }

    @Test fun resultRow() {
        val e = PostRecord.RoundEnd("r-1", 50, false, 1234, 0.25, 3, "boom")
        assertEquals(Post.RoundEnd("r-1", false, 1234, 0.25, 3, "boom"), one(e))
    }

    @Test fun noticeRowsAndTones() {
        assertEquals(Post.Alert("n-1", "careful", Mood.Alert, null, "quota"), one(notice("n-1", "careful", "alert", blocker = "quota")))
        assertEquals(Mood.Broke, (one(notice("n-2", "bad", "broke")) as Post.Alert).mood)
        assertEquals(Mood.Plain, (one(notice("n-3", "fyi", "chirpy")) as Post.Alert).mood)
        assertEquals(Mood.Plain, (one(notice("n-4", "fyi", "plain")) as Post.Alert).mood)
    }

    @Test fun unknownRows() {
        assertEquals(Post.Alert("k-1", "odd thing", Mood.Plain), one(PostRecord.Unrecognised("k-1", 5, "weird", "odd thing")))
        assertEquals(emptyList<Post>(), rows(listOf(PostRecord.Unrecognised("k-2", 5, "weird", null))))
        assertEquals(emptyList<Post>(), rows(listOf(PostRecord.Unrecognised("k-3", 5, "weird", "   "))))
    }

    // thinking

    @Test fun thinkingOngoingOnlyWhenLastAndActive() {
        val t1 = thinking("t-1", 2_000)
        val t2 = thinking("t-2", 3_000)
        val active = rows(listOf(t1, t2))
        assertFalse((active[0] as Post.Musing).stillGoing)
        assertTrue((active[1] as Post.Musing).stillGoing)
        assertFalse((rows(listOf(t1, t2), active = false)[1] as Post.Musing).stillGoing)
        val after = rows(listOf(t2, assistant("a-9", "ok")))
        assertFalse((after[0] as Post.Musing).stillGoing)
    }

    private fun took(gap: Long): Long? {
        val u = user("u-5", ts = 10_000)
        return (rows(listOf(u, thinking("t-5", 10_000 + gap), assistant("a-5", "x")))[1] as Post.Musing).spentMs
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
        assertNull((r[2] as Post.Musing).spentMs)
        assertEquals(Post.Musing("t-6", 42, true, null), r[2])
    }

    // command output

    @Test fun commandOutputFoldedInOrder() {
        val u = user("u-7", command = ShortcutCall("cost", "", "stock"))
        val r = rows(listOf(u, notice("n-7a", "first", "plain", command = "u-7"), assistant("a-7", "between"), notice("n-7b", "second", "broke", command = "u-7")))
        assertEquals(listOf("u-7", "a-7"), keys(r))
        assertEquals(
            listOf(ShortcutPrintout("n-7a", "first", Mood.Plain), ShortcutPrintout("n-7b", "second", Mood.Broke)),
            (r[0] as Post.Mine).printout,
        )
    }

    @Test fun noticeNamingAbsentUserStays() {
        val r = rows(listOf(user("u-8"), notice("n-8", "orphan output", command = "u-gone")))
        assertEquals(listOf("u-8", "n-8"), keys(r))
        assertEquals("u-gone", (r[1] as Post.Alert).invocation)
        assertEquals(emptyList<ShortcutPrintout>(), (r[0] as Post.Mine).printout)
    }

    // tool rows

    private fun toolRow(e: PostRecord.Call, active: Boolean = true) = one(e, active) as Post.Call

    @Test fun toolTargetFromPath() {
        val row = toolRow(tool("x-1", "Read", path = "$CWD/src/a.kt", summary = "Read: whatever"))
        assertEquals("src/a.kt", row.aim)
        assertEquals("$CWD/src/a.kt", row.location)
        assertEquals("Read", row.action)
        assertNull(row.server)
    }

    @Test fun toolTargetMcpSummary() {
        val row = toolRow(tool("x-2", "mcp__notes__search", summary = "  pine cones  "))
        assertEquals("pine cones", row.aim)
        assertEquals("search", row.action)
        assertEquals("notes", row.server)
    }

    @Test fun toolTargetMcpEqualToServerIsEmpty() {
        assertEquals("", toolRow(tool("x-3", "mcp__notes__search", summary = "notes")).aim)
    }

    @Test fun toolTargetMcpEqualToSpelledNameIsEmpty() {
        assertEquals("", toolRow(tool("x-4", "mcp__notes__search", summary = "notes · search")).aim)
        assertEquals("", toolRow(tool("x-5", "mcp__a_b__c__d", summary = " a_b · c · d ")).aim)
        assertEquals("a_b · c", toolRow(tool("x-6", "mcp__a_b__c__d", summary = "a_b · c")).aim)
    }

    @Test fun toolTargetMcpNoSummaryIsEmptyEvenWithInputs() {
        assertEquals("", toolRow(tool("x-7", "mcp__notes__search", input = mapOf("query" to "q"))).aim)
    }

    @Test fun toolTargetSummaryPrefixes() {
        assertEquals("*.kt", toolRow(tool("x-8", "Glob", summary = "Glob: *.kt")).aim)
        assertEquals("plain words", toolRow(tool("x-9", "Glob", summary = "plain words")).aim)
        // a name with "__" that isn't MCP: name prefix then verb prefix
        assertEquals("z", toolRow(tool("x-10", "my__tool", summary = "my__tool: tool: z")).aim)
        assertEquals("z", toolRow(tool("x-11", "my__tool", summary = "tool: z")).aim)
    }

    @Test fun toolTargetFromInputs() {
        assertEquals("/f", toolRow(tool("x-12", "Grep", summary = " ", input = mapOf("pattern" to "p", "file_path" to "/f"))).aim)
        assertEquals("p", toolRow(tool("x-13", "Grep", input = mapOf("pattern" to "p", "url" to "u"))).aim)
        assertEquals("u", toolRow(tool("x-14", "WebFetch", input = mapOf("url" to "u", "query" to "q"))).aim)
        assertEquals("q", toolRow(tool("x-15", "WebSearch", input = mapOf("query" to "q", "description" to "d"))).aim)
        assertEquals("d", toolRow(tool("x-16", "Other", input = mapOf("description" to "d"))).aim)
        assertEquals("", toolRow(tool("x-17", "Other", input = mapOf("zzz" to "d"))).aim)
    }

    @Test fun toolRunningAndFailed() {
        assertTrue(toolRow(tool("x-18", "Read", status = "in_flight")).inFlight)
        assertFalse(toolRow(tool("x-19", "Read", status = "in_flight"), active = false).inFlight)
        val failed = toolRow(tool("x-20", "Read", status = "broke", output = "…\n\n  one\n\n two \nthree\nfour\n"))
        assertTrue(failed.broke)
        assertEquals("one\n two \nthree", failed.trouble)
    }

    @Test fun toolErrorOnlyWhenFailedWithOutput() {
        assertNull(toolRow(tool("x-21", "Read", status = "finished", output = "fine")).trouble)
        assertNull(toolRow(tool("x-22", "Read", status = "broke")).trouble)
        assertEquals("only", toolRow(tool("x-23", "Read", status = "broke", output = "only")).trouble)
    }

    @Test fun failedToolWithBlankOutputHasEmptyError() {
        assertEquals("", toolRow(tool("x-26", "Read", status = "broke", output = "")).trouble)
        assertEquals("", toolRow(tool("x-27", "Read", status = "broke", output = "…\n  \n\t\n")).trouble)
        assertNull(toolRow(tool("x-28", "Read", status = "finished", output = "  ")).trouble)
    }

    @Test fun toolPorts() {
        assertEquals(listOf(8000), toolRow(tool("x-24", "Read", output = "served at localhost:8000")).servesOn)
    }

    @Test fun failedToolWithDiffIsToolRow() {
        val d = PatchRecord("/srv/garden/a", 1, 0, listOf(ChunkRecord(1, 0, 1, 1, listOf("+x"))))
        assertTrue(one(tool("x-25", "Edit", status = "broke", diff = d)) is Post.Call)
    }

    // terminal rows

    private fun term(e: PostRecord.Call, active: Boolean = true, now: Long = 100_000) = one(e, active, now) as Post.Shell

    @Test fun terminalRunning() {
        val t = term(tool("b-1", "Bash", status = "in_flight", input = mapOf("command" to "npm run dev"), output = "at localhost:3000\n\n", ts = 90_000))
        assertEquals("npm run dev", t.invocation)
        assertTrue(t.inFlight)
        assertFalse(t.halted)
        assertNull(t.exitStatus)
        assertEquals(10_000L, t.tookMs)
        assertEquals(90_000L, t.launchTime)
        assertEquals(listOf("at localhost:3000"), t.textRows)
        assertEquals(listOf(3000), t.servesOn)
    }

    @Test fun terminalRunningClockBehind() {
        assertEquals(0L, term(tool("b-2", "Bash", status = "in_flight", ts = 200_000)).tookMs)
        assertEquals(77L, term(tool("b-3", "Bash", status = "in_flight", durationMs = 77, ts = 1)).tookMs)
    }

    @Test fun terminalStopped() {
        val t = term(tool("b-4", "Bash", status = "in_flight", summary = "Bash: ls -la", ts = 1), active = false)
        assertEquals("ls -la", t.invocation)
        assertFalse(t.inFlight)
        assertTrue(t.halted)
        assertNull(t.exitStatus)
        assertEquals(0L, t.tookMs)
        assertNull(t.launchTime)
        assertEquals(emptyList<String>(), t.textRows)
    }

    @Test fun terminalEmptyOrBlankOutputGivesOneEmptyLine() {
        assertEquals(listOf(""), term(tool("b-30", "Bash", output = "")).textRows)
        assertEquals(listOf(""), term(tool("b-31", "Bash", output = "  \n\t\n ")).textRows)
        assertEquals(emptyList<String>(), term(tool("b-32", "Bash", output = null)).textRows)
    }

    @Test fun terminalDone() {
        val t = term(tool("b-5", "Bash", status = "finished", summary = "echo", durationMs = 1500, output = "ok"))
        assertEquals("echo", t.invocation)
        assertEquals(0, t.exitStatus)
        assertEquals(1500L, t.tookMs)
        assertNull(t.launchTime)
        assertFalse(t.inFlight)
        assertFalse(t.halted)
    }

    @Test fun terminalFailedWithAndWithoutCode() {
        assertEquals(1, term(tool("b-6", "Bash", status = "broke")).exitStatus)
        assertEquals(127, term(tool("b-7", "Bash", status = "broke", exitCode = 127)).exitStatus)
        assertEquals(3, term(tool("b-8", "Bash", status = "finished", exitCode = 3)).exitStatus)
        assertEquals("", term(tool("b-9", "Bash")).invocation)
    }

    @Test fun terminalKeepsLast400Lines() {
        val out = (1..450).joinToString("\n") { "line $it" } + "\n  \n"
        val t = term(tool("b-10", "Bash", output = out))
        assertEquals(400, t.textRows.size)
        assertEquals("line 51", t.textRows.first())
        assertEquals("line 450", t.textRows.last())
    }

    // diff rows

    @Test fun diffRow() {
        val d = PatchRecord(
            "$CWD/lib/b.kt", 2, 1,
            listOf(ChunkRecord(1, 2, 1, 3, listOf(" keep", "-old", "+new", "", "plain")), ChunkRecord(9, 1, 10, 1, listOf("+more"))),
        )
        val row = one(tool("d-1", "Edit", diff = d, path = "/elsewhere")) as Post.Patch
        assertEquals("lib/b.kt", row.document)
        assertEquals("$CWD/lib/b.kt", row.location)
        assertEquals(2, row.linesIn)
        assertEquals(1, row.linesOut)
        assertEquals("Edit", row.action)
        assertEquals(
            listOf(
                PatchLine(' ', "keep"), PatchLine('-', "old"), PatchLine('+', "new"), PatchLine(' ', ""), PatchLine(' ', "plain"),
                PatchLine('~', ""), PatchLine('+', "more"),
            ),
            row.textRows,
        )
    }

    @Test fun diffPathFallbacks() {
        val blank = PatchRecord(" ", 0, 0, listOf(ChunkRecord(1, 1, 1, 1, listOf("+a"))))
        val fromEvent = one(tool("d-2", "mcp__fs__write", diff = blank, path = "$CWD/c.txt")) as Post.Patch
        assertEquals("c.txt", fromEvent.document)
        assertEquals("$CWD/c.txt", fromEvent.location)
        assertEquals("write", fromEvent.action)
        val neither = one(tool("d-3", "Write", diff = blank, path = "")) as Post.Patch
        assertEquals("", neither.document)
        assertNull(neither.location)
    }

    @Test fun diffOver120Lines() {
        val hunkA = ChunkRecord(1, 0, 1, 100, (1..100).map { "+a$it" })
        val hunkB = ChunkRecord(200, 0, 200, 30, (1..30).map { "+b$it" })
        val row = one(tool("d-4", "Write", diff = PatchRecord("$CWD/big", 130, 0, listOf(hunkA, hunkB)))) as Post.Patch
        // 100 + 1 gap + 30 = 131 lines: 120 kept, 11 left out
        assertEquals(121, row.textRows.size)
        assertEquals(PatchLine('+', "b19"), row.textRows[119])
        assertEquals(PatchLine('…', "11"), row.textRows[120])
        val exact = one(tool("d-5", "Write", diff = PatchRecord("$CWD/big", 120, 0, listOf(ChunkRecord(1, 0, 1, 120, (1..120).map { "+$it" }))))) as Post.Patch
        assertEquals(120, exact.textRows.size)
    }
}

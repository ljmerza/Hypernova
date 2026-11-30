package com.prudnikweb.hypernova.data

import com.prudnikweb.hypernova.data.ItemsFixtures.assistant
import com.prudnikweb.hypernova.data.ItemsFixtures.build
import com.prudnikweb.hypernova.data.ItemsFixtures.notice
import com.prudnikweb.hypernova.data.ItemsFixtures.one
import com.prudnikweb.hypernova.data.ItemsFixtures.thinking
import com.prudnikweb.hypernova.data.ItemsFixtures.tool
import com.prudnikweb.hypernova.data.ItemsFixtures.user
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ItemsMessageRowsTest {
    @Test fun userRow() {
        val files = listOf(Enclosure("/a.png", "a.png", "image/png", 3))
        val cmd = ShortcutCall("model", "opus", "builtin")
        val row = one(PostRecord.Mine("u1", 5, "hello", documents = files, slashCall = cmd, sendRef = "c"))
        assertEquals(Post.Mine("u1", "hello", documents = files, invocation = cmd), row)
    }

    @Test fun assistantRow() {
        assertEquals(Post.Reply("a1", "see http://localhost:3000", false, listOf(3000)), one(assistant("a1", "see http://localhost:3000")))
        assertEquals(Post.Reply("a2", "", true, emptyList()), one(assistant("a2", "", streaming = true)))
        assertEquals(Post.Reply("a3", "  ", true, emptyList()), one(assistant("a3", "  ", streaming = true)))
        assertEquals(emptyList(), build(listOf(assistant("a4", " \n ", streaming = false))))
    }

    @Test fun resultRow() {
        val row = one(PostRecord.RoundEnd("r1", 0, false, 1200, 0.5, 3, "boom"))
        assertEquals(Post.RoundEnd("r1", false, 1200, 0.5, 3, "boom"), row)
        assertEquals(Post.RoundEnd("r2", true, null, null, null, null), one(PostRecord.RoundEnd("r2", 0, true, null, null, null, null)))
    }

    @Test fun noticeRowAndTones() {
        assertEquals(Post.Alert("n1", "t", Mood.Alert, null, "b"), one(notice("n1", "t", "alert", blocker = "b")))
        assertEquals(Post.Alert("n2", "t", Mood.Broke), one(notice("n2", "t", "broke")))
        assertEquals(Post.Alert("n3", "t", Mood.Plain), one(notice("n3", "t", "plain")))
        assertEquals(Post.Alert("n4", "t", Mood.Plain), one(notice("n4", "t", "loud")))
    }

    @Test fun unknownRow() {
        assertEquals(Post.Alert("x1", "odd", Mood.Plain), one(PostRecord.Unrecognised("x1", 0, "k", "odd")))
        assertEquals(emptyList(), build(listOf(PostRecord.Unrecognised("x2", 0, "k", null), PostRecord.Unrecognised("x3", 0, "k", "  "))))
    }
}

class ItemsThinkingTest {
    private fun itemsThinkingRows(events: List<PostRecord>, active: Boolean = true) =
        build(events, active = active).filterIsInstance<Post.Musing>()

    @Test fun ongoingOnlyWhenLastAndActive() {
        assertEquals(Post.Musing("t", 10, stillGoing = true), itemsThinkingRows(listOf(thinking("t"))).single())
        assertEquals(false, itemsThinkingRows(listOf(thinking("t")), active = false).single().stillGoing)
        assertEquals(false, itemsThinkingRows(listOf(thinking("t"), assistant("a"))).single().stillGoing)
    }

    @Test fun tookMsRange() {
        fun took(gap: Long) = itemsThinkingRows(listOf(user("u", ts = 100), thinking("t", ts = 100 + gap))).single().spentMs
        assertEquals(1_000L, took(1_000))
        assertEquals(1_800_000L, took(1_800_000))
        assertNull(took(999))
        assertNull(took(1_800_001))
        assertEquals(5_000L, took(5_000))
    }

    @Test fun tookMsNeedsUserJustBefore() {
        val rows = itemsThinkingRows(listOf(user("u", ts = 0), assistant("a", ts = 1), thinking("t", ts = 5_000)))
        assertNull(rows.single().spentMs)
        assertNull(itemsThinkingRows(listOf(thinking("t", ts = 5_000))).single().spentMs)
    }
}

class ItemsTerminalTest {
    private fun itemsTerm(e: PostRecord.Call, active: Boolean = true, now: Long = ItemsFixtures.NOW) = one(e, active = active, now = now) as Post.Shell

    @Test fun commandSources() {
        assertEquals("ls -la", itemsTerm(tool("b", "Bash", summary = "Bash: other", input = mapOf("command" to "ls -la"))).invocation)
        assertEquals("pwd", itemsTerm(tool("b", "Bash", summary = "Bash: pwd")).invocation)
        assertEquals("pwd", itemsTerm(tool("b", "Bash", summary = "pwd")).invocation)
        assertEquals("", itemsTerm(tool("b", "Bash")).invocation)
    }

    @Test fun outputLines() {
        assertEquals(listOf("a", "b"), itemsTerm(tool("b", "Bash", output = "a\nb\n\n  ")).textRows)
        assertEquals(listOf("  a", "b"), itemsTerm(tool("b", "Bash", output = "  a\r\nb")).textRows)
        assertEquals(listOf(""), itemsTerm(tool("b", "Bash", output = "")).textRows)
        assertEquals(listOf(""), itemsTerm(tool("b", "Bash", output = " \n \t")).textRows)
        assertEquals(emptyList(), itemsTerm(tool("b", "Bash", output = null)).textRows)
        val long = (1..401).joinToString("\n") { "l$it" }
        val lines = itemsTerm(tool("b", "Bash", output = long)).textRows
        assertEquals(400, lines.size)
        assertEquals("l2", lines.first())
        assertEquals("l401", lines.last())
    }

    @Test fun runningStoppedFinished() {
        val running = itemsTerm(tool("b", "Bash", status = "in_flight", exitCode = 3, ts = ItemsFixtures.NOW - 700))
        assertEquals(true, running.inFlight)
        assertEquals(false, running.halted)
        assertNull(running.exitStatus)
        assertEquals(700L, running.tookMs)
        assertEquals(ItemsFixtures.NOW - 700, running.launchTime)

        val stopped = itemsTerm(tool("b", "Bash", status = "in_flight", exitCode = 3, ts = ItemsFixtures.NOW - 700), active = false)
        assertEquals(false, stopped.inFlight)
        assertEquals(true, stopped.halted)
        assertNull(stopped.exitStatus)
        assertEquals(0L, stopped.tookMs)
        assertNull(stopped.launchTime)

        val done = itemsTerm(tool("b", "Bash", status = "finished"))
        assertEquals(false, done.inFlight)
        assertEquals(false, done.halted)
        assertEquals(0, done.exitStatus)
        assertNull(done.launchTime)
        assertEquals(1, itemsTerm(tool("b", "Bash", status = "broke")).exitStatus)
        assertEquals(0, itemsTerm(tool("b", "Bash", status = "weird")).exitStatus)
        assertEquals(7, itemsTerm(tool("b", "Bash", status = "broke", exitCode = 7)).exitStatus)
        assertEquals(2, itemsTerm(tool("b", "Bash", status = "finished", exitCode = 2)).exitStatus)
    }

    @Test fun elapsed() {
        assertEquals(42L, itemsTerm(tool("b", "Bash", status = "in_flight", durationMs = 42, ts = 0)).tookMs)
        assertEquals(42L, itemsTerm(tool("b", "Bash", status = "finished", durationMs = 42)).tookMs)
        assertEquals(0L, itemsTerm(tool("b", "Bash", status = "in_flight", ts = ItemsFixtures.NOW + 500)).tookMs)
        assertEquals(0L, itemsTerm(tool("b", "Bash", status = "finished", ts = 5)).tookMs)
    }

    @Test fun portsFromOutputAndAlwaysTerminal() {
        val diff = PatchRecord("/a", 1, 0, listOf(ChunkRecord(1, 0, 1, 1, listOf("+x"))))
        val row = itemsTerm(tool("b", "Bash", output = "ready on localhost:8080", diff = diff, path = "/a"))
        assertEquals(listOf(8080), row.servesOn)
    }
}

class ItemsDiffTest {
    private fun itemsHunk(vararg lines: String) = ChunkRecord(1, 1, 1, 1, lines.toList())

    @Test fun linesAndSeparators() {
        val diff = PatchRecord("/p/app/a.kt", 2, 1, listOf(itemsHunk("+add", "-del", " same", "", "plain"), itemsHunk("+z")))
        val row = one(tool("e", "Edit", diff = diff), cwd = "/p/app") as Post.Patch
        assertEquals(
            listOf(
                PatchLine('+', "add"), PatchLine('-', "del"), PatchLine(' ', "same"), PatchLine(' ', ""), PatchLine(' ', "plain"),
                PatchLine('~', ""), PatchLine('+', "z"),
            ),
            row.textRows,
        )
        assertEquals("a.kt", row.document)
        assertEquals("/p/app/a.kt", row.location)
        assertEquals(2, row.linesIn)
        assertEquals(1, row.linesOut)
        assertEquals("Edit", row.action)
    }

    @Test fun truncatedAfter120() {
        val diff = PatchRecord("/a", 0, 0, listOf(itemsHunk(*Array(100) { "+a$it" }), itemsHunk(*Array(54) { "-b$it" })))
        val row = one(tool("e", "Edit", diff = diff)) as Post.Patch
        assertEquals(121, row.textRows.size)
        assertEquals(PatchLine('~', ""), row.textRows[100])
        assertEquals(PatchLine('-', "b18"), row.textRows[119])
        assertEquals(PatchLine('…', "35"), row.textRows[120])
    }

    @Test fun exactly120NotTruncated() {
        val diff = PatchRecord("/a", 0, 0, listOf(itemsHunk(*Array(120) { "+a$it" })))
        assertEquals(120, (one(tool("e", "Edit", diff = diff)) as Post.Patch).textRows.size)
    }

    @Test fun pathFallback() {
        val diff = PatchRecord(" ", 0, 0, emptyList())
        val row = one(tool("e", "mcp__fs__write", diff = diff, path = "/Users/ada/x.txt")) as Post.Patch
        assertEquals("/Users/ada/x.txt", row.location)
        assertEquals("~/x.txt", row.document)
        assertEquals("write", row.action)
        val none = one(tool("e", "Write", diff = diff)) as Post.Patch
        assertEquals("", none.document)
        assertNull(none.location)
    }

    @Test fun failedEditIsToolRow() {
        val diff = PatchRecord("/a", 1, 0, listOf(itemsHunk("+x")))
        val row = one(tool("e", "Edit", diff = diff, status = "broke", output = "nope", path = "/a"))
        assertTrue(row is Post.Call)
        assertEquals(true, row.broke)
    }
}

class ItemsToolRowTest {
    private fun itemsRow(e: PostRecord.Call, cwd: String? = null, active: Boolean = true) = one(e, cwd = cwd, active = active) as Post.Call

    @Test fun verbAndFields() {
        val row = itemsRow(tool("t", "mcp__home-assistant__ha_get_state", summary = "light.kitchen", output = "on localhost:8123"))
        assertEquals(Post.Call("t", "ha_get_state", "light.kitchen", null, false, false, null, listOf(8123), "home-assistant"), row)
        assertEquals("Read", itemsRow(tool("t", "Read")).action)
    }

    @Test fun runningAndFailed() {
        assertEquals(true, itemsRow(tool("t", status = "in_flight")).inFlight)
        assertEquals(false, itemsRow(tool("t", status = "in_flight"), active = false).inFlight)
        assertEquals(false, itemsRow(tool("t", status = "finished")).inFlight)
        assertEquals(true, itemsRow(tool("t", status = "broke")).broke)
        assertEquals(false, itemsRow(tool("t", status = "in_flight")).broke)
    }

    @Test fun targetPathFirst() {
        val row = itemsRow(tool("t", "Read", summary = "Read: x", input = mapOf("file_path" to "/q"), path = "/p/app/src/a.kt"), cwd = "/p/app")
        assertEquals("src/a.kt", row.aim)
        assertEquals("/p/app/src/a.kt", row.location)
    }

    @Test fun targetMcp() {
        assertEquals("light.kitchen", itemsRow(tool("t", "mcp__ha__get", summary = "  light.kitchen ")).aim)
        assertEquals("", itemsRow(tool("t", "mcp__ha__get", summary = "ha")).aim)
        assertEquals("", itemsRow(tool("t", "mcp__home-assistant__ha_get_state", summary = "home-assistant · ha_get_state")).aim)
        assertEquals("", itemsRow(tool("t", "mcp__ha__get", summary = null, input = mapOf("query" to "q"))).aim)
    }

    @Test fun targetSummary() {
        assertEquals("*.kt", itemsRow(tool("t", "Glob", summary = "Glob: *.kt")).aim)
        assertEquals("x", itemsRow(tool("t", "plugin__Thing", summary = "Thing: x")).aim)
        assertEquals("y", itemsRow(tool("t", "plugin__Thing", summary = "plugin__Thing: Thing: y")).aim)
        assertEquals("plain", itemsRow(tool("t", "Glob", summary = "plain", input = mapOf("pattern" to "p"))).aim)
    }

    @Test fun targetInputOrder() {
        val all = mapOf("file_path" to "f", "pattern" to "p", "url" to "u", "query" to "q", "description" to "d")
        assertEquals("f", itemsRow(tool("t", "X", summary = " ", input = all)).aim)
        assertEquals("p", itemsRow(tool("t", "X", input = all - "file_path")).aim)
        assertEquals("u", itemsRow(tool("t", "X", input = all - "file_path" - "pattern")).aim)
        assertEquals("q", itemsRow(tool("t", "X", input = mapOf("query" to "q", "description" to "d"))).aim)
        assertEquals("d", itemsRow(tool("t", "X", input = mapOf("description" to "d"))).aim)
        assertEquals("", itemsRow(tool("t", "X")).aim)
    }

    @Test fun error() {
        val out = "…\n\n  first\n\nsecond\n   \nthird\nfourth\n"
        assertEquals("first\nsecond\nthird", itemsRow(tool("t", status = "broke", output = out)).trouble)
        assertEquals("", itemsRow(tool("t", status = "broke", output = " \n ")).trouble)
        assertNull(itemsRow(tool("t", status = "broke", output = null)).trouble)
        assertNull(itemsRow(tool("t", status = "finished", output = "boom")).trouble)
        assertEquals("a", itemsRow(tool("t", status = "broke", output = "a")).trouble)
    }
}

class ItemsCommandOutputTest {
    @Test fun foldedUnderUserInOrder() {
        val rows = build(
            listOf(
                user("u1", text = "/model"),
                notice("n1", "first", "plain", command = "u1"),
                assistant("a1"),
                notice("n2", "second", "broke", command = "u1"),
            ),
        )
        assertEquals(listOf("u1", "a1"), ItemsFixtures.keys(rows))
        assertEquals(
            listOf(ShortcutPrintout("n1", "first", Mood.Plain), ShortcutPrintout("n2", "second", Mood.Broke)),
            (rows[0] as Post.Mine).printout,
        )
    }

    @Test fun keptWhenUserMissing() {
        val rows = build(listOf(notice("n1", "orphan", "alert", command = "gone"), user("u2")))
        assertEquals(Post.Alert("n1", "orphan", Mood.Alert, invocation = "gone"), rows[0])
        assertEquals(emptyList(), (rows[1] as Post.Mine).printout)
    }

    @Test fun noFoldingWithoutCommands() {
        val rows = build(listOf(user("u1"), notice("n1")))
        assertEquals(listOf("u1", "n1"), ItemsFixtures.keys(rows))
        assertEquals(emptyList(), (rows[0] as Post.Mine).printout)
    }
}

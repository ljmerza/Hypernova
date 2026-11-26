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
        val files = listOf(Attachment("/a.png", "a.png", "image/png", 3))
        val cmd = CommandRun("model", "opus", "builtin")
        val row = one(WEvent.User("u1", 5, "hello", files = files, command = cmd, clientId = "c"))
        assertEquals(Item.User("u1", "hello", files = files, command = cmd), row)
    }

    @Test fun assistantRow() {
        assertEquals(Item.Assistant("a1", "see http://localhost:3000", false, listOf(3000)), one(assistant("a1", "see http://localhost:3000")))
        assertEquals(Item.Assistant("a2", "", true, emptyList()), one(assistant("a2", "", streaming = true)))
        assertEquals(Item.Assistant("a3", "  ", true, emptyList()), one(assistant("a3", "  ", streaming = true)))
        assertEquals(emptyList(), build(listOf(assistant("a4", " \n ", streaming = false))))
    }

    @Test fun resultRow() {
        val row = one(WEvent.Result("r1", 0, false, 1200, 0.5, 3, "boom"))
        assertEquals(Item.Result("r1", false, 1200, 0.5, 3, "boom"), row)
        assertEquals(Item.Result("r2", true, null, null, null, null), one(WEvent.Result("r2", 0, true, null, null, null, null)))
    }

    @Test fun noticeRowAndTones() {
        assertEquals(Item.Notice("n1", "t", Tone.Warn, null, "b"), one(notice("n1", "t", "alert", blocker = "b")))
        assertEquals(Item.Notice("n2", "t", Tone.Error), one(notice("n2", "t", "broke")))
        assertEquals(Item.Notice("n3", "t", Tone.Info), one(notice("n3", "t", "plain")))
        assertEquals(Item.Notice("n4", "t", Tone.Info), one(notice("n4", "t", "loud")))
    }

    @Test fun unknownRow() {
        assertEquals(Item.Notice("x1", "odd", Tone.Info), one(WEvent.Unknown("x1", 0, "k", "odd")))
        assertEquals(emptyList(), build(listOf(WEvent.Unknown("x2", 0, "k", null), WEvent.Unknown("x3", 0, "k", "  "))))
    }
}

class ItemsThinkingTest {
    private fun itemsThinkingRows(events: List<WEvent>, active: Boolean = true) =
        build(events, active = active).filterIsInstance<Item.Thinking>()

    @Test fun ongoingOnlyWhenLastAndActive() {
        assertEquals(Item.Thinking("t", 10, ongoing = true), itemsThinkingRows(listOf(thinking("t"))).single())
        assertEquals(false, itemsThinkingRows(listOf(thinking("t")), active = false).single().ongoing)
        assertEquals(false, itemsThinkingRows(listOf(thinking("t"), assistant("a"))).single().ongoing)
    }

    @Test fun tookMsRange() {
        fun took(gap: Long) = itemsThinkingRows(listOf(user("u", ts = 100), thinking("t", ts = 100 + gap))).single().tookMs
        assertEquals(1_000L, took(1_000))
        assertEquals(1_800_000L, took(1_800_000))
        assertNull(took(999))
        assertNull(took(1_800_001))
        assertEquals(5_000L, took(5_000))
    }

    @Test fun tookMsNeedsUserJustBefore() {
        val rows = itemsThinkingRows(listOf(user("u", ts = 0), assistant("a", ts = 1), thinking("t", ts = 5_000)))
        assertNull(rows.single().tookMs)
        assertNull(itemsThinkingRows(listOf(thinking("t", ts = 5_000))).single().tookMs)
    }
}

class ItemsTerminalTest {
    private fun itemsTerm(e: WEvent.Tool, active: Boolean = true, now: Long = ItemsFixtures.NOW) = one(e, active = active, now = now) as Item.Terminal

    @Test fun commandSources() {
        assertEquals("ls -la", itemsTerm(tool("b", "Bash", summary = "Bash: other", input = mapOf("command" to "ls -la"))).command)
        assertEquals("pwd", itemsTerm(tool("b", "Bash", summary = "Bash: pwd")).command)
        assertEquals("pwd", itemsTerm(tool("b", "Bash", summary = "pwd")).command)
        assertEquals("", itemsTerm(tool("b", "Bash")).command)
    }

    @Test fun outputLines() {
        assertEquals(listOf("a", "b"), itemsTerm(tool("b", "Bash", output = "a\nb\n\n  ")).lines)
        assertEquals(listOf("  a", "b"), itemsTerm(tool("b", "Bash", output = "  a\r\nb")).lines)
        assertEquals(listOf(""), itemsTerm(tool("b", "Bash", output = "")).lines)
        assertEquals(listOf(""), itemsTerm(tool("b", "Bash", output = " \n \t")).lines)
        assertEquals(emptyList(), itemsTerm(tool("b", "Bash", output = null)).lines)
        val long = (1..401).joinToString("\n") { "l$it" }
        val lines = itemsTerm(tool("b", "Bash", output = long)).lines
        assertEquals(400, lines.size)
        assertEquals("l2", lines.first())
        assertEquals("l401", lines.last())
    }

    @Test fun runningStoppedFinished() {
        val running = itemsTerm(tool("b", "Bash", status = "in_flight", exitCode = 3, ts = ItemsFixtures.NOW - 700))
        assertEquals(true, running.running)
        assertEquals(false, running.stopped)
        assertNull(running.exitCode)
        assertEquals(700L, running.elapsedMs)
        assertEquals(ItemsFixtures.NOW - 700, running.startedAt)

        val stopped = itemsTerm(tool("b", "Bash", status = "in_flight", exitCode = 3, ts = ItemsFixtures.NOW - 700), active = false)
        assertEquals(false, stopped.running)
        assertEquals(true, stopped.stopped)
        assertNull(stopped.exitCode)
        assertEquals(0L, stopped.elapsedMs)
        assertNull(stopped.startedAt)

        val done = itemsTerm(tool("b", "Bash", status = "finished"))
        assertEquals(false, done.running)
        assertEquals(false, done.stopped)
        assertEquals(0, done.exitCode)
        assertNull(done.startedAt)
        assertEquals(1, itemsTerm(tool("b", "Bash", status = "broke")).exitCode)
        assertEquals(0, itemsTerm(tool("b", "Bash", status = "weird")).exitCode)
        assertEquals(7, itemsTerm(tool("b", "Bash", status = "broke", exitCode = 7)).exitCode)
        assertEquals(2, itemsTerm(tool("b", "Bash", status = "finished", exitCode = 2)).exitCode)
    }

    @Test fun elapsed() {
        assertEquals(42L, itemsTerm(tool("b", "Bash", status = "in_flight", durationMs = 42, ts = 0)).elapsedMs)
        assertEquals(42L, itemsTerm(tool("b", "Bash", status = "finished", durationMs = 42)).elapsedMs)
        assertEquals(0L, itemsTerm(tool("b", "Bash", status = "in_flight", ts = ItemsFixtures.NOW + 500)).elapsedMs)
        assertEquals(0L, itemsTerm(tool("b", "Bash", status = "finished", ts = 5)).elapsedMs)
    }

    @Test fun portsFromOutputAndAlwaysTerminal() {
        val diff = WDiff("/a", 1, 0, listOf(WHunk(1, 0, 1, 1, listOf("+x"))))
        val row = itemsTerm(tool("b", "Bash", output = "ready on localhost:8080", diff = diff, path = "/a"))
        assertEquals(listOf(8080), row.ports)
    }
}

class ItemsDiffTest {
    private fun itemsHunk(vararg lines: String) = WHunk(1, 1, 1, 1, lines.toList())

    @Test fun linesAndSeparators() {
        val diff = WDiff("/p/app/a.kt", 2, 1, listOf(itemsHunk("+add", "-del", " same", "", "plain"), itemsHunk("+z")))
        val row = one(tool("e", "Edit", diff = diff), cwd = "/p/app") as Item.Diff
        assertEquals(
            listOf(
                DiffLine('+', "add"), DiffLine('-', "del"), DiffLine(' ', "same"), DiffLine(' ', ""), DiffLine(' ', "plain"),
                DiffLine('~', ""), DiffLine('+', "z"),
            ),
            row.lines,
        )
        assertEquals("a.kt", row.file)
        assertEquals("/p/app/a.kt", row.path)
        assertEquals(2, row.added)
        assertEquals(1, row.removed)
        assertEquals("Edit", row.verb)
    }

    @Test fun truncatedAfter120() {
        val diff = WDiff("/a", 0, 0, listOf(itemsHunk(*Array(100) { "+a$it" }), itemsHunk(*Array(54) { "-b$it" })))
        val row = one(tool("e", "Edit", diff = diff)) as Item.Diff
        assertEquals(121, row.lines.size)
        assertEquals(DiffLine('~', ""), row.lines[100])
        assertEquals(DiffLine('-', "b18"), row.lines[119])
        assertEquals(DiffLine('…', "35"), row.lines[120])
    }

    @Test fun exactly120NotTruncated() {
        val diff = WDiff("/a", 0, 0, listOf(itemsHunk(*Array(120) { "+a$it" })))
        assertEquals(120, (one(tool("e", "Edit", diff = diff)) as Item.Diff).lines.size)
    }

    @Test fun pathFallback() {
        val diff = WDiff(" ", 0, 0, emptyList())
        val row = one(tool("e", "mcp__fs__write", diff = diff, path = "/Users/ada/x.txt")) as Item.Diff
        assertEquals("/Users/ada/x.txt", row.path)
        assertEquals("~/x.txt", row.file)
        assertEquals("write", row.verb)
        val none = one(tool("e", "Write", diff = diff)) as Item.Diff
        assertEquals("", none.file)
        assertNull(none.path)
    }

    @Test fun failedEditIsToolRow() {
        val diff = WDiff("/a", 1, 0, listOf(itemsHunk("+x")))
        val row = one(tool("e", "Edit", diff = diff, status = "broke", output = "nope", path = "/a"))
        assertTrue(row is Item.Tool)
        assertEquals(true, row.failed)
    }
}

class ItemsToolRowTest {
    private fun itemsRow(e: WEvent.Tool, cwd: String? = null, active: Boolean = true) = one(e, cwd = cwd, active = active) as Item.Tool

    @Test fun verbAndFields() {
        val row = itemsRow(tool("t", "mcp__home-assistant__ha_get_state", summary = "light.kitchen", output = "on localhost:8123"))
        assertEquals(Item.Tool("t", "ha_get_state", "light.kitchen", null, false, false, null, listOf(8123), "home-assistant"), row)
        assertEquals("Read", itemsRow(tool("t", "Read")).verb)
    }

    @Test fun runningAndFailed() {
        assertEquals(true, itemsRow(tool("t", status = "in_flight")).running)
        assertEquals(false, itemsRow(tool("t", status = "in_flight"), active = false).running)
        assertEquals(false, itemsRow(tool("t", status = "finished")).running)
        assertEquals(true, itemsRow(tool("t", status = "broke")).failed)
        assertEquals(false, itemsRow(tool("t", status = "in_flight")).failed)
    }

    @Test fun targetPathFirst() {
        val row = itemsRow(tool("t", "Read", summary = "Read: x", input = mapOf("file_path" to "/q"), path = "/p/app/src/a.kt"), cwd = "/p/app")
        assertEquals("src/a.kt", row.target)
        assertEquals("/p/app/src/a.kt", row.path)
    }

    @Test fun targetMcp() {
        assertEquals("light.kitchen", itemsRow(tool("t", "mcp__ha__get", summary = "  light.kitchen ")).target)
        assertEquals("", itemsRow(tool("t", "mcp__ha__get", summary = "ha")).target)
        assertEquals("", itemsRow(tool("t", "mcp__home-assistant__ha_get_state", summary = "home-assistant · ha_get_state")).target)
        assertEquals("", itemsRow(tool("t", "mcp__ha__get", summary = null, input = mapOf("query" to "q"))).target)
    }

    @Test fun targetSummary() {
        assertEquals("*.kt", itemsRow(tool("t", "Glob", summary = "Glob: *.kt")).target)
        assertEquals("x", itemsRow(tool("t", "plugin__Thing", summary = "Thing: x")).target)
        assertEquals("y", itemsRow(tool("t", "plugin__Thing", summary = "plugin__Thing: Thing: y")).target)
        assertEquals("plain", itemsRow(tool("t", "Glob", summary = "plain", input = mapOf("pattern" to "p"))).target)
    }

    @Test fun targetInputOrder() {
        val all = mapOf("file_path" to "f", "pattern" to "p", "url" to "u", "query" to "q", "description" to "d")
        assertEquals("f", itemsRow(tool("t", "X", summary = " ", input = all)).target)
        assertEquals("p", itemsRow(tool("t", "X", input = all - "file_path")).target)
        assertEquals("u", itemsRow(tool("t", "X", input = all - "file_path" - "pattern")).target)
        assertEquals("q", itemsRow(tool("t", "X", input = mapOf("query" to "q", "description" to "d"))).target)
        assertEquals("d", itemsRow(tool("t", "X", input = mapOf("description" to "d"))).target)
        assertEquals("", itemsRow(tool("t", "X")).target)
    }

    @Test fun error() {
        val out = "…\n\n  first\n\nsecond\n   \nthird\nfourth\n"
        assertEquals("first\nsecond\nthird", itemsRow(tool("t", status = "broke", output = out)).error)
        assertEquals("", itemsRow(tool("t", status = "broke", output = " \n ")).error)
        assertNull(itemsRow(tool("t", status = "broke", output = null)).error)
        assertNull(itemsRow(tool("t", status = "finished", output = "boom")).error)
        assertEquals("a", itemsRow(tool("t", status = "broke", output = "a")).error)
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
            listOf(CommandOutput("n1", "first", Tone.Info), CommandOutput("n2", "second", Tone.Error)),
            (rows[0] as Item.User).output,
        )
    }

    @Test fun keptWhenUserMissing() {
        val rows = build(listOf(notice("n1", "orphan", "alert", command = "gone"), user("u2")))
        assertEquals(Item.Notice("n1", "orphan", Tone.Warn, command = "gone"), rows[0])
        assertEquals(emptyList(), (rows[1] as Item.User).output)
    }

    @Test fun noFoldingWithoutCommands() {
        val rows = build(listOf(user("u1"), notice("n1")))
        assertEquals(listOf("u1", "n1"), ItemsFixtures.keys(rows))
        assertEquals(emptyList(), (rows[0] as Item.User).output)
    }
}

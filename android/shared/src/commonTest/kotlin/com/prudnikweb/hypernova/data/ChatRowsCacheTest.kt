package com.prudnikweb.hypernova.data

import com.prudnikweb.hypernova.data.ChatRowsFixtures.approvalEvent
import com.prudnikweb.hypernova.data.ChatRowsFixtures.assistant
import com.prudnikweb.hypernova.data.ChatRowsFixtures.notice
import com.prudnikweb.hypernova.data.ChatRowsFixtures.rows
import com.prudnikweb.hypernova.data.ChatRowsFixtures.thinking
import com.prudnikweb.hypernova.data.ChatRowsFixtures.tool
import com.prudnikweb.hypernova.data.ChatRowsFixtures.user
import org.junit.Assert.*
import org.junit.Test

class ChatRowsCacheTest {

    @Test fun sameEventSameRow() {
        val cache = Items.Cache()
        val events = listOf(user("u-1"), assistant("a-1", "hello"), tool("x-1", "Read", path = "/srv/garden/q"), WEvent.Result("r-1", 9, true, 1, 0.1, 1, null))
        val first = rows(events, cache = cache)
        val second = rows(events, cache = cache, now = 200_000)
        for (i in first.indices) assertSame(first[i], second[i])
    }

    @Test fun equalCopyNewRow() {
        val cache = Items.Cache()
        val a = assistant("a-2", "hello")
        val first = rows(listOf(a), cache = cache)
        val second = rows(listOf(a.copy()), cache = cache)
        assertEquals(first[0], second[0])
        assertNotSame(first[0], second[0])
    }

    @Test fun withoutCacheAlwaysNew() {
        val a = assistant("a-3", "hello")
        assertNotSame(rows(listOf(a))[0], rows(listOf(a))[0])
    }

    @Test fun nothingRememberedAsNothing() {
        val cache = Items.Cache()
        val blank = assistant("a-4", " ")
        assertEquals(emptyList<Item>(), rows(listOf(blank), cache = cache))
        assertEquals(emptyList<Item>(), rows(listOf(blank), cache = cache))
    }

    @Test fun resetOnCwdOrActiveChange() {
        val cache = Items.Cache()
        val events = listOf(tool("x-2", "Read", path = "/srv/garden/w"))
        val first = rows(events, cache = cache, cwd = "/srv/garden")
        val cwdChanged = rows(events, cache = cache, cwd = "/srv")
        assertNotSame(first[0], cwdChanged[0])
        assertEquals("garden/w", (cwdChanged[0] as Item.Tool).target)
        val again = rows(events, cache = cache, cwd = "/srv")
        assertSame(cwdChanged[0], again[0])
        val inactive = rows(events, cache = cache, cwd = "/srv", active = false)
        assertNotSame(again[0], inactive[0])
    }

    @Test fun newCacheCountsAsNullCwdActive() {
        val cache = Items.Cache()
        val events = listOf(assistant("a-5", "x"))
        val first = rows(events, cache = cache, cwd = null)
        assertSame(first[0], rows(events, cache = cache, cwd = null)[0])
    }

    @Test fun runningToolRowUpdatesWhenActiveFlips() {
        val cache = Items.Cache()
        val events = listOf(tool("x-3", "Read", status = "in_flight"))
        assertTrue((rows(events, cache = cache)[0] as Item.Tool).running)
        assertFalse((rows(events, cache = cache, active = false)[0] as Item.Tool).running)
    }

    @Test fun runningBashNeverReused() {
        val cache = Items.Cache()
        val running = tool("b-1", "Bash", status = "in_flight", ts = 1_000)
        val first = rows(listOf(running), cache = cache, now = 2_000)[0] as Item.Terminal
        val second = rows(listOf(running), cache = cache, now = 5_000)[0] as Item.Terminal
        assertNotSame(first, second)
        assertEquals(1_000L, first.elapsedMs)
        assertEquals(4_000L, second.elapsedMs)
        val timed = tool("b-2", "Bash", status = "in_flight", durationMs = 10, ts = 1_000)
        assertSame(rows(listOf(timed), cache = cache)[0], rows(listOf(timed), cache = cache)[0])
        val done = tool("b-3", "Bash", status = "finished")
        assertSame(rows(listOf(done), cache = cache)[0], rows(listOf(done), cache = cache)[0])
        val stopped = tool("b-4", "Bash", status = "in_flight")
        assertSame(rows(listOf(stopped), cache = cache, active = false)[0], rows(listOf(stopped), cache = cache, active = false)[0])
    }

    @Test fun approvalRowsNeverReused() {
        val cache = Items.Cache()
        val e = approvalEvent("e-1", "ap-1", "Bash: ls", "grant")
        assertNotSame(rows(listOf(e), cache = cache)[0], rows(listOf(e), cache = cache)[0])
    }

    @Test fun helperCardsNeverReused() {
        val cache = Items.Cache()
        val ag = WAgent("ag-1", "s", "c-1", null, null, null, "l", "t", null, false, "in_flight", null, 1, null, 1, null, null, null)
        val board = AgentBoard(mapOf("ag-1" to ag), emptyMap())
        val e = tool("t-1", "Agent", toolUseId = "c-1")
        assertNotSame(rows(listOf(e), cache = cache, board = board)[0], rows(listOf(e), cache = cache, board = board)[0])
    }

    @Test fun thinkingExtrasOnReusedRow() {
        val cache = Items.Cache()
        val u = user("u-2", ts = 1_000)
        val t = thinking("t-2", 4_000)
        val first = rows(listOf(u, t), cache = cache)[1] as Item.Thinking
        assertEquals(Item.Thinking("t-2", 42, true, 3_000), first)
        val same = rows(listOf(u, t), cache = cache)[1]
        assertSame(first, same)
        val later = rows(listOf(u, t, assistant("a-6", "done")), cache = cache)[1] as Item.Thinking
        assertEquals(Item.Thinking("t-2", 42, false, 3_000), later)
        val noUser = rows(listOf(t), cache = cache)[0] as Item.Thinking
        assertEquals(Item.Thinking("t-2", 42, true, null), noUser)
    }

    @Test fun userOutputOnReusedRow() {
        val cache = Items.Cache()
        val u = user("u-3")
        val n1 = notice("n-1", "out one", command = "u-3")
        val n2 = notice("n-2", "out two", "alert", command = "u-3")
        val first = rows(listOf(u, n1), cache = cache)[0] as Item.User
        assertEquals(listOf(CommandOutput("n-1", "out one", Tone.Info)), first.output)
        assertSame(first, rows(listOf(u, n1), cache = cache)[0])
        val more = rows(listOf(u, n1, n2), cache = cache)
        assertEquals(1, more.size)
        assertEquals(listOf(CommandOutput("n-1", "out one", Tone.Info), CommandOutput("n-2", "out two", Tone.Warn)), (more[0] as Item.User).output)
        // the notice becomes a row again when its user event goes away
        assertEquals(listOf("n-1"), rows(listOf(n1), cache = cache).map { it.key })
    }

    @Test fun boundedAndStillRight() {
        val cache = Items.Cache()
        val many = (0 until 5_000).map { assistant("m-$it", "msg $it") }
        assertEquals(5_000, rows(many, cache = cache).size)
        val few = listOf(user("u-9"), assistant("m-1", "changed"), many[2])
        val r = rows(few, cache = cache)
        assertEquals(listOf(Item.User("u-9", "water the ferns"), Item.Assistant("m-1", "changed", false, emptyList()), Item.Assistant("m-2", "msg 2", false, emptyList())), r)
        val again = rows(few, cache = cache)
        for (i in r.indices) assertSame(r[i], again[i])
        val back = rows(many, cache = cache)
        assertEquals(Item.Assistant("m-1", "msg 1", false, emptyList()), back[1])
        assertSame(r[2], back[2])
    }

    @Test fun twentyThousandEventsQuickly() {
        val events = ArrayList<WEvent>()
        val approvals = HashMap<String, WApproval>()
        for (i in 0 until 20_000) {
            events.add(
                when (i % 8) {
                    0 -> user("u$i", ts = i.toLong())
                    1 -> thinking("t$i", i.toLong())
                    2 -> assistant("a$i", "reply $i at localhost:${3000 + i % 100}")
                    3 -> tool("b$i", "Bash", status = "in_flight", input = mapOf("command" to "c$i"), output = "x\ny", ts = i.toLong())
                    4 -> tool("r$i", "Read", path = "/srv/garden/f$i")
                    5 -> approvalEvent("e$i", "ap$i", "Bash: c$i")
                    6 -> notice("n$i", "out", command = "u${i - 6}")
                    else -> WEvent.Result("res$i", i.toLong(), true, 1, null, 1, null)
                }
            )
            if (i % 8 == 5) approvals["ap$i"] = ChatRowsFixtures.waiting("ap$i", input = mapOf("command" to "c${i - 2}"))
        }
        val cache = Items.Cache()
        rows(events, approvals, cache = cache) // warm up
        val start = kotlin.time.TimeSource.Monotonic.markNow()
        val cold = rows(events, approvals)
        val warm = rows(events, approvals, cache = cache)
        val took = start.elapsedNow().inWholeMilliseconds
        assertEquals(cold.size, warm.size)
        assertTrue("took $took ms", took < 1_000)
    }
}

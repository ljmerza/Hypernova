package com.prudnikweb.hypernova.data

import com.prudnikweb.hypernova.data.DataPairingFakes.InlineMain
import com.prudnikweb.hypernova.data.DataPairingFakes.MemLog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch

/** ConnLog.kt: results, the ring, the scrub, the text, the file and the log itself. */
class DataPairingConnLogTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private fun e(at: Long, text: String? = null) = ConnEntry(at, ConnKind.Probe, text = text)

    // ---- ConnResult ----

    @Test
    fun connResultOkAndFailedForEveryEntry() {
        val failed = setOf(
            ConnResult.Refused, ConnResult.Timeout, ConnResult.Unreachable, ConnResult.NoName, ConnResult.PinWrong,
            ConnResult.PinExpired, ConnResult.Tls, ConnResult.Http, ConnResult.Closed, ConnResult.Failed,
        )
        for (r in ConnResult.entries) {
            assertEquals(r.name, r == ConnResult.Ok, r.ok)
            assertEquals(r.name, r in failed, r.failed)
        }
        assertEquals(
            "Ok Refused Timeout Unreachable NoName PinWrong PinExpired Tls Http Closed Failed Skipped Info",
            ConnResult.entries.joinToString(" "),
        )
        assertEquals("Network Probe Route Link Socket Wait Mac", ConnKind.entries.joinToString(" "))
    }

    // ---- ConnRing ----

    @Test
    fun ringKeepsTheNewestCapacity() {
        val r = ConnRing(3)
        for (i in 1..5L) r.add(e(i))
        assertEquals(3, r.size)
        assertEquals(listOf(5L, 4L, 3L), r.newestFirst().map { it.at })
        assertEquals(listOf(4L, 5L), r.last(2).map { it.at })
        assertEquals(listOf(3L, 4L, 5L), r.last(10).map { it.at })
        assertEquals(emptyList<ConnEntry>(), r.last(0))
        r.clear()
        assertEquals(0, r.size)
        assertEquals(emptyList<ConnEntry>(), r.newestFirst())
    }

    @Test
    fun ringPrependsOnlyOlderEntriesInTheirOrder() {
        val r = ConnRing(10)
        r.add(e(100))
        r.add(e(200))
        r.prepend(listOf(e(50, "a"), e(150, "later than the first: dropped"), e(100, "same time: kept"), e(10, "b")))
        assertEquals(listOf(50L, 100L, 10L, 100L, 200L), r.last(10).map { it.at })
        assertEquals(listOf("a", "same time: kept", "b", null, null), r.last(10).map { it.text })
    }

    @Test
    fun ringPrependIntoEmptyTakesAllAndTrimsTheOldest() {
        val r = ConnRing(3)
        r.prepend(listOf(e(1), e(2), e(3), e(4)))
        assertEquals(listOf(2L, 3L, 4L), r.last(5).map { it.at })
        val s = ConnRing(3)
        s.add(e(10))
        s.add(e(11))
        s.prepend(listOf(e(1), e(2)))
        assertEquals("the oldest go beyond capacity", listOf(2L, 10L, 11L), s.last(5).map { it.at })
    }

    @Test
    fun ringCopiesAreCopies() {
        val r = ConnRing(5)
        r.add(e(1))
        val copy = r.newestFirst()
        r.add(e(2))
        assertEquals(1, copy.size)
    }

    @Test
    fun ringFromSeveralThreadsAtOnce() {
        val big = ConnRing(100_000)
        val small = ConnRing(50)
        val threads = 8
        val each = 2_000
        val start = CountDownLatch(1)
        val workers = (0 until threads).map { t ->
            Thread {
                start.await()
                for (i in 0 until each) {
                    val x = e(t * 1_000_000L + i + 1)
                    big.add(x)
                    small.add(x)
                    if (i % 100 == 0) { big.newestFirst(); small.last(10); small.prepend(listOf(e(0))) }
                }
            }.apply { start() }
        }
        start.countDown()
        workers.forEach { it.join() }
        assertEquals(threads * each + big.last(Int.MAX_VALUE).count { it.at == 0L }, big.size)
        assertEquals(50, small.size)
        // Each thread's own entries stay in its order.
        val seen = big.last(Int.MAX_VALUE).filter { it.at != 0L }.groupBy { it.at / 1_000_000L }
        for ((_, list) in seen) assertEquals(list.map { it.at }.sorted(), list.map { it.at })
    }

    // ---- ConnScrub ----

    @Test
    fun scrubExamples() {
        assertEquals("192.168.0.149:47323", ConnScrub.text("https://192.168.0.149:47323/api/health?secret=abc"))
        assertEquals("failed to reach 192.168.0.149:47323 now", ConnScrub.text("failed to reach https://192.168.0.149:47323/api/live?pass=xyz now"))
        assertEquals("pair", ConnScrub.text("hypernova://pair?v=1&u=https%3A%2F%2F192.168.0.149&c=SECRETCODE"))
        assertEquals("Authorization: Bearer …", ConnScrub.text("Authorization: Bearer hn_abcdefghijklmnop"))
        assertEquals("auth Basic …", ConnScrub.text("auth Basic aHlwZXJub3ZhOnNlY3JldA=="))
        assertEquals("token … sent", ConnScrub.text("token hn_0123456789abcdef sent"))
        assertEquals("pin b43b81…", ConnScrub.text("pin b43b81" + "0123456789abcdef".repeat(3) + "0123456789"))
        assertEquals("host:1", ConnScrub.text("https://user:pw@host:1/x"))
        assertNull(ConnScrub.text("   "))
        assertNull(ConnScrub.text(null))
    }

    @Test
    fun scrubEachStep() {
        assertEquals("BEARER …", ConnScrub.text("BEARER abc"))
        assertEquals("x …", ConnScrub.text("x hnx_abcd"))
        assertEquals("xhn_abcd", ConnScrub.text("xhn_abcd"))
        assertEquals("/pair now", ConnScrub.text("/pair?c=SECRET&n=Mac now"))
        assertEquals("a b c", ConnScrub.text(" a \n\t b\u2028c "))
        assertEquals("x".repeat(31), ConnScrub.text("x".repeat(31)))
        assertEquals("xxxxxx…", ConnScrub.text("x".repeat(32)))
        assertEquals(200, ConnScrub.text("word ".repeat(100))!!.length)
        assertEquals("10.0.0.5:47323 then [fd00::5]:1", ConnScrub.text("ws://10.0.0.5:47323/api/live then https://[fd00::5]:1#frag"))
    }

    @Test
    fun hostPortExamples() {
        assertEquals("192.168.0.149:47323", ConnScrub.hostPort("https://192.168.0.149:47323"))
        assertEquals("[fd00::5]:47323", ConnScrub.hostPort("https://[fd00::5]:47323"))
        assertEquals("mac.example.com:443", ConnScrub.hostPort("https://mac.example.com/x?y=1"))
        assertEquals("mac.local:80", ConnScrub.hostPort("http://mac.local"))
        assertNull(ConnScrub.hostPort(null))
        assertNull(ConnScrub.hostPort("not a url"))
    }

    @Test
    fun scrubEntryTouchesTargetAndText() {
        val raw = ConnEntry(5, ConnKind.Socket, ConnResult.Closed, RouteKind.Local, "https://10.0.0.5:47323/api/live?pass=x", "Bearer abc", 12)
        assertEquals(ConnEntry(5, ConnKind.Socket, ConnResult.Closed, RouteKind.Local, "10.0.0.5:47323", "Bearer …", 12), ConnScrub.entry(raw))
    }

    // ---- ConnText ----

    @Test
    fun agoAtEachBoundary() {
        val now = 10_000_000_000L
        fun ago(ms: Long) = ConnText.ago(now, now - ms)
        assertEquals("now", ago(0))
        assertEquals("now", ago(4_999))
        assertEquals("5s", ago(5_000))
        assertEquals("12s", ago(12_345))
        assertEquals("59s", ago(59_999))
        assertEquals("1m", ago(60_000))
        assertEquals("59m", ago(3_599_999))
        assertEquals("1h", ago(3_600_000))
        assertEquals("23h", ago(86_399_999))
        assertEquals("1d", ago(86_400_000))
        assertEquals("3d", ago(3 * 86_400_000L + 5))
        assertEquals("in the future: now", "now", ago(-60_000))
    }

    @Test
    fun routeNames() {
        assertEquals("local", ConnText.routeName(RouteKind.Local))
        assertEquals("base-url", ConnText.routeName(RouteKind.Remote))
        assertEquals("-", ConnText.routeName(null))
    }

    @Test
    fun lineWithAndWithoutEachPart() {
        val full = ConnEntry(2000, ConnKind.Probe, ConnResult.Timeout, RouteKind.Remote, "10.0.2.2:47321", "the base URL as it is: no answer in 8s", 812)
        val t: (Long) -> String = { "t$it" }
        assertEquals("t2000  probe    base-url  timeout      10.0.2.2:47321  812ms  the base URL as it is: no answer in 8s", ConnText.line(full, t))
        assertEquals("t1  network  -         info", ConnText.line(ConnEntry(1, ConnKind.Network), t))
        assertEquals("t1  mac      local     ok           a:1", ConnText.line(ConnEntry(1, ConnKind.Mac, ConnResult.Ok, RouteKind.Local, target = "a:1"), t))
        assertEquals("t1  wait     -         info         5ms", ConnText.line(ConnEntry(1, ConnKind.Wait, ms = 5), t))
        assertEquals("t1  link     -         skipped      why", ConnText.line(ConnEntry(1, ConnKind.Link, ConnResult.Skipped, text = "why"), t))
        assertTrue(ConnText.line(full).matches(Regex("""^\d\d-\d\d \d\d:\d\d:\d\d\.\d\d\d  probe .*""")))
    }

    @Test
    fun saidWithAndWithoutEachPart() {
        assertEquals(
            "probe, local, timeout, 192.168.0.149:47323, 4000 ms, no answer",
            ConnText.said(ConnEntry(1, ConnKind.Probe, ConnResult.Timeout, RouteKind.Local, "192.168.0.149:47323", "no answer", 4000)),
        )
        assertEquals("network", ConnText.said(ConnEntry(1, ConnKind.Network)))
        assertEquals("route, base-url, ok", ConnText.said(ConnEntry(1, ConnKind.Route, ConnResult.Ok, RouteKind.Remote)))
        assertEquals("socket, closed, 3 ms", ConnText.said(ConnEntry(1, ConnKind.Socket, ConnResult.Closed, ms = 3)))
        assertEquals("mac, x:1, words", ConnText.said(ConnEntry(1, ConnKind.Mac, target = "x:1", text = "words")))
    }

    @Test
    fun copyOrdersByTimeStably() {
        val t: (Long) -> String = { "t$it" }
        val list = listOf(ConnEntry(3, ConnKind.Mac), ConnEntry(1, ConnKind.Link, text = "first"), ConnEntry(1, ConnKind.Wait, text = "second"))
        assertEquals(
            "Header\nt1  link     -         info         first\nt1  wait     -         info         second\nt3  mac      -         info\n",
            ConnText.copy(list, "Header", t),
        )
        assertEquals("H\n", ConnText.copy(emptyList(), "H\n", t))
    }

    @Test
    fun encodeDecodeRoundTrips() {
        val full = ConnEntry(1_700_000_000_123, ConnKind.Socket, ConnResult.PinWrong, RouteKind.Local, "10.0.0.5:47323", "another certificate", 42)
        val line = ConnText.encode(full)
        assertFalse(line.contains('\n'))
        val o = org.json.JSONObject(line)
        assertEquals(setOf("at", "k", "r", "rt", "t", "x", "ms"), o.keys().asSequence().toSet())
        assertEquals("Socket", o.getString("k"))
        assertEquals("PinWrong", o.getString("r"))
        assertEquals("Local", o.getString("rt"))
        assertEquals(full, ConnText.decode(line))
        val bare = ConnEntry(5, ConnKind.Network)
        assertEquals(setOf("at", "k", "r"), org.json.JSONObject(ConnText.encode(bare)).keys().asSequence().toSet())
        assertEquals(bare, ConnText.decode(ConnText.encode(bare)))
        for (k in ConnKind.entries) for (r in ConnResult.entries) {
            val x = ConnEntry(9, k, r, RouteKind.Remote)
            assertEquals(x, ConnText.decode(ConnText.encode(x)))
        }
    }

    @Test
    fun decodeOldAndOddLines() {
        assertEquals(ConnEntry(5, ConnKind.Probe), ConnText.decode("""{"at":5,"k":"Probe"}"""))
        assertEquals(ConnEntry(5, ConnKind.Probe, ConnResult.Ok), ConnText.decode("""{"at":5,"k":"Probe","r":"Ok"}"""))
        assertEquals(ConnEntry(5, ConnKind.Probe), ConnText.decode("""{"at":5,"k":"Probe","r":"Exploded","rt":"Satellite","t":"","x":""}"""))
        assertNull(ConnText.decode("""{"at":5,"k":"Teleport","r":"Ok"}"""))
        assertNull(ConnText.decode("""{"k":"Probe","r":"Ok"}"""))
        assertNull(ConnText.decode("""{"at":5}"""))
        assertNull(ConnText.decode("not json"))
        assertNull(ConnText.decode(""))
        assertNull(ConnText.decode("[1,2]"))
    }

    // ---- ConnLog ----

    @Test
    fun theLogWritesItsFileAfterInit() {
        val dir = tmp.newFolder("a")
        val book = ConnLog.Book(saveDelayMs = 50)
        book.add(e(1, "before init: kept, saved once init comes"))
        assertFalse("nothing saved before init", File(dir, "connlog.jsonl").exists())
        book.init(dir, InlineMain(), MemLog())
        val base = System.currentTimeMillis()
        for (i in 0 until 300) book.add(ConnEntry(base + i, ConnKind.Probe, text = "n$i"))
        val f = File(dir, "connlog.jsonl")
        assertTrue(DataPairingFakes.waitFor { f.isFile && f.readLines().lastOrNull()?.let(ConnText::decode)?.text == "n299" })
        val lines = f.readLines()
        assertEquals(ConnLog.KEPT, lines.size)
        assertEquals("n50", ConnText.decode(lines.first())!!.text)
        assertTrue(f.readText().endsWith("\n"))
        assertFalse(File(dir, "connlog.jsonl.tmp").exists())
    }

    @Test
    fun aNewRunReadsTheFileInFrontOfWhatItAddedSince() {
        val dir = tmp.newFolder("b")
        val old = (1..5L).map { ConnEntry(it * 1000, ConnKind.Probe, ConnResult.Timeout, RouteKind.Local, "10.0.0.5:47323", "old $it", 4000) }
        File(dir, "connlog.jsonl").writeText(old.joinToString("") { ConnText.encode(it) + "\n" } + "garbage line\n{\"at\":1}\n")
        val run = ConnLog.Book(saveDelayMs = 50)
        val main = InlineMain()
        run.add(ConnEntry(System.currentTimeMillis(), ConnKind.Network, text = "new"))
        run.init(dir, main, MemLog())
        assertTrue(DataPairingFakes.waitFor { run.entries().size == 6 })
        assertEquals(listOf("new", "old 5", "old 4", "old 3", "old 2", "old 1"), run.entries().map { it.text })
        assertTrue("the read redraws", run.version >= 1)
        // A later init doesn't read again.
        val other = tmp.newFolder("c")
        File(other, "connlog.jsonl").writeText(ConnText.encode(ConnEntry(1, ConnKind.Mac)) + "\n")
        run.init(other, main, MemLog())
        run.add(ConnEntry(System.currentTimeMillis(), ConnKind.Wait, text = "after"))
        assertEquals(7, run.entries().size)
        assertTrue(run.entries().none { it.kind == ConnKind.Mac })
        // And what it saves goes to the first file.
        val f = File(dir, "connlog.jsonl")
        assertTrue(DataPairingFakes.waitFor { f.readLines().size == 7 })
    }

    @Test
    fun versionBumpsThroughMainAtMostOneWaiting() {
        val run = ConnLog.Book(saveDelayMs = 60_000)
        run.add(e(1))
        assertEquals("nothing posted before init", 0, run.version)
        val queue = ConcurrentLinkedQueue<() -> Unit>()
        val main = MainThread { block -> queue.add(block) }
        run.init(tmp.newFolder("d"), main, MemLog())
        for (i in 0 until 100) run.add(e(i.toLong()))
        assertEquals("a burst is one bump", 1, queue.size)
        assertEquals(0, run.version)
        queue.poll()!!()
        assertEquals(1, run.version)
        run.add(e(2))
        assertEquals(1, queue.size)
        queue.poll()!!()
        assertEquals(2, run.version)
    }

    @Test
    fun theAppsLogAddsLogsAndClears() {
        val log = MemLog()
        val main = InlineMain()
        ConnLog.init(tmp.root, main, log)
        ConnLog.clear()
        val v = ConnLog.version
        ConnLog.add(ConnKind.Probe, ConnResult.Timeout, RouteKind.Local, "192.168.0.149:47323", "no answer", 4000)
        ConnLog.add(ConnEntry(System.currentTimeMillis(), ConnKind.Route, ConnResult.Ok, RouteKind.Local))
        assertTrue(ConnLog.version > v)
        val mine = ConnLog.entries()
        assertEquals(ConnKind.Route, mine[0].kind)
        assertEquals(ConnKind.Probe, mine[1].kind)
        assertTrue(mine[1].at > 0)
        assertTrue(log.all().any { it.startsWith("D/HypernovaConn: ") && it.endsWith("probe    local     timeout      192.168.0.149:47323  4000ms  no answer") })
        ConnLog.clear()
        assertTrue(ConnLog.entries().none { it.text == "no answer" })
        assertEquals("HypernovaConn", ConnLog.TAG)
        assertEquals(600, ConnLog.CAPACITY)
        assertEquals(250, ConnLog.KEPT)
    }

    @Test
    fun theAppsLogKeepsAtMostCapacity() {
        ConnLog.init(tmp.root, InlineMain(), MemLog())
        ConnLog.clear()
        for (i in 0 until 700) ConnLog.add(ConnEntry(i.toLong(), ConnKind.Wait))
        assertTrue(ConnLog.entries().size <= ConnLog.CAPACITY)
        ConnLog.clear()
    }

    @Test
    fun aThrowingDeveloperLogIsIgnored() {
        val bad = object : Log {
            override fun d(tag: String, message: String) = throw IllegalStateException("logcat gone")
            override fun w(tag: String, message: String) = throw IllegalStateException("logcat gone")
        }
        val run = ConnLog.Book(saveDelayMs = 60_000)
        run.init(tmp.newFolder("e"), InlineMain(), bad)
        run.add(e(1, "still kept"))
        assertEquals("still kept", run.entries().single().text)
    }
}

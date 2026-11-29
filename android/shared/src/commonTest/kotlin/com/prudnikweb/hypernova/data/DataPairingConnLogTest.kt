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

    private fun e(at: Long, text: String? = null) = DialEntry(at, DialKind.Ping, content = text)

    // ---- DialResult ----

    @Test
    fun connResultOkAndFailedForEveryEntry() {
        val failed = setOf(
            DialResult.Rejected, DialResult.TooSlow, DialResult.NoRoute, DialResult.NoDns, DialResult.AnchorWrong,
            DialResult.AnchorStale, DialResult.BadTls, DialResult.BadHttp, DialResult.Shut, DialResult.Broke,
        )
        for (r in DialResult.entries) {
            assertEquals(r.name, r == DialResult.Fine, r.fine)
            assertEquals(r.name, r in failed, r.broke)
        }
        assertEquals(
            "Fine Rejected TooSlow NoRoute NoDns AnchorWrong AnchorStale BadTls BadHttp Shut Broke Passed Note",
            DialResult.entries.joinToString(" "),
        )
        assertEquals("Net Ping Lane Reach Live Pause Computer", DialKind.entries.joinToString(" "))
    }

    // ---- DialRing ----

    @Test
    fun ringKeepsTheNewestCapacity() {
        val r = DialRing(3)
        for (i in 1..5L) r.put(e(i))
        assertEquals(3, r.length)
        assertEquals(listOf(5L, 4L, 3L), r.latestFirst().map { it.moment })
        assertEquals(listOf(4L, 5L), r.tail(2).map { it.moment })
        assertEquals(listOf(3L, 4L, 5L), r.tail(10).map { it.moment })
        assertEquals(emptyList<DialEntry>(), r.tail(0))
        r.wipe()
        assertEquals(0, r.length)
        assertEquals(emptyList<DialEntry>(), r.latestFirst())
    }

    @Test
    fun ringPrependsOnlyOlderEntriesInTheirOrder() {
        val r = DialRing(10)
        r.put(e(100))
        r.put(e(200))
        r.putOlder(listOf(e(50, "a"), e(150, "later than the first: dropped"), e(100, "same time: kept"), e(10, "b")))
        assertEquals(listOf(50L, 100L, 10L, 100L, 200L), r.tail(10).map { it.moment })
        assertEquals(listOf("a", "same time: kept", "b", null, null), r.tail(10).map { it.content })
    }

    @Test
    fun ringPrependIntoEmptyTakesAllAndTrimsTheOldest() {
        val r = DialRing(3)
        r.putOlder(listOf(e(1), e(2), e(3), e(4)))
        assertEquals(listOf(2L, 3L, 4L), r.tail(5).map { it.moment })
        val s = DialRing(3)
        s.put(e(10))
        s.put(e(11))
        s.putOlder(listOf(e(1), e(2)))
        assertEquals("the oldest go beyond capacity", listOf(2L, 10L, 11L), s.tail(5).map { it.moment })
    }

    @Test
    fun ringCopiesAreCopies() {
        val r = DialRing(5)
        r.put(e(1))
        val copy = r.latestFirst()
        r.put(e(2))
        assertEquals(1, copy.size)
    }

    @Test
    fun ringFromSeveralThreadsAtOnce() {
        val big = DialRing(100_000)
        val small = DialRing(50)
        val threads = 8
        val each = 2_000
        val start = CountDownLatch(1)
        val workers = (0 until threads).map { t ->
            Thread {
                start.await()
                for (i in 0 until each) {
                    val x = e(t * 1_000_000L + i + 1)
                    big.put(x)
                    small.put(x)
                    if (i % 100 == 0) { big.latestFirst(); small.tail(10); small.putOlder(listOf(e(0))) }
                }
            }.apply { start() }
        }
        start.countDown()
        workers.forEach { it.join() }
        assertEquals(threads * each + big.tail(Int.MAX_VALUE).count { it.moment == 0L }, big.length)
        assertEquals(50, small.length)
        // Each thread's own entries stay in its order.
        val seen = big.tail(Int.MAX_VALUE).filter { it.moment != 0L }.groupBy { it.moment / 1_000_000L }
        for ((_, list) in seen) assertEquals(list.map { it.moment }.sorted(), list.map { it.moment })
    }

    // ---- DialScrub ----

    @Test
    fun scrubExamples() {
        assertEquals("192.168.0.149:47323", DialScrub.clean("https://192.168.0.149:47323/api/health?secret=abc"))
        assertEquals("failed to reach 192.168.0.149:47323 now", DialScrub.clean("failed to reach https://192.168.0.149:47323/api/live?pass=xyz now"))
        assertEquals("pair", DialScrub.clean("hypernova://pair?v=1&u=https%3A%2F%2F192.168.0.149&c=SECRETCODE"))
        assertEquals("Authorization: Bearer …", DialScrub.clean("Authorization: Bearer hn_abcdefghijklmnop"))
        assertEquals("auth Basic …", DialScrub.clean("auth Basic aHlwZXJub3ZhOnNlY3JldA=="))
        assertEquals("token … sent", DialScrub.clean("token hn_0123456789abcdef sent"))
        assertEquals("pin b43b81…", DialScrub.clean("pin b43b81" + "0123456789abcdef".repeat(3) + "0123456789"))
        assertEquals("host:1", DialScrub.clean("https://user:pw@host:1/x"))
        assertNull(DialScrub.clean("   "))
        assertNull(DialScrub.clean(null))
    }

    @Test
    fun scrubEachStep() {
        assertEquals("BEARER …", DialScrub.clean("BEARER abc"))
        assertEquals("x …", DialScrub.clean("x hnx_abcd"))
        assertEquals("xhn_abcd", DialScrub.clean("xhn_abcd"))
        assertEquals("/pair now", DialScrub.clean("/pair?c=SECRET&n=Mac now"))
        assertEquals("a b c", DialScrub.clean(" a \n\t b\u2028c "))
        assertEquals("x".repeat(31), DialScrub.clean("x".repeat(31)))
        assertEquals("xxxxxx…", DialScrub.clean("x".repeat(32)))
        assertEquals(200, DialScrub.clean("word ".repeat(100))!!.length)
        assertEquals("10.0.0.5:47323 then [fd00::5]:1", DialScrub.clean("ws://10.0.0.5:47323/api/live then https://[fd00::5]:1#frag"))
    }

    @Test
    fun hostPortExamples() {
        assertEquals("192.168.0.149:47323", DialScrub.where("https://192.168.0.149:47323"))
        assertEquals("[fd00::5]:47323", DialScrub.where("https://[fd00::5]:47323"))
        assertEquals("mac.example.com:443", DialScrub.where("https://mac.example.com/x?y=1"))
        assertEquals("mac.local:80", DialScrub.where("http://mac.local"))
        assertNull(DialScrub.where(null))
        assertNull(DialScrub.where("not a url"))
    }

    @Test
    fun scrubEntryTouchesTargetAndText() {
        val raw = DialEntry(5, DialKind.Live, DialResult.Shut, LaneKind.Near, "https://10.0.0.5:47323/api/live?pass=x", "Bearer abc", 12)
        assertEquals(DialEntry(5, DialKind.Live, DialResult.Shut, LaneKind.Near, "10.0.0.5:47323", "Bearer …", 12), DialScrub.masked(raw))
    }

    // ---- DialText ----

    @Test
    fun agoAtEachBoundary() {
        val now = 10_000_000_000L
        fun ago(ms: Long) = DialText.since(now, now - ms)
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
        assertEquals("local", DialText.laneName(LaneKind.Near))
        assertEquals("base-url", DialText.laneName(LaneKind.Far))
        assertEquals("-", DialText.laneName(null))
    }

    @Test
    fun lineWithAndWithoutEachPart() {
        val full = DialEntry(2000, DialKind.Ping, DialResult.TooSlow, LaneKind.Far, "10.0.2.2:47321", "the base URL as it is: no answer in 8s", 812)
        val t: (Long) -> String = { "t$it" }
        assertEquals("t2000  probe    base-url  timeout      10.0.2.2:47321  812ms  the base URL as it is: no answer in 8s", DialText.row(full, t))
        assertEquals("t1  network  -         info", DialText.row(DialEntry(1, DialKind.Net), t))
        assertEquals("t1  mac      local     ok           a:1", DialText.row(DialEntry(1, DialKind.Computer, DialResult.Fine, LaneKind.Near, aim = "a:1"), t))
        assertEquals("t1  wait     -         info         5ms", DialText.row(DialEntry(1, DialKind.Pause, elapsed = 5), t))
        assertEquals("t1  link     -         skipped      why", DialText.row(DialEntry(1, DialKind.Reach, DialResult.Passed, content = "why"), t))
        assertTrue(DialText.row(full).matches(Regex("""^\d\d-\d\d \d\d:\d\d:\d\d\.\d\d\d  probe .*""")))
    }

    @Test
    fun saidWithAndWithoutEachPart() {
        assertEquals(
            "probe, local, timeout, 192.168.0.149:47323, 4000 ms, no answer",
            DialText.said(DialEntry(1, DialKind.Ping, DialResult.TooSlow, LaneKind.Near, "192.168.0.149:47323", "no answer", 4000)),
        )
        assertEquals("network", DialText.said(DialEntry(1, DialKind.Net)))
        assertEquals("route, base-url, ok", DialText.said(DialEntry(1, DialKind.Lane, DialResult.Fine, LaneKind.Far)))
        assertEquals("socket, closed, 3 ms", DialText.said(DialEntry(1, DialKind.Live, DialResult.Shut, elapsed = 3)))
        assertEquals("mac, x:1, words", DialText.said(DialEntry(1, DialKind.Computer, aim = "x:1", content = "words")))
    }

    @Test
    fun copyOrdersByTimeStably() {
        val t: (Long) -> String = { "t$it" }
        val list = listOf(DialEntry(3, DialKind.Computer), DialEntry(1, DialKind.Reach, content = "first"), DialEntry(1, DialKind.Pause, content = "second"))
        assertEquals(
            "Header\nt1  link     -         info         first\nt1  wait     -         info         second\nt3  mac      -         info\n",
            DialText.clipboard(list, "Header", t),
        )
        assertEquals("H\n", DialText.clipboard(emptyList(), "H\n", t))
    }

    @Test
    fun encodeDecodeRoundTrips() {
        val full = DialEntry(1_700_000_000_123, DialKind.Live, DialResult.AnchorWrong, LaneKind.Near, "10.0.0.5:47323", "another certificate", 42)
        val line = DialText.pack(full)
        assertFalse(line.contains('\n'))
        val o = org.json.JSONObject(line)
        assertEquals(setOf("at", "k", "r", "rt", "t", "x", "ms"), o.keys().asSequence().toSet())
        assertEquals("Socket", o.getString("k"))
        assertEquals("PinWrong", o.getString("r"))
        assertEquals("Local", o.getString("rt"))
        assertEquals(full, DialText.unpack(line))
        val bare = DialEntry(5, DialKind.Net)
        assertEquals(setOf("at", "k", "r"), org.json.JSONObject(DialText.pack(bare)).keys().asSequence().toSet())
        assertEquals(bare, DialText.unpack(DialText.pack(bare)))
        for (k in DialKind.entries) for (r in DialResult.entries) {
            val x = DialEntry(9, k, r, LaneKind.Far)
            assertEquals(x, DialText.unpack(DialText.pack(x)))
        }
    }

    @Test
    fun decodeOldAndOddLines() {
        assertEquals(DialEntry(5, DialKind.Ping), DialText.unpack("""{"at":5,"k":"Probe"}"""))
        assertEquals(DialEntry(5, DialKind.Ping, DialResult.Fine), DialText.unpack("""{"at":5,"k":"Probe","r":"Ok"}"""))
        assertEquals(DialEntry(5, DialKind.Ping), DialText.unpack("""{"at":5,"k":"Probe","r":"Exploded","rt":"Satellite","t":"","x":""}"""))
        assertNull(DialText.unpack("""{"at":5,"k":"Teleport","r":"Ok"}"""))
        assertNull(DialText.unpack("""{"k":"Probe","r":"Ok"}"""))
        assertNull(DialText.unpack("""{"at":5}"""))
        assertNull(DialText.unpack("not json"))
        assertNull(DialText.unpack(""))
        assertNull(DialText.unpack("[1,2]"))
    }

    // ---- the stored words kept as data (Change 4) ----

    @Test
    fun kindIsStoredAndReadUnderTodaysWord() {
        val words = linkedMapOf(
            DialKind.Net to "Network", DialKind.Ping to "Probe", DialKind.Lane to "Route", DialKind.Reach to "Link",
            DialKind.Live to "Socket", DialKind.Pause to "Wait", DialKind.Computer to "Mac",
        )
        assertEquals(DialKind.entries.toSet(), words.keys)
        for ((k, word) in words) {
            assertEquals(word, org.json.JSONObject(DialText.pack(DialEntry(7, k))).getString("k"))
            assertEquals(DialEntry(7, k), DialText.unpack("""{"at":7,"k":"$word"}"""))
            assertEquals(word.lowercase(), DialText.said(DialEntry(7, k)))
        }
        assertNull(DialText.unpack("""{"at":7,"k":"Net"}"""))
    }

    @Test
    fun resultIsStoredAndReadUnderTodaysWord() {
        val words = linkedMapOf(
            DialResult.Fine to "Ok", DialResult.Rejected to "Refused", DialResult.TooSlow to "Timeout",
            DialResult.NoRoute to "Unreachable", DialResult.NoDns to "NoName", DialResult.AnchorWrong to "PinWrong",
            DialResult.AnchorStale to "PinExpired", DialResult.BadTls to "Tls", DialResult.BadHttp to "Http",
            DialResult.Shut to "Closed", DialResult.Broke to "Failed", DialResult.Passed to "Skipped", DialResult.Note to "Info",
        )
        assertEquals(DialResult.entries.toSet(), words.keys)
        for ((r, word) in words) {
            assertEquals(word, org.json.JSONObject(DialText.pack(DialEntry(7, DialKind.Ping, r))).getString("r"))
            assertEquals(DialEntry(7, DialKind.Ping, r), DialText.unpack("""{"at":7,"k":"Probe","r":"$word"}"""))
            assertEquals("t7  probe    -         ${word.lowercase().padEnd(11)}".trimEnd(), DialText.row(DialEntry(7, DialKind.Ping, r)) { "t$it" })
        }
        assertEquals(DialEntry(7, DialKind.Ping), DialText.unpack("""{"at":7,"k":"Probe","r":"TooSlow"}"""))
    }

    @Test
    fun laneIsStoredAndReadUnderTodaysWord() {
        val words = linkedMapOf(LaneKind.Near to "Local", LaneKind.Far to "Remote")
        assertEquals(LaneKind.entries.toSet(), words.keys)
        for ((lane, word) in words) {
            assertEquals(word, org.json.JSONObject(DialText.pack(DialEntry(7, DialKind.Lane, lane = lane))).getString("rt"))
            assertEquals(DialEntry(7, DialKind.Lane, lane = lane), DialText.unpack("""{"at":7,"k":"Route","rt":"$word"}"""))
        }
        assertEquals(DialEntry(7, DialKind.Lane), DialText.unpack("""{"at":7,"k":"Route","rt":"Near"}"""))
    }

    // ---- DialLog ----

    @Test
    fun theLogWritesItsFileAfterInit() {
        val dir = tmp.newFolder("a")
        val book = DialLog.Book(saveDelayMs = 50)
        book.add(e(1, "before init: kept, saved once init comes"))
        assertFalse("nothing saved before init", File(dir, "connlog.jsonl").exists())
        book.init(dir, InlineMain(), MemLog())
        val base = System.currentTimeMillis()
        for (i in 0 until 300) book.add(DialEntry(base + i, DialKind.Ping, content = "n$i"))
        val f = File(dir, "connlog.jsonl")
        assertTrue(DataPairingFakes.waitFor { f.isFile && f.readLines().lastOrNull()?.let(DialText::unpack)?.content == "n299" })
        val lines = f.readLines()
        assertEquals(DialLog.RETAINED, lines.size)
        assertEquals("n50", DialText.unpack(lines.first())!!.content)
        assertTrue(f.readText().endsWith("\n"))
        assertFalse(File(dir, "connlog.jsonl.tmp").exists())
    }

    @Test
    fun aNewRunReadsTheFileInFrontOfWhatItAddedSince() {
        val dir = tmp.newFolder("b")
        val old = (1..5L).map { DialEntry(it * 1000, DialKind.Ping, DialResult.TooSlow, LaneKind.Near, "10.0.0.5:47323", "old $it", 4000) }
        File(dir, "connlog.jsonl").writeText(old.joinToString("") { DialText.pack(it) + "\n" } + "garbage line\n{\"at\":1}\n")
        val run = DialLog.Book(saveDelayMs = 50)
        val main = InlineMain()
        run.add(DialEntry(System.currentTimeMillis(), DialKind.Net, content = "new"))
        run.init(dir, main, MemLog())
        assertTrue(DataPairingFakes.waitFor { run.entries().size == 6 })
        assertEquals(listOf("new", "old 5", "old 4", "old 3", "old 2", "old 1"), run.entries().map { it.content })
        assertTrue("the read redraws", run.version >= 1)
        // A later init doesn't read again.
        val other = tmp.newFolder("c")
        File(other, "connlog.jsonl").writeText(DialText.pack(DialEntry(1, DialKind.Computer)) + "\n")
        run.init(other, main, MemLog())
        run.add(DialEntry(System.currentTimeMillis(), DialKind.Pause, content = "after"))
        assertEquals(7, run.entries().size)
        assertTrue(run.entries().none { it.category == DialKind.Computer })
        // And what it saves goes to the first file.
        val f = File(dir, "connlog.jsonl")
        assertTrue(DataPairingFakes.waitFor { f.readLines().size == 7 })
    }

    @Test
    fun versionBumpsThroughMainAtMostOneWaiting() {
        val run = DialLog.Book(saveDelayMs = 60_000)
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
        DialLog.open(tmp.root, main, log)
        DialLog.clear()
        val v = DialLog.layoutNo
        DialLog.put(DialKind.Ping, DialResult.TooSlow, LaneKind.Near, "192.168.0.149:47323", "no answer", 4000)
        DialLog.put(DialEntry(System.currentTimeMillis(), DialKind.Lane, DialResult.Fine, LaneKind.Near))
        assertTrue(DialLog.layoutNo > v)
        val mine = DialLog.entries()
        assertEquals(DialKind.Lane, mine[0].category)
        assertEquals(DialKind.Ping, mine[1].category)
        assertTrue(mine[1].moment > 0)
        assertTrue(log.all().any { it.startsWith("D/HypernovaConn: ") && it.endsWith("probe    local     timeout      192.168.0.149:47323  4000ms  no answer") })
        DialLog.clear()
        assertTrue(DialLog.entries().none { it.content == "no answer" })
        assertEquals("HypernovaConn", DialLog.TAG)
        assertEquals(600, DialLog.ROOM)
        assertEquals(250, DialLog.RETAINED)
    }

    @Test
    fun theAppsLogKeepsAtMostCapacity() {
        DialLog.open(tmp.root, InlineMain(), MemLog())
        DialLog.clear()
        for (i in 0 until 700) DialLog.put(DialEntry(i.toLong(), DialKind.Pause))
        assertTrue(DialLog.entries().size <= DialLog.ROOM)
        DialLog.clear()
    }

    @Test
    fun aThrowingDeveloperLogIsIgnored() {
        val bad = object : Log {
            override fun d(tag: String, message: String) = throw IllegalStateException("logcat gone")
            override fun w(tag: String, message: String) = throw IllegalStateException("logcat gone")
        }
        val run = DialLog.Book(saveDelayMs = 60_000)
        run.init(tmp.newFolder("e"), InlineMain(), bad)
        run.add(e(1, "still kept"))
        assertEquals("still kept", run.entries().single().content)
    }
}

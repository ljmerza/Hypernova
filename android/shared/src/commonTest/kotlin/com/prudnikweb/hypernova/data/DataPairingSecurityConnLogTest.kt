package com.prudnikweb.hypernova.data

import com.prudnikweb.hypernova.data.DataPairingFakes.InlineMain
import com.prudnikweb.hypernova.data.DataPairingFakes.MemLog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** SECURITY rule 14: the connection log holds nothing secret, in memory, the developer's log or the file. */
class DataPairingSecurityConnLogTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val token = "hn_Zr14tokenSECRETabcdef"
    private val bearer = "Zr14BearerSecretValue"
    private val basic = "WnIxNGJhc2ljOnNlY3JldA=="
    private val pairCode = "ZR14PAIRCODE"
    private val ticket = "ZR14TICKET"
    private val key = "Zr14" + "k".repeat(40) + "9"
    private val user = "zr14user"
    private val password = "zr14pass"
    private val secrets = listOf(token, bearer, basic, pairCode, ticket, key, user, password, "/api/live", "?pass", "c=")

    private fun planted(): List<DialEntry> {
        val at = System.currentTimeMillis()
        return listOf(
            DialEntry(at, DialKind.Live, DialResult.Shut, LaneKind.Near, "https://$user:$password@192.168.0.149:47323/api/live?pass=$ticket", "closed with Authorization: Bearer $bearer"),
            DialEntry(at, DialKind.Reach, DialResult.Note, null, null, "opened hypernova://pair?v=1&u=https%3A%2F%2F10.0.0.5&c=$pairCode by a scan"),
            DialEntry(at, DialKind.Ping, DialResult.BadHttp, LaneKind.Far, "mac.example.com:443", "sent token $token and Basic $basic"),
            DialEntry(at, DialKind.Computer, DialResult.Note, null, null, "pin $key at /pair?c=$pairCode&ticket=$ticket now"),
        )
    }

    private fun assertClean(where: String, text: String) {
        for (s in secrets) assertFalse("$where holds $s: $text", text.contains(s))
    }

    @Test
    fun rule14_scrubCutsEverySecretShape() {
        for (e in planted()) {
            val s = DialScrub.masked(e)
            assertClean("entry", "${s.aim} ${s.content}")
        }
        assertEquals("192.168.0.149:47323", DialScrub.clean("https://$user:$password@192.168.0.149:47323/api/live?pass=$ticket"))
    }

    @Test
    fun rule14_nothingSecretInEntriesOrTheDevelopersLog() {
        val log = MemLog()
        DialLog.open(tmp.root, InlineMain(), log)
        DialLog.clear()
        for (e in planted()) DialLog.put(e)
        DialLog.put(DialKind.Live, DialResult.Broke, LaneKind.Near, "https://10.0.0.5:47323/api/live?pass=$ticket", "Bearer $bearer then $token")
        val mine = DialLog.entries().filter { e -> e.category in setOf(DialKind.Live, DialKind.Reach, DialKind.Ping, DialKind.Computer) }
        assertTrue(mine.size >= 5)
        for (e in DialLog.entries()) assertClean("memory", "${e.aim} ${e.content}")
        val lines = log.all()
        assertTrue(lines.any { it.startsWith("D/HypernovaConn: ") })
        for (l in lines) assertClean("developer log", l)
        // What the debug log is given (DebugLog.put in the host) is said() of a kept entry: scrubbed too.
        for (e in DialLog.entries()) assertClean("debug log", DialText.said(e))
        for (e in DialLog.entries()) assertClean("copied log", DialText.clipboard(listOf(e), "head"))
    }

    @Test
    fun rule14_nothingSecretInTheFileOnDisk() {
        // A run of its own (DialLog.Book is DialLog's whole working), so the file is this test's.
        val book = DialLog.Book(saveDelayMs = 50)
        val dir = tmp.newFolder("run")
        book.init(dir, InlineMain(), MemLog())
        for (e in planted()) book.add(e)
        val f = File(dir, "connlog.jsonl")
        assertTrue("the file is written", DataPairingFakes.waitFor { f.isFile && f.readLines().size == planted().size })
        val text = f.readText()
        assertClean("file", text)
        assertTrue(text.contains("192.168.0.149:47323"))
    }

    @Test
    fun rule14_entriesReadFromAnOlderFileAreScrubbedBeforeTheyAreKept() {
        val dir = tmp.newFolder("old")
        val old = DialEntry(1_000, DialKind.Live, DialResult.Shut, null, "https://10.0.0.5:47323/api/live?pass=$ticket", "Bearer $bearer")
        File(dir, "connlog.jsonl").writeText(DialText.pack(old) + "\n")
        val book = DialLog.Book(saveDelayMs = 50)
        book.init(dir, InlineMain(), MemLog())
        assertTrue(DataPairingFakes.waitFor { book.entries().isNotEmpty() })
        val e = book.entries().single()
        assertEquals("10.0.0.5:47323", e.aim)
        assertEquals("Bearer …", e.content)
    }
}

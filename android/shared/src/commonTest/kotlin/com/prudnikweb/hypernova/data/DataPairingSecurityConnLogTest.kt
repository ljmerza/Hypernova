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

    private fun planted(): List<ConnEntry> {
        val at = System.currentTimeMillis()
        return listOf(
            ConnEntry(at, ConnKind.Socket, ConnResult.Closed, RouteKind.Local, "https://$user:$password@192.168.0.149:47323/api/live?pass=$ticket", "closed with Authorization: Bearer $bearer"),
            ConnEntry(at, ConnKind.Link, ConnResult.Info, null, null, "opened hypernova://pair?v=1&u=https%3A%2F%2F10.0.0.5&c=$pairCode by a scan"),
            ConnEntry(at, ConnKind.Probe, ConnResult.Http, RouteKind.Remote, "mac.example.com:443", "sent token $token and Basic $basic"),
            ConnEntry(at, ConnKind.Mac, ConnResult.Info, null, null, "pin $key at /pair?c=$pairCode&ticket=$ticket now"),
        )
    }

    private fun assertClean(where: String, text: String) {
        for (s in secrets) assertFalse("$where holds $s: $text", text.contains(s))
    }

    @Test
    fun rule14_scrubCutsEverySecretShape() {
        for (e in planted()) {
            val s = ConnScrub.entry(e)
            assertClean("entry", "${s.target} ${s.text}")
        }
        assertEquals("192.168.0.149:47323", ConnScrub.text("https://$user:$password@192.168.0.149:47323/api/live?pass=$ticket"))
    }

    @Test
    fun rule14_nothingSecretInEntriesOrTheDevelopersLog() {
        val log = MemLog()
        ConnLog.init(tmp.root, InlineMain(), log)
        ConnLog.clear()
        for (e in planted()) ConnLog.add(e)
        ConnLog.add(ConnKind.Socket, ConnResult.Failed, RouteKind.Local, "https://10.0.0.5:47323/api/live?pass=$ticket", "Bearer $bearer then $token")
        val mine = ConnLog.entries().filter { e -> e.kind in setOf(ConnKind.Socket, ConnKind.Link, ConnKind.Probe, ConnKind.Mac) }
        assertTrue(mine.size >= 5)
        for (e in ConnLog.entries()) assertClean("memory", "${e.target} ${e.text}")
        val lines = log.all()
        assertTrue(lines.any { it.startsWith("D/HypernovaConn: ") })
        for (l in lines) assertClean("developer log", l)
        // What the debug log is given (DebugLog.put in the host) is said() of a kept entry: scrubbed too.
        for (e in ConnLog.entries()) assertClean("debug log", ConnText.said(e))
        for (e in ConnLog.entries()) assertClean("copied log", ConnText.copy(listOf(e), "head"))
    }

    @Test
    fun rule14_nothingSecretInTheFileOnDisk() {
        // A run of its own (ConnLog.Book is ConnLog's whole working), so the file is this test's.
        val book = ConnLog.Book(saveDelayMs = 50)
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
        val old = ConnEntry(1_000, ConnKind.Socket, ConnResult.Closed, null, "https://10.0.0.5:47323/api/live?pass=$ticket", "Bearer $bearer")
        File(dir, "connlog.jsonl").writeText(ConnText.encode(old) + "\n")
        val book = ConnLog.Book(saveDelayMs = 50)
        book.init(dir, InlineMain(), MemLog())
        assertTrue(DataPairingFakes.waitFor { book.entries().isNotEmpty() })
        val e = book.entries().single()
        assertEquals("10.0.0.5:47323", e.target)
        assertEquals("Bearer …", e.text)
    }
}

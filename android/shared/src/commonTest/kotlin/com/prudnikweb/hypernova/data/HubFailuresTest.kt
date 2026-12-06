package com.prudnikweb.hypernova.data

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException
import java.net.ConnectException

class HubFailuresTest {
    private val net = LinkFakeNetwork()
    private val platform = LinkFakePlatform(Ticks { 0L }, net, LinkFakeScreen(), LinkFakeAlarm())
    private var words: Strings = LinkIdStrings()
    private var unpaired = 0
    private val failures = HubFailures(platform, { words }, { unpaired++ })

    @Before
    fun on() { DebugLog.on = true }

    @After
    fun off() { DebugLog.on = false }

    @Test
    fun said_aServerMessage_isTheServersOwnWords() {
        assertEquals("the disk is full", failures.said(CallerException(Issue.HostFault, 500, "disk", "the disk is full"), Str.fault_deliver))
    }

    @Test
    fun said_aBlankOrMissingServerMessage_isTheFallback() {
        assertEquals("fault_deliver", failures.said(CallerException(Issue.HostFault, 500, null, "   "), Str.fault_deliver))
        assertEquals("fault_transfer", failures.said(CallerException(Issue.HostFault, 500), Str.fault_transfer))
        net.up = false // a server's answer is the server's, network or not
        assertEquals("fault_deliver", failures.said(CallerException(Issue.HostFault, 500), Str.fault_deliver))
    }

    @Test
    fun said_aNetworkProblem_withAndWithoutANetwork() {
        assertEquals("issue_not_live", failures.said(CallerException(Issue.Stopped), Str.fault_deliver))
        assertEquals("issue_tls", failures.said(CallerException(Issue.BadTls), Str.fault_deliver))
        net.up = false
        assertEquals("issue_no_signal", failures.said(CallerException(Issue.Stopped), Str.fault_deliver))
        assertEquals("issue_no_signal", failures.said(CallerException(Issue.Unenrolled, 401), Str.fault_deliver))
    }

    @Test
    fun said_readsTheWordsEachTime() {
        assertEquals("issue_tls", failures.said(CallerException(Issue.BadTls), Str.fault_deliver))
        words = LinkIdStrings("server:")
        assertEquals("server:issue_tls", failures.said(CallerException(Issue.BadTls), Str.fault_deliver))
    }

    @Test
    fun failure_unpairsExactlyOnA401() {
        val e = failures.failure(CallerException(Issue.Unenrolled, 401), Str.fault_deliver)
        assertEquals(1, unpaired)
        assertEquals("issue_unenrolled", e.message)
        failures.failure(CallerException(Issue.HostFault, 403, null, "forbidden"), Str.fault_deliver)
        failures.failure(ConnectException("Connection refused"), Str.fault_deliver)
        failures.failure(IOException("odd"), Str.fault_deliver)
        failures.failure(IllegalStateException("bug"), Str.fault_deliver)
        assertEquals(1, unpaired)
    }

    @Test
    fun failure_classifiesAndSays() {
        assertEquals("issue_not_live", failures.failure(ConnectException("Connection refused"), Str.fault_deliver).message)
        assertEquals("forbidden", failures.failure(CallerException(Issue.HostFault, 403, null, "forbidden"), Str.fault_deliver).message)
        assertEquals("fault_deliver", failures.failure(CallerException(Issue.HostFault, 500), Str.fault_deliver).message)
    }

    @Test
    fun fileFailure_keepsTheStatusAndCode_andUnpairsExactlyOnA401() {
        val f: FileRefused = failures.fileFailure(CallerException(Issue.HostFault, 404, "not_found", "no such file"), Str.fault_document)
        assertEquals("no such file", f.message)
        assertEquals(404, f.refusal.status)
        assertEquals("not_found", f.refusal.code)
        assertTrue(f.refusal.reached)
        assertEquals(0, unpaired)
        val g = failures.fileFailure(CallerException(Issue.Unenrolled, 401, "nope"), Str.fault_document)
        assertEquals(1, unpaired)
        assertEquals(401, g.refusal.status)
        assertEquals("issue_unenrolled", g.message)
        val h = failures.fileFailure(IOException("gone"), Str.fault_document)
        assertEquals(0, h.refusal.status)
        assertFalse(h.refusal.reached)
        assertEquals("issue_silent", h.message)
        assertEquals(1, unpaired)
    }
}

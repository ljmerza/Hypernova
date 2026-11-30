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
        assertEquals("the disk is full", failures.said(CallerException(Issue.HostFault, 500, "disk", "the disk is full"), Str.err_send))
    }

    @Test
    fun said_aBlankOrMissingServerMessage_isTheFallback() {
        assertEquals("err_send", failures.said(CallerException(Issue.HostFault, 500, null, "   "), Str.err_send))
        assertEquals("err_upload", failures.said(CallerException(Issue.HostFault, 500), Str.err_upload))
        net.up = false // a server's answer is the server's, network or not
        assertEquals("err_send", failures.said(CallerException(Issue.HostFault, 500), Str.err_send))
    }

    @Test
    fun said_aNetworkProblem_withAndWithoutANetwork() {
        assertEquals("problem_not_running", failures.said(CallerException(Issue.Stopped), Str.err_send))
        assertEquals("problem_tls", failures.said(CallerException(Issue.BadTls), Str.err_send))
        net.up = false
        assertEquals("problem_no_network", failures.said(CallerException(Issue.Stopped), Str.err_send))
        assertEquals("problem_no_network", failures.said(CallerException(Issue.Unenrolled, 401), Str.err_send))
    }

    @Test
    fun said_readsTheWordsEachTime() {
        assertEquals("problem_tls", failures.said(CallerException(Issue.BadTls), Str.err_send))
        words = LinkIdStrings("server:")
        assertEquals("server:problem_tls", failures.said(CallerException(Issue.BadTls), Str.err_send))
    }

    @Test
    fun failure_unpairsExactlyOnA401() {
        val e = failures.failure(CallerException(Issue.Unenrolled, 401), Str.err_send)
        assertEquals(1, unpaired)
        assertEquals("problem_unpaired", e.message)
        failures.failure(CallerException(Issue.HostFault, 403, null, "forbidden"), Str.err_send)
        failures.failure(ConnectException("Connection refused"), Str.err_send)
        failures.failure(IOException("odd"), Str.err_send)
        failures.failure(IllegalStateException("bug"), Str.err_send)
        assertEquals(1, unpaired)
    }

    @Test
    fun failure_classifiesAndSays() {
        assertEquals("problem_not_running", failures.failure(ConnectException("Connection refused"), Str.err_send).message)
        assertEquals("forbidden", failures.failure(CallerException(Issue.HostFault, 403, null, "forbidden"), Str.err_send).message)
        assertEquals("err_send", failures.failure(CallerException(Issue.HostFault, 500), Str.err_send).message)
    }

    @Test
    fun fileFailure_keepsTheStatusAndCode_andUnpairsExactlyOnA401() {
        val f: FileRefused = failures.fileFailure(CallerException(Issue.HostFault, 404, "not_found", "no such file"), Str.err_file)
        assertEquals("no such file", f.message)
        assertEquals(404, f.refusal.status)
        assertEquals("not_found", f.refusal.code)
        assertTrue(f.refusal.reached)
        assertEquals(0, unpaired)
        val g = failures.fileFailure(CallerException(Issue.Unenrolled, 401, "nope"), Str.err_file)
        assertEquals(1, unpaired)
        assertEquals(401, g.refusal.status)
        assertEquals("problem_unpaired", g.message)
        val h = failures.fileFailure(IOException("gone"), Str.err_file)
        assertEquals(0, h.refusal.status)
        assertFalse(h.refusal.reached)
        assertEquals("problem_unreachable", h.message)
        assertEquals(1, unpaired)
    }
}

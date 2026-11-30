package com.prudnikweb.hypernova.ui.term

import com.prudnikweb.hypernova.data.Caller
import org.junit.Assert.assertEquals
import org.junit.Test

/** The phone's own terminal socket says which protocol it speaks, as every /api/… request must (0.28.140 refused it). */
class PageSocketProtocolTest {
    @Test fun theTerminalsUpgradeCarriesTheProtocolHeader() {
        val r = upgradeRequest("wss://192.168.1.76:47323/api/ttys/t1/live?pass=abc&width=80&height=24")
        assertEquals(Caller.PROTOCOL.toString(), r.header(Caller.PROTOCOL_HEADER))
        assertEquals("/api/ttys/t1/live", r.url.encodedPath)
        assertEquals("abc", r.url.queryParameter("pass"))
    }
}

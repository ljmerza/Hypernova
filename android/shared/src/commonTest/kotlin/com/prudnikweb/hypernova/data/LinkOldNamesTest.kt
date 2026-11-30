package com.prudnikweb.hypernova.data

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the server says in the old (protocol 1) names is no longer read, nor matched. */
class LinkOldNamesTest : LinkHarness() {

    @Test
    fun theOldHeartbeat_isNotAnswered_andGoesToReadLikeAnyMessage() {
        val s = server()
        val l = link(pairing(s.base))
        connect(l, s)
        s.ws().send("{\"t\":\"ping\",\"v\":\"old\"}")
        s.ws().send("{\"topic\":\"beat.sent\"}")
        pump("the pong") { s.received.isNotEmpty() }
        assertEquals(listOf("{\"topic\":\"beat.returned\"}"), s.received.toList())
        assertEquals(listOf("old"), events.messages.toList())
    }

    @Test
    fun theOldCertificateCause_isAPlain401_andUnpairs() {
        val s = server()
        s.snapshot = { s.refuse(401, "device_cert_required") }
        val l = link(pairing(s.base))
        l.start()
        pump("unpaired") { l.link.condition == ReachState.Unenrolled }
        assertEquals(0, s.certCount())
    }

    @Test
    fun anOldStyleOverview_isNotRead() {
        val s = server()
        s.snapshot = {
            LinkFakeServer.json(
                JSONObject().put("mac", JSONObject().put("id", "mac-9").put("name", "Old name"))
                    .put("sessions", JSONArray().put(JSONObject().put("id", "s1"))).toString(),
            )
        }
        val l = link(pairing(s.base))
        connect(l, s)
        val snap = events.snapshots.single()
        assertTrue(snap.computer.name != "Old name")
        assertTrue(snap.chats.isEmpty())
    }

    @Test
    fun anOldStyleSwitchQuestion_isNotRead() {
        val old = JSONObject().put(
            "error",
            JSONObject().put("code", "confirm_switch").put("message", "Switch now?").put("title", "Switch agent")
                .put("warning", JSONArray().put("loses context")),
        ).toString()
        // The old refusal shape carries no cause the app can see: not a switch question at all.
        assertNull(SwitchAsked.of(Caller.refusalOf(409, old)))
        // Old field names inside the new refusal: the question is asked, without the old title or warning.
        val mixed = JSONObject().put(
            "refusal",
            JSONObject().put("cause", "confirm_switch").put("sentence", "Switch now?").put("title", "Switch agent")
                .put("warning", JSONArray().put("loses context")),
        ).toString()
        val asked = SwitchAsked.of(Caller.refusalOf(409, mixed))
        assertNotNull(asked)
        assertEquals("Switch now?", asked!!.message)
        assertNull(asked.title)
        assertEquals(emptyList<String>(), asked.warning)
        // And the new names, through the same reading, are read.
        val fresh = JSONObject().put(
            "refusal",
            JSONObject().put("cause", "confirm_switch").put("sentence", "Switch now?").put("heading", "Switch agent")
                .put("caution", JSONArray().put("loses context")),
        ).toString()
        val read = SwitchAsked.of(Caller.refusalOf(409, fresh))!!
        assertEquals("Switch agent", read.title)
        assertEquals(listOf("loses context"), read.warning)
        assertEquals(Issue.HostFault, Caller.refusalOf(409, fresh).issue)
    }
}

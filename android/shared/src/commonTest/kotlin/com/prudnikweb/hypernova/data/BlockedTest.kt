package com.prudnikweb.hypernova.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * A session's Blocked tab (docs/PROTOCOL.md, "Blocked calls"; data/Blocked.kt): the count on the
 * session, and the list as the Mac sends it, read with defaults; an older Mac reads as nothing blocked.
 */
class BlockedTest {
    private fun session(extra: String) = Wire.session(JSONObject("""{"ref":"s1","heading":"t","workFolder":"/p/alpha","condition":"resting"$extra}"""))

    @Test fun theCountIsOnTheSession() {
        assertEquals(3, session(""","blockedCalls":3""").blockedCalls)
        assertEquals(0, session("").blockedCalls)
    }

    @Test fun readsTheListNewestFirst() {
        val list = BlockedWire.list(
            JSONObject(
                """{"stoppedCalls":[
                {"ref":"b1","chatRef":"s1","function":"Bash","aim":"git push origin main","toolArgs":{"command":"git push origin main"},"cause":"auto_mode","because":"Pushes to the default branch","moment":1000,"callRef":"toolu_1"},
                {"ref":"b2","chatRef":"s1","function":"WebFetch","aim":"https://example.com","cause":"owner_gone","because":null,"moment":2000,"callRef":null},
                {"chatRef":"s1","function":"Bash"}
                ]}""",
            ),
        )
        assertEquals(listOf("b2", "b1"), list.map { it.id })
        assertEquals(BlockedCall.AWAY, list[0].reason)
        assertNull(list[0].why)
        assertEquals("Pushes to the default branch", list[1].why)
        assertEquals("git push origin main", list[1].target)
    }

    @Test fun anOlderMacSendsNone() {
        assertEquals(emptyList<BlockedCall>(), BlockedWire.list(JSONObject("{}")))
    }
}

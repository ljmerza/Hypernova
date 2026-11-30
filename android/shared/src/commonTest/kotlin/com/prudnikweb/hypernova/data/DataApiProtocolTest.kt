package com.prudnikweb.hypernova.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DataApiProtocolTest {

    @Test fun snapshotReadsThroughTheseReaders() {
        val o = JSONObject(
            """{
              "computer": {"ref": "m1", "handle": "Studio"},
              "chats": [
                {"ref": "s1", "workFolder": "/w/p", "backendRef": "or",
                 "heldUp": {"cause": "backend", "content": "Out of credit", "pickUp": {"condition": "scheduled", "moment": 5000, "actor": "claude", "canAbort": true}}},
                {"ref": "s2", "heldUp": {"cause": "cap_hit", "pickUp": {"condition": ""}}}
              ],
              "backends": [
                {"ref": "or", "handle": "OpenRouter", "category": "openrouter", "secretStored": true,
                 "standing": {"condition": "credit_out", "content": "No credit", "beganTime": 10, "spendCap": true},
                 "credit": {"leftOver": 1.5, "spentToday": 0.25, "verifiedTime": 11}},
                {"ref": "anthropic", "handle": "Claude", "shipped": true, "standing": {"content": "no state"}}
              ],
              "codex": {"present": true, "isOn": true, "linked": false, "release": "0.50.0",
                        "identity": {"loggedIn": true, "variety": "chatgpt", "tier": "plus"},
                        "allowance": {"shortWindow": {"percentUsed": 3}, "capped": false}}
            }""",
        )
        val snap = Decode.overview(o)
        val s1 = snap.chats[0]
        assertEquals(PickUp("scheduled", 5000L, true, true, false, null), s1.heldUp!!.pickUp)
        assertNull(snap.chats[1].heldUp!!.pickUp)
        val p = snap.backends[0]
        assertEquals(BackendStatus("credit_out", "No credit", 10L, null, true), p.standing)
        assertEquals(Credit(1.5, 0.25, null, null, 11L, null), p.credit)
        assertNull(snap.backends[1].standing)
        assertNull(snap.backends[1].credit)
        assertEquals(
            CodexFacts(true, true, false, "0.50.0", identity = CodexIdentity(true, "chatgpt", "plus"), allowance = CodexAllowance(Bucket(3.0, 0), null, false, null)),
            snap.codex,
        )
    }

    @Test fun snapshotWithoutCodex() {
        assertNull(Decode.overview(JSONObject("""{"codex": null}""")).codex)
        assertNull(Decode.overview(JSONObject()).codex)
    }
}

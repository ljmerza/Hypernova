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
        val snap = Wire.snapshot(o)
        val s1 = snap.sessions[0]
        assertEquals(Resume("scheduled", 5000L, true, true, false, null), s1.blocked!!.resume)
        assertNull(snap.sessions[1].blocked!!.resume)
        val p = snap.providers[0]
        assertEquals(ProviderStatus("credit_out", "No credit", 10L, null, true), p.status)
        assertEquals(Balance(1.5, 0.25, null, null, 11L, null), p.balance)
        assertNull(snap.providers[1].status)
        assertNull(snap.providers[1].balance)
        assertEquals(
            CodexState(true, true, false, "0.50.0", account = CodexAccount(true, "chatgpt", "plus"), usage = CodexUsage(Window(3.0, 0), null, false, null)),
            snap.codex,
        )
    }

    @Test fun snapshotWithoutCodex() {
        assertNull(Wire.snapshot(JSONObject("""{"codex": null}""")).codex)
        assertNull(Wire.snapshot(JSONObject()).codex)
    }
}

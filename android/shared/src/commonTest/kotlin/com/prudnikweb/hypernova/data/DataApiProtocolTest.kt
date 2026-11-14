package com.prudnikweb.hypernova.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DataApiProtocolTest {

    @Test fun snapshotReadsThroughTheseReaders() {
        val o = JSONObject(
            """{
              "mac": {"id": "m1", "name": "Studio"},
              "sessions": [
                {"id": "s1", "cwd": "/w/p", "providerId": "or",
                 "blocked": {"kind": "provider", "text": "Out of credit", "resume": {"state": "armed", "at": 5000, "by": "claude", "canCancel": true}}},
                {"id": "s2", "blocked": {"kind": "limit", "resume": {"state": ""}}}
              ],
              "providers": [
                {"id": "or", "name": "OpenRouter", "kind": "openrouter", "hasKey": true,
                 "status": {"state": "no_credit", "text": "No credit", "since": 10, "budget": true},
                 "balance": {"remaining": 1.5, "usedToday": 0.25, "checkedAt": 11}},
                {"id": "anthropic", "name": "Claude", "builtIn": true, "status": {"text": "no state"}}
              ],
              "codex": {"available": true, "enabled": true, "connected": false, "version": "0.50.0",
                        "account": {"signedIn": true, "type": "chatgpt", "planType": "plus"},
                        "usage": {"fiveHour": {"pct": 3}, "limited": false}}
            }""",
        )
        val snap = Wire.snapshot(o)
        val s1 = snap.sessions[0]
        assertEquals(Resume("armed", 5000L, true, true, false, null), s1.blocked!!.resume)
        assertNull(snap.sessions[1].blocked!!.resume)
        val p = snap.providers[0]
        assertEquals(ProviderStatus("no_credit", "No credit", 10L, null, true), p.status)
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

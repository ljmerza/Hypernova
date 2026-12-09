package com.prudnikweb.hypernova.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Isolated sessions' data (data/Isolated.kt; docs/PROTOCOL.md, "Isolated sessions"): read as sent, asked as the server takes it. */
class IsolatedTest {
    @Test fun sessionIsolationIsReadAndAnythingElseIsNone() {
        val i = Isolation.read(JSONObject("""{"network":"lan","directories":[{"location":"/p","isWritable":true},{"location":"/n","isWritable":false},{"location":""}]}"""))!!
        assertTrue(i.isLan)
        assertEquals(listOf(IsolatedFolder("/p", true), IsolatedFolder("/n", false)), i.directories)
        assertEquals(listOf(IsolatedFolder("/n", false)), i.extras)
        assertNull(Isolation.read(null))
        assertNull(Isolation.read("lan"))
        assertNull(Isolation.read(JSONObject("""{"network":"wifi","directories":[]}""")))
    }

    @Test fun anAskPutsExactlyTheStartsKeysWithTheConfirm() {
        val body = JSONObject().put("prompt", "x")
        IsolatedAsk(Isolation.LAN, listOf(IsolatedFolder("/n", false), IsolatedFolder("/w", true))).putInto(body)
        assertEquals(setOf("prompt", "isIsolated", "isolatedNetwork", "isolatedFolders", "confirmIsolated"), body.keys().asSequence().toSet())
        assertEquals(true, body.get("isIsolated"))
        assertEquals("lan", body.get("isolatedNetwork"))
        assertEquals(true, body.get("confirmIsolated"))
        val f = body.getJSONArray("isolatedFolders")
        assertEquals(2, f.length())
        assertEquals("/n", f.getJSONObject(0).getString("location"))
        assertEquals(false, f.getJSONObject(0).getBoolean("isWritable"))
        assertEquals(true, f.getJSONObject(1).getBoolean("isWritable"))
    }

    @Test fun extraFoldersAreReadOnlyByDefaultOnceEachAndCapped() {
        var a = IsolatedAsk()
        assertEquals(Isolation.INTERNET, a.network)
        a = a.withFolder("/a").withFolder("/a")
        assertEquals(listOf(IsolatedFolder("/a", false)), a.folders)
        a = a.writable("/a", true)
        assertTrue(a.folders.single().isWritable)
        for (i in 0 until 20) a = a.withFolder("/f$i")
        assertEquals(IsolatedAsk.FOLDERS_MAX, a.folders.size)
        assertFalse(a.canAddFolder)
        assertEquals(IsolatedAsk.FOLDERS_MAX - 1, a.withoutFolder("/a").folders.size)
    }

    @Test fun theTokenCommandIsTheServersWhileNoTokenIsStoredAndNoneOnceItIs() {
        fun setup(condition: String, obstacle: String?) = IsolatedSetup.read(
            JSONObject().put("isReady", obstacle == null).put("obstacle", obstacle).put(
                "fields",
                org.json.JSONArray().put(JSONObject().put("field", "token").put("widget", "status").put("condition", condition).put("invocation", "hypernova isolated token --setup")),
            ),
        )
        val missing = setup("absent", IsolatedSetup.TOKEN_MISSING)
        assertEquals("hypernova isolated token --setup", missing.tokenCommand)
        assertTrue(missing.needsToken)
        assertEquals("hypernova isolated token --setup", setup("absent", "isolated_off").tokenCommand)
        assertFalse(setup("absent", "isolated_off").needsToken)
        assertNull(setup("stored", null).tokenCommand)
        assertFalse(setup("stored", null).needsToken)
    }

    @Test fun anEndCheckWithNothingFoundIsEmpty() {
        val c = EndCheck.read(JSONObject("""{"ref":"r","endedTime":5,"cause":"closed","directories":[{"location":"/p","quarantined":[],"putBack":[],"stripped":[],"outsideLinks":[],"specials":[],"watchedChanges":[],"claudeMdChanges":[],"isCut":false}]}"""))!!
        assertTrue(c.isEmpty)
        assertNull(EndCheck.read(JSONObject("""{"endedTime":5}""")))
    }
}

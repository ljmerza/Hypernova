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

    @Test fun aStartThatWaitsIsReadAsSentWithItsPlaceInWordsAndItsFolderByName() {
        val list = QueuedStart.readAll(JSONObject("""{"queue":[
            {"id":"q-a","folder":"/home/me/Projects/app","task":"Tidy the parser","queuedTime":5,"place":1},
            {"id":"","folder":"/x","task":"no id","queuedTime":6,"place":2},
            {"id":"q-b","folder":"/home/me/other/","task":"","queuedTime":7,"place":2},
            {"id":"q-c","queuedTime":8,"place":3},
            "text"]}"""))
        assertEquals("one with no id or no folder is left out", listOf("q-a", "q-b"), list.map { it.id })
        assertEquals(QueuedStart("q-a", "/home/me/Projects/app", "Tidy the parser", 5, 1), list[0])
        assertEquals("app", list[0].folderName)
        assertEquals("a trailing slash is no name", "other", list[1].folderName)
        assertEquals("2nd", list[1].placeWords)
        assertEquals(emptyList<QueuedStart>(), QueuedStart.readAll(JSONObject("{}")))
    }

    @Test fun placesAreSaidAsOrdinals() {
        val said = listOf(1, 2, 3, 4, 10, 11, 12, 13, 21, 22, 23, 50, 101, 111).map { QueuedStart.ordinal(it) }
        assertEquals(listOf("1st", "2nd", "3rd", "4th", "10th", "11th", "12th", "13th", "21st", "22nd", "23rd", "50th", "101st", "111th"), said)
    }

    private fun limitSetup(vararg fields: JSONObject) =
        IsolatedSetup.read(JSONObject().put("isReady", true).put("fields", org.json.JSONArray().apply { fields.forEach { put(it) } }))

    private fun limit(setTo: Any?, stops: List<Any> = listOf(1, 3, 5, 10, "unlimited"), widget: String = "stops") =
        JSONObject().put("field", "isolatedCommandLimit").put("heading", "Isolated sessions at once").put("widget", widget)
            .put("stops", org.json.JSONArray(stops)).also { if (setTo != null) it.put("setTo", setTo) }

    @Test fun theLimitsStopsAndTheOneInForceAreReadAsTextWhetherTheServerSendsNumbersOrWords() {
        for ((sent, index) in listOf<Pair<Any, Int>>(1 to 0, 3 to 1, 5 to 2, 10 to 3, "unlimited" to 4)) {
            val f = limitSetup(limit(sent)).commandLimit!!
            assertEquals(listOf("1", "3", "5", "10", "unlimited"), f.stops)
            assertEquals(index, f.stopIndex)
            assertEquals(sent.toString(), f.stop)
        }
    }

    @Test fun aServerWithNoLimitFieldOrAnUnreadableOneShowsNoSlider() {
        // An older server has no such field at all.
        assertNull(limitSetup(JSONObject().put("field", "isolated").put("widget", "toggle").put("setTo", true)).commandLimit)
        // A stop in force that isn't one of its stops, or none, or another widget: nothing to put a slider on.
        assertNull(limitSetup(limit(4)).commandLimit)
        assertNull(limitSetup(limit(null)).commandLimit)
        assertNull(limitSetup(limit("Unlimited")).commandLimit)
        assertNull(limitSetup(limit(3, widget = "toggle")).commandLimit)
        assertNull(limitSetup(limit(true)).commandLimit)
    }

    @Test fun whatAgentsAreToldIsReadAsItsChoicesAndAnOlderServerHasNone() {
        val choices = org.json.JSONArray()
            .put(JSONObject().put("value", "off").put("heading", "Off").put("about", "Nothing."))
            .put(JSONObject().put("value", "always").put("heading", "Always").put("about", "Always.").put("needs", "Turn it on first."))
            .put(JSONObject().put("heading", "no value"))
        fun field(setTo: Any) = JSONObject().put("field", "isolatedNoteMode").put("widget", "choice").put("setTo", setTo).put("choices", choices)
        val f = limitSetup(field("off")).noteChoice!!
        assertEquals("off", f.stop)
        assertEquals(listOf(SetupChoice("off", "Off", "Nothing."), SetupChoice("always", "Always", "Always.", "Turn it on first.")), f.choices)
        // A value that isn't among them, or an older server's switch alone: the switch, as before.
        assertNull(limitSetup(field("sometimes")).noteChoice)
        assertNull(limitSetup(JSONObject().put("field", "isolatedNote").put("widget", "toggle").put("setTo", true)).noteChoice)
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

    // The state a server's settings row says (owner, 2026-12-09): off, on with its network, or on but not ready.
    @Test fun theStateIsOffOnWithItsNetworkOrNeedsSetUp() {
        fun setup(on: Boolean, ready: Boolean, lan: Boolean = false, obstacle: String? = if (ready) null else "isolated_token_missing") = IsolatedSetup.read(
            JSONObject().put("isReady", ready).put("obstacle", obstacle).put(
                "fields",
                org.json.JSONArray()
                    .put(JSONObject().put("field", "isolated").put("widget", "toggle").put("setTo", on))
                    .put(JSONObject().put("field", "isolatedLocalNetwork").put("widget", "toggle").put("setTo", lan)),
            ),
        )
        assertEquals(IsolatedState.OFF, setup(on = false, ready = false, obstacle = "isolated_off").state)
        // Off wins over whatever else is missing.
        assertEquals(IsolatedState.OFF, setup(on = false, ready = false).state)
        assertEquals(IsolatedState.NEEDS_SETUP, setup(on = true, ready = false).state)
        assertEquals(IsolatedState.ON_INTERNET, setup(on = true, ready = true).state)
        assertEquals(IsolatedState.ON_LAN, setup(on = true, ready = true, lan = true).state)
        // A description without the switch: the server's own word, isolated_off, says it's off; ready says it's on.
        val bare = IsolatedSetup(isReady = false, obstacle = "isolated_off", guidance = null, fields = emptyList())
        assertEquals(IsolatedState.OFF, bare.state)
        assertEquals(IsolatedState.ON_INTERNET, bare.copy(isReady = true, obstacle = null).state)
    }

    @Test fun anEndCheckWithNothingFoundIsEmpty() {
        val c = EndCheck.read(JSONObject("""{"ref":"r","endedTime":5,"cause":"closed","directories":[{"location":"/p","quarantined":[],"putBack":[],"stripped":[],"outsideLinks":[],"specials":[],"watchedChanges":[],"claudeMdChanges":[],"isCut":false}]}"""))!!
        assertTrue(c.isEmpty)
        assertNull(EndCheck.read(JSONObject("""{"endedTime":5}""")))
    }
}

package com.prudnikweb.hypernova.desktop

import com.prudnikweb.hypernova.data.later.LaterAgent
import com.prudnikweb.hypernova.data.later.SendWhen
import com.prudnikweb.hypernova.data.later.parseWaitingItems
import com.prudnikweb.hypernova.ui.later.parseLaterFiles
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

/** What the server really sends for messages waiting to go (protocol/fixtures), read by the send-later controls. */
class LaterContractTest {
    private fun fixture(name: String) = JSONObject(File("../../protocol/fixtures/$name.json").readText())

    @Test fun theListReadsEveryItem() {
        val items = parseWaitingItems(fixture("rest-deferred").getJSONArray("scheduled").toString())
        assertEquals(2, items.size)
        assertIs<SendWhen.At>(items[0].whenToSend)
        assertIs<SendWhen.Repeat>(items[1].whenToSend)
    }

    @Test fun aNewSessionItemReadsItsFolderAndHasNoSession() {
        val item = parseWaitingItems("[${fixture("rest-deferred-new-session").getJSONObject("planned")}]").single()
        assertEquals(null, item.sessionId)
        assertEquals("later-folder", item.newSession?.folderName)
        assertEquals("plan", item.newSession?.permissionMode)
        assertEquals(LaterAgent.Claude, item.newSession?.agent)
        assertEquals(null, item.lastSessionId)
        assertIs<SendWhen.Repeat>(item.whenToSend)
    }

    @Test fun anExistingSessionItemHasNoNewSession() {
        val items = parseWaitingItems(fixture("rest-deferred").getJSONArray("scheduled").toString())
        assertEquals(listOf(null, null), items.map { it.newSession })
        assertEquals(true, items.all { it.sessionId != null })
    }

    @Test fun theLiveMessageReadsANewSession() {
        val items = parseWaitingItems(fixture("ws-deferred-new-session").getJSONArray("scheduled").toString())
        assertEquals(true, items.any { it.newSession != null })
    }

    @Test fun aMessageWithFilesReadsItsWordsAndItsFiles() {
        val items = fixture("rest-deferred-files").getJSONObject("planned").toString().let { parseWaitingItems("[$it]") }
        assertEquals("Read these.", items.single().text, "the words, no mention")
        val files = parseLaterFiles(JSONArray().put(fixture("rest-deferred-files").getJSONObject("planned")).toString())[items.single().id]
        assertEquals(listOf("shot.png", "notes.txt"), files?.map { it.name })
        assertEquals(true, files!![0].picture, "a picture is known as one")
        assertEquals(true, files[1].byteCount > 0)
    }

    @Test fun aMessageOfFilesAloneHasBlankWordsAndItsFile() {
        val item = parseWaitingItems("[${fixture("rest-deferred-files-only").getJSONObject("planned")}]").single()
        assertEquals("", item.text)
        assertEquals(listOf("shot.png"), parseLaterFiles(JSONArray().put(fixture("rest-deferred-files-only").getJSONObject("planned")).toString())[item.id]?.map { it.name })
    }

    @Test fun anEditThatRemovedAFileReadsWhatStayed() {
        val item = fixture("rest-deferred-file-removed").getJSONObject("planned")
        assertEquals(listOf("notes.txt"), parseLaterFiles(JSONArray().put(item).toString()).values.single().map { it.name })
    }

    @Test fun aMessageOfWordsAloneReadsAsHavingNoFiles() {
        val first = fixture("rest-deferred").getJSONArray("scheduled").getJSONObject(0)
        assertEquals(emptyList(), parseLaterFiles(JSONArray().put(first).toString())[first.getString("ref")])
    }

    @Test fun whatIsNotAListOfMessagesHasNoFiles() {
        assertEquals(emptyMap(), parseLaterFiles("not json"))
    }

    @Test fun theLiveMessageReadsToo() {
        assertEquals(true, parseWaitingItems(fixture("ws-deferred").getJSONArray("scheduled").toString()).isNotEmpty())
    }
}

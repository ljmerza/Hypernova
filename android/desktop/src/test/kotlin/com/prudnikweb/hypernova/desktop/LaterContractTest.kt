package com.prudnikweb.hypernova.desktop

import com.prudnikweb.hypernova.data.later.SendWhen
import com.prudnikweb.hypernova.data.later.parseWaitingItems
import org.json.JSONObject
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

/** What the server really sends for messages waiting to go (protocol/fixtures), read by the send-later controls. */
class LaterContractTest {
    private fun fixture(name: String) = JSONObject(File("../../protocol/fixtures/$name.json").readText())

    @Test fun theListReadsEveryItem() {
        val items = parseWaitingItems(fixture("rest-deferred").getJSONArray("items").toString())
        assertEquals(2, items.size)
        assertIs<SendWhen.At>(items[0].whenToSend)
        assertIs<SendWhen.Repeat>(items[1].whenToSend)
    }

    @Test fun theLiveMessageReadsToo() {
        assertEquals(true, parseWaitingItems(fixture("ws-deferred").getJSONArray("items").toString()).isNotEmpty())
    }
}

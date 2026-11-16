package com.prudnikweb.hypernova.data

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatWireTodosTest {
    private fun fixture(name: String) = JSONObject(javaClass.classLoader!!.getResource("fixtures/$name")!!.readText())

    private fun todos(json: String) = ChatRepo.parseTodos(JSONObject(json))

    private fun status(word: String?): TodoStatus {
        val e = JSONObject().put("text", "t")
        if (word != null) e.put("status", word)
        return ChatRepo.parseTodos(JSONObject().put("todos", JSONArray().put(e))).single().status
    }

    @Test fun fixtureInFull() {
        assertEquals(
            listOf(
                Todo("1", "Trim the input", "Trimming the input", TodoStatus.Done),
                Todo("2", "Run the tests", "Running the tests", TodoStatus.Active),
                Todo("3", "Update the docs", "Updating the docs", TodoStatus.Pending),
            ),
            ChatRepo.parseTodos(fixture("rest-session-todos.json")),
        )
    }

    @Test fun statusWords() {
        assertEquals(TodoStatus.Done, status("completed"))
        assertEquals(TodoStatus.Active, status("in_progress"))
        assertEquals(TodoStatus.Pending, status("pending"))
    }

    @Test fun unknownAndMissingStatusArePending() {
        assertEquals(TodoStatus.Pending, status("blocked"))
        assertEquals(TodoStatus.Pending, status(null))
        assertEquals(TodoStatus.Pending, todos("""{"todos":[{"text":"t","status":null}]}""").single().status)
    }

    @Test fun statusIsCaseSensitive() {
        assertEquals(TodoStatus.Pending, status("Completed"))
        assertEquals(TodoStatus.Pending, status("IN_PROGRESS"))
        assertEquals(TodoStatus.Pending, status(" completed"))
    }

    @Test fun blankAndMissingTextsSkippedButPositionsCount() {
        val list = todos(
            """{"todos":[{"text":"  "},{"id":"x"},{"text":null},{"text":""},{"text":"fifth"},{"id":"own","text":"sixth"}]}""",
        )
        assertEquals(listOf("4", "own"), list.map { it.id })
        assertEquals(listOf("fifth", "sixth"), list.map { it.text })
    }

    @Test fun nonObjectEntriesSkippedButCounted() {
        val list = todos("""{"todos":["text",42,null,[1],{"text":"real"}]}""")
        assertEquals(listOf(Todo("4", "real", null, TodoStatus.Pending)), list)
    }

    @Test fun missingIdIsPosition() {
        val list = todos("""{"todos":[{"text":"a"},{"text":"b","id":null},{"text":"c","id":7}]}""")
        assertEquals(listOf("0", "1", "7"), list.map { it.id })
    }

    @Test fun blankAndNullActive() {
        val list = todos("""{"todos":[{"text":"a","active":"  "},{"text":"b","active":null},{"text":"c"},{"text":"d","active":" Doing "}]}""")
        assertEquals(listOf(null, null, null, " Doing "), list.map { it.active })
    }

    @Test fun noListGivesEmpty() {
        assertTrue(todos("{}").isEmpty())
        assertTrue(todos("""{"todos": null}""").isEmpty())
        assertTrue(todos("""{"todos": {"text":"a"}}""").isEmpty())
        assertTrue(todos("""{"todos": "a"}""").isEmpty())
        assertTrue(todos("""{"todos": []}""").isEmpty())
    }

    @Test fun textKeptUntrimmed() {
        val t = todos("""{"todos":[{"text":"  spaced out \n"}]}""").single()
        assertEquals("  spaced out \n", t.text)
        assertNull(t.active)
    }

    @Test fun updatedAtIgnored() {
        assertEquals(todos("""{"todos":[{"text":"a"}]}"""), todos("""{"todos":[{"text":"a"}],"updatedAt":5}"""))
    }
}

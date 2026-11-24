package com.prudnikweb.hypernova.data

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatWireTodosTest {
    /** `rest-session-todos.json` in the new names (as in `wire2/fixtures-new/`), built inline. */
    private val fixtureJson = """{"checklist":[
        {"ref":"1","content":"Trim the input","ongoing":"Trimming the input","standing":"completed"},
        {"ref":"2","content":"Run the tests","ongoing":"Running the tests","standing":"in_progress"},
        {"ref":"3","content":"Update the docs","ongoing":"Updating the docs","standing":"pending"}],
        "revisedTime":1800000000000}"""

    private fun todos(json: String) = ChatRepo.parseTodos(JSONObject(json))

    private fun status(word: String?): TodoStatus {
        val e = JSONObject().put("content", "t")
        if (word != null) e.put("standing", word)
        return ChatRepo.parseTodos(JSONObject().put("checklist", JSONArray().put(e))).single().status
    }

    @Test fun fixtureInFull() {
        assertEquals(
            listOf(
                Todo("1", "Trim the input", "Trimming the input", TodoStatus.Done),
                Todo("2", "Run the tests", "Running the tests", TodoStatus.Active),
                Todo("3", "Update the docs", "Updating the docs", TodoStatus.Pending),
            ),
            ChatRepo.parseTodos(JSONObject(fixtureJson)),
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
        assertEquals(TodoStatus.Pending, todos("""{"checklist":[{"content":"t","standing":null}]}""").single().status)
    }

    @Test fun statusIsCaseSensitive() {
        assertEquals(TodoStatus.Pending, status("Completed"))
        assertEquals(TodoStatus.Pending, status("IN_PROGRESS"))
        assertEquals(TodoStatus.Pending, status(" completed"))
    }

    @Test fun blankAndMissingTextsSkippedButPositionsCount() {
        val list = todos(
            """{"checklist":[{"content":"  "},{"ref":"x"},{"content":null},{"content":""},{"content":"fifth"},{"ref":"own","content":"sixth"}]}""",
        )
        assertEquals(listOf("4", "own"), list.map { it.id })
        assertEquals(listOf("fifth", "sixth"), list.map { it.text })
    }

    @Test fun nonObjectEntriesSkippedButCounted() {
        val list = todos("""{"checklist":["content",42,null,[1],{"content":"real"}]}""")
        assertEquals(listOf(Todo("4", "real", null, TodoStatus.Pending)), list)
    }

    @Test fun missingIdIsPosition() {
        val list = todos("""{"checklist":[{"content":"a"},{"content":"b","ref":null},{"content":"c","ref":7}]}""")
        assertEquals(listOf("0", "1", "7"), list.map { it.id })
    }

    @Test fun blankAndNullActive() {
        val list = todos("""{"checklist":[{"content":"a","ongoing":"  "},{"content":"b","ongoing":null},{"content":"c"},{"content":"d","ongoing":" Doing "}]}""")
        assertEquals(listOf(null, null, null, " Doing "), list.map { it.active })
    }

    @Test fun noListGivesEmpty() {
        assertTrue(todos("{}").isEmpty())
        assertTrue(todos("""{"checklist": null}""").isEmpty())
        assertTrue(todos("""{"checklist": {"content":"a"}}""").isEmpty())
        assertTrue(todos("""{"checklist": "a"}""").isEmpty())
        assertTrue(todos("""{"checklist": []}""").isEmpty())
    }

    @Test fun textKeptUntrimmed() {
        val t = todos("""{"checklist":[{"content":"  spaced out \n"}]}""").single()
        assertEquals("  spaced out \n", t.text)
        assertNull(t.active)
    }

    @Test fun updatedAtIgnored() {
        assertEquals(todos("""{"checklist":[{"content":"a"}]}"""), todos("""{"checklist":[{"content":"a"}],"revisedTime":5}"""))
    }

    @Test fun oldNamesNoLongerRead() {
        assertTrue(todos("""{"todos":[{"id":"1","text":"Trim the input","active":"Trimming","status":"completed"}]}""").isEmpty())
        // Old entry keys under the new list name: no text, so nothing is read.
        assertTrue(todos("""{"checklist":[{"id":"1","text":"Trim the input","active":"Trimming","status":"completed"}]}""").isEmpty())
        // Only the new text: the old id, active and status aren't read.
        assertEquals(
            listOf(Todo("0", "Trim the input", null, TodoStatus.Pending)),
            todos("""{"checklist":[{"id":"1","content":"Trim the input","active":"Trimming","status":"completed"}]}"""),
        )
    }
}

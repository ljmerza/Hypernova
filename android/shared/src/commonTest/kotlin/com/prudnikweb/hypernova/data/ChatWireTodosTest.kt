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

    private fun todos(json: String) = ChatCalls.readTasks(JSONObject(json))

    private fun status(word: String?): TaskStatus {
        val e = JSONObject().put("content", "t")
        if (word != null) e.put("standing", word)
        return ChatCalls.readTasks(JSONObject().put("checklist", JSONArray().put(e))).single().standing
    }

    @Test fun fixtureInFull() {
        assertEquals(
            listOf(
                Task("1", "Trim the input", "Trimming the input", TaskStatus.Finished),
                Task("2", "Run the tests", "Running the tests", TaskStatus.Ongoing),
                Task("3", "Update the docs", "Updating the docs", TaskStatus.Awaiting),
            ),
            ChatCalls.readTasks(JSONObject(fixtureJson)),
        )
    }

    @Test fun statusWords() {
        assertEquals(TaskStatus.Finished, status("completed"))
        assertEquals(TaskStatus.Ongoing, status("in_progress"))
        assertEquals(TaskStatus.Awaiting, status("pending"))
    }

    @Test fun unknownAndMissingStatusArePending() {
        assertEquals(TaskStatus.Awaiting, status("blocked"))
        assertEquals(TaskStatus.Awaiting, status(null))
        assertEquals(TaskStatus.Awaiting, todos("""{"checklist":[{"content":"t","standing":null}]}""").single().standing)
    }

    @Test fun statusIsCaseSensitive() {
        assertEquals(TaskStatus.Awaiting, status("Completed"))
        assertEquals(TaskStatus.Awaiting, status("IN_PROGRESS"))
        assertEquals(TaskStatus.Awaiting, status(" completed"))
    }

    @Test fun blankAndMissingTextsSkippedButPositionsCount() {
        val list = todos(
            """{"checklist":[{"content":"  "},{"ref":"x"},{"content":null},{"content":""},{"content":"fifth"},{"ref":"own","content":"sixth"}]}""",
        )
        assertEquals(listOf("4", "own"), list.map { it.ref })
        assertEquals(listOf("fifth", "sixth"), list.map { it.content })
    }

    @Test fun nonObjectEntriesSkippedButCounted() {
        val list = todos("""{"checklist":["content",42,null,[1],{"content":"real"}]}""")
        assertEquals(listOf(Task("4", "real", null, TaskStatus.Awaiting)), list)
    }

    @Test fun missingIdIsPosition() {
        val list = todos("""{"checklist":[{"content":"a"},{"content":"b","ref":null},{"content":"c","ref":7}]}""")
        assertEquals(listOf("0", "1", "7"), list.map { it.ref })
    }

    @Test fun blankAndNullActive() {
        val list = todos("""{"checklist":[{"content":"a","ongoing":"  "},{"content":"b","ongoing":null},{"content":"c"},{"content":"d","ongoing":" Doing "}]}""")
        assertEquals(listOf(null, null, null, " Doing "), list.map { it.ongoing })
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
        assertEquals("  spaced out \n", t.content)
        assertNull(t.ongoing)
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
            listOf(Task("0", "Trim the input", null, TaskStatus.Awaiting)),
            todos("""{"checklist":[{"id":"1","content":"Trim the input","active":"Trimming","status":"completed"}]}"""),
        )
    }
}

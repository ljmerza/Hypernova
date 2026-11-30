package com.prudnikweb.hypernova.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Claude Code's checklists in a terminal ("3 new MCP servers found in this project", AskUserQuestion with
 * multiSelect): the daemon sends each row's tick as `checked` and the submit item's place as `submit`
 * (owner, 2026-11-09). An older daemon sends neither, and the menu is a single pick as before.
 */
class TermMenuChecklistTest {
    private fun menu(options: String, extra: String = "") = Decode.chat(
        JSONObject(
            """{"ref":"s1","workFolder":"/p","condition":"your_turn","tty":{"ref":"t1","computerCols":0,"handsetCols":1},
            "dialog":{"ref":"m1","heading":"3 new MCP servers found in this project","mainText":["Select any you wish to enable."],
            "alternatives":$options,"caret":0,"beyondShown":false,"backOut":false,"alternate":null,"permission":null,"pages":null$extra}}""",
        ),
    ).dialog!!

    @Test fun readsTheTicksAndTheSubmitItem() {
        val m = menu(
            """[{"caption":"alpha","subline":null,"selected":false,"ticked":true},{"caption":"bravo","subline":null,"selected":false,"ticked":false},
            {"caption":"Enable selected","subline":null,"selected":false}]""",
            ""","submit":2""",
        )
        assertTrue(m.checklist)
        assertEquals(listOf(true, false, null), m.alternatives.map { it.checked })
        assertEquals(2, m.submit)
        assertNull(TerminalAsk.of(m))
    }

    @Test fun anOlderDaemonsMenuIsASinglePick() {
        val m = menu("""[{"caption":"[✔] alpha","subline":null,"selected":false},{"caption":"[✔] bravo","subline":"Enable selected","selected":false}]""")
        assertFalse(m.checklist)
        assertNull(m.submit)
        assertEquals(listOf(null, null), m.alternatives.map { it.checked })
    }

    @Test fun aSubmitPastTheOptionsIsNone() {
        assertNull(menu("""[{"caption":"a","ticked":true},{"caption":"b","ticked":false}]""", ""","submit":5""").submit)
        assertNull(menu("""[{"caption":"a","ticked":true},{"caption":"b","ticked":false}]""", ""","submit":null""").submit)
    }
}

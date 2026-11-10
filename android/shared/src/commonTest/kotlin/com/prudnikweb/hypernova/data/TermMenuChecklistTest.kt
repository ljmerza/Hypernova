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
    private fun menu(options: String, extra: String = "") = Wire.session(
        JSONObject(
            """{"id":"s1","cwd":"/p","state":"needs_you","term":{"id":"t1","mac":0,"phone":1},
            "menu":{"id":"m1","title":"3 new MCP servers found in this project","body":["Select any you wish to enable."],
            "options":$options,"cursor":0,"more":false,"cancel":false,"alt":null,"permission":null,"steps":null$extra}}""",
        ),
    ).menu!!

    @Test fun readsTheTicksAndTheSubmitItem() {
        val m = menu(
            """[{"label":"alpha","detail":null,"current":false,"checked":true},{"label":"bravo","detail":null,"current":false,"checked":false},
            {"label":"Enable selected","detail":null,"current":false}]""",
            ""","submit":2""",
        )
        assertTrue(m.checklist)
        assertEquals(listOf(true, false, null), m.options.map { it.checked })
        assertEquals(2, m.submit)
        assertNull(TerminalAsk.of(m))
    }

    @Test fun anOlderDaemonsMenuIsASinglePick() {
        val m = menu("""[{"label":"[✔] alpha","detail":null,"current":false},{"label":"[✔] bravo","detail":"Enable selected","current":false}]""")
        assertFalse(m.checklist)
        assertNull(m.submit)
        assertEquals(listOf(null, null), m.options.map { it.checked })
    }

    @Test fun aSubmitPastTheOptionsIsNone() {
        assertNull(menu("""[{"label":"a","checked":true},{"label":"b","checked":false}]""", ""","submit":5""").submit)
        assertNull(menu("""[{"label":"a","checked":true},{"label":"b","checked":false}]""", ""","submit":null""").submit)
    }
}

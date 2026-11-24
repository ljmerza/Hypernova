package com.prudnikweb.hypernova.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * AskUserQuestion's form of several questions in a terminal (an ask handed back): the daemon sends
 * its tabs as `menu.steps`, which the menu card draws as Back, the questions and Submit, Next
 * (owner, 2026-10-31). It's still a menu card, never an approval.
 */
class TermMenuStepsTest {
    private fun menu(extra: String) = Wire.session(
        JSONObject(
            """{"ref":"s1","workFolder":"/p","condition":"your_turn","tty":{"ref":"t1","computerCols":0,"handsetCols":1},
            "dialog":{"ref":"q1","heading":"Which versioning scheme should releases use?","mainText":[],
            "alternatives":[{"caption":"Semver","subline":"MAJOR.MINOR.PATCH"},{"caption":"CalVer"},{"caption":"Type something."},{"caption":"Chat about this"}],
            "caret":0,"beyondShown":false,"backOut":true,"alternate":null,"permission":null$extra}}""",
        ),
    ).menu

    @Test fun aTerminalShowingClaudeCodesOwnSignInSaysSoAndAnOlderDaemonDoesnt() {
        fun session(extra: String) = Wire.session(JSONObject("""{"ref":"s1","workFolder":"/p","condition":"your_turn","tty":{"ref":"t1","computerCols":0,"handsetCols":1}$extra}"""))
        assertEquals(true, session(""","loginScreen":true""").loginScreen)
        assertEquals(false, session(""","loginScreen":false""").loginScreen)
        assertEquals(false, session("").loginScreen)
    }

    @Test fun readsTheTabs() {
        val m = menu(""","pages":{"captions":["Versioning","First version"],"repliedTo":[true,false]}""")!!
        assertEquals(TermMenu.Steps(listOf("Versioning", "First version"), listOf(true, false)), m.steps)
        assertNull(TerminalAsk.of(m))
    }

    @Test fun noStepsFromAnOlderDaemonOrAnotherMenu() {
        assertNull(menu("")!!.steps)
        assertNull(menu(""","pages":null""")!!.steps)
        assertNull(menu(""","pages":{"captions":[]}""")!!.steps)
        // Answered missing: none ticked.
        assertEquals(listOf(false, false), menu(""","pages":{"captions":["A","B"]}""")!!.steps!!.answered)
    }
}

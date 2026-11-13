package com.prudnikweb.hypernova.data

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** Command-name rules, seen through both typed() and lead(). */
class SlashNameTest {
    private fun isName(word: String): Boolean {
        val t = CommandRun.typed(word)
        val l = CommandRun.lead(word)
        val viaTyped = t != null
        val viaLead = l != null && word != "/"
        assertEquals(viaTyped, viaLead, "typed and lead disagree on $word")
        if (viaTyped) assertEquals(word, t!!.name)
        return viaTyped
    }

    @Test fun validNames() {
        for (w in listOf("/model", "/add-dir", "/telegram:access", "/v2.1", "/a", "/9", "/Z")) {
            assertEquals(true, isName(w), w)
        }
    }

    @Test fun eachPunctuationMark() {
        for (w in listOf("/a_b", "/a.b", "/a:b", "/a-b", "/a_", "/a.", "/a:", "/a-")) {
            assertEquals(true, isName(w), w)
        }
    }

    @Test fun invalidNames() {
        for (w in listOf("/", "/-x", "/_x", "/.x", "/:x", "/Users/me/shot.png", "/é", "/model,", "/a!", "/a/b", "//", "/café")) {
            assertEquals(false, isName(w), w)
        }
    }

    @Test fun nonAsciiLetter() {
        assertNull(CommandRun.typed("/é"))
        assertNull(CommandRun.typed("/ñame"))
        assertNull(CommandRun.typed("/naïve"))
        assertNull(CommandRun.lead("/é"))
        assertNull(CommandRun.lead("/Σ"))
    }

    @Test fun pathIsNotCommand() {
        assertNull(CommandRun.typed("/Users/me/shot.png what's this"))
        assertNotNull(CommandRun.typed("/v2.1 x"))
    }
}

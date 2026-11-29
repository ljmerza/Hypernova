package com.prudnikweb.hypernova.data

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** Command-name rules, seen through both fromText() and nameRange(). */
class SlashNameTest {
    private fun isName(word: String): Boolean {
        val t = ShortcutCall.fromText(word)
        val l = ShortcutCall.nameRange(word)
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
        assertNull(ShortcutCall.fromText("/é"))
        assertNull(ShortcutCall.fromText("/ñame"))
        assertNull(ShortcutCall.fromText("/naïve"))
        assertNull(ShortcutCall.nameRange("/é"))
        assertNull(ShortcutCall.nameRange("/Σ"))
    }

    @Test fun pathIsNotCommand() {
        assertNull(ShortcutCall.fromText("/Users/me/shot.png what's this"))
        assertNotNull(ShortcutCall.fromText("/v2.1 x"))
    }
}

package com.prudnikweb.hypernova.data.term

import kotlin.test.Test
import kotlin.test.assertEquals

class TermWordsTest {
    private val w = TermWords.default

    @Test fun subtitle() {
        assertEquals("80 by 24, open in a window too", terminalSubtitle(w, 80, 24, 1, "proj"))
        assertEquals("80 by 24", terminalSubtitle(w, 80, 24, 0, "proj"))
        assertEquals("Open in a window too", terminalSubtitle(w, null, null, 2, "proj"))
        assertEquals("Open in a window too", terminalSubtitle(w, 80, null, 2, "proj"))
        assertEquals("proj", terminalSubtitle(w, null, null, 0, "proj"))
        assertEquals("", terminalSubtitle(w, null, null, 0, null))
    }

    @Test fun subclassesChangeTheWords() {
        val fr = object : TermWords() {
            override val windowToo = "Aussi dans une fenêtre"
            override fun size(cols: Int, rows: Int) = "${cols}×$rows"
            override fun sizeAndWindow(size: String) = "$size, aussi dans une fenêtre"
            override val connecting = "Connexion…"
        }
        assertEquals("80×24", terminalSubtitle(fr, 80, 24, 0, null))
        assertEquals("80×24, aussi dans une fenêtre", terminalSubtitle(fr, 80, 24, 3, null))
        assertEquals("Aussi dans une fenêtre", terminalSubtitle(fr, null, null, 1, null))
        assertEquals("Connexion…", fr.connecting)
        assertEquals("Back", fr.back)
    }
}

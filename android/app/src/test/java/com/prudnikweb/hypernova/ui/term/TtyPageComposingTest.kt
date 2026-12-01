package com.prudnikweb.hypernova.ui.term

import com.prudnikweb.hypernova.data.term.TermKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Collects what a [TerminalKeyboard] sends. */
internal class Sink {
    val texts = mutableListOf<String>()
    val keys = mutableListOf<TermKey>()
    val keyboard = TerminalKeyboard({ texts += it }, { keys += it })
}

class TtyPageComposingTest {
    private val sink = Sink()
    private val kb = sink.keyboard

    @Test fun commitSendsAsTyped() {
        assertTrue(kb.commitText("ls\n"))
        assertEquals(listOf("ls\r"), sink.texts)
    }

    @Test fun commitDropsTheHeldWord() {
        kb.setComposingText("hel")
        kb.commitText("hello ")
        assertEquals(listOf("hello "), sink.texts)
        assertEquals("", kb.composing)
        kb.finishComposingText()
        assertEquals(listOf("hello "), sink.texts)
    }

    @Test fun commitNullOrEmptySendsNothing() {
        kb.setComposingText("abc")
        assertTrue(kb.commitText(null))
        assertTrue(kb.commitText(""))
        assertTrue(sink.texts.isEmpty())
        assertEquals("", kb.composing)
    }

    @Test fun setReplacesTheHeldWordAndSendsNothing() {
        assertTrue(kb.setComposingText("he"))
        assertTrue(kb.setComposingText("hex"))
        assertEquals("hex", kb.composing)
        assertTrue(kb.setComposingText(null))
        assertEquals("", kb.composing)
        assertTrue(sink.texts.isEmpty())
    }

    @Test fun finishSendsTheHeldWordOnce() {
        kb.setComposingText("echo\n")
        assertTrue(kb.finishComposingText())
        assertTrue(kb.finishComposingText())
        assertEquals(listOf("echo\r"), sink.texts)
        assertEquals("", kb.composing)
    }

    @Test fun finishWithNothingHeldSendsNothing() {
        assertTrue(kb.finishComposingText())
        assertTrue(sink.texts.isEmpty())
    }

    @Test fun deleteTrimsTheHeldWordAndSendsNothing() {
        kb.setComposingText("hello")
        assertTrue(kb.deleteSurroundingText(2, 0))
        assertEquals("hel", kb.composing)
        kb.deleteSurroundingText(0, 5)
        assertEquals("he", kb.composing)
        kb.deleteSurroundingText(10, 0)
        assertEquals("", kb.composing)
        assertTrue(sink.texts.isEmpty())
    }

    @Test fun deleteIgnoresCharactersAfter() {
        kb.setComposingText("abc")
        kb.deleteSurroundingText(1, 7)
        assertEquals("ab", kb.composing)
    }

    @Test fun deleteWithNothingHeldSendsDels() {
        assertTrue(kb.deleteSurroundingText(3, 0))
        assertEquals(listOf("\u007f\u007f\u007f"), sink.texts)
    }

    @Test fun deleteWithBeforeZeroOrLessSendsOne() {
        kb.deleteSurroundingText(0, 0)
        kb.deleteSurroundingText(-4, 2)
        assertEquals(listOf("\u007f", "\u007f"), sink.texts)
    }

    @Test fun deleteAfterTheWordIsGoneSendsDels() {
        kb.setComposingText("a")
        kb.deleteSurroundingText(1, 0)
        kb.deleteSurroundingText(1, 0)
        assertEquals(listOf("\u007f"), sink.texts)
    }

    @Test fun editorActionSendsReturn() {
        assertTrue(kb.performEditorAction())
        kb.setComposingText("x")
        kb.performEditorAction()
        assertEquals(listOf("\r", "\r"), sink.texts)
        assertEquals("x", kb.composing)
    }

    @Test fun neverAnEmptySend() {
        kb.commitText("")
        kb.commitText(null)
        kb.setComposingText("")
        kb.finishComposingText()
        kb.deliver(KeyOutcome.Text(""))
        kb.deliver(KeyOutcome.Swallowed)
        assertTrue(sink.texts.isEmpty())
        assertTrue(sink.keys.isEmpty())
    }

    @Test fun deliverRoutesOutcomes() {
        assertTrue(kb.deliver(KeyOutcome.Text("a")))
        assertTrue(kb.deliver(KeyOutcome.Arrow(TermKey.Left)))
        assertTrue(kb.deliver(KeyOutcome.Swallowed))
        assertEquals(false, kb.deliver(KeyOutcome.Platform))
        assertEquals(listOf("a"), sink.texts)
        assertEquals(listOf(TermKey.Left), sink.keys)
    }
}

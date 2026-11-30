package com.prudnikweb.hypernova.data

import com.prudnikweb.hypernova.data.Callout.Display
import com.prudnikweb.hypernova.data.Callout.Hidden
import com.prudnikweb.hypernova.data.Callout.REVERT_MS
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class HelperRulesAttentionTest {
    private val t0 = 1_000_000L
    private val empty: Map<String, Hidden> = emptyMap()

    @Test fun neverSwipedShowsCard() {
        assertEquals(Display.Panel, Callout.display(empty, "signin", "out", t0))
        val other = Callout.wave(empty, "provider", "down", t0)
        assertEquals(Display.Panel, Callout.display(other, "signin", "out", t0))
    }

    @Test fun justSwipedOffersUndo() {
        val g = Callout.wave(empty, "signin", "out", t0)
        assertEquals(Display.Revert, Callout.display(g, "signin", "out", t0))
        assertEquals(Display.Revert, Callout.display(g, "signin", "out", t0 + 1))
        assertEquals(Display.Revert, Callout.display(g, "signin", "out", t0 + REVERT_MS - 1))
    }

    @Test fun exactlyAtUndoMsShowsNothing() {
        val g = Callout.wave(empty, "signin", "out", t0)
        assertEquals(Display.Blank, Callout.display(g, "signin", "out", t0 + REVERT_MS))
        assertEquals(Display.Blank, Callout.display(g, "signin", "out", t0 + REVERT_MS + 1))
        assertEquals(Display.Blank, Callout.display(g, "signin", "out", t0 + 10 * REVERT_MS))
    }

    @Test fun settledAtOnceShowsNothingWhateverTheTime() {
        val g = Callout.fix(Callout.wave(empty, "signin", "out", t0), "signin")
        assertEquals(Hidden("out", t0, true), g["signin"])
        for (now in listOf(t0 - 5_000L, t0, t0 + 1, t0 + REVERT_MS - 1, t0 + REVERT_MS, t0 + 100 * REVERT_MS)) {
            assertEquals("at $now", Display.Blank, Callout.display(g, "signin", "out", now))
        }
    }

    @Test fun clockSetBackCountsAsLessThanUndoMs() {
        val g = Callout.wave(empty, "signin", "out", t0)
        assertEquals(Display.Revert, Callout.display(g, "signin", "out", t0 - 1))
        assertEquals(Display.Revert, Callout.display(g, "signin", "out", t0 - 10 * REVERT_MS))
        assertEquals(Display.Revert, Callout.display(g, "signin", "out", 0L))
    }

    @Test fun undoBringsTheCardBack() {
        val g = Callout.wave(empty, "signin", "out", t0)
        val back = Callout.revert(g, "signin")
        assertFalse(back.containsKey("signin"))
        assertEquals(Display.Panel, Callout.display(back, "signin", "out", t0 + 1))
        // undo after settling also brings it back
        val settledBack = Callout.revert(Callout.fix(g, "signin"), "signin")
        assertEquals(Display.Panel, Callout.display(settledBack, "signin", "out", t0 + REVERT_MS))
    }

    @Test fun undoWithoutEntryLeavesContentAlone() {
        val g = Callout.wave(empty, "a", "x", t0)
        assertEquals(g, Callout.revert(g, "b"))
        assertEquals(empty, Callout.revert(empty, "a"))
    }

    @Test fun changedStateShowsCardThenForgetChangedDropsEntry() {
        val g = Callout.fix(Callout.wave(empty, "provider", "codex:down", t0), "provider")
        // a new message: the card shows, while the entry is still there
        assertEquals(Display.Panel, Callout.display(g, "provider", "codex:slow", t0 + REVERT_MS))
        assertTrue(g.containsKey("provider"))
        // the old message back without forgetting stays hidden
        assertEquals(Display.Blank, Callout.display(g, "provider", "codex:down", t0 + REVERT_MS))
        val forgot = Callout.dropChanged(g, "provider", "codex:slow")
        assertFalse(forgot.containsKey("provider"))
        // now the old state shows again too
        assertEquals(Display.Panel, Callout.display(forgot, "provider", "codex:down", t0 + REVERT_MS))
    }

    @Test fun forgetChangedReturnsSameMapWhenNothingToDo() {
        val g = Callout.wave(empty, "provider", "down", t0)
        assertSame(g, Callout.dropChanged(g, "provider", "down"))
        assertSame(g, Callout.dropChanged(g, "other", "anything"))
        assertSame(empty, Callout.dropChanged(empty, "provider", "down"))
    }

    @Test fun settleReturnsSameMapWithoutEntry() {
        val g = Callout.wave(empty, "provider", "down", t0)
        assertSame(g, Callout.fix(g, "other"))
        assertSame(empty, Callout.fix(empty, "provider"))
    }

    @Test fun settleKeepsStateAndAt() {
        val g = Callout.wave(empty, "a", "x", t0)
        val s = Callout.fix(g, "a")
        assertEquals(Hidden("x", t0, true), s["a"])
        assertEquals(1, s.size)
    }

    @Test fun dismissReplacesEarlierEntryAndResetsSettled() {
        val first = Callout.fix(Callout.wave(empty, "net", "unreachable", t0), "net")
        val later = t0 + 50_000L
        val again = Callout.wave(first, "net", "slow", later)
        assertEquals(Hidden("slow", later, false), again["net"])
        assertEquals(1, again.size)
        assertEquals(Display.Revert, Callout.display(again, "net", "slow", later + 1))
        // same state swiped again also starts a fresh Undo window
        val same = Callout.wave(first, "net", "unreachable", later)
        assertEquals(Hidden("unreachable", later), same["net"])
        assertEquals(Display.Revert, Callout.display(same, "net", "unreachable", later))
    }

    @Test fun severalIdsAreIndependent() {
        var g = empty
        g = Callout.wave(g, "signin", "out", t0)
        g = Callout.wave(g, "provider", "down", t0 + 1_000L)
        g = Callout.wave(g, "net", "unreachable", t0 + 2_000L)
        g = Callout.fix(g, "provider")
        assertEquals(Hidden("out", t0), g["signin"])
        assertEquals(Hidden("down", t0 + 1_000L, true), g["provider"])
        assertEquals(Hidden("unreachable", t0 + 2_000L), g["net"])

        val now = t0 + REVERT_MS + 500L
        assertEquals(Display.Blank, Callout.display(g, "signin", "out", now))
        assertEquals(Display.Blank, Callout.display(g, "provider", "down", now))
        assertEquals(Display.Revert, Callout.display(g, "net", "unreachable", now))
        assertEquals(Display.Panel, Callout.display(g, "account", "anything", now))

        val undone = Callout.revert(g, "signin")
        assertEquals(g - "signin", undone)
        val forgot = Callout.dropChanged(g, "net", "ok")
        assertEquals(g - "net", forgot)
        val settled = Callout.fix(g, "net")
        assertEquals(g["signin"], settled["signin"])
        assertEquals(g["provider"], settled["provider"])
        assertEquals(Hidden("unreachable", t0 + 2_000L, true), settled["net"])
    }

    @Test fun givenMapIsNeverChanged() {
        val base = Callout.wave(Callout.wave(empty, "a", "x", t0), "b", "y", t0 + 1)
        val mutable = HashMap(base)
        val copy = HashMap(mutable)

        Callout.display(mutable, "a", "x", t0)
        Callout.wave(mutable, "a", "z", t0 + 9)
        Callout.wave(mutable, "c", "w", t0 + 9)
        Callout.revert(mutable, "a")
        Callout.fix(mutable, "b")
        Callout.dropChanged(mutable, "a", "changed")
        assertEquals(copy, mutable)

        val baseCopy = LinkedHashMap(base)
        Callout.wave(base, "a", "z", t0 + 9)
        Callout.revert(base, "b")
        Callout.fix(base, "a")
        Callout.dropChanged(base, "b", "changed")
        assertEquals(baseCopy, base)
    }
}

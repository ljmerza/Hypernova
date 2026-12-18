package com.prudnikweb.hypernova.data

import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue

/**
 * What Home's note about the tips reads, apart from any screen: the tips' ids, which of them are unseen, what the note says for its
 * dismissal, and a ledger of what's seen kept in one string of a [Prefs] (the desktop's; the phone keeps its own as a set).
 */
class TipsNoteTest {
    @Test fun theIdsAreNamedAndNoneIsRepeated() {
        assertTrue(TipIds.all.isNotEmpty())
        assertTrue(TipIds.all.none { it.isBlank() })
        assertEquals(TipIds.all.size, TipIds.all.toSet().size)
    }

    @Test fun unseenKeepsTheListsOrderAndIgnoresWhatIsGone() {
        assertEquals(listOf("b", "d"), tipsUnseen(listOf("a", "b", "c", "d"), setOf("a", "c", "gone")))
        assertEquals(emptyList<String>(), tipsUnseen(listOf("a"), setOf("a")))
    }

    @Test fun theNotesStateDoesNotDependOnTheOrder() {
        assertEquals(tipsNoteState(listOf("b", "a")), tipsNoteState(listOf("a", "b")))
        assertEquals("a,b", tipsNoteState(listOf("b", "a")))
        assertEquals("", tipsNoteState(emptyList()))
    }

    @Test fun aFreshLedgerHasEveryTipUnseen() {
        assertEquals(TipIds.all, PrefsTipsLedger(ChatPrefs()).unseen())
    }

    @Test fun whatIsSeenStaysSeenForANewLedgerOverTheSamePrefs() {
        val prefs = ChatPrefs()
        PrefsTipsLedger(prefs).see(TipIds.all.take(3))
        assertEquals(TipIds.all.drop(3), PrefsTipsLedger(prefs).unseen())
    }

    @Test fun seeingMoreAddsToWhatWasSeenAndIdsItDoesntKnowAreHarmless() {
        val ledger = PrefsTipsLedger(ChatPrefs())
        ledger.see(listOf(TipIds.all[0]))
        ledger.see(listOf(TipIds.all[1], "not-a-tip"))
        assertEquals(TipIds.all.drop(2), ledger.unseen())
    }

    @Test fun aTipAddedLaterBringsTheNoteBack() {
        val prefs = ChatPrefs()
        PrefsTipsLedger(prefs, listOf("a", "b")).see(listOf("a", "b"))
        assertEquals(emptyList<String>(), PrefsTipsLedger(prefs, listOf("a", "b")).unseen())
        assertEquals(listOf("c"), PrefsTipsLedger(prefs, listOf("a", "b", "c")).unseen())
    }
}

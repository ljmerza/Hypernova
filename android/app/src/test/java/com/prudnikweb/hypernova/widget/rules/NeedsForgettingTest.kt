package com.prudnikweb.hypernova.widget.rules

import org.junit.Assert.assertEquals
import org.junit.Test

class NeedsForgettingTest {
    @Test fun nothingIsForgottenUntilEveryHubHasSynced() {
        val done = setOf("a1", "m1")
        assertEquals(done, AnswerMemory.keep(done, allSynced = false, stillAsked = emptySet()))
    }

    @Test fun keptWhileAnApprovalOrAMenuStillHasIt() {
        val done = setOf("a1", "m1", "gone")
        assertEquals(setOf("a1", "m1"), AnswerMemory.keep(done, allSynced = true, stillAsked = setOf("a1", "m1", "other")))
    }

    @Test fun allForgottenWhenNothingHasThem() {
        assertEquals(emptySet<String>(), AnswerMemory.keep(setOf("a1"), allSynced = true, stillAsked = emptySet()))
    }
}

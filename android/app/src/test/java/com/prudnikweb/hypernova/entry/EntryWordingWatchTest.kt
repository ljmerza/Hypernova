package com.prudnikweb.hypernova.entry

import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class EntryWordingWatchTest {
    @Test
    fun theFirstValueIsNotAChange() = runTest {
        assertEquals(emptyList<String>(), flowOf("darwin").changesAfterFirst().toList())
    }

    @Test
    fun laterChangesAreSeenOnce() = runTest {
        assertEquals(listOf("linux", "darwin"), flowOf("darwin", "darwin", "linux", "linux", "darwin").changesAfterFirst().toList())
    }
}

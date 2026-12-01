package com.prudnikweb.hypernova.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

class SettingsJumpTest {
    @Before
    fun clean() {
        SettingsLink.request("x", "s", 0L)
        SettingsLink.served()
    }

    @Test
    fun freshFromTheAskThroughTenSeconds() {
        SettingsLink.request(SettingsLink.DOCUMENTS, "srv", 1_000L)
        assertEquals("files", SettingsLink.due(1_000L))
        assertEquals("files", SettingsLink.due(6_000L))
        assertEquals("files", SettingsLink.due(11_000L))
    }

    @Test
    fun staleJustAfterTenSeconds() {
        SettingsLink.request(SettingsLink.DOCUMENTS, "srv", 1_000L)
        assertNull(SettingsLink.due(11_001L))
    }

    @Test
    fun notFreshBeforeTheAsk() {
        SettingsLink.request(SettingsLink.DOCUMENTS, "srv", 1_000L)
        assertNull(SettingsLink.due(999L))
    }

    @Test
    fun wantedDoesNotConsume() {
        SettingsLink.request(SettingsLink.SERVER, null, 0L)
        assertEquals("mac", SettingsLink.due(1L))
        assertEquals("mac", SettingsLink.due(2L))
        assertEquals("mac", SettingsLink.prompted)
    }

    @Test
    fun shownClearsAskedKeepsServer() {
        SettingsLink.request(SettingsLink.DOCUMENTS, "srv", 0L)
        SettingsLink.served()
        assertNull(SettingsLink.prompted)
        assertEquals("srv", SettingsLink.server)
        assertNull(SettingsLink.due(1L))
    }

    @Test
    fun secondShowReplacesFirst() {
        SettingsLink.request(SettingsLink.DOCUMENTS, "a", 0L)
        SettingsLink.request(SettingsLink.SERVER, "b", 5_000L)
        assertEquals("mac", SettingsLink.prompted)
        assertEquals("b", SettingsLink.server)
        // The time is the second ask's: still fresh 12 s after the first.
        assertEquals("mac", SettingsLink.due(12_000L))
        assertNull(SettingsLink.due(15_001L))
    }

    @Test
    fun serverDefaultsToNull() {
        SettingsLink.request(SettingsLink.DOCUMENTS, "a", 0L)
        SettingsLink.request(SettingsLink.DOCUMENTS)
        assertNull(SettingsLink.server)
        assertEquals("files", SettingsLink.due())
    }

    @Test
    fun nothingAskedNothingWanted() {
        assertNull(SettingsLink.prompted)
        assertNull(SettingsLink.due(0L))
    }
}

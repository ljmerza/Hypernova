package com.prudnikweb.hypernova.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

class SettingsJumpTest {
    @Before
    fun clean() {
        SettingsLink.show("x", "s", 0L)
        SettingsLink.shown()
    }

    @Test
    fun freshFromTheAskThroughTenSeconds() {
        SettingsLink.show(SettingsLink.FILES, "srv", 1_000L)
        assertEquals("files", SettingsLink.wanted(1_000L))
        assertEquals("files", SettingsLink.wanted(6_000L))
        assertEquals("files", SettingsLink.wanted(11_000L))
    }

    @Test
    fun staleJustAfterTenSeconds() {
        SettingsLink.show(SettingsLink.FILES, "srv", 1_000L)
        assertNull(SettingsLink.wanted(11_001L))
    }

    @Test
    fun notFreshBeforeTheAsk() {
        SettingsLink.show(SettingsLink.FILES, "srv", 1_000L)
        assertNull(SettingsLink.wanted(999L))
    }

    @Test
    fun wantedDoesNotConsume() {
        SettingsLink.show(SettingsLink.SERVER, null, 0L)
        assertEquals("mac", SettingsLink.wanted(1L))
        assertEquals("mac", SettingsLink.wanted(2L))
        assertEquals("mac", SettingsLink.asked)
    }

    @Test
    fun shownClearsAskedKeepsServer() {
        SettingsLink.show(SettingsLink.FILES, "srv", 0L)
        SettingsLink.shown()
        assertNull(SettingsLink.asked)
        assertEquals("srv", SettingsLink.server)
        assertNull(SettingsLink.wanted(1L))
    }

    @Test
    fun secondShowReplacesFirst() {
        SettingsLink.show(SettingsLink.FILES, "a", 0L)
        SettingsLink.show(SettingsLink.SERVER, "b", 5_000L)
        assertEquals("mac", SettingsLink.asked)
        assertEquals("b", SettingsLink.server)
        // The time is the second ask's: still fresh 12 s after the first.
        assertEquals("mac", SettingsLink.wanted(12_000L))
        assertNull(SettingsLink.wanted(15_001L))
    }

    @Test
    fun serverDefaultsToNull() {
        SettingsLink.show(SettingsLink.FILES, "a", 0L)
        SettingsLink.show(SettingsLink.FILES)
        assertNull(SettingsLink.server)
        assertEquals("files", SettingsLink.wanted())
    }

    @Test
    fun nothingAskedNothingWanted() {
        assertNull(SettingsLink.asked)
        assertNull(SettingsLink.wanted(0L))
    }
}

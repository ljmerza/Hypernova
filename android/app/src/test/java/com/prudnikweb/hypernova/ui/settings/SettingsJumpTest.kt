package com.prudnikweb.hypernova.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

class SettingsJumpTest {
    @Before
    fun clean() {
        SettingsJump.show("x", "s", 0L)
        SettingsJump.shown()
    }

    @Test
    fun freshFromTheAskThroughTenSeconds() {
        SettingsJump.show(SettingsJump.FILES, "srv", 1_000L)
        assertEquals("files", SettingsJump.wanted(1_000L))
        assertEquals("files", SettingsJump.wanted(6_000L))
        assertEquals("files", SettingsJump.wanted(11_000L))
    }

    @Test
    fun staleJustAfterTenSeconds() {
        SettingsJump.show(SettingsJump.FILES, "srv", 1_000L)
        assertNull(SettingsJump.wanted(11_001L))
    }

    @Test
    fun notFreshBeforeTheAsk() {
        SettingsJump.show(SettingsJump.FILES, "srv", 1_000L)
        assertNull(SettingsJump.wanted(999L))
    }

    @Test
    fun wantedDoesNotConsume() {
        SettingsJump.show(SettingsJump.SERVER, null, 0L)
        assertEquals("mac", SettingsJump.wanted(1L))
        assertEquals("mac", SettingsJump.wanted(2L))
        assertEquals("mac", SettingsJump.asked)
    }

    @Test
    fun shownClearsAskedKeepsServer() {
        SettingsJump.show(SettingsJump.FILES, "srv", 0L)
        SettingsJump.shown()
        assertNull(SettingsJump.asked)
        assertEquals("srv", SettingsJump.server)
        assertNull(SettingsJump.wanted(1L))
    }

    @Test
    fun secondShowReplacesFirst() {
        SettingsJump.show(SettingsJump.FILES, "a", 0L)
        SettingsJump.show(SettingsJump.SERVER, "b", 5_000L)
        assertEquals("mac", SettingsJump.asked)
        assertEquals("b", SettingsJump.server)
        // The time is the second ask's: still fresh 12 s after the first.
        assertEquals("mac", SettingsJump.wanted(12_000L))
        assertNull(SettingsJump.wanted(15_001L))
    }

    @Test
    fun serverDefaultsToNull() {
        SettingsJump.show(SettingsJump.FILES, "a", 0L)
        SettingsJump.show(SettingsJump.FILES)
        assertNull(SettingsJump.server)
        assertEquals("files", SettingsJump.wanted())
    }

    @Test
    fun nothingAskedNothingWanted() {
        assertNull(SettingsJump.asked)
        assertNull(SettingsJump.wanted(0L))
    }
}

package com.prudnikweb.hypernova.data.web

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PageStateTest {
    private val first = "https://a.example/"

    @Test fun startsEmpty() {
        val s = PageState(first)
        assertEquals(first, s.address)
        assertEquals(0f, s.progress)
        assertNull(s.trouble)
        assertNull(s.ownTitle)
        assertFalse(s.canGoBack)
    }

    @Test fun loadStartedUpdatesAndClearsTrouble() {
        val s = PageState(first)
        s.failed(PageTrouble.TooSlow)
        s.loadStarted("https://a.example/2", canGoBack = true)
        assertNull(s.trouble)
        assertEquals("https://a.example/2", s.address)
        assertTrue(s.canGoBack)
        assertNull(s.ownTitle)
        s.loadStarted(null, canGoBack = false)
        assertEquals("https://a.example/2", s.address)
        assertFalse(s.canGoBack)
        s.loadStarted("  ", canGoBack = true)
        assertEquals("https://a.example/2", s.address)
        assertTrue(s.canGoBack)
    }

    @Test fun loadFinishedKeepsTrouble() {
        val s = PageState(first)
        s.loadStarted(first, false)
        s.failed(PageTrouble.NoAnswer)
        s.loadFinished("https://a.example/3", "Three", canGoBack = true)
        assertEquals(PageTrouble.NoAnswer, s.trouble)
        assertEquals("https://a.example/3", s.address)
        assertEquals("Three", s.ownTitle)
        assertTrue(s.canGoBack)
        s.loadFinished(null, null, canGoBack = false)
        assertEquals("https://a.example/3", s.address)
        assertNull(s.ownTitle)
        assertFalse(s.canGoBack)
        s.loadFinished("", "T", canGoBack = false)
        assertEquals("https://a.example/3", s.address)
        assertEquals("T", s.ownTitle)
    }

    @Test fun titleReceived() {
        val s = PageState(first)
        s.titleReceived("Hello")
        assertEquals("Hello", s.ownTitle)
        s.titleReceived(null)
        assertNull(s.ownTitle)
        assertEquals(first, s.address)
    }

    @Test fun progress() {
        val s = PageState(first)
        s.progressChanged(50)
        assertEquals(0.5f, s.progress)
        s.progressChanged(-5)
        assertEquals(0f, s.progress)
        s.progressChanged(250)
        assertEquals(1f, s.progress)
        s.progressChanged(100)
        assertEquals(1f, s.progress)
        s.progressChanged(1)
        assertEquals(0.01f, s.progress)
    }

    @Test fun failedAndClear() {
        val s = PageState(first)
        s.failed(PageTrouble.DevServerStopped(5173))
        assertEquals(PageTrouble.DevServerStopped(5173), s.trouble)
        s.failed(PageTrouble.Other)
        assertEquals(PageTrouble.Other, s.trouble)
        s.clearTrouble()
        assertNull(s.trouble)
        assertEquals(first, s.address)
    }
}

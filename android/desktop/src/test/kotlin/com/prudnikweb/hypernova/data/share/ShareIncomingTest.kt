package com.prudnikweb.hypernova.data.share

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ShareIncomingTest {
    @Test
    fun titleThenLink() {
        assertEquals("Parser notes\nhttps://example.com/p", sharedText(" Parser notes ", " https://example.com/p "))
    }

    @Test
    fun subjectAlreadyInBody() {
        assertEquals("See https://example.com", sharedText("See", "See https://example.com"))
        assertEquals("a Title here", sharedText("Title", "a Title here"))
    }

    @Test
    fun containmentIsCaseSensitive() {
        assertEquals("see\nSee https://example.com", sharedText("see", "See https://example.com"))
    }

    @Test
    fun nothingLeft() {
        assertNull(sharedText(null, "  "))
        assertNull(sharedText(null, null))
        assertNull(sharedText("", ""))
        assertNull(sharedText(" \n ", "\t"))
    }

    @Test
    fun onlyOne() {
        assertEquals("just body", sharedText(null, " just body "))
        assertEquals("just subject", sharedText(" just subject ", null))
        assertEquals("just subject", sharedText("just subject", "   "))
    }

    @Test
    fun equalSubjectAndBodyOnce() {
        assertEquals("same", sharedText("same", "same"))
    }

    @Test
    fun innerLinesKept() {
        assertEquals("T\nline 1\nline 2", sharedText("T", "\nline 1\nline 2\n"))
    }

    private val own = "app.example"

    @Test
    fun specExamples() {
        assertTrue(lentByAnotherApp("content", "other.files", own))
        assertFalse(lentByAnotherApp("content", "app.example.files", own))
        assertFalse(lentByAnotherApp("content", "0@app.example.files", own))
        assertFalse(lentByAnotherApp("content", "app.example.preview.x", own))
        assertFalse(lentByAnotherApp("file", null, own))
        assertFalse(lentByAnotherApp("https", "example.com", own))
    }

    @Test
    fun authorityEqualToOwnId() {
        assertFalse(lentByAnotherApp("content", "app.example", own))
    }

    @Test
    fun userBeforeAt() {
        assertTrue(lentByAnotherApp("content", "10@other.files", own))
        assertFalse(lentByAnotherApp("content", "x@y@app.example.files", own))
        assertTrue(lentByAnotherApp("content", "app.example@other.files", own))
        assertFalse(lentByAnotherApp("content", "10@", own))
    }

    @Test
    fun schemeMustBeExactlyContent() {
        assertFalse(lentByAnotherApp(null, "other.files", own))
        assertFalse(lentByAnotherApp("file", "other.files", own))
        assertFalse(lentByAnotherApp("FILE", "other.files", own))
        assertFalse(lentByAnotherApp("Content", "other.files", own))
        assertFalse(lentByAnotherApp("", "other.files", own))
    }

    @Test
    fun noAuthority() {
        assertFalse(lentByAnotherApp("content", null, own))
        assertFalse(lentByAnotherApp("content", "", own))
    }

    @Test
    fun ownIdOnlyAsAPrefix() {
        assertTrue(lentByAnotherApp("content", "com.other.app.example", own))
        assertTrue(lentByAnotherApp("content", "app.exampl", own))
    }
}

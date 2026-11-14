package com.prudnikweb.hypernova.data.selfupdate

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** After the replacement: the "updated" notification, said once. */
class SelfUpdateReplacedTest {
    private class Mark(var value: Int?) : HandOverMark {
        var takes = 0
        override fun store(versionCode: Int) {
            value = versionCode
        }

        override fun take(): Int? {
            takes++
            return value.also { value = null }
        }
    }

    private class Notice(var canPost: Boolean = true, var allowed: Boolean = true, var throws: Boolean = false) : UpdatedNotice {
        var posts = 0
        override fun canPost() = canPost
        override fun allowed() = allowed
        override fun post() {
            if (throws) throw SecurityException("no permission")
            posts++
        }
    }

    private val build = 100

    @Test
    fun allFourHolding_postsOnce_andASecondReplacementSaysNothing() {
        val mark = Mark(99)
        val notice = Notice()
        assertTrue(announceReplacement(mark, notice, build))
        assertEquals(1, notice.posts)
        assertNull(mark.value)

        assertFalse(announceReplacement(mark, notice, build))
        assertEquals(1, notice.posts)
        assertEquals(2, mark.takes)
    }

    @Test
    fun nothingStored_postsNothing() {
        val mark = Mark(null)
        val notice = Notice()
        assertFalse(announceReplacement(mark, notice, build))
        assertEquals(0, notice.posts)
        assertEquals(1, mark.takes)
    }

    @Test
    fun storedNotBelowThisBuild_postsNothing_andIsRemoved() {
        for (stored in listOf(100, 101)) {
            val mark = Mark(stored)
            val notice = Notice()
            assertFalse(announceReplacement(mark, notice, build))
            assertEquals(0, notice.posts)
            assertNull(mark.value)
        }
    }

    @Test
    fun cantPost_postsNothing_andIsRemoved() {
        val mark = Mark(99)
        val notice = Notice(canPost = false)
        assertFalse(announceReplacement(mark, notice, build))
        assertEquals(0, notice.posts)
        assertNull(mark.value)
    }

    @Test
    fun switchesOff_postsNothing_andIsRemoved() {
        val mark = Mark(99)
        val notice = Notice(allowed = false)
        assertFalse(announceReplacement(mark, notice, build))
        assertEquals(0, notice.posts)
        assertNull(mark.value)
    }

    @Test
    fun aFailureToPostIsIgnored() {
        val mark = Mark(99)
        val notice = Notice(throws = true)
        assertFalse(announceReplacement(mark, notice, build))
        assertNull(mark.value)
    }
}

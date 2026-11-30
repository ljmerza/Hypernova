package com.prudnikweb.hypernova.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionPickPathsTest {
    private fun p(path: String, at: Long?, name: String = path.trimEnd('/').substringAfterLast('/')) = Workspace(path, name, at, 0)

    @Test fun tildeTable() {
        val rows = listOf(
            "/Users/me/Programming/x" to "~/Programming/x",
            "/home/me/srv/app" to "~/srv/app",
            "/Users/me" to "~",
            "/Users/me/" to "~/",
            "/opt/thing" to "/opt/thing",
            "~/Usersfoo" to "~/Usersfoo",
            "/Users/" to "/Users/",
            "/homes/me/x" to "/homes/me/x",
        )
        for ((path, want) in rows) assertEquals(path, want, WorkspacePick.homeShort(path))
    }

    @Test fun tildeOddCases() {
        assertEquals("/Users", WorkspacePick.homeShort("/Users"))
        assertEquals("/home//x", WorkspacePick.homeShort("/home//x"))
        assertEquals("", WorkspacePick.homeShort(""))
        assertEquals("x/Users/me", WorkspacePick.homeShort("x/Users/me"))
        assertEquals("~/a/Users/b", WorkspacePick.homeShort("/Users/me/a/Users/b"))
    }

    @Test fun parentExamples() {
        assertEquals("~/Programming", WorkspacePick.above("/Users/me/Programming/hypernova"))
        assertEquals("~", WorkspacePick.above("/Users/me/dotfiles"))
        assertEquals("", WorkspacePick.above("/Users/me"))
        assertEquals("", WorkspacePick.above("/srv"))
        assertEquals("~/Programming", WorkspacePick.above("/Users/me/Programming/hypernova/"))
        assertEquals("/opt", WorkspacePick.above("/opt/thing//"))
        assertEquals("", WorkspacePick.above("/"))
    }

    @Test fun validNameExamples() {
        assertTrue(WorkspacePick.nameAllowed("my-app_2.0"))
        assertTrue(WorkspacePick.nameAllowed("_x"))
        assertTrue(WorkspacePick.nameAllowed("9"))
        assertTrue(WorkspacePick.nameAllowed("  app  "))
        for (bad in listOf("-x", "a b", "", "   ", ".hidden", "café", "a/b")) assertFalse(bad, WorkspacePick.nameAllowed(bad))
        assertTrue(WorkspacePick.nameAllowed("a".repeat(64)))
        assertFalse(WorkspacePick.nameAllowed("a".repeat(65)))
        assertTrue(WorkspacePick.nameAllowed(" " + "a".repeat(64) + " "))
    }

    @Test fun asNameExamples() {
        assertEquals("my-new-app", WorkspacePick.toName("  my new  app "))
        assertEquals("caf", WorkspacePick.toName("café/"))
        assertEquals("-x", WorkspacePick.toName("-x"))
        assertEquals("a-b", WorkspacePick.toName("a\t\n b"))
        assertEquals("", WorkspacePick.toName("   "))
        assertEquals("a".repeat(64), WorkspacePick.toName("a".repeat(70)))
        assertEquals(64, WorkspacePick.toName("  " + "b".repeat(64) + "  ").length)
    }

    @Test fun initialAskedPath() {
        val ps = listOf(p("/a/one", 1), p("/a/two", 5))
        assertEquals("/a/one", WorkspacePick.firstPick(ps, "/a/one", "/a/two"))
    }

    @Test fun initialAskedName() {
        val ps = listOf(p("/a/x", 1, "Alpha"), p("/b/x", 5, "Alpha"), p("/c", 9))
        assertEquals("/a/x", WorkspacePick.firstPick(ps, "Alpha", "/c"))
    }

    @Test fun initialAskedPathBeatsName() {
        val ps = listOf(p("/a/x", 1, "/b/y"), p("/b/y", 5))
        assertEquals("/b/y", WorkspacePick.firstPick(ps, "/b/y", null))
    }

    @Test fun initialAskedMissingFallsToLast() {
        val ps = listOf(p("/a", 1), p("/b", 5))
        assertEquals("/a", WorkspacePick.firstPick(ps, "/gone", "/a"))
    }

    @Test fun initialLastGoneFallsToMostRecent() {
        val ps = listOf(p("/a", 1), p("/b", 5), p("/c", null))
        assertEquals("/b", WorkspacePick.firstPick(ps, null, "/gone"))
    }

    @Test fun initialNothingEverActiveIsFirst() {
        val ps = listOf(p("/a", null), p("/b", null))
        assertEquals("/a", WorkspacePick.firstPick(ps, null, null))
    }

    @Test fun initialEqualTimesFirst() {
        val ps = listOf(p("/n", null), p("/a", 5), p("/b", 5))
        assertEquals("/a", WorkspacePick.firstPick(ps, null, null))
    }

    @Test fun initialNoProjects() {
        assertNull(WorkspacePick.firstPick(emptyList(), "/a", "/b"))
        assertNull(WorkspacePick.firstPick(emptyList(), null, null))
    }
}

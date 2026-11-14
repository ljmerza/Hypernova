package com.prudnikweb.hypernova.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionPickPathsTest {
    private fun p(path: String, at: Long?, name: String = path.trimEnd('/').substringAfterLast('/')) = Project(path, name, at, 0)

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
        for ((path, want) in rows) assertEquals(path, want, ProjectPick.tilde(path))
    }

    @Test fun tildeOddCases() {
        assertEquals("/Users", ProjectPick.tilde("/Users"))
        assertEquals("/home//x", ProjectPick.tilde("/home//x"))
        assertEquals("", ProjectPick.tilde(""))
        assertEquals("x/Users/me", ProjectPick.tilde("x/Users/me"))
        assertEquals("~/a/Users/b", ProjectPick.tilde("/Users/me/a/Users/b"))
    }

    @Test fun parentExamples() {
        assertEquals("~/Programming", ProjectPick.parent("/Users/me/Programming/hypernova"))
        assertEquals("~", ProjectPick.parent("/Users/me/dotfiles"))
        assertEquals("", ProjectPick.parent("/Users/me"))
        assertEquals("", ProjectPick.parent("/srv"))
        assertEquals("~/Programming", ProjectPick.parent("/Users/me/Programming/hypernova/"))
        assertEquals("/opt", ProjectPick.parent("/opt/thing//"))
        assertEquals("", ProjectPick.parent("/"))
    }

    @Test fun validNameExamples() {
        assertTrue(ProjectPick.validName("my-app_2.0"))
        assertTrue(ProjectPick.validName("_x"))
        assertTrue(ProjectPick.validName("9"))
        assertTrue(ProjectPick.validName("  app  "))
        for (bad in listOf("-x", "a b", "", "   ", ".hidden", "café", "a/b")) assertFalse(bad, ProjectPick.validName(bad))
        assertTrue(ProjectPick.validName("a".repeat(64)))
        assertFalse(ProjectPick.validName("a".repeat(65)))
        assertTrue(ProjectPick.validName(" " + "a".repeat(64) + " "))
    }

    @Test fun asNameExamples() {
        assertEquals("my-new-app", ProjectPick.asName("  my new  app "))
        assertEquals("caf", ProjectPick.asName("café/"))
        assertEquals("-x", ProjectPick.asName("-x"))
        assertEquals("a-b", ProjectPick.asName("a\t\n b"))
        assertEquals("", ProjectPick.asName("   "))
        assertEquals("a".repeat(64), ProjectPick.asName("a".repeat(70)))
        assertEquals(64, ProjectPick.asName("  " + "b".repeat(64) + "  ").length)
    }

    @Test fun initialAskedPath() {
        val ps = listOf(p("/a/one", 1), p("/a/two", 5))
        assertEquals("/a/one", ProjectPick.initial(ps, "/a/one", "/a/two"))
    }

    @Test fun initialAskedName() {
        val ps = listOf(p("/a/x", 1, "Alpha"), p("/b/x", 5, "Alpha"), p("/c", 9))
        assertEquals("/a/x", ProjectPick.initial(ps, "Alpha", "/c"))
    }

    @Test fun initialAskedPathBeatsName() {
        val ps = listOf(p("/a/x", 1, "/b/y"), p("/b/y", 5))
        assertEquals("/b/y", ProjectPick.initial(ps, "/b/y", null))
    }

    @Test fun initialAskedMissingFallsToLast() {
        val ps = listOf(p("/a", 1), p("/b", 5))
        assertEquals("/a", ProjectPick.initial(ps, "/gone", "/a"))
    }

    @Test fun initialLastGoneFallsToMostRecent() {
        val ps = listOf(p("/a", 1), p("/b", 5), p("/c", null))
        assertEquals("/b", ProjectPick.initial(ps, null, "/gone"))
    }

    @Test fun initialNothingEverActiveIsFirst() {
        val ps = listOf(p("/a", null), p("/b", null))
        assertEquals("/a", ProjectPick.initial(ps, null, null))
    }

    @Test fun initialEqualTimesFirst() {
        val ps = listOf(p("/n", null), p("/a", 5), p("/b", 5))
        assertEquals("/a", ProjectPick.initial(ps, null, null))
    }

    @Test fun initialNoProjects() {
        assertNull(ProjectPick.initial(emptyList(), "/a", "/b"))
        assertNull(ProjectPick.initial(emptyList(), null, null))
    }
}

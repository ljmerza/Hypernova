package com.prudnikweb.hypernova.data.share

import kotlin.test.Test
import kotlin.test.assertEquals

class ShareChoicesTest {
    private fun s(id: String, at: Long, ended: Boolean = false) = ShareSession(id, "n$id", "p$id", at, ended)
    private fun p(path: String, at: Long?) = ShareProject(path, "n$path", at, 1)

    @Test
    fun endedSessionsLeftOut() {
        val c = shareChoices(listOf(s("a", 1), s("b", 2, ended = true), s("c", 3)), emptyList())
        assertEquals(listOf("c", "a"), c.sessions.map { it.id })
    }

    @Test
    fun sessionsMostRecentFirstAtMostEight() {
        val sessions = (1..12).map { s("s$it", it.toLong()) }.shuffled(java.util.Random(4))
        val c = shareChoices(sessions, emptyList())
        assertEquals((12 downTo 5).map { "s$it" }, c.sessions.map { it.id })
    }

    @Test
    fun sessionTiesKeepOrder() {
        val c = shareChoices(listOf(s("x", 5), s("y", 7), s("z", 5), s("w", 5)), emptyList())
        assertEquals(listOf("y", "x", "z", "w"), c.sessions.map { it.id })
    }

    @Test
    fun projectsMostRecentFirstAtMostTen() {
        val projects = (1..14).map { p("/p$it", it.toLong()) }.reversed()
        val c = shareChoices(emptyList(), projects)
        assertEquals((14 downTo 5).map { "/p$it" }, c.projects.map { it.path })
    }

    @Test
    fun nullActivityCountsAsZeroAndTiesKeepOrder() {
        val c = shareChoices(emptyList(), listOf(p("/a", null), p("/b", 3), p("/c", 0), p("/d", null), p("/e", -1)))
        assertEquals(listOf("/b", "/a", "/c", "/d", "/e"), c.projects.map { it.path })
    }

    @Test
    fun emptyStaysEmpty() {
        val c = shareChoices(emptyList(), emptyList())
        assertEquals(emptyList(), c.sessions)
        assertEquals(emptyList(), c.projects)
    }

    @Test
    fun limitCountsOnlyOpenSessions() {
        val sessions = (1..8).map { s("open$it", it.toLong()) } + (1..5).map { s("ended$it", 100L + it, ended = true) }
        assertEquals(8, shareChoices(sessions, emptyList()).sessions.size)
        assertEquals(true, shareChoices(sessions, emptyList()).sessions.none { it.ended })
    }
}

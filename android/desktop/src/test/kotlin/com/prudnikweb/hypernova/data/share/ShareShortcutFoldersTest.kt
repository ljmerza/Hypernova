package com.prudnikweb.hypernova.data.share

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class ShareShortcutFoldersTest {
    private val projects = listOf(
        ShortcutProject("/p/app", "App", 10),
        ShortcutProject("/p/infra", "Infra", 50),
        ShortcutProject("/p/notes", "Notes", 5),
        ShortcutProject("/p/web", "Web", 40),
    )

    @Test
    fun specExample() {
        val sessions = listOf(
            ShortcutSession("/p/notes", "notes-session", 100),
            ShortcutSession("/tmp/scratch", "scratch", 90),
            ShortcutSession("/p/notes", "notes-again", 80),
            ShortcutSession(null, "nowhere", 70),
        )
        assertEquals(
            listOf(ShortcutFolder("/p/notes", "Notes"), ShortcutFolder("/p/infra", "Infra"), ShortcutFolder("/p/web", "Web")),
            shortcutFolders(sessions, projects),
        )
    }

    @Test
    fun noProjectsAnyFolderCounts() {
        assertEquals(
            listOf(ShortcutFolder("/tmp/scratch", "scratch")),
            shortcutFolders(listOf(ShortcutSession("/tmp/scratch", "scratch", 1)), emptyList()),
        )
    }

    @Test
    fun nothingAtAll() {
        assertEquals(emptyList(), shortcutFolders(emptyList(), emptyList()))
        assertEquals(emptyList(), shortcutFolders(listOf(ShortcutSession(null, "x", 1)), emptyList()))
    }

    @Test
    fun moreThanThreeSessions() {
        val sessions = (1..6).map { ShortcutSession("/s$it", "s$it", it.toLong()) }
        assertEquals(listOf("/s6", "/s5", "/s4"), shortcutFolders(sessions, emptyList()).map { it.path })
    }

    @Test
    fun moreThanThreeProjects() {
        val many = (1..6).map { ShortcutProject("/q$it", "Q$it", it.toLong()) }
        assertEquals(listOf("/q6", "/q5", "/q4"), shortcutFolders(emptyList(), many).map { it.path })
        assertEquals(listOf("Q6", "Q5", "Q4"), shortcutFolders(emptyList(), many).map { it.name })
    }

    @Test
    fun sessionsFirstThenProjects() {
        val sessions = listOf(ShortcutSession("/p/app", "a", 3))
        assertEquals(listOf("/p/app", "/p/infra", "/p/web"), shortcutFolders(sessions, projects).map { it.path })
    }

    @Test
    fun repeatsOnlyOnce() {
        val sessions = listOf(
            ShortcutSession("/a", "a", 9),
            ShortcutSession("/a", "a2", 8),
            ShortcutSession("/b", "b", 7),
            ShortcutSession("/a", "a3", 6),
            ShortcutSession("/c", "c", 5),
        )
        assertEquals(
            listOf(ShortcutFolder("/a", "a"), ShortcutFolder("/b", "b"), ShortcutFolder("/c", "c")),
            shortcutFolders(sessions, emptyList()),
        )
    }

    @Test
    fun projectAlreadyFromSessionNotRepeated() {
        val sessions = listOf(ShortcutSession("/p/infra", "x", 1))
        assertEquals(listOf("/p/infra", "/p/web", "/p/app"), shortcutFolders(sessions, projects).map { it.path })
    }

    @Test
    fun sessionNamedByItsProject() {
        val sessions = listOf(ShortcutSession("/p/web", "session-label", 1))
        assertEquals(ShortcutFolder("/p/web", "Web"), shortcutFolders(sessions, projects).first())
    }

    @Test
    fun sessionsOrderedByUpdateNotByListOrder() {
        val sessions = listOf(
            ShortcutSession("/old", "old", 1),
            ShortcutSession("/new", "new", 9),
        )
        assertEquals(listOf("/new", "/old"), shortcutFolders(sessions, emptyList()).map { it.path })
    }

    @Test
    fun projectTiesKeepOrder() {
        val tied = listOf(ShortcutProject("/x", "X", 1), ShortcutProject("/y", "Y", 1), ShortcutProject("/z", "Z", 1), ShortcutProject("/w", "W", 1))
        assertEquals(listOf("/x", "/y", "/z"), shortcutFolders(emptyList(), tied).map { it.path })
    }

    // followShortcutFolders

    private fun folders(vararg paths: String) = paths.map { ShortcutFolder(it, it) }

    private class Follow(val scope: TestScope, initial: List<ShortcutFolder>, settle: Long = 3_000) {
        var value by mutableStateOf(initial)
        val published = mutableListOf<List<ShortcutFolder>>()
        val job = scope.launch { followShortcutFolders({ value }, { published += it }, settle) }

        fun set(v: List<ShortcutFolder>) {
            value = v
            Snapshot.sendApplyNotifications()
            scope.runCurrent()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun firstValuePublishedAfterTheWait() = runTest {
        val f = Follow(this, folders("/a"))
        runCurrent()
        advanceTimeBy(2_999)
        assertEquals(emptyList(), f.published)
        advanceTimeBy(2)
        assertEquals(listOf(folders("/a")), f.published)
        f.job.cancel()
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun burstPublishesOnceAfterSettling() = runTest {
        val f = Follow(this, folders("/a"))
        runCurrent()
        advanceTimeBy(3_001)
        assertEquals(1, f.published.size)

        for (i in 1..20) {
            f.set(folders("/b$i"))
            advanceTimeBy(100)
        }
        assertEquals(1, f.published.size)
        advanceTimeBy(2_850)
        assertEquals(1, f.published.size)
        advanceTimeBy(100)
        assertEquals(listOf(folders("/a"), folders("/b20")), f.published)
        f.job.cancel()
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun equalValueNotPublishedAgain() = runTest {
        val f = Follow(this, folders("/a", "/b"))
        runCurrent()
        advanceTimeBy(3_001)
        f.set(folders("/a", "/b")) // a new list, equal to the old one
        advanceTimeBy(10_000)
        assertEquals(1, f.published.size)

        // A burst that ends where it started doesn't ask the launcher again either.
        f.set(folders("/c"))
        advanceTimeBy(500)
        f.set(folders("/a", "/b"))
        advanceTimeBy(10_000)
        assertEquals(1, f.published.size)
        f.job.cancel()
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun readsComposeStateAndSeesItChange() = runTest {
        var sessions by mutableStateOf(listOf(ShortcutSession("/x", "x", 1)))
        val published = mutableListOf<List<ShortcutFolder>>()
        val job = launch { followShortcutFolders({ shortcutFolders(sessions, emptyList()) }, { published += it }, settleMs = 1_000) }
        runCurrent()
        advanceTimeBy(1_001)
        assertEquals(listOf(folders("/x")), published.map { l -> l.map { ShortcutFolder(it.path, it.path) } })

        sessions = sessions + ShortcutSession("/y", "y", 2)
        Snapshot.sendApplyNotifications()
        runCurrent()
        advanceTimeBy(1_001)
        assertEquals(listOf("/y", "/x"), published.last().map { it.path })
        assertEquals(2, published.size)
        job.cancel()
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun customSettle() = runTest {
        val f = Follow(this, folders("/a"), settle = 50)
        runCurrent()
        advanceTimeBy(51)
        assertEquals(1, f.published.size)
        f.set(folders("/b"))
        advanceTimeBy(51)
        assertEquals(2, f.published.size)
        f.job.cancel()
    }
}

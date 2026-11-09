package com.prudnikweb.hypernova.data.files

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class FolderStateTest {
    private fun page(path: String, vararg names: String) =
        FolderPage(path, names.map { FolderRow(it, "$path/$it", false, 1, 0, null) }, false, names.size)

    @Test
    fun loadsOpensGoesUpAndKnowsTheRoot() = runTest {
        val asked = mutableListOf<String>()
        val s = FolderState("/home/me/", "/home/me", this) { p -> asked += p; Result.success(page(p, "a")) }
        assertTrue(s.loading)
        assertTrue(s.atRoot)
        advanceUntilIdle()
        assertFalse(s.loading)
        assertEquals("/home/me", s.page!!.path)
        s.open("/home/me/src/")
        assertFalse(s.atRoot)
        advanceUntilIdle()
        s.up()
        assertEquals("/home/me", s.path)
        assertTrue(s.atRoot)
        advanceUntilIdle()
        s.up() // at the root: nothing
        advanceUntilIdle()
        assertEquals(listOf("/home/me", "/home/me/src/", "/home/me"), asked)
    }

    @Test
    fun abandonedLoadIsIgnored() = runTest {
        val slow = CompletableDeferred<Result<FolderPage>>()
        val s = FolderState("/", "/", this) { p ->
            if (p == "/slow") slow.await() else Result.success(page(p, "x"))
        }
        advanceUntilIdle()
        s.open("/slow")
        advanceUntilIdle()
        assertTrue(s.loading)
        assertEquals("/", s.page!!.path) // old page kept while loading
        s.open("/fast")
        advanceUntilIdle()
        slow.complete(Result.success(page("/slow", "late")))
        advanceUntilIdle()
        assertEquals("/fast", s.path)
        assertEquals("/fast", s.page!!.path)
        assertFalse(s.loading)
    }

    @Test
    fun troubleDropsThePageAndRetryWorks() = runTest {
        var fail = true
        val s = FolderState("/", "/a", this) { p ->
            if (fail) Result.failure(IllegalStateException("nope")) else Result.success(page(p, "x"))
        }
        advanceUntilIdle()
        assertNull(s.page)
        assertEquals(TroubleKind.Other, s.trouble!!.kind)
        fail = false
        s.retry()
        assertNull(s.trouble)
        advanceUntilIdle()
        assertEquals("/a", s.page!!.path)
        assertNull(s.trouble)
    }

    @Test
    fun aThrowingListIsATrouble() = runTest {
        val s = FolderState("/", "/", this) { throw IllegalStateException("boom") }
        advanceUntilIdle()
        assertEquals("boom", s.trouble!!.message)
        assertFalse(s.loading)
    }
}

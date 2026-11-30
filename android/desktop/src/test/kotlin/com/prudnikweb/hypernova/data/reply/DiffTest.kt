package com.prudnikweb.hypernova.data.reply

import com.prudnikweb.hypernova.data.reply.DiffKind.Addition
import com.prudnikweb.hypernova.data.reply.DiffKind.Context
import com.prudnikweb.hypernova.data.reply.DiffKind.Header
import com.prudnikweb.hypernova.data.reply.DiffKind.Removal
import com.prudnikweb.hypernova.data.reply.ReplyBlock.Code
import com.prudnikweb.hypernova.data.reply.ReplyBlock.Mermaid
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DiffTest {
    private val body = "-old\n+new"

    @Test
    fun `diff and patch fences in any case are diff blocks`() {
        for (fence in listOf("```diff", "```patch", "```DIFF", "```Diff", "```PATCH", "  ````diff", "``` diff")) {
            assertEquals(listOf(Code(body, diff = true)), parseBlocks("$fence\n$body\n```"), fence)
        }
    }

    @Test
    fun `a diff fence's other words are ignored`() {
        assertEquals(listOf(Code(body, diff = true)), parseBlocks("```diff title\n$body\n```"))
        assertEquals(listOf(Code(body, diff = true)), parseBlocks("```patch src/a.kt\n$body\n```"))
    }

    @Test
    fun `unmarked, python, mermaid and near-miss blocks are not diffs`() {
        assertEquals(listOf(Code(body)), parseBlocks("```\n$body\n```"))
        assertEquals(listOf(Code(body)), parseBlocks("```python\n$body\n```"))
        assertEquals(listOf(Code(body)), parseBlocks("```diffs\n$body\n```"))
        assertEquals(listOf(Code(body)), parseBlocks("```git-diff\n$body\n```"))
        assertEquals(listOf(Mermaid(body)), parseBlocks("```mermaid\n$body\n```"))
        for (b in parseBlocks("```\n$body\n```\n\n```python\n$body\n```")) assertFalse((b as Code).diff)
    }

    @Test
    fun `an unclosed diff fence is a diff block while it streams`() {
        assertEquals(listOf(Code(body, diff = true)), parseBlocks("```diff\n$body", streaming = true))
        assertEquals(listOf(Code(body, diff = true)), parseBlocks("```diff\n$body"))
    }

    @Test
    fun `existing Code calls mean what they did`() {
        val plain = Code("x")
        assertFalse(plain.paths)
        assertFalse(plain.diff)
        val paths = Code("/a/b.png", paths = true)
        assertTrue(paths.paths)
        assertFalse(paths.diff)
        assertEquals(Code("x", false, false), plain)
        assertEquals(listOf(Code("/home/me/shot.png", paths = true)), parseBlocks("/home/me/shot.png"))
    }

    @Test
    fun `a diff block is never paths`() {
        val b = parseBlocks("```diff\n/home/me/shot.png\n```").single() as Code
        assertTrue(b.diff)
        assertFalse(b.paths)
    }

    @Test
    fun `header lines before the first hunk are headers`() {
        val text = "diff --git a b\nindex 1..2\n--- a/x\n+++ b/x\n@@ -1,2 +1,2 @@\n x\n-x\n+x"
        assertEquals(listOf(Header, Header, Header, Header, Header, Context, Removal, Addition), diffKinds(text))
    }

    @Test
    fun `with no hunk, --- and +++ lines are a removal and an addition`() {
        assertEquals(listOf(Context, Context, Removal, Addition, Removal, Addition),
            diffKinds("diff --git a b\nindex 1..2\n--- a/x\n+++ b/x\n-x\n+x"))
        assertEquals(listOf(Removal, Addition), diffKinds("--- a/x\n+++ b/x"))
    }

    @Test
    fun `--- and +++ after the first hunk are a removal and an addition`() {
        assertEquals(listOf(Header, Removal, Addition, Header), diffKinds("@@ -1 +1 @@\n--- x\n+++ y\n@@ -5 +5 @@"))
    }

    @Test
    fun `each kind of line`() {
        assertEquals(listOf(Header), diffKinds("@@ -1,2 +1,2 @@"))
        assertEquals(listOf(Addition), diffKinds("+x"))
        assertEquals(listOf(Removal), diffKinds("-x"))
        assertEquals(listOf(Context), diffKinds(" x"))
        assertEquals(listOf(Context), diffKinds("..."))
        assertEquals(listOf(Context), diffKinds(""))
        assertEquals(listOf(Context), diffKinds("\\ No newline at end of file"))
        assertEquals(listOf(Context, Context, Context), diffKinds("a\n\nb"))
        assertEquals(listOf(Addition), diffKinds("+"))
        assertEquals(listOf(Removal), diffKinds("-"))
    }

    @Test
    fun `lines keep their places in the text`() {
        val text = "@@ a\r\n+b\r-c\n d"
        assertEquals(
            listOf(PatchLine(0, 4, Header), PatchLine(6, 8, Addition), PatchLine(9, 11, Removal), PatchLine(12, 14, Context)),
            diffLines(text),
        )
    }
}

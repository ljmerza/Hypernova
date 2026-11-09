package com.prudnikweb.hypernova.data.changes

import org.json.JSONObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ReadingTest {
    private fun list(json: String) = readChangeList(JSONObject(json))
    private fun file(json: String) = list("""{"git":true,"files":[$json]}""").files.single()

    @Test fun anEmptyObjectTakesEveryDefault() {
        val l = list("{}")
        assertEquals(
            ChangeList(
                inRepository = false, branch = null, justThisSession = false, files = emptyList(),
                elsewhereCount = 0, secretCount = 0, cutShort = false, linesAdded = 0, linesRemoved = 0,
                upstream = null, ahead = null, behind = null, uncommitted = null, worktree = null,
            ),
            l,
        )
    }

    @Test fun nullFieldsReadAsNullOrDefault() {
        val l = list(
            """{"git":null,"branch":null,"scope":null,"files":null,"others":null,"hidden":null,"more":null,
               "totalAdd":null,"totalDel":null,"upstream":null,"ahead":null,"behind":null,"dirty":null,"worktree":null}""",
        )
        assertFalse(l.inRepository)
        assertNull(l.branch)
        assertFalse(l.justThisSession)
        assertEquals(emptyList(), l.files)
        assertEquals(0, l.elsewhereCount); assertEquals(0, l.secretCount); assertFalse(l.cutShort)
        assertEquals(0, l.linesAdded); assertEquals(0, l.linesRemoved)
        assertNull(l.upstream); assertNull(l.ahead); assertNull(l.behind); assertNull(l.uncommitted); assertNull(l.worktree)
    }

    @Test fun aFullAnswer() {
        val l = list(
            """{"git":true,"branch":"main","scope":"session","others":4,"hidden":2,"more":true,"totalAdd":2040,
               "totalDel":7,"upstream":"origin/main","ahead":1,"behind":0,"dirty":9,"worktree":"feature",
               "files":[{"path":"src/a/B.kt","status":"M","untracked":false,"add":3,"del":1,"binary":false,"touched":true},
                        {"path":"logo.png","status":"A","untracked":true,"add":null,"del":null,"binary":true,"touched":false}]}""",
        )
        assertTrue(l.inRepository); assertEquals("main", l.branch); assertTrue(l.justThisSession)
        assertEquals(4, l.elsewhereCount); assertEquals(2, l.secretCount); assertTrue(l.cutShort)
        assertEquals(2040, l.linesAdded); assertEquals(7, l.linesRemoved)
        assertEquals("origin/main", l.upstream); assertEquals(1, l.ahead); assertEquals(0, l.behind)
        assertEquals(9, l.uncommitted); assertEquals("feature", l.worktree)
        assertEquals(ChangedPath("src/a/B.kt", FileState.Edited, false, 3, 1, false, true), l.files[0])
        assertEquals(ChangedPath("logo.png", FileState.New, true, null, null, true, false), l.files[1])
    }

    @Test fun anOlderServerWithoutTheNewerFields() {
        val l = list("""{"git":true,"branch":"dev","scope":"tree","files":[],"others":0,"hidden":0,"more":false,"totalAdd":1,"totalDel":2}""")
        assertNull(l.upstream); assertNull(l.ahead); assertNull(l.behind); assertNull(l.uncommitted); assertNull(l.worktree)
        assertEquals("dev", l.branch); assertEquals(1, l.linesAdded)
    }

    @Test fun absentAndNullFileFields() {
        assertEquals(ChangedPath("", FileState.Edited, false, null, null, false, false), file("{}"))
        assertEquals(
            ChangedPath("", FileState.Edited, false, null, null, false, false),
            file("""{"path":null,"status":null,"untracked":null,"add":null,"del":null,"binary":null,"touched":null}"""),
        )
    }

    @Test fun statusByItsFirstLetter() {
        assertEquals(FileState.Edited, file("""{"path":"a"}""").state)
        assertEquals(FileState.Edited, file("""{"status":""}""").state)
        assertEquals(FileState.Edited, file("""{"status":"  "}""").state)
        assertEquals(FileState.New, file("""{"status":"A"}""").state)
        assertEquals(FileState.Deleted, file("""{"status":"D"}""").state)
        assertEquals(FileState.Deleted, file("""{"status":"DU"}""").state)
        assertEquals(FileState.Edited, file("""{"status":"R"}""").state)
        assertEquals(FileState.Edited, file("""{"status":"?"}""").state)
        assertEquals(FileState.Edited, file("""{"status":"M"}""").state)
    }

    @Test fun scope() {
        assertFalse(list("{}").justThisSession)
        assertFalse(list("""{"scope":"tree"}""").justThisSession)
        assertTrue(list("""{"scope":"session"}""").justThisSession)
        assertFalse(list("""{"scope":"Session"}""").justThisSession)
    }

    @Test fun blankUpstreamAndWorktreeAreNull() {
        val l = list("""{"upstream":"  ","worktree":""}""")
        assertNull(l.upstream); assertNull(l.worktree)
    }

    @Test fun fileNameAndFolder() {
        val top = ChangedPath("README.md", FileState.Edited, false, 1, 1, false, false)
        assertEquals("README.md", top.fileName); assertEquals("", top.folder)
        val deep = top.copy(path = "app/src/main/kotlin/Main.kt")
        assertEquals("Main.kt", deep.fileName); assertEquals("app/src/main/kotlin", deep.folder)
    }

    // ---- differences

    @Test fun linesBeforeTheFirstHeaderAreDropped() {
        val rows = readDiffRows("diff --git a/x b/x\nindex 1..2 100644\n--- a/x\n+++ b/x\n@@ -1 +1 @@\n-a\n+b\n")
        assertEquals(
            listOf(
                DiffRow(RowKind.Section, "@@ -1 +1 @@"),
                DiffRow(RowKind.Removed, "a", oldNumber = 1),
                DiffRow(RowKind.Added, "b", newNumber = 1),
            ),
            rows,
        )
    }

    @Test fun headerNumbersWithCountsAndNumberingAcrossSections() {
        val rows = readDiffRows(
            "@@ -10,3 +20,4 @@ fun main() {\n same\n-old\n+new1\n+new2\n same2\n@@ -50 +60,2 @@\n x\n+y\n",
        )
        assertEquals(
            listOf(
                DiffRow(RowKind.Section, "@@ -10,3 +20,4 @@ fun main() {"),
                DiffRow(RowKind.Same, "same", 10, 20),
                DiffRow(RowKind.Removed, "old", oldNumber = 11),
                DiffRow(RowKind.Added, "new1", newNumber = 21),
                DiffRow(RowKind.Added, "new2", newNumber = 22),
                DiffRow(RowKind.Same, "same2", 12, 23),
                DiffRow(RowKind.Section, "@@ -50 +60,2 @@"),
                DiffRow(RowKind.Same, "x", 50, 60),
                DiffRow(RowKind.Added, "y", newNumber = 61),
            ),
            rows,
        )
    }

    @Test fun remarksWithAndWithoutASpace() {
        val rows = readDiffRows("@@ -1 +1 @@\n-a\n\\ No newline at end of file\n+b\n\\Odd\n")
        assertEquals(DiffRow(RowKind.Remark, "No newline at end of file"), rows[2])
        assertEquals(DiffRow(RowKind.Remark, "Odd"), rows[4])
    }

    @Test fun carriageReturnsRemoved() {
        val rows = readDiffRows("@@ -1,2 +1,2 @@\r\n-a\r\n+b\r\n c\r\n")
        assertEquals(
            listOf(
                DiffRow(RowKind.Section, "@@ -1,2 +1,2 @@"),
                DiffRow(RowKind.Removed, "a", oldNumber = 1),
                DiffRow(RowKind.Added, "b", newNumber = 1),
                DiffRow(RowKind.Same, "c", 2, 2),
            ),
            rows,
        )
    }

    @Test fun plusPlusPlusAndMinusMinusMinusAfterAHeaderAreOrdinary() {
        val rows = readDiffRows("@@ -1 +1 @@\n--- gone\n+++ came\n")
        assertEquals(DiffRow(RowKind.Removed, "-- gone", oldNumber = 1), rows[1])
        assertEquals(DiffRow(RowKind.Added, "++ came", newNumber = 1), rows[2])
    }

    @Test fun anEmptyLastLineAndUnmarkedLines() {
        val rows = readDiffRows("@@ -3 +3 @@\nplain\n")
        assertEquals(listOf(DiffRow(RowKind.Section, "@@ -3 +3 @@"), DiffRow(RowKind.Same, "plain", 3, 3)), rows)
    }

    @Test fun anEmptyDiff() {
        assertEquals(emptyList(), readDiffRows(""))
        assertEquals(emptyList(), readDiffRows("diff --git a/x b/x\nBinary files differ\n"))
    }

    @Test fun readFileDeltaTakesTruncatedAndBinary() {
        val d = readFileDelta("a.kt", JSONObject("""{"path":"a.kt","diff":"@@ -1 +1 @@\n+x\n","truncated":true,"binary":true}"""))
        assertEquals("a.kt", d.path); assertTrue(d.cutShort); assertTrue(d.binary); assertEquals(2, d.rows.size)
        val plain = readFileDelta("b.kt", JSONObject("""{"diff":"@@ -1 +1 @@\n x\n"}"""))
        assertFalse(plain.cutShort); assertFalse(plain.binary); assertEquals(2, plain.rows.size)
        val nothing = readFileDelta("c.kt", JSONObject("{}"))
        assertEquals(emptyList(), nothing.rows)
    }
}

package com.prudnikweb.hypernova.data.changes

import org.json.JSONObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ReadingTest {
    private fun list(json: String) = readChangeList(JSONObject(json))
    private fun file(json: String) = list("""{"isRepo":true,"documents":[$json]}""").files.single()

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
            """{"isRepo":null,"headName":null,"reach":null,"documents":null,"elsewhereCount":null,"notShown":null,"beyondShown":null,
               "plusTotal":null,"minusTotal":null,"upstream":null,"ahead":null,"trailing":null,"uncommitted":null,"worktree":null}""",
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
            """{"isRepo":true,"headName":"main","reach":"chat","elsewhereCount":4,"notShown":2,"beyondShown":true,"plusTotal":2040,
               "minusTotal":7,"upstream":"origin/main","ahead":1,"trailing":0,"uncommitted":9,"worktree":"feature",
               "documents":[{"location":"src/a/B.kt","standing":"M","newFile":false,"plusLines":3,"minusLines":1,"nonText":false,"editedHere":true},
                        {"location":"logo.png","standing":"A","newFile":true,"plusLines":null,"minusLines":null,"nonText":true,"editedHere":false}]}""",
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
        val l = list("""{"isRepo":true,"headName":"dev","reach":"whole_folder","documents":[],"elsewhereCount":0,"notShown":0,"beyondShown":false,"plusTotal":1,"minusTotal":2}""")
        assertNull(l.upstream); assertNull(l.ahead); assertNull(l.behind); assertNull(l.uncommitted); assertNull(l.worktree)
        assertEquals("dev", l.branch); assertEquals(1, l.linesAdded)
    }

    @Test fun absentAndNullFileFields() {
        assertEquals(ChangedPath("", FileState.Edited, false, null, null, false, false), file("{}"))
        assertEquals(
            ChangedPath("", FileState.Edited, false, null, null, false, false),
            file("""{"location":null,"standing":null,"newFile":null,"plusLines":null,"minusLines":null,"nonText":null,"editedHere":null}"""),
        )
    }

    @Test fun statusByItsFirstLetter() {
        assertEquals(FileState.Edited, file("""{"location":"a"}""").state)
        assertEquals(FileState.Edited, file("""{"standing":""}""").state)
        assertEquals(FileState.Edited, file("""{"standing":"  "}""").state)
        assertEquals(FileState.New, file("""{"standing":"A"}""").state)
        assertEquals(FileState.Deleted, file("""{"standing":"D"}""").state)
        assertEquals(FileState.Deleted, file("""{"standing":"DU"}""").state)
        assertEquals(FileState.Edited, file("""{"standing":"R"}""").state)
        assertEquals(FileState.Edited, file("""{"standing":"?"}""").state)
        assertEquals(FileState.Edited, file("""{"standing":"M"}""").state)
    }

    @Test fun scope() {
        assertFalse(list("{}").justThisSession)
        assertFalse(list("""{"reach":"whole_folder"}""").justThisSession)
        assertTrue(list("""{"reach":"chat"}""").justThisSession)
        assertFalse(list("""{"reach":"Chat"}""").justThisSession)
    }

    @Test fun theOldScopeWordsAreUnknownWords() {
        assertFalse(list("""{"reach":"session"}""").justThisSession)
        assertFalse(list("""{"reach":"tree"}""").justThisSession)
        assertFalse(list("""{"scope":"session"}""").justThisSession)
        assertFalse(list("""{"scope":"chat"}""").justThisSession)
    }

    @Test fun aListWithOnlyTheOldNamesReadsAsAnEmptyOne() {
        val l = list(
            """{"git":true,"branch":"main","scope":"session","others":4,"hidden":2,"more":true,"truncated":true,"totalAdd":5,
               "totalDel":7,"behind":3,"dirty":9,
               "files":[{"path":"a.kt","status":"A","untracked":true,"add":3,"del":1,"binary":true,"touched":true}]}""",
        )
        assertEquals(
            ChangeList(
                inRepository = false, branch = null, justThisSession = false, files = emptyList(),
                elsewhereCount = 0, secretCount = 0, cutShort = false, linesAdded = 0, linesRemoved = 0,
                upstream = null, ahead = null, behind = null, uncommitted = null, worktree = null,
            ),
            l,
        )
    }

    @Test fun aFileWithOnlyTheOldNamesReadsAsAnEmptyOne() {
        assertEquals(
            ChangedPath("", FileState.Edited, false, null, null, false, false),
            file("""{"path":"a.kt","status":"D","untracked":true,"add":3,"del":1,"binary":true,"touched":true}"""),
        )
    }

    @Test fun theKeptNamesStillRead() {
        val l = list("""{"upstream":"origin/dev","ahead":4,"worktree":"wt"}""")
        assertEquals("origin/dev", l.upstream); assertEquals(4, l.ahead); assertEquals("wt", l.worktree)
    }

    @Test fun theWholeNewAnswerReadsAsTheOldOneDid() {
        val answer = JSONObject(
            """{"gitStatus":{"isRepo":true,"headName":"fix-lexer","reach":"chat",
               "documents":[{"location":"lib/lexer.rs","standing":"M","newFile":false,"plusLines":12,"minusLines":4,"nonText":false,"editedHere":true}],
               "elsewhereCount":1,"notShown":0,"beyondShown":false,"plusTotal":12,"minusTotal":4,
               "upstream":"origin/trunk","ahead":3,"trailing":0,"worktree":"lexer-wt","uncommitted":2}}""",
        )
        assertEquals(
            ChangeList(
                inRepository = true, branch = "fix-lexer", justThisSession = true,
                files = listOf(ChangedPath("lib/lexer.rs", FileState.Edited, false, 12, 4, false, true)),
                elsewhereCount = 1, secretCount = 0, cutShort = false, linesAdded = 12, linesRemoved = 4,
                upstream = "origin/trunk", ahead = 3, behind = 0, uncommitted = 2, worktree = "lexer-wt",
            ),
            readChangeList(answer.getJSONObject("gitStatus")),
        )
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
        val d = readFileDelta("a.kt", JSONObject("""{"location":"a.kt","patch":"@@ -1 +1 @@\n+x\n","cutShort":true,"nonText":true}"""))
        assertEquals("a.kt", d.path); assertTrue(d.cutShort); assertTrue(d.binary); assertEquals(2, d.rows.size)
        val plain = readFileDelta("b.kt", JSONObject("""{"patch":"@@ -1 +1 @@\n x\n"}"""))
        assertFalse(plain.cutShort); assertFalse(plain.binary); assertEquals(2, plain.rows.size)
        val nothing = readFileDelta("c.kt", JSONObject("{}"))
        assertEquals(emptyList(), nothing.rows)
    }

    @Test fun aDeltaWithOnlyTheOldNamesReadsAsAnEmptyOne() {
        val d = readFileDelta("a.kt", JSONObject("""{"path":"a.kt","diff":"@@ -1 +1 @@\n+x\n","truncated":true,"binary":true}"""))
        assertEquals(FileDelta("a.kt", emptyList(), cutShort = false, binary = false), d)
    }
}

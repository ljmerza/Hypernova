package com.prudnikweb.hypernova.data.changes

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class WordsTest {
    private fun file(path: String) = ChangedPath(path, FileState.Edited, false, 1, 1, false, true)
    private fun list(n: Int, session: Boolean = true) = ChangeList(
        inRepository = true, branch = "main", justThisSession = session,
        files = (1..n).map { file("src/f$it.kt") }, elsewhereCount = 0, secretCount = 0, cutShort = false,
        linesAdded = 0, linesRemoved = 0,
    )

    @Test fun counts() {
        assertEquals("0", ChangesWords.count(0))
        assertEquals("999", ChangesWords.count(999))
        assertEquals("2,040", ChangesWords.count(2040))
        assertEquals("1,234,567", ChangesWords.count(1234567))
        assertEquals("+2,040", ChangesWords.added(2040))
        assertEquals("−7", ChangesWords.removed(7))
    }

    @Test fun oneAndMany() {
        assertEquals("1 file changed", ChangesWords.filesChanged(1))
        assertEquals("2 files changed", ChangesWords.filesChanged(2))
        assertEquals("1,200 files changed", ChangesWords.filesChanged(1200))
        assertEquals("1 other changed file here didn't come from this session.", ChangesWords.elsewhere(1))
        assertEquals("3,001 other changed files here didn't come from this session.", ChangesWords.elsewhere(3001))
        assertEquals("1 changed file with secrets in it isn't listed.", ChangesWords.secretsHidden(1))
        assertEquals("1,500 changed files with secrets in them aren't listed.", ChangesWords.secretsHidden(1500))
    }

    @Test fun agentWords() {
        assertEquals("Ask Claude to commit", ChangesWords.askToCommit("Claude"))
        assertEquals("Claude commits in this repo's style and doesn't push.", ChangesWords.commitNote("Claude"))
        assertEquals("Claude is still working, so committing has to wait.", ChangesWords.commitWaits("Claude"))
        assertEquals("main in proj", ChangesWords.subtitle("main", "proj"))
    }

    @Test fun fixedWords() {
        assertEquals("Changes", ChangesWords.title)
        assertEquals("Comparing with the last commit…", ChangesWords.loading)
        assertEquals("Edited", ChangesWords.state(FileState.Edited))
        assertEquals("New", ChangesWords.state(FileState.New))
        assertEquals("Deleted", ChangesWords.state(FileState.Deleted))
        val all = listOf(
            ChangesWords.title, ChangesWords.loading, ChangesWords.couldNotLoad, ChangesWords.retry,
            ChangesWords.notARepository, ChangesWords.allClean, ChangesWords.cutShort, ChangesWords.showEveryChange,
            ChangesWords.justThisSession, ChangesWords.binary, ChangesWords.binaryFile, ChangesWords.noLines,
            ChangesWords.cutOff,
        )
        for (w in all) assertTrue(w != w.uppercase() && w[0].isUpperCase(), w)
    }

    private val general = "Commit the work from this session. First read the status, the diff and the recent history, " +
        "so the message reads the way this repository's messages do, saying what changed and why. Stage only what " +
        "belongs to this work, never include credentials or unrelated files, and don't push."

    @Test fun commitRequests() {
        assertEquals(
            "Commit the work from this session, in these files only: src/f1.kt. First read the diff of these files " +
                "and the recent history, so the message reads the way this repository's messages do, saying what " +
                "changed and why. Don't stage anything else, never include credentials, and don't push.",
            ChangesWords.commitRequest(list(1)),
        )
        val twenty = ChangesWords.commitRequest(list(20))
        assertTrue(twenty.startsWith("Commit the work from this session, in these files only: src/f1.kt, src/f2.kt, "))
        assertTrue(twenty.contains("src/f19.kt, src/f20.kt. First read"))
        assertEquals(general, ChangesWords.commitRequest(list(21)))
        assertEquals(general, ChangesWords.commitRequest(list(3, session = false)))
    }
}

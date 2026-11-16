package com.prudnikweb.hypernova.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private fun ses(id: String, name: String = "", project: String = "app", activity: String = "", at: Long = 0L) = Session(
    hex = "#000000", id = id, name = name, project = project, state = SessionState.Idle,
    model = "m", mode = "default", activity = activity, updatedAt = at,
)

private fun ids(list: List<Session>) = list.map { it.id }

class HistoryFindFindTest {
    private val a = ses("a", name = "Fix the parser", project = "core", activity = "tests pass", at = 100)
    private val b = ses("b", name = "Write docs", project = "web", activity = "pushed branch", at = 300)
    private val c = ses("c", name = "Login bug", project = "core", activity = "reading logs", at = 200)
    private val all = listOf(a, b, c)

    @Test fun emptyQueryGivesEverythingNewestFirst() {
        assertEquals(listOf("b", "c", "a"), ids(HistorySearch.find(all, "")))
    }

    @Test fun blankQueryGivesEverythingNewestFirst() {
        assertEquals(listOf("b", "c", "a"), ids(HistorySearch.find(all, "   \t ")))
    }

    @Test fun wordInTitle() {
        assertEquals(listOf("a"), ids(HistorySearch.find(all, "parser")))
    }

    @Test fun wordInProject() {
        assertEquals(listOf("b"), ids(HistorySearch.find(all, "web")))
    }

    @Test fun wordInLastLine() {
        assertEquals(listOf("c"), ids(HistorySearch.find(all, "logs")))
    }

    @Test fun everyWordRequired() {
        assertEquals(listOf("c", "a"), ids(HistorySearch.find(all, "core")))
        assertEquals(listOf("a"), ids(HistorySearch.find(all, "core parser")))
        assertEquals(listOf("a"), ids(HistorySearch.find(all, "PARSER  core")))
    }

    @Test fun wordsFromDifferentFieldsTogether() {
        // "login" in the title, "reading" in the last line.
        assertEquals(listOf("c"), ids(HistorySearch.find(all, "login reading")))
    }

    @Test fun wordFoundNowhere() {
        assertTrue(HistorySearch.find(all, "zzz").isEmpty())
        assertTrue(HistorySearch.find(all, "parser zzz").isEmpty())
    }

    @Test fun projectNarrowsWithoutWords() {
        assertEquals(listOf("c", "a"), ids(HistorySearch.find(all, "", project = "core")))
    }

    @Test fun projectNarrowsWithWords() {
        assertEquals(listOf("c"), ids(HistorySearch.find(all, "logs", project = "core")))
        assertTrue(HistorySearch.find(all, "docs", project = "core").isEmpty())
    }

    @Test fun projectIsExactName() {
        assertTrue(HistorySearch.find(all, "", project = "Core").isEmpty())
        assertTrue(HistorySearch.find(all, "", project = "cor").isEmpty())
    }

    @Test fun projectNoSessionHas() {
        assertTrue(HistorySearch.find(all, "", project = "nowhere").isEmpty())
        assertTrue(HistorySearch.find(all, "parser", project = "nowhere").isEmpty())
    }

    @Test fun scatteredLettersLeftOutWhenAWordMatchesElsewhere() {
        val scattered = ses("s", name = "pick a red slice", at = 500) // p..r..s only as letters
        val word = ses("w", name = "prs review", at = 10)
        assertEquals(listOf("w"), ids(HistorySearch.find(listOf(scattered, word), "prs")))
    }

    @Test fun scatteredLettersKeptWhenNothingMatchesBetter() {
        val scattered = ses("s", name = "pick a red slice", at = 500)
        val other = ses("o", name = "nothing", at = 10)
        assertEquals(listOf("s"), ids(HistorySearch.find(listOf(scattered, other), "prs")))
    }

    @Test fun oneWeakWordMakesTheSessionWeak() {
        // "pick" is exact in both, but "rsl" is only scattered letters in the first: its lowest score is weak.
        val weak = ses("weak", name = "pick red slice", at = 500)
        val strong = ses("strong", name = "pick rsl", at = 10)
        assertEquals(listOf("strong"), ids(HistorySearch.find(listOf(weak, strong), "pick rsl")))
    }

    @Test fun newestFirstSurvivesABetterScoreOnAnOlderSession() {
        val older = ses("old", name = "parser", project = "x", at = 1) // text starts with the word: high score
        val newer = ses("new", name = "the old parser", project = "x", at = 2) // at a word start inside: lower
        val exact = ses("exact", name = "parser", project = "", activity = "", at = 0) // oldest, best score
        assertEquals(listOf("new", "old", "exact"), ids(HistorySearch.find(listOf(exact, older, newer), "parser")))
        // With only the title searched, the oldest is an exact match, yet still comes last.
        assertEquals(listOf("new", "old", "exact"), ids(HistorySearch.find(listOf(exact, older, newer), "parser", by = { it.name })))
    }

    @Test fun equalTimesKeepTheirOrder() {
        val x = ses("x", name = "same thing", at = 7)
        val y = ses("y", name = "same other", at = 7)
        val z = ses("z", name = "same again", at = 7)
        assertEquals(listOf("y", "x", "z"), ids(HistorySearch.find(listOf(y, x, z), "same")))
        assertEquals(listOf("z", "x", "y"), ids(HistorySearch.find(listOf(z, x, y), "")))
    }

    @Test fun customBy() {
        val by: (Session) -> String = { it.id + " " + it.name }
        assertEquals(listOf("c"), ids(HistorySearch.find(all, "c login", by = by)))
        // The project isn't in this text any more.
        assertTrue(HistorySearch.find(all, "web", by = by).isEmpty())
    }

    @Test fun wantsFullText() {
        assertEquals(false, HistorySearch.wantsFullText("ab"))
        assertEquals(true, HistorySearch.wantsFullText("abc"))
        assertEquals(false, HistorySearch.wantsFullText("  ab  "))
        assertEquals(true, HistorySearch.wantsFullText("  abc  "))
        assertEquals(false, HistorySearch.wantsFullText(""))
        assertEquals(true, HistorySearch.wantsFullText("a b"))
    }

    @Test fun constants() {
        assertEquals(8, HistorySearch.MAX_PROJECTS)
        assertEquals(3, HistorySearch.FULL_TEXT_MIN)
        assertEquals(300L, HistorySearch.FULL_TEXT_DEBOUNCE_MS)
    }
}

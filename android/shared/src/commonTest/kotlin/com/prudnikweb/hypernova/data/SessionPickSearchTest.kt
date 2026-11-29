package com.prudnikweb.hypernova.data

import org.junit.Assert.assertEquals
import org.junit.Test

class SessionPickSearchTest {
    private fun p(path: String, at: Long? = null, name: String = path.trimEnd('/').substringAfterLast('/')) = Workspace(path, name, at, 0)

    private fun names(ps: List<Workspace>, q: String) = WorkspacePick.seek(ps, q).map { it.name }

    private val all = listOf(
        p("/Users/me/Programming/hypernova", 10),
        p("/Users/me/Documents/programming/even_realities/g2-local-stt", 9, "Hyperscribe"),
        p("/Users/me/Documents/programming/even_realities/hypertasks", 8, "Hypertasks"),
        p("/Users/me/Development/advent-of-code", 7),
        p("/Users/me/dotfiles", 6),
    )

    @Test fun emptyOrBlankQuery() {
        assertEquals(emptyList<Workspace>(), WorkspacePick.seek(all, ""))
        assertEquals(emptyList<Workspace>(), WorkspacePick.seek(all, "   \t "))
    }

    @Test fun noProjects() {
        assertEquals(emptyList<Workspace>(), WorkspacePick.seek(emptyList(), "x"))
    }

    @Test fun everyWordMustMatch() {
        assertEquals(emptyList<String>(), names(all, "hyper zzzq"))
        assertEquals(listOf("Hyperscribe"), names(all, "hyper stt"))
        assertEquals(listOf("Hyperscribe"), names(all, "STT   hyper"))
    }

    @Test fun nameBeatsSameLettersInPath() {
        val ps = listOf(
            p("/srv/even/app", 100),       // "even" only in the path (a word start)
            p("/srv/evenapp", 1),          // "even" at the start of the name (and of a path segment)
        )
        assertEquals(listOf("evenapp", "app"), names(ps, "even"))
    }

    @Test fun tiesByRecencyThenName() {
        val ps = listOf(
            p("/s/kit-b", null),
            p("/s/kit-a", 5),
            p("/s/kit-c", 10),
        )
        assertEquals(listOf("kit-c", "kit-a", "kit-b"), names(ps, "kit"))
        val same = listOf(p("/s/B-kit", 3), p("/s/a-kit", 3), p("/s/C-kit", 3))
        assertEquals(listOf("a-kit", "B-kit", "C-kit"), names(same, "kit"))
    }

    @Test fun scatteredLettersHiddenWhenSomethingMatchedStrongly() {
        // "even" in "~/Development/advent-of-code" only as scattered letters; strongly in the even_realities paths.
        val r = names(all, "even")
        assertEquals(listOf("Hyperscribe", "Hypertasks"), r)
    }

    @Test fun scatteredLettersShownWhenNothingBetter() {
        val ps = listOf(p("/Users/me/Development/advent-of-code", 7), p("/Users/me/dotfiles", 6))
        assertEquals(listOf("advent-of-code"), names(ps, "even"))
    }

    @Test fun weakestWordDecidesStrength() {
        val ps = listOf(
            p("/srv/hyper-tool", 1),                // "hyper" strong, "tl" scattered
            p("/srv/hyper/tl", 2, "Other"),        // both strong in the path
        )
        assertEquals(listOf("Other"), names(ps, "hyper tl"))
        assertEquals(listOf("hyper-tool"), names(listOf(ps[0]), "hyper tl"))
    }

    @Test fun foundThroughPathOnly() {
        assertEquals(listOf("Hyperscribe"), names(all, "g2-local"))
        assertEquals(listOf("Hyperscribe", "Hypertasks"), names(all, "realities"))
    }

    @Test fun pathIsSearchedTildeShortened() {
        // The home folder's "/Users/me" isn't part of what's searched.
        val ps = listOf(p("/Users/zed/a", 1, "a"), p("/opt/zed/b", 2, "b"))
        assertEquals(listOf("b"), names(ps, "zed"))
    }

    @Test fun totalOrdersAcrossWords() {
        val ps = listOf(
            p("/x/api-web", 9, "api-web"), // "web" name word start (650), "api" name start (850)
            p("/x/web/api", 1, "api"),     // "web" path word start (500), "api" whole name (1050)
        )
        assertEquals(listOf("api", "api-web"), names(ps, "web api"))
    }
}

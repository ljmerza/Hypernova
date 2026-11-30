package com.prudnikweb.hypernova.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.Locale
import kotlin.random.Random

private const val WORDS_FOR_INCIDENTS_GOOD = """
{"incidents": [
  {"id": "db-drop", "tool": "Agent A", "when": "2024-11", "headline": "Dropped the database",
   "what": "It ran a migration against production.",
   "sources": [{"title": "Report one", "url": "https://example.com/1"},
               {"title": "Report two", "url": "https://example.com/2"}],
   "notes": "Checked twice."},
  {"id": "no-sources", "tool": "Agent B", "when": "2025-01", "headline": "Unsourced", "what": "Hearsay.",
   "sources": [], "notes": ""},
  {"id": "rm-rf", "tool": "Agent C", "when": "2025-06", "headline": "Deleted the home folder",
   "what": "A cleanup went too far.", "sources": [{"title": "Thread", "url": "https://example.com/3"}]}
]}
"""

class WordsForIncidentsTest {
    private fun story(id: String, whenYm: String = "2024-11") =
        Fault(id, "tool", whenYm, "h", "w", listOf(Fault.Citation("t", "https://example.com")), "")

    private fun assertThrows(text: String) {
        try {
            IncidentList.parse(text)
        } catch (_: Exception) {
            return
        }
        fail("parse should have thrown for: $text")
    }

    private fun one(fields: String) = """{"incidents": [{$fields}]}"""

    private val fullFields =
        """"id": "x", "tool": "t", "when": "2024-01", "headline": "h", "what": "w", "sources": [{"title": "s", "url": "u"}]"""

    // ── parse ──

    @Test fun parsesGoodTextInOrderWithoutUnsourced() {
        val list = IncidentList.parse(WORDS_FOR_INCIDENTS_GOOD)
        assertEquals(listOf("db-drop", "rm-rf"), list.map { it.ref })
        assertEquals(
            Fault(
                ref = "db-drop",
                product = "Agent A",
                yearMonth = "2024-11",
                heading = "Dropped the database",
                happened = "It ran a migration against production.",
                links = listOf(
                    Fault.Citation("Report one", "https://example.com/1"),
                    Fault.Citation("Report two", "https://example.com/2"),
                ),
                remarks = "Checked twice.",
            ),
            list[0],
        )
    }

    @Test fun missingNotesIsEmpty() {
        val list = IncidentList.parse(WORDS_FOR_INCIDENTS_GOOD)
        assertEquals("", list[1].remarks)
        assertEquals("", IncidentList.parse(one("$fullFields, \"notes\": null"))[0].remarks)
    }

    @Test fun emptyList() {
        assertEquals(emptyList<Fault>(), IncidentList.parse("""{"incidents": []}"""))
        assertEquals(emptyList<Fault>(), IncidentList.parse(one(fullFields.replace("""[{"title": "s", "url": "u"}]""", "[]"))))
    }

    @Test fun eachMissingRequiredValueThrows() {
        assertEquals(1, IncidentList.parse(one(fullFields)).size)
        for (key in listOf("id", "tool", "when", "headline", "what")) {
            val without = fullFields.replace(Regex(""""$key": "[^"]*", """), "")
            assertNotEquals(fullFields, without)
            assertThrows(one(without))
            assertThrows(one(fullFields.replace(Regex(""""$key": "[^"]*""""), """"$key": 12""")))
            assertThrows(one(fullFields.replace(Regex(""""$key": "[^"]*""""), """"$key": null""")))
        }
        assertThrows(one(fullFields.replace(""""title": "s", """, "")))
        assertThrows(one(fullFields.replace(""", "url": "u"""", "")))
        assertThrows(one(fullFields.replace(""""url": "u"""", """"url": 3""")))
        assertThrows(one("$fullFields, \"notes\": 5"))
    }

    @Test fun missingRequiredValueThrowsEvenInAnUnsourcedStory() {
        assertThrows(one(""""id": "x", "tool": "t", "when": "2024-01", "what": "w", "sources": []"""))
    }

    @Test fun missingListsThrow() {
        assertThrows("{}")
        assertThrows("""{"incidents": {}}""")
        assertThrows(one(fullFields.replace(Regex(""", "sources": .*"""), "")))
        assertThrows(one(fullFields.replace(Regex(""""sources": .*"""), "\"sources\": \"none\"")))
        assertThrows("""{"incidents": ["not an object"]}""")
        assertThrows(one(fullFields.replace(Regex(""""sources": .*"""), "\"sources\": [\"x\"]")))
    }

    @Test fun notJsonThrows() {
        assertThrows("")
        assertThrows("not json")
        assertThrows("[]")
        assertThrows("""{"incidents": [""")
        assertThrows("""{"incidents": []} trailing""")
        assertThrows("null")
    }

    @Test fun whitespaceAroundIsFine() {
        assertEquals(0, IncidentList.parse("  \n {\"incidents\": []}\n ").size)
    }

    // ── pick ──

    @Test fun neverRepeatsLast() {
        val list = listOf(story("a"), story("b"), story("c"))
        val random = Random(42)
        val seen = HashSet<String>()
        repeat(500) {
            val got = IncidentList.pick(list, "b", random)!!
            assertNotEquals("b", got.ref)
            seen.add(got.ref)
        }
        assertEquals(setOf("a", "c"), seen)
    }

    @Test fun onlyStoryIsRepeated() {
        val only = story("a")
        repeat(20) { assertSame(only, IncidentList.pick(listOf(only), "a", Random(it))) }
    }

    @Test fun allStoriesSameIdAsLastFallsBackToWholeList() {
        val list = listOf(story("a"), story("a"))
        val seen = HashSet<Int>()
        repeat(100) { seed ->
            val got = IncidentList.pick(list, "a", Random(seed))
            seen.add(list.indexOfFirst { it === got })
        }
        assertEquals(setOf(0, 1), seen)
    }

    @Test fun emptyIsNull() {
        assertNull(IncidentList.pick(emptyList<Fault>(), null))
        assertNull(IncidentList.pick(emptyList<Fault>(), "a", Random(1)))
    }

    @Test fun lastNotInListOrNullAllowsEveryStory() {
        val list = listOf(story("a"), story("b"), story("c"))
        for (last in listOf("zzz", null)) {
            val random = Random(7)
            val seen = HashSet<String>()
            repeat(300) { seen.add(IncidentList.pick(list, last, random)!!.ref) }
            assertEquals(setOf("a", "b", "c"), seen)
        }
    }

    @Test fun seededRandomGivesEachAllowedStory() {
        val list = listOf(story("a"), story("b"), story("c"), story("d"))
        val allowed = listOf("a", "c", "d")
        val chosen = HashSet<String>()
        for (seed in 0 until 200) {
            val expected = allowed[Random(seed).nextInt(allowed.size)]
            val got = IncidentList.pick(list, "b", Random(seed))!!.ref
            assertEquals(expected, got)
            chosen.add(got)
        }
        assertEquals(allowed.toSet(), chosen)
    }

    @Test fun roughlyEvenChances() {
        val list = listOf(story("a"), story("b"), story("c"))
        val random = Random(2026)
        val counts = HashMap<String, Int>()
        repeat(6000) { IncidentList.pick(list, "c", random)!!.ref.let { counts[it] = (counts[it] ?: 0) + 1 } }
        assertEquals(setOf("a", "b"), counts.keys)
        assertTrue(counts.values.all { it in 2700..3300 })
    }

    // ── month ──

    @Test fun monthInTwoLocales() {
        assertEquals("November 2024", story("a", "2024-11").period(Locale.US))
        assertEquals("January 2025", story("a", "2025-01").period(Locale.UK))
        assertEquals("Noviembre 2024", story("a", "2024-11").period(Locale.forLanguageTag("es")))
        assertEquals("Ноябрь 2024", story("a", "2024-11").period(Locale.forLanguageTag("ru")))
        assertEquals("Juni 2025", story("a", "2025-06").period(Locale.GERMANY))
    }

    @Test fun monthDefaultLocale() {
        val before = Locale.getDefault()
        try {
            Locale.setDefault(Locale.US)
            assertEquals("March 2023", story("a", "2023-03").period())
        } finally {
            Locale.setDefault(before)
        }
    }

    @Test fun notAMonthAsItIs() {
        for (t in listOf("", "soon", "2024", "2024-13", "2024-00", "2024-1", "24-11", "2024-11-05", " 2024-11", "2024/11")) {
            assertEquals(t, story("a", t).period(Locale.US))
        }
    }
}

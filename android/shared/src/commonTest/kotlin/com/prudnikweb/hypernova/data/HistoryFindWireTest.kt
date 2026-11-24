package com.prudnikweb.hypernova.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

// A copy of rest-history-search.json in the server's new names (wire2/fixtures-new/rest-history-search.json) (kept inline so the test doesn't depend on a file path).
private const val REST_ANSWER = """{
  "hits": [
    {
      "ref": "c0ffee00-0000-4000-8000-00000000c0de",
      "snippet": "Fix the parser so it trims its input",
      "highlights": [
        {
          "begin": 8,
          "finish": 14
        },
        {
          "begin": 21,
          "finish": 26
        }
      ],
      "speaker": "user",
      "hitCount": 3
    }
  ],
  "incomplete": false
}"""

class HistoryFindWireTest {
    private fun wire(text: String) = HistorySearch.wire(JSONObject(text))

    @Test fun realAnswer() {
        val th = wire(REST_ANSWER)
        assertFalse(th.partial)
        assertEquals(1, th.hits.size)
        val h = th.hits[0]
        assertEquals("c0ffee00-0000-4000-8000-00000000c0de", h.id)
        assertEquals("Fix the parser so it trims its input", h.snippet)
        assertEquals(listOf(8 until 14, 21 until 26), h.marks)
        assertEquals("parser", h.snippet.substring(h.marks[0].first, h.marks[0].last + 1))
        assertEquals("trims", h.snippet.substring(h.marks[1].first, h.marks[1].last + 1))
        assertFalse(h.fromClaude)
        assertEquals(3, h.matches)
        assertEquals(h, th.of("c0ffee00-0000-4000-8000-00000000c0de"))
    }

    @Test fun hitWithoutIdBetweenTwoGoodOnes() {
        val th = wire("""{"hits":[{"ref":"a","snippet":"x"},{"snippet":"no id"},{"ref":null,"snippet":"null id"},{"ref":"b","snippet":"y"}]}""")
        assertEquals(listOf("a", "b"), th.hits.map { it.id })
        assertEquals(listOf("x", "y"), th.hits.map { it.snippet })
    }

    @Test fun nonObjectEntriesSkipped() {
        val th = wire("""{"hits":[1,"two",null,{"ref":"a"}]}""")
        assertEquals(listOf("a"), th.hits.map { it.id })
    }

    @Test fun missingFields() {
        val h = wire("""{"hits":[{"ref":"a"}]}""").hits.single()
        assertEquals("", h.snippet)
        assertEquals(emptyList<IntRange>(), h.marks)
        assertFalse(h.fromClaude)
        assertEquals(0, h.matches)
    }

    @Test fun missingResults() {
        val th = wire("""{"incomplete":true}""")
        assertTrue(th.hits.isEmpty())
        assertTrue(th.partial)
        assertTrue(wire("{}").hits.isEmpty())
        assertTrue(wire("""{"hits":"nope"}""").hits.isEmpty())
    }

    @Test fun partialTrueAndMissing() {
        assertTrue(wire("""{"hits":[],"incomplete":true}""").partial)
        assertTrue(wire("""{"hits":[],"incomplete":"TRUE"}""").partial)
        assertFalse(wire("""{"hits":[]}""").partial)
        assertFalse(wire("""{"hits":[],"incomplete":false}""").partial)
        assertFalse(wire("""{"hits":[],"incomplete":1}""").partial)
    }

    @Test fun role() {
        val th = wire("""{"hits":[{"ref":"a","speaker":"assistant"},{"ref":"b","speaker":"user"},{"ref":"c","speaker":"Assistant"},{"ref":"d","speaker":" assistant"}]}""")
        assertEquals(listOf(true, false, false, false), th.hits.map { it.fromClaude })
    }

    @Test fun markMissingItsEnd() {
        val h = wire("""{"hits":[{"ref":"a","snippet":"abcdefghij","highlights":[{"begin":0,"finish":2},{"begin":4},{"finish":9},{"begin":6,"finish":8}]}]}""").hits.single()
        assertEquals(listOf(0 until 2, 6 until 8), h.marks)
    }

    @Test fun markNotANumberLeftOut() {
        val h = wire("""{"hits":[{"ref":"a","snippet":"abcdefghij","highlights":[{"begin":"x","finish":2},{"begin":1,"finish":null},{"begin":3,"finish":5},7]}]}""").hits.single()
        assertEquals(listOf(3 until 5), h.marks)
    }

    @Test fun marksOutOfOrderAndOutOfRange() {
        val h = wire("""{"hits":[{"ref":"a","snippet":"abcdefghij","highlights":[{"begin":7,"finish":99},{"begin":-5,"finish":2},{"begin":3,"finish":5},{"begin":99999999999,"finish":99999999999}]}]}""").hits.single()
        assertEquals(listOf(0 until 2, 3 until 5, 7 until 10), h.marks)
    }

    @Test fun matchesRead() {
        val th = wire("""{"hits":[{"ref":"a","hitCount":12},{"ref":"b","hitCount":"x"}]}""")
        assertEquals(listOf(12, 0), th.hits.map { it.matches })
    }

    @Test fun numericIdReadAsText() {
        assertEquals("42", wire("""{"hits":[{"ref":42}]}""").hits.single().id)
    }

    @Test fun oldNamesNoLongerRead() {
        // The same answer in the old (protocol 1) names: nothing of it is read any more.
        val th = wire("""{"results":[{"id":"a","snippet":"abcdef","marks":[{"start":0,"end":2}],"role":"assistant","matches":3}],"partial":true}""")
        assertTrue(th.hits.isEmpty())
        assertFalse(th.partial)
        // Old names inside a hit that is otherwise in the new names are not read either.
        val h = wire("""{"hits":[{"ref":"a","snippet":"abcdef","marks":[{"start":0,"end":2}],"highlights":[{"start":0,"end":2}],"role":"assistant","matches":3}]}""").hits.single()
        assertEquals(emptyList<IntRange>(), h.marks)
        assertFalse(h.fromClaude)
        assertEquals(0, h.matches)
        assertTrue(wire("""{"hits":[{"id":"a","snippet":"x"}]}""").hits.isEmpty())
    }
}

class HistoryFindMarksTest {
    private val s = "abcdefghij" // length 10

    private fun m(snippet: String, vararg p: Pair<Int, Int>) = HistorySearch.marks(snippet, p.toList())

    @Test fun inOrder() {
        assertEquals(listOf(0 until 2, 4 until 6), m(s, 0 to 2, 4 to 6))
    }

    @Test fun outOfOrder() {
        assertEquals(listOf(0 until 2, 4 until 6, 8 until 9), m(s, 8 to 9, 0 to 2, 4 to 6))
    }

    @Test fun cutToSnippetAtBothEnds() {
        assertEquals(listOf(0 until 3, 8 until 10), m(s, -4 to 3, 8 to 40))
        assertEquals(listOf(0 until 10), m(s, -1 to 11))
    }

    @Test fun whollyOutsideDropped() {
        assertEquals(emptyList<IntRange>(), m(s, 12 to 20, -6 to -1))
    }

    @Test fun empty() {
        assertEquals(listOf(5 until 6), m(s, 3 to 3, 5 to 6))
        assertEquals(emptyList<IntRange>(), m(s))
    }

    @Test fun backwards() {
        assertEquals(listOf(1 until 2), m(s, 6 to 4, 1 to 2))
    }

    @Test fun overlapping() {
        assertEquals(listOf(0 until 4, 5 until 7), m(s, 0 to 4, 3 to 6, 5 to 7))
        assertEquals(listOf(0 until 8), m(s, 0 to 8, 2 to 4))
    }

    @Test fun touchingKept() {
        assertEquals(listOf(0 until 3, 3 until 5), m(s, 3 to 5, 0 to 3))
    }

    @Test fun sameStartKeepsFirstGiven() {
        assertEquals(listOf(2 until 3), m(s, 2 to 3, 2 to 6))
        assertEquals(listOf(2 until 6), m(s, 2 to 6, 2 to 3))
        // An empty one with the same start doesn't block the next.
        assertEquals(listOf(2 until 4), m(s, 2 to 2, 2 to 4))
    }

    @Test fun droppedOneDoesNotBlock() {
        // The overlapping (dropped) 1..5 doesn't stop 4..6, which only overlaps it, not the kept 0..2.
        assertEquals(listOf(0 until 2, 4 until 6), m(s, 0 to 2, 1 to 5, 4 to 6))
    }

    @Test fun emptySnippet() {
        assertEquals(emptyList<IntRange>(), m("", 0 to 3, -1 to 1, 2 to 5))
    }
}

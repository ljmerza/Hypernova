package com.prudnikweb.hypernova.widget

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

class SecretsCheckTest {
    private val plan = SecretsCheckPlan(600)

    private fun describe(o: SecretScan.Finding) = o.misses.take(20).joinToString("\n")

    @Test
    fun tableFakePassesAndCountsEveryPart() {
        val o = SecretScan.audit(SecretsCheckTableFake(), budgetMs = 2_000)
        assertEquals(emptyList(), o.misses, describe(o))
        val expected = plan.table.size + plan.shownTable.size + plan.long.size + plan.leaks.size + plan.shapes.size
        assertEquals(expected, o.checked)
        assertEquals(plan.total, o.checked)
    }

    @Test
    fun referenceMaskerAgreesWithTheTable() {
        val wrong = SecretsCheckTable.cases.mapNotNull { c ->
            val got = SecretsCheckReference.mask(c.input, c.command)
            if (got == c.want) null else SecretsCheckReport.mismatch("reference", c.note, c.input, got, c.want)
        }
        assertEquals(emptyList(), wrong, wrong.joinToString("\n"))
    }

    @Test
    fun referenceMaskerPassesTheWholeRun() {
        val o = SecretScan.audit(SecretsCheckReference, budgetMs = 2_000)
        assertEquals(emptyList(), o.misses, describe(o))
        assertEquals(plan.total, o.checked)
    }

    @Test
    fun identityFakeFailsExactlyTheTableCasesThatWantAChange() {
        val o = SecretScan.audit(SecretsCheckIdentityFake(), budgetMs = 2_000)
        val changing = plan.table.filter { it.want != it.input }
        val changingShown = plan.shownTable.filter { it.want != it.input }
        val tableFailures = o.misses.filter { it.startsWith("table ") }
        val shownFailures = o.misses.filter { it.startsWith("shown ") }
        assertEquals(changing.size, tableFailures.size, tableFailures.joinToString("\n"))
        assertEquals(changingShown.size, shownFailures.size, shownFailures.joinToString("\n"))
        assertTrue(changing.size >= 60, "the table wants ${changing.size} changes")
        // Each failure names a changing case's input; no unchanged case fails.
        for (c in plan.table.filter { it.want == it.input }) {
            val shownInput = SecretsCheckReport.clip(c.input)
            assertTrue(tableFailures.none { it.contains("in $shownInput got") }, "unchanged case failed: ${c.input}")
        }
        assertEquals(plan.total, o.checked)
    }

    @Test
    fun shownThatReturnsTheInputLeaks() {
        val o = SecretScan.audit(SecretsCheckShownFake { s, _ -> s }, budgetMs = 2_000)
        val leaks = o.misses.filter { it.startsWith("leak ") }
        assertEquals(plan.leaks.size, leaks.size)
        assertTrue(leaks.all { it.contains("leaked") && it.contains("> window") }, leaks.first())
    }

    @Test
    fun shownLongerThanTheWindowFails() {
        // Masks properly but never cuts.
        val o = SecretScan.audit(
            SecretsCheckShownFake { s, command -> SecretsCheckReference.mask(s, command) },
            budgetMs = 2_000,
        )
        val leaks = o.misses.filter { it.startsWith("leak ") }
        assertEquals(plan.leaks.size, leaks.size)
        assertTrue(leaks.all { it.contains("> window") && !it.contains("leaked") }, leaks.first())
    }

    @Test
    fun shownThatMasksOnlyAfterCuttingLeaks() {
        // The careless order: cut to the window, then mask. A credential cut in half shows.
        val o = SecretScan.audit(
            SecretsCheckShownFake { s, command -> SecretsCheckReference.mask(s.take(600), command) },
            budgetMs = 2_000,
        )
        val leaks = o.misses.filter { it.startsWith("leak ") && it.contains("leaked") }
        assertTrue(leaks.isNotEmpty(), "cut-then-mask should leak somewhere")
    }

    @Test
    fun aThrowIsOneFailureAndTheRestRun() {
        val target = plan.table.first { !it.command && it.want != it.input }
        val o = SecretScan.audit(
            SecretsCheckHookFake { s, command -> if (!command && s == target.input) throw IllegalStateException("boom\nsecond line") },
            budgetMs = 2_000,
        )
        assertEquals(1, o.misses.size, describe(o))
        assertTrue(o.misses[0].contains("IllegalStateException"))
        assertEquals(plan.total, o.checked)
    }

    @Test
    fun aStackOverflowIsOneFailureAndTheRestRun() {
        val target = plan.table.first { it.command && it.want != it.input }
        val o = SecretScan.audit(
            SecretsCheckHookFake { s, command -> if (command && s == target.input) SecretsCheckOverflow.deep(0) },
            budgetMs = 2_000,
        )
        assertEquals(1, o.misses.size, describe(o))
        assertTrue(o.misses[0].contains("StackOverflowError"))
        assertEquals(plan.total, o.checked)
    }

    @Test
    fun aThrowOnAShapeIsOneFailure() {
        val shape = plan.shapes[7]
        val o = SecretScan.audit(
            SecretsCheckHookFake { s, _ -> if (s == shape.input) SecretsCheckOverflow.deep(0) },
            budgetMs = 2_000,
        )
        assertEquals(1, o.misses.size, describe(o))
        assertTrue(o.misses[0].startsWith("slow shape") && o.misses[0].contains("StackOverflowError"))
    }

    @Test
    fun aSlowShapeFails() {
        val shape = plan.shapes[3]
        val o = SecretScan.audit(
            SecretsCheckHookFake { s, command -> if (command && s == shape.input) SecretsCheckBusy.waitMs(150) },
            budgetMs = 100,
        )
        val slow = o.misses.filter { it.startsWith("slow shape") }
        assertTrue(slow.any { it.contains(shape.note) && it.contains("ms > 100 ms") }, describe(o))
        assertTrue(o.worstMs >= 150, "slowest ${o.worstMs}")
    }

    @Test
    fun failureLinesAreSingleAndShort() {
        val noisy = object : SecretsCheckMasker {
            override val window = 600
            override fun prose(s: String) = s + "\nnoise\r\n" + "x".repeat(5_000)
            override fun command(s: String): String {
                if (s.length > 5_000) throw IllegalArgumentException("line one\nline two " + "y".repeat(2_000))
                return " " + s
            }
            override fun shown(s: String, command: Boolean) = "\n" + s
        }
        val lines = SecretScan.audit(noisy, budgetMs = 2_000).misses +
            SecretScan.audit(SecretsCheckIdentityFake(), budgetMs = 2_000).misses
        assertTrue(lines.size > 100)
        lines.forEach(::assertOneShortLine)

        val big = "line\n".repeat(2_000)
        assertEquals(10_000, big.length)
        assertOneShortLine(SecretsCheckReport.mismatch("table prose", "x", big, big + "\n", big))
        assertOneShortLine(SecretsCheckReport.leak("leak prose", "x", big, big, "leaked \"x\""))
        assertOneShortLine(SecretsCheckReport.slow("slow shape", "x", big, 999, 200))
        assertOneShortLine(SecretsCheckReport.threw("slow shape", "x", big, RuntimeException(big)))
        assertOneShortLine(SecretsCheckReport.cap(big))
    }

    private fun assertOneShortLine(line: String) {
        if (line.any { it == '\n' || it == '\r' || it == '\u2028' || it == '\u2029' || it == '\u0085' }) fail("line break in: $line")
        assertTrue(line.length <= SecretsCheckReport.MAX_LINE, "${line.length} chars: $line")
    }

    @Test
    fun theTableItself() {
        val t = SecretsCheckTable.cases
        assertTrue(t.size >= 80, "${t.size} cases")
        assertEquals(t.size, t.map { it.input }.toSet().size, "inputs are unique")
        for (c in t) if (c.want != c.input) assertTrue(c.want.contains(SecretsCheckText.M), c.input)
        assertTrue(t.count { it.command } >= 20 && t.count { !it.command } >= 20)
        assertTrue(t.any { it.input.length > 400 + 20 && it.input.contains("&") && it.input.length <= 600 })
    }

    @Test
    fun longAndLeakInputs() {
        for (w in listOf(600, 200, 1_000)) {
            val p = SecretsCheckPlan(w)
            assertTrue(p.long.isNotEmpty())
            for (c in p.long) assertTrue(c.input.length > w + SecretsCheckPlan.SLACK, c.note)
            for (c in p.long) assertTrue(c.want.length <= w, c.note)
            for (l in p.leaks) {
                assertTrue(l.input.length > w + SecretsCheckPlan.SLACK, l.note)
                for (part in l.parts) assertTrue(l.input.contains(part), "${l.note}: $part")
            }
            // At least 40 filler lengths per shape, and both modes for the curl shapes.
            val perShape = p.leaks.groupBy { it.note.substringBefore(", credential at") }
            assertTrue(perShape.size >= 6, perShape.keys.toString())
            for ((k, v) in perShape) assertTrue(v.map { it.input.length }.toSet().size >= 40, k)
            assertTrue(p.leaks.any { it.command } && p.leaks.any { !it.command })
            assertTrue(p.shapes.size >= 20)
            for (s in p.shapes) assertTrue(s.input.length in 9_000..11_000, s.note)
        }
    }

    @Test
    fun longCasesWorkOutAsDescribed() {
        // The worked long answers hold for the reference masker too.
        for (c in plan.long) assertEquals(c.want, SecretsCheckReference.shown(c.input, c.command), c.note)
        // And the cut rule's own corners.
        assertEquals("abc", SecretsCheckText.cut(3, "abc", 10))
        assertEquals("aaaa bbbb", SecretsCheckText.cut(20, "aaaa bbbb cccc", 10))
        assertEquals("aaaaaaaaaa", SecretsCheckText.cut(1_000, "a".repeat(430), 10))
        assertEquals("a bbbbbbbb", SecretsCheckText.cut(1_000, "a bbbbbbbbbbbbb" + "c".repeat(420), 10))
        assertEquals("", SecretsCheckText.cut(1_000, "short", 10))
    }

    @Test
    fun runReturnsWithoutThrowingAndCountsThePlan() {
        val o = SecretScan.audit()
        assertEquals(SecretsCheckPlan(SecretsCheckHostMasker.window).total, o.checked)
    }

    @Test
    fun aBrokenWindowIsOneFailure() {
        val broken = object : SecretsCheckMasker {
            override val window: Int get() = throw IllegalStateException("no window")
            override fun prose(s: String) = s
            override fun command(s: String) = s
            override fun shown(s: String, command: Boolean) = s
        }
        val o = SecretScan.audit(broken)
        assertEquals(1, o.checked)
        assertEquals(1, o.misses.size)
        assertEquals(1, SecretScan.audit(SecretsCheckIdentityFake(window = 0)).misses.size)
    }
}

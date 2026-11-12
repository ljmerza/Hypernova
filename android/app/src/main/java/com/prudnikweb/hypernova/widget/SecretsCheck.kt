// Modified by Leonardo Merza, 2026. See NOTICE.
package com.prudnikweb.hypernova.widget

/** What the check runs against: the host's masker, or a test's fake. */
internal interface SecretsCheckMasker {
    val window: Int
    fun prose(s: String): String
    fun command(s: String): String
    fun shown(s: String, command: Boolean): String
}

/**
 * A self-check of the credential masker. Five parts, run in order (see [SecretsCheckPlan]):
 * the table, the table through `shown`, exact long cases, leaks at the cut, and slow shapes.
 * Every check counts once in [Outcome.cases]; a failed check adds exactly one line.
 */
internal object SecretsCheck {
    /** [cases]: how many checks ran. [failures]: one line per check that failed. [slowestMs]: the slowest shape's time. */
    class Outcome(val cases: Int, val failures: List<String>, val slowestMs: Long)

    /** Against the host's `Secrets`, with a 200 ms budget per shape. */
    fun run(): Outcome = run(SecretsCheckHostMasker)

    fun run(masker: SecretsCheckMasker, budgetMs: Long = 200): Outcome {
        val failures = ArrayList<String>()
        var cases = 0
        var slowest = 0L
        try {
            val window = try {
                masker.window
            } catch (t: Throwable) {
                return Outcome(1, listOf(SecretsCheckReport.threw("window", "", null, t)), 0)
            }
            if (window < 1 || window > SecretsCheckPlan.MAX_WINDOW) {
                return Outcome(
                    1,
                    listOf(SecretsCheckReport.cap("window: $window is outside 1..${SecretsCheckPlan.MAX_WINDOW}, nothing else checked")),
                    0,
                )
            }
            val plan = SecretsCheckPlan(window)

            // 1. The table, through prose or command.
            for (c in plan.table) {
                cases++
                val kind = "table ${mode(c.command)}"
                val line = check(kind, c.note, c.input) {
                    val got = if (c.command) masker.command(c.input) else masker.prose(c.input)
                    if (got == c.want) null else SecretsCheckReport.mismatch(kind, c.note, c.input, got, c.want)
                }
                if (line != null) failures.add(line)
            }

            // 2. The table through shown, for every case that fits the window.
            for (c in plan.shownTable) {
                cases++
                val kind = "shown ${mode(c.command)}"
                val line = check(kind, c.note, c.input) {
                    val got = masker.shown(c.input, c.command)
                    if (got == c.want) null else SecretsCheckReport.mismatch(kind, c.note, c.input, got, c.want)
                }
                if (line != null) failures.add(line)
            }

            // 3. Exact long cases.
            for (c in plan.long) {
                cases++
                val kind = "long ${mode(c.command)}"
                val line = check(kind, c.note, c.input) {
                    val got = masker.shown(c.input, c.command)
                    if (got == c.want) null else SecretsCheckReport.mismatch(kind, c.note, c.input, got, c.want)
                }
                if (line != null) failures.add(line)
            }

            // 4. Leaks at the cut.
            for (l in plan.leaks) {
                cases++
                val kind = "leak ${mode(l.command)}"
                val line = check(kind, l.note, l.input) {
                    val got = masker.shown(l.input, l.command)
                    val leaked = l.parts.filter { got.contains(it) }
                    val tooLong = got.length > window
                    if (leaked.isEmpty() && !tooLong) {
                        null
                    } else {
                        val why = buildString {
                            if (leaked.isNotEmpty()) append("leaked ").append(SecretsCheckReport.clip(leaked.first(), 0, 20))
                            if (tooLong) {
                                if (isNotEmpty()) append(", ")
                                append("${got.length} chars > window $window")
                            }
                        }
                        SecretsCheckReport.leak(kind, l.note, l.input, got, why)
                    }
                }
                if (line != null) failures.add(line)
            }

            // 5. Shapes that would make a careless matcher slow, timed through command.
            for (s in plan.shapes) {
                cases++
                val kind = "slow shape"
                val start = System.nanoTime()
                var thrown: Throwable? = null
                try {
                    masker.command(s.input)
                } catch (t: Throwable) {
                    thrown = t
                }
                val ms = (System.nanoTime() - start) / 1_000_000
                if (ms > slowest) slowest = ms
                val line = when {
                    thrown != null -> SecretsCheckReport.threw(kind, s.note, s.input, thrown)
                    ms > budgetMs -> SecretsCheckReport.slow(kind, s.note, s.input, ms, budgetMs)
                    else -> null
                }
                if (line != null) failures.add(line)
            }
        } catch (t: Throwable) {
            // Only a fault in the check itself (say, out of memory building inputs) lands here.
            cases++
            failures.add(SecretsCheckReport.threw("self-check", "aborted", null, t))
        }
        return Outcome(cases, failures, slowest)
    }

    private fun mode(command: Boolean) = if (command) "command" else "prose"

    /** Runs one check; anything thrown (a StackOverflowError included) becomes its failure line. */
    private inline fun check(kind: String, note: String, input: String, body: () -> String?): String? =
        try {
            body()
        } catch (t: Throwable) {
            SecretsCheckReport.threw(kind, note, input, t)
        }
}

package com.prudnikweb.hypernova.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Security rule 5: the masker never hangs or overflows, on any input. */
class AllowRuleSpeedTest {
    private val size = 100_000

    private fun fill(unit: String, n: Int = size): String {
        val b = StringBuilder(n + unit.length)
        while (b.length < n) b.append(unit)
        return b.substring(0, n)
    }

    /** Runs prose and command masking over each input, each within [budgetMs]. */
    private fun fast(name: String, inputs: List<String>, budgetMs: Long = 1000) {
        // Warm the JIT a little so the first measured run isn't the interpreter's.
        Secrets.command(inputs.first().take(2000))
        for ((i, s) in inputs.withIndex()) {
            for (command in listOf(true, false)) {
                val start = System.nanoTime()
                if (command) Secrets.command(s) else Secrets.mask(s)
                val ms = (System.nanoTime() - start) / 1_000_000
                assertTrue("$name #$i (${if (command) "command" else "prose"}): $ms ms", ms < budgetMs)
            }
        }
    }

    @Test
    fun securityRule5Rule1KnownKeysLinear() = fast(
        "rule 1",
        listOf(
            fill("sk-"), fill("1234567:" + "a".repeat(29) + " "), fill("9") + ":", fill("ghp_" + "a".repeat(19) + " "),
            fill("xoxb-"), fill("AKIA"), fill("1-"), fill("123456:"), fill("github_pat_"), fill("sk-a-"),
        ),
    )

    @Test
    fun securityRule5Rule2AddressesLinear() = fast(
        "rule 2",
        listOf(
            fill("://"), fill("://" + "u".repeat(199) + ":" + "p".repeat(150) + " "), "://a:" + fill("b:"),
            fill("://a:"), fill("://" + "u".repeat(300)), fill(":/"),
        ),
    )

    @Test
    fun securityRule5Rule3CurlLinear() = fast(
        "rule 3",
        listOf(
            fill("curl "), "curl -d \"" + fill("x \\\" ") + " -u a:b", fill("curl -d 'x -u "), "curl " + fill("\\\\") + " -u a:b",
            fill("curl \\\n -s "), "curl " + fill("\"" + "q".repeat(590) + "\" ") + " -u a:b", "curl -" + fill("s"),
            "curl -u" + fill(" ") + "x", "curl " + fill("--user="), "curl " + fill(" -u \"a"), fill("curl \""),
            fill("curl '"), "curl " + fill(" -u "), "curl " + fill(" -u a\\"), "curl " + fill("\"\\"), fill("wget -u "),
        ),
    )

    @Test
    fun securityRule5Rule4KeyValuesLinear() = fast(
        "rule 4",
        listOf(
            fill("TOKEN"), fill("token="), "secret=" + fill("a1"), fill("password        =        "),
            "api_key" + fill(" "), fill("password: “"), fill("Bearer "), "Authorization: " + fill("Bearer "),
            fill("x-auth-"), "max_tokens=" + fill("1,"), fill("api_key=\"" + "a1".repeat(195)), fill("--token "),
            fill("-a"), fill("x-token-"), fill("token-" + "x".repeat(87) + "="), fill("_auth_"), fill("a" .repeat(92) + "-token: "),
            fill("token='" + "x".repeat(399)), fill("tokens: 1."),
        ),
    )

    @Test
    fun securityRule5Rule5LongRunsLinear() = fast(
        "rule 5",
        listOf(fill("0"), fill("aB3"), fill("aB"), fill("a".repeat(31) + "."), fill("a+/=")),
    )

    @Test
    fun securityRule5ShownOnAMegabyteIsFast() {
        val s = fill("curl -u a:b \"x\" token=abc sk-", 1_000_000)
        Secrets.shown(s.take(5000), true)
        val start = System.nanoTime()
        for (i in 0 until 10) Secrets.shown(s, i % 2 == 0)
        val ms = (System.nanoTime() - start) / 1_000_000 / 10
        assertTrue("$ms ms", ms < 100)
    }

    @Test
    fun securityRule5NoStackOverflowOnTenThousandQuotedStrings() {
        val strings = fill("\"a b\" ", 10_000 * 6)
        for (s in listOf("curl $strings -u a:b", "echo $strings", "token=$strings", "curl " + fill("'a' ", 40_000))) {
            Secrets.command(s)
            Secrets.mask(s)
            Secrets.shown(s, true)
        }
        // The curl command ends after 600 pieces, so the -u at the far end is not in it.
        val near = "curl " + fill("\"a b\" ", 6 * 100) + "-u a:b"
        assertEquals("curl " + fill("\"a b\" ", 6 * 100) + "-u •••", Secrets.command(near))
    }
}

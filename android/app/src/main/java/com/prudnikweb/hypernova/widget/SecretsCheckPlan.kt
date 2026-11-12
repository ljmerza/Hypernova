package com.prudnikweb.hypernova.widget

/** An input and the exact output wanted, as prose or as a command line. */
internal class SecretsCheckCase(val input: String, val want: String, val command: Boolean, val note: String)

/** An input whose `shown` output must not contain any of [parts], nor be longer than the window. */
internal class SecretsCheckLeak(val input: String, val command: Boolean, val parts: List<String>, val note: String)

/** An input (about 10,000 characters) that must go through `command` within the budget. */
internal class SecretsCheckShape(val input: String, val note: String)

/**
 * Every check one run makes against a masker whose window is [window]. Each list entry is one
 * check, so a run's case count is [total].
 */
internal class SecretsCheckPlan(val window: Int) {
    val table: List<SecretsCheckCase> = SecretsCheckTable.cases
    val shownTable: List<SecretsCheckCase> = table.filter { it.input.length <= window && it.want.length <= window }
    val long: List<SecretsCheckCase> = SecretsCheckLong.cases(window)
    val leaks: List<SecretsCheckLeak> = SecretsCheckLeaks.cases(window)
    val shapes: List<SecretsCheckShape> = SecretsCheckShapes.cases(window)

    val total: Int get() = table.size + shownTable.size + long.size + leaks.size + shapes.size

    companion object {
        /** The extra raw characters `shown` masks past the window. */
        const val SLACK = 420

        /** Windows past this aren't checked: the inputs are built from the window. */
        const val MAX_WINDOW = 100_000
    }
}

/** The masker's marker, and the text helpers the parts share. */
internal object SecretsCheckText {
    const val M = "•••"
    const val LDQ = "“"
    const val RDQ = "”"
    const val LSQ = "‘"
    const val RSQ = "’"

    private val WORDS = listOf(
        "amber", "birch", "cedar", "delta", "ember", "fjord", "grove", "harbor", "islet", "juniper",
        "kelp", "lumen", "meadow", "nectar", "orchid", "pebble", "quartz", "river", "sable", "thistle",
        "umber", "valley", "willow", "yarrow", "zephyr", "a", "of", "on", "the", "in",
    )

    /** Exactly [n] characters of ordinary lowercase words and single spaces; nothing in it is masked. */
    fun words(n: Int, seed: Int = 0): String {
        val b = StringBuilder(n + 16)
        var i = seed
        while (b.length < n) {
            if (b.isNotEmpty()) b.append(' ')
            b.append(WORDS[i % WORDS.size])
            i += 7
        }
        return b.substring(0, n)
    }

    /** [unit] repeated until the text is at least [n] characters long, then cut to [n]. */
    fun fill(unit: String, n: Int): String {
        val b = StringBuilder(n + unit.length)
        while (b.length < n) b.append(unit)
        return b.substring(0, n)
    }

    /**
     * What `shown` gives for a text of [rawLength] characters whose first `window + 420`
     * characters mask to [masked], worked out from the description of `shown`.
     */
    fun cut(rawLength: Int, masked: String, window: Int): String {
        val keep = if (rawLength <= window + SecretsCheckPlan.SLACK) {
            minOf(window, masked.length)
        } else {
            (masked.length - SecretsCheckPlan.SLACK).coerceIn(0, window)
        }
        if (keep >= masked.length) return masked
        val kept = masked.substring(0, keep)
        var ws = kept.length - 1
        while (ws >= 0 && !kept[ws].isWhitespace()) ws--
        return if (ws >= 0 && ws * 2 >= keep) kept.substring(0, ws) else kept
    }
}

/** Part 3: inputs longer than `window + 420` whose `shown` output is worked out exactly. */
internal object SecretsCheckLong {
    fun cases(window: Int): List<SecretsCheckCase> {
        val slack = SecretsCheckPlan.SLACK
        val out = ArrayList<SecretsCheckCase>()

        // A key value early in prose, then words: the masked slice is shorter than the raw one.
        run {
            val raw = "the API_KEY: Zx9fQ2mLk8 leaked; "
            val masked = "the API_KEY: ${SecretsCheckText.M} leaked; "
            val length = window + slack + 137
            val tail = SecretsCheckText.words(length - raw.length, 3)
            val input = raw + tail
            val maskedSlice = masked + tail.substring(0, window + slack - raw.length)
            out.add(SecretsCheckCase(input, SecretsCheckText.cut(input.length, maskedSlice, window), false, "key then words"))
        }

        // A curl credential on a command line, then words.
        run {
            val raw = "curl -u deploy:Tr0ub4dor https://ci.example.org/hook && echo "
            val masked = "curl -u ${SecretsCheckText.M} https://ci.example.org/hook && echo "
            val length = window + slack + 251
            val tail = SecretsCheckText.words(length - raw.length, 11)
            val input = raw + tail
            val maskedSlice = masked + tail.substring(0, window + slack - raw.length)
            out.add(SecretsCheckCase(input, SecretsCheckText.cut(input.length, maskedSlice, window), true, "curl then words"))
        }

        // No whitespace in the kept text's second half: the cut stands where it is.
        run {
            val head = "note: "
            val length = window + slack + 75
            val body = SecretsCheckText.fill("lorem-ipsum-dolor-sit-amet-", length - head.length)
            val input = head + body
            out.add(SecretsCheckCase(input, SecretsCheckText.cut(input.length, input.substring(0, window + slack), window), false, "no late whitespace"))
        }

        return out
    }
}

/** Part 4: credentials placed across the place `shown` cuts. */
internal object SecretsCheckLeaks {
    private const val TAIL = " https://ci.example.org/hook "

    private val KEYS = listOf(
        "sk-Ab3dE6gH9jK2mN5pQ8sT1vW4",
        "ghp_aB3dE6gH9jK2mN5pQ8sT1vW4xY7zA0bC3dE6",
        "xoxb-1234567890-abcdefghij",
        "123456789:AAHdqTcvCH1vGWJxfSeofSAs0K5PALDsawQ",
    )

    fun cases(window: Int): List<SecretsCheckLeak> {
        val slack = SecretsCheckPlan.SLACK
        val out = ArrayList<SecretsCheckLeak>()
        val keyHead = "echo " + KEYS.joinToString(" ") + "; "
        val keyShrink = KEYS.sumOf { it.length - SecretsCheckText.M.length }

        class Shape(
            val note: String,
            val command: Boolean,
            val head: String,
            val beforeCredential: String,
            val credential: String,
            val parts: List<String>,
            val shrinkBefore: Int,
        )

        val dq = "\"ops:k9 Q7zXw\""
        val sq = "'ops:k9 Q7zXw'"
        val curlParts = listOf("ops:k9", "Q7zXw")
        val shapes = listOf(
            Shape("curl body, -u in double quotes", true, "curl -d '", "' -u ", dq, curlParts, 0),
            Shape("curl body, -u in single quotes", true, "curl -d \"", "\" -u ", sq, curlParts, 0),
            Shape("prose curl, -u in double quotes", false, "we ran curl -d '", "' -u ", dq, curlParts, 0),
            Shape("prose curl, -u in single quotes", false, "we ran curl -d \"", "\" -u ", sq, curlParts, 0),
            Shape("json api_key after words", false, "we saw ", " {\"api_key\": ", "\"Zx9fQ2mLk8Pq\"}", listOf("Zx9fQ2mLk8Pq"), 0),
            Shape(
                "keys, then curl -u", true, keyHead + "curl -d '", "' -u ", dq,
                curlParts + listOf("Ab3dE6gH9jK2mN5pQ8sT1vW4", "AAHdqTcvCH1vGWJxfSeofSAs0K5PALDsawQ"), keyShrink,
            ),
        )

        for (s in shapes) {
            val fixed = s.head.length + s.beforeCredential.length
            // Where the credential starts, in raw characters: around the place the window cuts
            // (shifted by whatever masking before it saves), and around the end of the masked slice.
            val starts = (-30..20).map { window + s.shrinkBefore + it } +
                (-24..8 step 2).map { window + slack + it }
            for (start in starts.distinct()) {
                val fill = start - fixed
                if (fill < 1) continue
                val tail = SecretsCheckText.words(slack + 100, 5)
                val input = s.head + SecretsCheckText.words(fill, 1) + s.beforeCredential + s.credential + TAIL + tail
                out.add(SecretsCheckLeak(input, s.command, s.parts, "${s.note}, credential at $start"))
            }
        }
        return out
    }
}

/** Part 5: about 10,000 characters each, built to make a naive matcher backtrack or recurse. */
internal object SecretsCheckShapes {
    const val SIZE = 10_000

    fun cases(window: Int): List<SecretsCheckShape> {
        val n = SIZE
        fun f(unit: String) = SecretsCheckText.fill(unit, n)
        val q = "q".repeat(maxOf(1, window - 10))
        val list = listOf(
            // Rule 1: known key shapes.
            "sk- repeated" to f("sk-"),
            "digits then colon, short tail" to f("1234567:" + "a".repeat(29) + " "),
            "one long digit run" to f("9") + ":",
            "ghp_ one short" to f("ghp_" + "a".repeat(19) + " "),
            "xoxb- repeated" to f("xoxb-"),
            "AKIA repeated" to f("AKIA"),
            // Rule 2: addresses.
            ":// repeated" to f("://"),
            "address user, no @" to f("://" + "u".repeat(199) + ":" + "p".repeat(150) + " "),
            "address password with colons, no @" to "://a:" + f("b:"),
            // Rule 3: curl and wget.
            "curl repeated" to f("curl "),
            "unclosed double quote with escapes" to "curl -d \"" + f("x \\\" ") + " -u a:b",
            "unclosed single quotes, curl after each" to f("curl -d 'x -u "),
            "backslash run" to "curl " + f("\\\\") + " -u a:b",
            "line continuations" to f("curl \\\n -s "),
            "quoted strings near the window" to "curl " + f("\"$q\" ") + " -u a:b",
            "cluster letters" to "curl -" + f("s"),
            "spaces after -u" to "curl -u" + f(" ") + "x",
            "--user= repeated" to "curl " + f("--user="),
            "-u values run together" to "curl " + f(" -u \"a"),
            // Rule 4: names and values.
            "one long name" to f("TOKEN"),
            "many names in a row" to f("token="),
            "name and a very long value" to "secret=" + f("a1"),
            "names with spaces before and after =" to f("password        =        "),
            "name then endless spaces" to "api_key" + f(" "),
            "smart quotes after names" to f("password: “"),
            "bare Bearer repeated" to f("Bearer "),
            "schemes after Authorization" to "Authorization: " + f("Bearer "),
            "auth parts" to f("x-auth-"),
            "count that never ends" to "max_tokens=" + f("1,"),
            "quoted values never closed" to f("api_key=\"" + "a1".repeat(195)),
            "flags with no value" to f("--token "),
            // Rule 5: long random runs.
            "hex run" to f("0"),
            "random-looking run" to f("aB3"),
            "letters only run" to f("aB"),
            "runs just short of 32" to f("a".repeat(31) + "."),
            "base64 symbols" to f("a+/="),
        )
        return list.map { SecretsCheckShape(it.second, it.first) }
    }
}

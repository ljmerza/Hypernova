package com.prudnikweb.hypernova.data.changes

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CodeRunsTest {
    private fun runs(line: String, path: String) = codeRuns(line, path).map { Triple(line.substring(it.start, it.end), it.kind, it.start) }
    private fun kinds(line: String, path: String) = codeRuns(line, path).map { line.substring(it.start, it.end) to it.kind }

    @Test fun keywordsStringsAndNumbers() {
        assertEquals(
            listOf("val" to CodeKind.Keyword, "\"hi\"" to CodeKind.Text, "42" to CodeKind.Number),
            kinds("val greeting = \"hi\" + 42", "Main.kt"),
        )
        assertEquals(
            listOf("def" to CodeKind.Keyword, "return" to CodeKind.Keyword, "None" to CodeKind.Keyword),
            kinds("def run(): return None", "x.py"),
        )
    }

    @Test fun requiredKeywords() {
        for (word in listOf("fun", "val", "return", "const", "export", "function", "if", "else", "for", "while",
            "class", "def", "select", "None", "True", "False", "null", "true", "false")) {
            assertEquals(listOf(word to CodeKind.Keyword), kinds(word, "a.ts"), word)
        }
    }

    @Test fun namesAndKeywordsInsideLongerWordsAreNotColoured() {
        assertEquals(emptyList(), kinds("counter funny value_if classy", "a.kt"))
        assertEquals(emptyList(), kinds("x1 abc", "a.kt"))
    }

    @Test fun hashCommentGroup() {
        for (ext in listOf("py", "sh", "bash", "zsh", "rb", "yml", "yaml", "toml", "conf", "ini", "env", "pl", "r", "mk")) {
            assertEquals(listOf("# note" to CodeKind.Comment), kinds("x # note", "f.$ext"), ext)
            assertEquals(emptyList(), kinds("x // note", "f.$ext").filter { it.second == CodeKind.Comment }, ext)
        }
    }

    @Test fun slashCommentGroup() {
        for (ext in listOf("kt", "kts", "java", "js", "mjs", "cjs", "ts", "tsx", "jsx", "swift", "go", "rs", "c", "h",
            "cpp", "hpp", "cc", "cs", "gradle", "dart", "scala", "php", "css", "scss", "json5", "vue", "svelte", "m", "mm")) {
            assertEquals(listOf("// note" to CodeKind.Comment), kinds("x // note", "f.$ext"), ext)
            assertEquals(listOf("/* a */" to CodeKind.Comment), kinds("x /* a */ y", "f.$ext"), ext)
        }
    }

    @Test fun hashIsNotACommentInKotlinNorInsideAString() {
        assertEquals(emptyList(), kinds("x # y", "a.kt"))
        assertEquals(listOf("\"# not\"" to CodeKind.Text), kinds("s = \"# not\"", "a.py"))
    }

    @Test fun blockCommentClosedAndNot() {
        assertEquals(
            listOf("/* a */" to CodeKind.Comment, "val" to CodeKind.Keyword),
            kinds("/* a */ val x", "a.kt"),
        )
        assertEquals(listOf("/* open val" to CodeKind.Comment), kinds("x /* open val", "a.kt"))
    }

    @Test fun aLineStartingWithStarInASlashFile() {
        assertEquals(listOf("* doc val" to CodeKind.Comment), kinds("   * doc val", "a.java"))
        assertEquals(listOf("*/" to CodeKind.Comment), kinds(" */", "a.java"))
        assertEquals(emptyList(), kinds(" * x", "a.py"))
        assertEquals(listOf("2" to CodeKind.Number), kinds("a * 2", "a.kt"))
    }

    @Test fun dashCommentGroup() {
        assertEquals(listOf("select" to CodeKind.Keyword, "-- all" to CodeKind.Comment), kinds("select x -- all", "q.sql"))
        assertEquals(listOf("-- note" to CodeKind.Comment), kinds("x -- note", "init.lua"))
        assertEquals(emptyList(), kinds("x # note", "q.sql").filter { it.second == CodeKind.Comment })
    }

    @Test fun markupComments() {
        for (ext in listOf("html", "xml", "svg")) {
            assertEquals(listOf("<!-- hi -->" to CodeKind.Comment), kinds("<p><!-- hi --></p>", "a.$ext"), ext)
            assertEquals(listOf("<!-- open" to CodeKind.Comment), kinds("<p><!-- open", "a.$ext"), ext)
        }
    }

    @Test fun anExtensionInNoGroupTakesBoth() {
        assertEquals(listOf("// a" to CodeKind.Comment), kinds("x // a", "f.zig"))
        assertEquals(listOf("# a" to CodeKind.Comment), kinds("x # a", "f.zig"))
    }

    @Test fun plainTextAndNoExtensionAreNotColoured() {
        for (path in listOf("a.md", "a.txt", "a.csv", "a.log", "a.rst", "LICENSE", "bin/run", "trailing.")) {
            assertEquals(emptyList(), codeRuns("val x = \"s\" // 1 # 2", path), path)
        }
    }

    @Test fun theExtensionsCaseIsIgnored() {
        assertEquals(listOf("// a" to CodeKind.Comment), kinds("x // a", "Main.KT"))
        assertEquals(listOf("# a" to CodeKind.Comment), kinds("x # a", "RUN.Py"))
    }

    @Test fun dockerfileInAnyCaseAndPath() {
        for (path in listOf("Dockerfile", "dockerfile", "DOCKERFILE", "deploy/web/DockerFile")) {
            assertEquals(listOf("# base" to CodeKind.Comment), kinds("RUN make # base", path), path)
        }
    }

    @Test fun unterminatedStringsAndEscapes() {
        assertEquals(listOf("\"open to the end" to CodeKind.Text), kinds("x = \"open to the end", "a.kt"))
        assertEquals(listOf("'a\\'b'" to CodeKind.Text, "1" to CodeKind.Number), kinds("'a\\'b' 1", "a.js"))
        assertEquals(listOf("`t`" to CodeKind.Text), kinds("`t`", "a.js"))
    }

    @Test fun numbers() {
        assertEquals(listOf("1_000_000" to CodeKind.Number), kinds("x = 1_000_000", "a.kt"))
        assertEquals(listOf("3.14" to CodeKind.Number), kinds("x = 3.14", "a.kt"))
        assertEquals(listOf("0xFF_ff" to CodeKind.Number), kinds("x = 0xFF_ff", "a.kt"))
        assertEquals(emptyList(), kinds("x1 = 12px", "a.kt"))
    }

    @Test fun theLengthLimit() {
        val at600 = "val " + "a".repeat(596)
        assertEquals(600, at600.length)
        assertEquals(listOf("val" to CodeKind.Keyword), kinds(at600, "a.kt"))
        val at601 = at600 + "a"
        assertEquals(emptyList(), codeRuns(at601, "a.kt"))
    }

    @Test fun runsAreInOrderAndNeverOverlap() {
        val lines = listOf(
            "val s = \"a // b\" /* c */ + 1.5 // d",
            "if (x == 'y') return 0x1F else \"unclosed",
            "  * star",
            "for (i in 0..10) { println(\"\$i\") } /* open",
        )
        for (line in lines) for (path in listOf("a.kt", "a.py", "a.sql", "a.html", "a.zig")) {
            val runs = codeRuns(line, path)
            var last = 0
            for (r in runs) {
                assertTrue(r.start >= last && r.end > r.start && r.end <= line.length, "$line in $path: $runs")
                last = r.end
            }
        }
    }
}

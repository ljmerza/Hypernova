package com.prudnikweb.hypernova.data

import com.prudnikweb.hypernova.data.ChatRowsFixtures.diff
import com.prudnikweb.hypernova.data.ChatRowsFixtures.text
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ChatRowsSmallTest {

    // ports

    @Test fun portsTableRows() {
        assertEquals(listOf(5173, 8080), Items.ports("dev server on http://localhost:5173/ and api at 127.0.0.1:8080"))
        assertEquals(listOf(3000), Items.ports("[::1]:3000, again localhost:3000"))
        assertEquals(emptyList<Int>(), Items.ports("localhost:9"))
        assertEquals(emptyList<Int>(), Items.ports("localhost:000"))
        assertEquals(listOf(12345), Items.ports("localhost:123456"))
        assertEquals(emptyList<Int>(), Items.ports("localhost:99999"))
        assertEquals(listOf(4000), Items.ports("localhost:47322 and localhost:4000"))
        assertEquals(listOf(81, 82, 83), Items.ports("0.0.0.0:81 localhost:82 localhost:83 localhost:84"))
        assertEquals(emptyList<Int>(), Items.ports("host:8080"))
        assertEquals(emptyList<Int>(), Items.ports("example.com:443"))
        assertEquals(emptyList<Int>(), Items.ports(null))
        assertEquals(emptyList<Int>(), Items.ports(""))
    }

    @Test fun portsInUrlAndInsideWords() {
        assertEquals(listOf(6006), Items.ports("open https://localhost:6006/?path=/story"))
        assertEquals(listOf(7070), Items.ports("xxlocalhost:7070yy"))
        assertEquals(listOf(9090), Items.ports("bind=10.0.0.0:9090"))
        assertEquals(listOf(4321), Items.ports("http://127.0.0.1:4321abc"))
    }

    @Test fun portsFivePlusDigits() {
        assertEquals(listOf(65535), Items.ports("localhost:65535"))
        assertEquals(listOf(65535), Items.ports("localhost:6553599"))
        assertEquals(emptyList<Int>(), Items.ports("localhost:65536"))
        assertEquals(listOf(10), Items.ports("localhost:10"))
    }

    @Test fun portsEachOwnPortExcluded() {
        assertEquals(emptyList<Int>(), Items.ports("localhost:47321"))
        assertEquals(emptyList<Int>(), Items.ports("localhost:47322"))
        assertEquals(emptyList<Int>(), Items.ports("localhost:47323"))
        assertEquals(listOf(47324), Items.ports("localhost:47323 localhost:47324"))
    }

    @Test fun portsLimitOfThree() {
        assertEquals(listOf(1111, 2222, 3333), Items.ports("localhost:1111 localhost:1111 localhost:2222 [::1]:3333 localhost:4444"))
    }

    @Test fun portsNeedColonRightAfterAddress() {
        assertEquals(emptyList<Int>(), Items.ports("localhost :3000"))
        assertEquals(emptyList<Int>(), Items.ports("localhost"))
    }

    // shortPath

    @Test fun shortPathTable() {
        assertEquals("lib/x.ts", Items.shortPath("/srv/proj/lib/x.ts", "/srv/proj"))
        assertEquals("lib/x.ts", Items.shortPath("/srv/proj/lib/x.ts", "/srv/proj///"))
        assertEquals("/srv/project2/x.ts", Items.shortPath("/srv/project2/x.ts", "/srv/proj"))
        assertEquals("/srv/proj", Items.shortPath("/srv/proj", "/srv/proj"))
        assertEquals("~/notes/a.md", Items.shortPath("/Users/kim/notes/a.md", null))
        assertEquals("a.md", Items.shortPath("/Users/kim/notes/a.md", "/Users/kim/notes"))
        assertEquals("/Users/kim", Items.shortPath("/Users/kim", null))
        assertEquals("/home/kim/a.md", Items.shortPath("/home/kim/a.md", null))
        assertEquals("/etc/hosts", Items.shortPath("/etc/hosts", "/"))
    }

    @Test fun shortPathOtherCases() {
        assertEquals("//x", Items.shortPath("//x", "//"))
        assertEquals("/Users//a", Items.shortPath("/Users//a", null))
        assertEquals("~/", Items.shortPath("/Users/lee/", null))
        assertEquals("~/q.txt", Items.shortPath("/Users/lee/q.txt", "/opt"))
    }

    // mcpServer and verbs

    @Test fun mcpServerExamples() {
        assertEquals("notes", Items.mcpServer("mcp__notes__search"))
        assertEquals("a_b", Items.mcpServer("mcp__a_b__c__d"))
        assertNull(Items.mcpServer("mcp____x"))
        assertNull(Items.mcpServer("mcp__solo"))
        assertNull(Items.mcpServer("Read"))
        assertNull(Items.mcpServer("mcp__ __x"))
    }

    // replaced

    @Test fun replacedWorkedExamples() {
        assertEquals(diff(" b, c,-d,+X, e, f"), Items.replaced(text("a b c d e f g"), text("a b c X e f g")))
        assertEquals(diff(" a"), Items.replaced("a", "a"))
        assertEquals(diff(" c, d"), Items.replaced(text("a b c d"), text("a b c d")))
        assertEquals(diff("+x,+y"), Items.replaced("", text("x y")))
        assertEquals(diff("-x,-y"), Items.replaced(text("x y"), ""))
        assertEquals(diff(" m, n,+o"), Items.replaced(text("m n"), text("m n o")))
        assertEquals(diff("-a, b"), Items.replaced(text("a b"), "b"))
    }

    @Test fun replacedBothEmptyAndOverlap() {
        assertEquals(emptyList<DiffLine>(), Items.replaced("", ""))
        // "a a" -> "a": common start takes one "a"; the end can't reuse it.
        assertEquals(diff(" a,-a"), Items.replaced(text("a a"), "a"))
    }

    // change

    @Test fun changeEdit() {
        assertEquals(diff("-p,+q"), Items.change("Edit", mapOf("old_string" to "p", "new_string" to "q"), emptyList()))
        assertEquals(diff("+r"), Items.change("Edit", mapOf("new_string" to "r"), emptyList()))
        assertNull(Items.change("Edit", mapOf("old_string" to "p"), emptyList()))
        assertNull(Items.change("Edit", mapOf("old_string" to "", "new_string" to ""), emptyList()))
    }

    @Test fun changeMultiEdit() {
        val lines = Items.change("MultiEdit", emptyMap(), listOf("u" to "v", "" to "w"))
        assertEquals(listOf(DiffLine('-', "u"), DiffLine('+', "v"), DiffLine('~', ""), DiffLine('+', "w")), lines)
        assertNull(Items.change("MultiEdit", emptyMap(), emptyList()))
        assertNull(Items.change("MultiEdit", emptyMap(), listOf("" to "")))
    }

    @Test fun changeWriteAndNotebook() {
        assertEquals(diff("+k,+l"), Items.change("Write", mapOf("content" to "k\nl\n\n"), emptyList()))
        assertNull(Items.change("Write", emptyMap(), emptyList()))
        assertEquals(diff("+cell"), Items.change("NotebookEdit", mapOf("new_source" to "cell\n"), emptyList()))
        assertNull(Items.change("NotebookEdit", mapOf("content" to "x"), emptyList()))
    }

    @Test fun changeOtherTool() {
        assertNull(Items.change("Bash", mapOf("content" to "x", "new_string" to "y"), listOf("a" to "b")))
    }
}

package com.prudnikweb.hypernova.data

import com.prudnikweb.hypernova.data.ChatRowsFixtures.diff
import com.prudnikweb.hypernova.data.ChatRowsFixtures.text
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ChatRowsSmallTest {

    // servesOn

    @Test fun portsTableRows() {
        assertEquals(listOf(5173, 8080), Posts.servesOn("dev server on http://localhost:5173/ and api at 127.0.0.1:8080"))
        assertEquals(listOf(3000), Posts.servesOn("[::1]:3000, again localhost:3000"))
        assertEquals(emptyList<Int>(), Posts.servesOn("localhost:9"))
        assertEquals(emptyList<Int>(), Posts.servesOn("localhost:000"))
        assertEquals(listOf(12345), Posts.servesOn("localhost:123456"))
        assertEquals(emptyList<Int>(), Posts.servesOn("localhost:99999"))
        assertEquals(listOf(4000), Posts.servesOn("localhost:47322 and localhost:4000"))
        assertEquals(listOf(81, 82, 83), Posts.servesOn("0.0.0.0:81 localhost:82 localhost:83 localhost:84"))
        assertEquals(emptyList<Int>(), Posts.servesOn("host:8080"))
        assertEquals(emptyList<Int>(), Posts.servesOn("example.com:443"))
        assertEquals(emptyList<Int>(), Posts.servesOn(null))
        assertEquals(emptyList<Int>(), Posts.servesOn(""))
    }

    @Test fun portsInUrlAndInsideWords() {
        assertEquals(listOf(6006), Posts.servesOn("open https://localhost:6006/?path=/story"))
        assertEquals(listOf(7070), Posts.servesOn("xxlocalhost:7070yy"))
        assertEquals(listOf(9090), Posts.servesOn("bind=10.0.0.0:9090"))
        assertEquals(listOf(4321), Posts.servesOn("http://127.0.0.1:4321abc"))
    }

    @Test fun portsFivePlusDigits() {
        assertEquals(listOf(65535), Posts.servesOn("localhost:65535"))
        assertEquals(listOf(65535), Posts.servesOn("localhost:6553599"))
        assertEquals(emptyList<Int>(), Posts.servesOn("localhost:65536"))
        assertEquals(listOf(10), Posts.servesOn("localhost:10"))
    }

    @Test fun portsEachOwnPortExcluded() {
        assertEquals(emptyList<Int>(), Posts.servesOn("localhost:47321"))
        assertEquals(emptyList<Int>(), Posts.servesOn("localhost:47322"))
        assertEquals(emptyList<Int>(), Posts.servesOn("localhost:47323"))
        assertEquals(listOf(47324), Posts.servesOn("localhost:47323 localhost:47324"))
    }

    @Test fun portsLimitOfThree() {
        assertEquals(listOf(1111, 2222, 3333), Posts.servesOn("localhost:1111 localhost:1111 localhost:2222 [::1]:3333 localhost:4444"))
    }

    @Test fun portsNeedColonRightAfterAddress() {
        assertEquals(emptyList<Int>(), Posts.servesOn("localhost :3000"))
        assertEquals(emptyList<Int>(), Posts.servesOn("localhost"))
    }

    // trimmedPath

    @Test fun shortPathTable() {
        assertEquals("lib/x.ts", Posts.trimmedPath("/srv/proj/lib/x.ts", "/srv/proj"))
        assertEquals("lib/x.ts", Posts.trimmedPath("/srv/proj/lib/x.ts", "/srv/proj///"))
        assertEquals("/srv/project2/x.ts", Posts.trimmedPath("/srv/project2/x.ts", "/srv/proj"))
        assertEquals("/srv/proj", Posts.trimmedPath("/srv/proj", "/srv/proj"))
        assertEquals("~/notes/a.md", Posts.trimmedPath("/Users/kim/notes/a.md", null))
        assertEquals("a.md", Posts.trimmedPath("/Users/kim/notes/a.md", "/Users/kim/notes"))
        assertEquals("/Users/kim", Posts.trimmedPath("/Users/kim", null))
        assertEquals("/home/kim/a.md", Posts.trimmedPath("/home/kim/a.md", null))
        assertEquals("/etc/hosts", Posts.trimmedPath("/etc/hosts", "/"))
    }

    @Test fun shortPathOtherCases() {
        assertEquals("//x", Posts.trimmedPath("//x", "//"))
        assertEquals("/Users//a", Posts.trimmedPath("/Users//a", null))
        assertEquals("~/", Posts.trimmedPath("/Users/lee/", null))
        assertEquals("~/q.txt", Posts.trimmedPath("/Users/lee/q.txt", "/opt"))
    }

    // mcpServer and verbs

    @Test fun mcpServerExamples() {
        assertEquals("notes", Posts.mcpServer("mcp__notes__search"))
        assertEquals("a_b", Posts.mcpServer("mcp__a_b__c__d"))
        assertNull(Posts.mcpServer("mcp____x"))
        assertNull(Posts.mcpServer("mcp__solo"))
        assertNull(Posts.mcpServer("Read"))
        assertNull(Posts.mcpServer("mcp__ __x"))
    }

    // swapLines

    @Test fun replacedWorkedExamples() {
        assertEquals(diff(" b, c,-d,+X, e, f"), Posts.swapLines(text("a b c d e f g"), text("a b c X e f g")))
        assertEquals(diff(" a"), Posts.swapLines("a", "a"))
        assertEquals(diff(" c, d"), Posts.swapLines(text("a b c d"), text("a b c d")))
        assertEquals(diff("+x,+y"), Posts.swapLines("", text("x y")))
        assertEquals(diff("-x,-y"), Posts.swapLines(text("x y"), ""))
        assertEquals(diff(" m, n,+o"), Posts.swapLines(text("m n"), text("m n o")))
        assertEquals(diff("-a, b"), Posts.swapLines(text("a b"), "b"))
    }

    @Test fun replacedBothEmptyAndOverlap() {
        assertEquals(emptyList<PatchLine>(), Posts.swapLines("", ""))
        // "a a" -> "a": common start takes one "a"; the end can't reuse it.
        assertEquals(diff(" a,-a"), Posts.swapLines(text("a a"), "a"))
    }

    // change

    @Test fun changeEdit() {
        assertEquals(diff("-p,+q"), Posts.editLines("Edit", mapOf("old_string" to "p", "new_string" to "q"), emptyList()))
        assertEquals(diff("+r"), Posts.editLines("Edit", mapOf("new_string" to "r"), emptyList()))
        assertNull(Posts.editLines("Edit", mapOf("old_string" to "p"), emptyList()))
        assertNull(Posts.editLines("Edit", mapOf("old_string" to "", "new_string" to ""), emptyList()))
    }

    @Test fun changeMultiEdit() {
        val lines = Posts.editLines("MultiEdit", emptyMap(), listOf("u" to "v", "" to "w"))
        assertEquals(listOf(PatchLine('-', "u"), PatchLine('+', "v"), PatchLine('~', ""), PatchLine('+', "w")), lines)
        assertNull(Posts.editLines("MultiEdit", emptyMap(), emptyList()))
        assertNull(Posts.editLines("MultiEdit", emptyMap(), listOf("" to "")))
    }

    @Test fun changeWriteAndNotebook() {
        assertEquals(diff("+k,+l"), Posts.editLines("Write", mapOf("content" to "k\nl\n\n"), emptyList()))
        assertNull(Posts.editLines("Write", emptyMap(), emptyList()))
        assertEquals(diff("+cell"), Posts.editLines("NotebookEdit", mapOf("new_source" to "cell\n"), emptyList()))
        assertNull(Posts.editLines("NotebookEdit", mapOf("content" to "x"), emptyList()))
    }

    @Test fun changeOtherTool() {
        assertNull(Posts.editLines("Bash", mapOf("content" to "x", "new_string" to "y"), listOf("a" to "b")))
    }
}

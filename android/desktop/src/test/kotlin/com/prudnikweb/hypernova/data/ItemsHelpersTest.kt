package com.prudnikweb.hypernova.data

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ItemsPortsTest {
    @Test fun eachAddressWordWithAndWithoutScheme() {
        assertEquals(listOf(5173), Posts.servesOn("Local: http://localhost:5173/"))
        assertEquals(listOf(5173), Posts.servesOn("localhost:5173"))
        assertEquals(listOf(8000), Posts.servesOn("https://127.0.0.1:8000"))
        assertEquals(listOf(8000), Posts.servesOn("at 127.0.0.1:8000"))
        assertEquals(listOf(4000), Posts.servesOn("http://0.0.0.0:4000"))
        assertEquals(listOf(4000), Posts.servesOn("0.0.0.0:4000"))
        assertEquals(listOf(9229), Posts.servesOn("http://[::1]:9229/x"))
        assertEquals(listOf(9229), Posts.servesOn("[::1]:9229"))
    }

    @Test fun insideALongerWord() {
        assertEquals(listOf(3000), Posts.servesOn("xlocalhost:3000y"))
    }

    @Test fun ownPortsDropped() {
        assertEquals(listOf(3000), Posts.servesOn("api 127.0.0.1:47321, app http://localhost:3000"))
        assertEquals(emptyList(), Posts.servesOn("localhost:47321 localhost:47322 localhost:47323"))
    }

    @Test fun atMostThreeInOrderOnce() {
        assertEquals(listOf(1001, 1002, 1003), Posts.servesOn("localhost:1001 localhost:1002 localhost:1001 localhost:1003 localhost:1004"))
        assertEquals(listOf(8080), Posts.servesOn("localhost:8080 and [::1]:8080 and 0.0.0.0:9"))
    }

    @Test fun digitsRules() {
        assertEquals(emptyList(), Posts.servesOn("localhost:9"))
        assertEquals(listOf(12345), Posts.servesOn("localhost:123456"))
        assertEquals(emptyList(), Posts.servesOn("localhost:99999"))
        assertEquals(emptyList(), Posts.servesOn("localhost:00"))
        assertEquals(listOf(10), Posts.servesOn("localhost:10"))
        assertEquals(listOf(65535), Posts.servesOn("localhost:65535"))
        assertEquals(emptyList(), Posts.servesOn("localhost:65536"))
        assertEquals(emptyList(), Posts.servesOn("localhost 8080"))
    }

    @Test fun nullAndEmpty() {
        assertEquals(emptyList(), Posts.servesOn(null))
        assertEquals(emptyList(), Posts.servesOn(""))
        assertEquals(emptyList(), Posts.servesOn("example.com:8080"))
    }
}

class ItemsShortPathTest {
    @Test fun insideCwd() {
        assertEquals("src/a.kt", Posts.trimmedPath("/p/app/src/a.kt", "/p/app/"))
        assertEquals("src/a.kt", Posts.trimmedPath("/p/app/src/a.kt", "/p/app"))
    }

    @Test fun siblingSharingPrefix() {
        assertEquals("/p/application/a.kt", Posts.trimmedPath("/p/application/a.kt", "/p/app"))
    }

    @Test fun cwdRootAndNull() {
        assertEquals("/etc/hosts", Posts.trimmedPath("/etc/hosts", "/"))
        assertEquals("/etc/hosts", Posts.trimmedPath("/etc/hosts", null))
        assertEquals("~/x", Posts.trimmedPath("/Users/ada/x", "/"))
    }

    @Test fun homes() {
        assertEquals("~/notes.md", Posts.trimmedPath("/Users/ada/notes.md", null))
        assertEquals("/home/ada/notes.md", Posts.trimmedPath("/home/ada/notes.md", null))
        assertEquals("/Users//x", Posts.trimmedPath("/Users//x", null))
        assertEquals("/Users/ada", Posts.trimmedPath("/Users/ada", null))
    }
}

class ItemsMcpServerTest {
    @Test fun cases() {
        assertEquals("home-assistant", Posts.mcpServer("mcp__home-assistant__ha_get_state"))
        assertNull(Posts.mcpServer("mcp__broken"))
        assertEquals("plugin_x_y", Posts.mcpServer("mcp__plugin_x_y__query-docs"))
        assertNull(Posts.mcpServer("mcp__ __x"))
        assertNull(Posts.mcpServer("mcp____x"))
        assertNull(Posts.mcpServer("Read"))
        assertNull(Posts.mcpServer("xmcp__a__b"))
    }
}

class ItemsChangeTest {
    private fun itemsLines(vararg s: String) = s.map { PatchLine(it[0], it.substring(1)) }

    @Test fun contextLimitedToTwo() {
        val old = "a\nb\nc\nd\ne\nf\ng"
        val new = "a\nb\nc\nX\ne\nf\ng"
        assertEquals(itemsLines(" b", " c", "-d", "+X", " e", " f"), Posts.swapLines(old, new))
    }

    @Test fun shortContext() {
        assertEquals(itemsLines(" a", "-b", "+c"), Posts.swapLines("a\nb", "a\nc"))
    }

    @Test fun insertIntoEmptyAndDeleteToEmpty() {
        assertEquals(itemsLines("+x", "+y"), Posts.swapLines("", "x\ny"))
        assertEquals(itemsLines("-x", "-y"), Posts.swapLines("x\ny", ""))
    }

    @Test fun identical() {
        assertEquals(itemsLines(" c", " d"), Posts.swapLines("a\nb\nc\nd", "a\nb\nc\nd"))
        assertEquals(emptyList(), Posts.swapLines("", ""))
    }

    @Test fun headAndTailDoNotOverlap() {
        // "a\na" -> "a\na\na": head 2, tail limited to 0 of the old text
        assertEquals(itemsLines(" a", " a", "+a"), Posts.swapLines("a\na", "a\na\na"))
    }

    @Test fun edit() {
        assertEquals(itemsLines("-x", "+y"), Posts.editLines("Edit", mapOf("old_string" to "x", "new_string" to "y"), emptyList()))
        assertEquals(itemsLines("+y"), Posts.editLines("Edit", mapOf("new_string" to "y"), emptyList()))
        assertNull(Posts.editLines("Edit", mapOf("old_string" to "x"), emptyList()))
        assertNull(Posts.editLines("Edit", mapOf("old_string" to "", "new_string" to ""), emptyList()))
    }

    @Test fun multiEdit() {
        assertEquals(
            itemsLines("-a", "+b", "~", "-c", "+d"),
            Posts.editLines("MultiEdit", emptyMap(), listOf("a" to "b", "c" to "d")),
        )
        assertNull(Posts.editLines("MultiEdit", emptyMap(), emptyList()))
    }

    @Test fun write() {
        assertEquals(itemsLines("+a", "+b"), Posts.editLines("Write", mapOf("content" to "a\nb\n"), emptyList()))
        assertEquals(itemsLines("+a", "+b"), Posts.editLines("Write", mapOf("content" to "a\nb"), emptyList()))
        assertNull(Posts.editLines("Write", emptyMap(), emptyList()))
    }

    @Test fun notebookEdit() {
        assertEquals(itemsLines("+x = 1"), Posts.editLines("NotebookEdit", mapOf("new_source" to "x = 1\n"), emptyList()))
        assertNull(Posts.editLines("NotebookEdit", emptyMap(), emptyList()))
    }

    @Test fun otherTools() {
        assertNull(Posts.editLines("Bash", mapOf("command" to "ls", "content" to "x", "new_string" to "y"), emptyList()))
        assertNull(Posts.editLines("Read", emptyMap(), listOf("a" to "b")))
    }
}

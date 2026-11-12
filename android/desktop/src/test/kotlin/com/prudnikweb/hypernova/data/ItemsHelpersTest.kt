package com.prudnikweb.hypernova.data

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ItemsPortsTest {
    @Test fun eachAddressWordWithAndWithoutScheme() {
        assertEquals(listOf(5173), Items.ports("Local: http://localhost:5173/"))
        assertEquals(listOf(5173), Items.ports("localhost:5173"))
        assertEquals(listOf(8000), Items.ports("https://127.0.0.1:8000"))
        assertEquals(listOf(8000), Items.ports("at 127.0.0.1:8000"))
        assertEquals(listOf(4000), Items.ports("http://0.0.0.0:4000"))
        assertEquals(listOf(4000), Items.ports("0.0.0.0:4000"))
        assertEquals(listOf(9229), Items.ports("http://[::1]:9229/x"))
        assertEquals(listOf(9229), Items.ports("[::1]:9229"))
    }

    @Test fun insideALongerWord() {
        assertEquals(listOf(3000), Items.ports("xlocalhost:3000y"))
    }

    @Test fun ownPortsDropped() {
        assertEquals(listOf(3000), Items.ports("api 127.0.0.1:47321, app http://localhost:3000"))
        assertEquals(emptyList(), Items.ports("localhost:47321 localhost:47322 localhost:47323"))
    }

    @Test fun atMostThreeInOrderOnce() {
        assertEquals(listOf(1001, 1002, 1003), Items.ports("localhost:1001 localhost:1002 localhost:1001 localhost:1003 localhost:1004"))
        assertEquals(listOf(8080), Items.ports("localhost:8080 and [::1]:8080 and 0.0.0.0:9"))
    }

    @Test fun digitsRules() {
        assertEquals(emptyList(), Items.ports("localhost:9"))
        assertEquals(listOf(12345), Items.ports("localhost:123456"))
        assertEquals(emptyList(), Items.ports("localhost:99999"))
        assertEquals(emptyList(), Items.ports("localhost:00"))
        assertEquals(listOf(10), Items.ports("localhost:10"))
        assertEquals(listOf(65535), Items.ports("localhost:65535"))
        assertEquals(emptyList(), Items.ports("localhost:65536"))
        assertEquals(emptyList(), Items.ports("localhost 8080"))
    }

    @Test fun nullAndEmpty() {
        assertEquals(emptyList(), Items.ports(null))
        assertEquals(emptyList(), Items.ports(""))
        assertEquals(emptyList(), Items.ports("example.com:8080"))
    }
}

class ItemsShortPathTest {
    @Test fun insideCwd() {
        assertEquals("src/a.kt", Items.shortPath("/p/app/src/a.kt", "/p/app/"))
        assertEquals("src/a.kt", Items.shortPath("/p/app/src/a.kt", "/p/app"))
    }

    @Test fun siblingSharingPrefix() {
        assertEquals("/p/application/a.kt", Items.shortPath("/p/application/a.kt", "/p/app"))
    }

    @Test fun cwdRootAndNull() {
        assertEquals("/etc/hosts", Items.shortPath("/etc/hosts", "/"))
        assertEquals("/etc/hosts", Items.shortPath("/etc/hosts", null))
        assertEquals("~/x", Items.shortPath("/Users/ada/x", "/"))
    }

    @Test fun homes() {
        assertEquals("~/notes.md", Items.shortPath("/Users/ada/notes.md", null))
        assertEquals("/home/ada/notes.md", Items.shortPath("/home/ada/notes.md", null))
        assertEquals("/Users//x", Items.shortPath("/Users//x", null))
        assertEquals("/Users/ada", Items.shortPath("/Users/ada", null))
    }
}

class ItemsMcpServerTest {
    @Test fun cases() {
        assertEquals("home-assistant", Items.mcpServer("mcp__home-assistant__ha_get_state"))
        assertNull(Items.mcpServer("mcp__broken"))
        assertEquals("plugin_x_y", Items.mcpServer("mcp__plugin_x_y__query-docs"))
        assertNull(Items.mcpServer("mcp__ __x"))
        assertNull(Items.mcpServer("mcp____x"))
        assertNull(Items.mcpServer("Read"))
        assertNull(Items.mcpServer("xmcp__a__b"))
    }
}

class ItemsChangeTest {
    private fun itemsLines(vararg s: String) = s.map { DiffLine(it[0], it.substring(1)) }

    @Test fun contextLimitedToTwo() {
        val old = "a\nb\nc\nd\ne\nf\ng"
        val new = "a\nb\nc\nX\ne\nf\ng"
        assertEquals(itemsLines(" b", " c", "-d", "+X", " e", " f"), Items.replaced(old, new))
    }

    @Test fun shortContext() {
        assertEquals(itemsLines(" a", "-b", "+c"), Items.replaced("a\nb", "a\nc"))
    }

    @Test fun insertIntoEmptyAndDeleteToEmpty() {
        assertEquals(itemsLines("+x", "+y"), Items.replaced("", "x\ny"))
        assertEquals(itemsLines("-x", "-y"), Items.replaced("x\ny", ""))
    }

    @Test fun identical() {
        assertEquals(itemsLines(" c", " d"), Items.replaced("a\nb\nc\nd", "a\nb\nc\nd"))
        assertEquals(emptyList(), Items.replaced("", ""))
    }

    @Test fun headAndTailDoNotOverlap() {
        // "a\na" -> "a\na\na": head 2, tail limited to 0 of the old text
        assertEquals(itemsLines(" a", " a", "+a"), Items.replaced("a\na", "a\na\na"))
    }

    @Test fun edit() {
        assertEquals(itemsLines("-x", "+y"), Items.change("Edit", mapOf("old_string" to "x", "new_string" to "y"), emptyList()))
        assertEquals(itemsLines("+y"), Items.change("Edit", mapOf("new_string" to "y"), emptyList()))
        assertNull(Items.change("Edit", mapOf("old_string" to "x"), emptyList()))
        assertNull(Items.change("Edit", mapOf("old_string" to "", "new_string" to ""), emptyList()))
    }

    @Test fun multiEdit() {
        assertEquals(
            itemsLines("-a", "+b", "~", "-c", "+d"),
            Items.change("MultiEdit", emptyMap(), listOf("a" to "b", "c" to "d")),
        )
        assertNull(Items.change("MultiEdit", emptyMap(), emptyList()))
    }

    @Test fun write() {
        assertEquals(itemsLines("+a", "+b"), Items.change("Write", mapOf("content" to "a\nb\n"), emptyList()))
        assertEquals(itemsLines("+a", "+b"), Items.change("Write", mapOf("content" to "a\nb"), emptyList()))
        assertNull(Items.change("Write", emptyMap(), emptyList()))
    }

    @Test fun notebookEdit() {
        assertEquals(itemsLines("+x = 1"), Items.change("NotebookEdit", mapOf("new_source" to "x = 1\n"), emptyList()))
        assertNull(Items.change("NotebookEdit", emptyMap(), emptyList()))
    }

    @Test fun otherTools() {
        assertNull(Items.change("Bash", mapOf("command" to "ls", "content" to "x", "new_string" to "y"), emptyList()))
        assertNull(Items.change("Read", emptyMap(), listOf("a" to "b")))
    }
}

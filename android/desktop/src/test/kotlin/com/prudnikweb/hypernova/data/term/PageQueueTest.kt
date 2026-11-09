package com.prudnikweb.hypernova.data.term

import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PageQueueTest {
    private fun decode(item: String): ByteArray {
        assertTrue(item.startsWith("b"))
        return Base64.getDecoder().decode(item.substring(1))
    }

    @Test fun keepsOrderAndJoinsAdjacentBytes() {
        val q = PageQueue()
        q.opened()
        q.bytes(byteArrayOf(1, 2))
        q.bytes(byteArrayOf(3))
        q.text("{\"a\":1}")
        q.bytes(byteArrayOf(4))
        q.closed(1000)
        val items = q.drain()!!
        assertEquals(5, items.size)
        assertEquals("o", items[0])
        assertContentEquals(byteArrayOf(1, 2, 3), decode(items[1]))
        assertEquals("t{\"a\":1}", items[2])
        assertContentEquals(byteArrayOf(4), decode(items[3]))
        assertEquals("c1000", items[4])
    }

    @Test fun splitCharacterComesBackWhole() {
        val bytes = "a€b".toByteArray(Charsets.UTF_8)
        val q = PageQueue()
        q.bytes(bytes.copyOfRange(0, 2))
        q.bytes(bytes.copyOfRange(2, bytes.size))
        val items = q.drain()!!
        assertEquals(1, items.size)
        assertEquals("a€b", String(decode(items[0]), Charsets.UTF_8))
    }

    @Test fun everyByteValueSurvives() {
        val all = ByteArray(256) { it.toByte() }
        val q = PageQueue()
        q.bytes(all.copyOfRange(0, 100))
        q.bytes(all.copyOfRange(100, 256))
        assertContentEquals(all, decode(q.drain()!!.single()))
    }

    @Test fun textIsUnchanged() {
        val s = "{\"k\":\"a \\\"quoted\\\" \\n line\\\\ end\"}\nreal newline\t'single' \u0000 é"
        val q = PageQueue()
        q.text(s)
        assertEquals(listOf("t$s"), q.drain())
    }

    @Test fun nothingAfterCloseAndOnlyFirstCloseCounts() {
        val q = PageQueue()
        q.bytes(byteArrayOf(1))
        q.closed(1001)
        q.opened()
        assertTrue(q.bytes(byteArrayOf(2)))
        assertTrue(q.text("x"))
        q.closed(1006)
        val items = q.drain()!!
        assertEquals(2, items.size)
        assertEquals("c1001", items[1])
        q.closed(1000)
        assertNull(q.drain())
    }

    @Test fun limit() {
        val q = PageQueue(limit = 10)
        assertTrue(q.bytes(ByteArray(6)))
        assertTrue(q.text("abcd"))
        assertFalse(q.bytes(ByteArray(1)))
        assertFalse(q.text("x"))
        val q2 = PageQueue(limit = 4)
        assertFalse(q2.text("abcde"))
    }

    @Test fun overflowDropsAllAndQueuesOnlyTheClose() {
        val q = PageQueue()
        q.opened()
        q.bytes(byteArrayOf(1, 2, 3))
        q.overflowed()
        assertEquals(listOf("c${PageQueue.BEHIND}"), q.drain())
        assertEquals("c4008", "c${PageQueue.BEHIND}")
    }

    @Test fun overflowAfterCloseStillOnlyTheBehindCode() {
        val q = PageQueue()
        q.text("x")
        q.closed(1000)
        q.overflowed()
        assertEquals(listOf("c4008"), q.drain())
        q.bytes(byteArrayOf(1))
        assertNull(q.drain())
    }

    @Test fun drainResetsTheCount() {
        val q = PageQueue(limit = 4)
        assertTrue(q.bytes(ByteArray(4)))
        assertFalse(q.bytes(ByteArray(1)))
        q.drain()
        assertTrue(q.bytes(ByteArray(4)))
        assertTrue(q.drain()!!.isNotEmpty())
    }

    @Test fun nothingWaitingIsNull() {
        val q = PageQueue()
        assertNull(q.drain())
        q.text("a")
        q.drain()
        assertNull(q.drain())
    }
}

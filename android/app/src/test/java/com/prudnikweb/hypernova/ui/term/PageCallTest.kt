package com.prudnikweb.hypernova.ui.term

import com.prudnikweb.hypernova.data.term.PageQueue
import org.json.JSONArray
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

// Proves that pageCall builds one hn.rx(id,[...]) line that hands the page exactly the items it was given.
class PageCallTest {

    private class PageRead(val id: Int, val items: List<String>)

    private fun readAsPage(call: String): PageRead {
        assertTrue("starts with hn.rx(: $call", call.startsWith("hn.rx("))
        assertTrue("ends with ): $call", call.endsWith(")"))
        val comma = call.indexOf(',')
        assertTrue("has a comma: $call", comma > 0)
        val idText = call.substring("hn.rx(".length, comma)
        assertTrue("id is decimal digits: '$idText'", idText.isNotEmpty() && idText.all { it in '0'..'9' })
        val arrayText = call.substring(comma + 1, call.length - 1)
        val array = JSONArray(arrayText)
        val items = (0 until array.length()).map { i ->
            val entry = array.get(i)
            assertTrue("entry $i is a string: $entry", entry is String)
            entry as String
        }
        return PageRead(idText.toInt(), items)
    }

    private fun assertPageGets(id: Int, items: List<String>) {
        val read = readAsPage(pageCall(id, items))
        assertEquals(id, read.id)
        assertEquals(items, read.items)
    }

    private val hardItems = listOf(
        "say \"hi\"",
        "it's",
        "back\\slash",
        "\\",
        "ends with \\\"",
        "line\nbreak",
        "carriage\rreturn",
        "\r\n",
        "tab\there",
        "\u001b[31mred\u001b[0m",
        "nul\u0000byte",
        "bell\u0007 and \u0001\u001f\u007f",
        "</script><script>alert(1)</script>",
        "Grüße, привет, 日本語",
        "smile \uD83D\uDE00",
        """{"msg":"a \"quoted\" word","path":"C:\\dir"}""",
        "",
    )

    @Test
    fun callIsExactlyHnRxIdCommaArrayParen() {
        val call = pageCall(7, listOf("ta", "o"))
        assertTrue(call, Regex("""hn\.rx\(7,\[.*]\)""").matches(call))
        val array = call.substring("hn.rx(7,".length, call.length - 1)
        assertEquals('[', array.first())
        assertEquals(']', array.last())
        assertEquals(listOf("ta", "o"), readAsPage(call).items)
        assertFalse(call.endsWith(";"))
        assertEquals(call.trim(), call)
    }

    @Test
    fun callHasNoSpacesOutsideTheArray() {
        val call = pageCall(12, listOf("t a b", "o"))
        val arrayStart = call.indexOf('[')
        val arrayEnd = call.lastIndexOf(']')
        assertEquals("hn.rx(12,", call.substring(0, arrayStart))
        assertEquals(")", call.substring(arrayEnd + 1))
    }

    @Test
    fun idIsTheOneGiven() {
        for (id in listOf(0, 1, 9, 10, 42, 65535, 1_000_000, Int.MAX_VALUE)) {
            val call = pageCall(id, listOf("o"))
            assertTrue(call, call.startsWith("hn.rx($id,"))
            assertEquals(id, readAsPage(call).id)
        }
    }

    @Test
    fun maxIntIdIsWrittenInDecimal() {
        assertTrue(pageCall(Int.MAX_VALUE, emptyList()).startsWith("hn.rx(2147483647,"))
    }

    @Test
    fun everyItemComesBackInOrder() {
        assertPageGets(3, listOf("o", "thello", "tworld", "bAAEC", "c1000"))
    }

    @Test
    fun oneItemComesBackAlone() {
        assertPageGets(3, listOf("tjust one"))
    }

    @Test
    fun itemsThatLookLikeSeparatorsAreNotSplitOrMerged() {
        assertPageGets(5, listOf("t,", "t\",\"", "t]", "t[", "t)", "", "", "t"))
    }

    @Test
    fun manyItemsAllComeBack() {
        assertPageGets(8, (0 until 1000).map { "t$it" })
    }

    @Test
    fun hardTextSurvivesOneItemAtATime() {
        for (item in hardItems) assertPageGets(1, listOf(item))
    }

    @Test
    fun hardTextSurvivesAllTogether() {
        assertPageGets(2, hardItems)
    }

    @Test
    fun everyCharBelowSpaceSurvives() {
        assertPageGets(4, listOf((0 until 32).map { it.toChar() }.joinToString("")))
    }

    @Test
    fun emptyStringItemSurvives() {
        assertPageGets(6, listOf(""))
        assertPageGets(6, listOf("o", "", "c1000"))
    }

    @Test
    fun callIsOneLineWhateverTheItems() {
        val nasty = hardItems + listOf("\n", "\r", "\u2028\u2029", "\n\n\r\r")
        for (call in listOf(pageCall(1, nasty), pageCall(1, listOf("a\nb")), pageCall(1, listOf("a\rb")))) {
            assertFalse(call, call.contains('\n'))
            assertFalse(call, call.contains('\r'))
        }
    }

    @Test
    fun noItemsGivesAnEmptyArray() {
        assertEquals("hn.rx(5,[])", pageCall(5, emptyList()))
        assertEquals("hn.rx(0,[])", pageCall(0, emptyList()))
    }

    @Test
    fun whatTheQueueGatheredReachesThePage() {
        val queue = PageQueue()
        queue.opened()
        queue.text("hello \"you\"\n")
        queue.text("\u001b[1mbold\u001b[0m")
        queue.bytes(byteArrayOf(1, 2))
        queue.bytes(byteArrayOf(3))
        queue.bytes(byteArrayOf(4, 5, 6))
        queue.text("after")
        queue.closed(1000)
        val drained = queue.drain()
        assertNotNull(drained)
        drained!!
        assertEquals(6, drained.size)
        assertEquals("o", drained[0])
        assertEquals("c1000", drained[5])

        val read = readAsPage(pageCall(77, drained))
        assertEquals(77, read.id)
        assertEquals(drained, read.items)
        assertArrayEquals(byteArrayOf(1, 2, 3, 4, 5, 6), decodeBinary(read.items[3]))
    }

    @Test
    fun all256ByteValuesReachThePage() {
        val all = ByteArray(256) { it.toByte() }
        val queue = PageQueue()
        queue.opened()
        queue.bytes(all.copyOfRange(0, 1))
        queue.bytes(all.copyOfRange(1, 100))
        queue.bytes(all.copyOfRange(100, 256))
        queue.closed(1000)
        val drained = queue.drain()!!

        val read = readAsPage(pageCall(9, drained))
        assertEquals(drained, read.items)
        assertEquals(3, read.items.size)
        assertArrayEquals(all, decodeBinary(read.items[1]))
    }

    @Test
    fun multiByteCharCutBetweenPiecesDecodesWhole() {
        val text = "a€b\uD83D\uDE00"
        val utf8 = text.toByteArray(Charsets.UTF_8)
        val queue = PageQueue()
        queue.bytes(utf8.copyOfRange(0, 2))
        queue.bytes(utf8.copyOfRange(2, 6))
        queue.bytes(utf8.copyOfRange(6, utf8.size))
        val drained = queue.drain()!!

        val read = readAsPage(pageCall(10, drained))
        assertEquals(drained, read.items)
        assertEquals(1, read.items.size)
        val decoded = decodeBinary(read.items[0])
        assertArrayEquals(utf8, decoded)
        assertEquals(text, String(decoded, Charsets.UTF_8))
    }

    private fun decodeBinary(item: String): ByteArray {
        assertTrue("binary item starts with b: $item", item.startsWith("b"))
        return Base64.getDecoder().decode(item.substring(1))
    }
}

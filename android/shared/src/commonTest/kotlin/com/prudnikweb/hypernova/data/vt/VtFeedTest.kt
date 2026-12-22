package com.prudnikweb.hypernova.data.vt

import org.junit.Assert.assertEquals
import org.junit.Test

/** Bytes and text in pieces cut anywhere (point 1). */
class VtFeedTest {
    private val stream = "a\u001b[1;38:2::10:20:30mé漢👨‍👩‍👧\u001b]0;ti tle\u0007\u001b]8;;https://x.test/a\u001b\\link\u001b]8;;\u001b\\\r\n" +
        "\u001b[?1049h\u001b(0lqk\u001b(B\u001b[2;3Hx\u001bP+q544e\u001b\\y\u001b[?1049l\u001b[6n\u001b[4:3mz"

    private fun whole(bytes: ByteArray): Pair<String, List<VtEvent>> {
        val rig = Rig()
        rig.vt.feed(bytes)
        return rig.snap.picture() to rig.events
    }

    @Test fun bytesCutAtAnyTwoPlacesGiveTheSameScreen() {
        val bytes = stream.toByteArray()
        val (picture, events) = whole(bytes)
        assertEquals("a", picture.substringAfter('\n').substringBefore('/'))
        for (i in 0..bytes.size) for (j in i..bytes.size) {
            val rig = Rig()
            rig.vt.feed(bytes.copyOfRange(0, i))
            rig.vt.feed(bytes, i, j)
            rig.vt.feed(bytes, j, bytes.size)
            assertEquals("cut at $i and $j", picture, rig.snap.picture())
            assertEquals("cut at $i and $j", events, rig.events)
        }
    }

    @Test fun oneByteAtATime() {
        val bytes = stream.toByteArray()
        val rig = Rig()
        for (i in bytes.indices) rig.vt.feed(bytes, i, i + 1)
        assertEquals(whole(bytes).first, rig.snap.picture())
    }

    @Test fun textCutAnywhereGivesWhatItsBytesGive() {
        val picture = whole(stream.toByteArray()).first
        for (i in 0..stream.length) {
            val rig = Rig()
            rig.vt.feed(stream.substring(0, i))
            rig.vt.feed(stream.substring(i))
            assertEquals("cut at $i", picture, rig.snap.picture())
        }
    }

    @Test fun badUtf8IsAReplacementCharacterAndTheRestGoesOn() {
        val rig = Rig()
        rig.vt.feed(byteArrayOf(0x61, 0xff.toByte(), 0xc3.toByte(), 0x62, 0xe2.toByte(), 0x80.toByte(), 0x1b, 0x5b, 0x31, 0x6d, 0x63))
        assertEquals("a\ufffd\ufffdb\ufffdc", rig.screen[0])
    }
}

package com.prudnikweb.hypernova.data

import org.junit.Assert.assertEquals
import org.junit.Test

/** The file viewer's text choices kept for the next file (data/ViewerText.kt): the zoom and the wrapping. */
class ViewerTextTest {
    private class Mem : KeyValue {
        val m = HashMap<String, String>()
        override fun get(key: String) = m[key]
        override fun put(key: String, value: String?) {
            if (value == null) m.remove(key) else m[key] = value
        }
    }

    @Test fun nothingKeptIsTheNormalSizeAndWrapped() {
        assertEquals(ViewerText(1f, true), ViewerText.load(Mem()))
    }

    @Test fun aZoomAndWrapOffComeBack() {
        val kv = Mem()
        ViewerText(1.45f, wrap = false).save(kv)
        assertEquals(ViewerText(1.45f, false), ViewerText.load(kv))
    }

    @Test fun theDefaultsLeaveNothingBehind() {
        val kv = Mem()
        ViewerText(1.6f, wrap = false).save(kv)
        ViewerText().save(kv)
        assertEquals(emptyMap<String, String>(), kv.m)
    }

    @Test fun aZoomOutsideTheRangeIsKeptAtItsEnd() {
        val kv = Mem()
        ViewerText(9f).save(kv)
        assertEquals(2f, ViewerText.load(kv).zoom)
        ViewerText(0.1f).save(kv)
        assertEquals(0.7f, ViewerText.load(kv).zoom)
    }

    @Test fun somethingUnreadableIsTheNormalSize() {
        val kv = Mem()
        kv.put("viewerZoom", "big")
        kv.put("viewerWrap", "maybe")
        assertEquals(ViewerText(1f, true), ViewerText.load(kv))
        kv.put("viewerZoom", "NaN")
        assertEquals(1f, ViewerText.load(kv).zoom)
    }
}

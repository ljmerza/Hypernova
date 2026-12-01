package com.prudnikweb.hypernova.ui.term

import android.view.View
import android.view.ViewGroup
import android.webkit.WebSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TtyPageSettingsTest {
    @Test fun releaseSettings() {
        val s = pageSettings(debuggable = false)
        assertEquals(ViewGroup.LayoutParams.MATCH_PARENT, s.layoutWidth)
        assertEquals(ViewGroup.LayoutParams.MATCH_PARENT, s.layoutHeight)
        assertTrue(s.javaScript)
        assertTrue(s.domStorage)
        assertFalse(s.fileAccess)
        assertFalse(s.contentAccess)
        assertFalse(s.supportZoom)
        assertFalse(s.builtInZoomControls)
        assertFalse(s.displayZoomControls)
        assertEquals(100, s.textZoom)
        assertNull(s.mixedContentMode)
        assertFalse(s.verticalScrollBar)
        assertFalse(s.horizontalScrollBar)
        assertEquals(View.OVER_SCROLL_NEVER, s.overScrollMode)
    }

    @Test fun debuggableAllowsMixedContent() {
        val s = pageSettings(debuggable = true)
        assertEquals(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW, s.mixedContentMode)
        assertEquals(pageSettings(false).copy(mixedContentMode = s.mixedContentMode), s)
    }
}

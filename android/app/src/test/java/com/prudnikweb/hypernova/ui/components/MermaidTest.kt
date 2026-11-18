package com.prudnikweb.hypernova.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * How the phone draws a reply's closed ```mermaid block (ui/components/Mermaid.kt). Which blocks are diagrams is the chat
 * part's reading (data/reply, BlocksTest in `:desktop`).
 */
class MermaidTest {
    private val flow = "flowchart TD\n  A --> B"

    @Test fun keysFollowTheSource() {
        assertEquals(mermaidKey(flow), mermaidKey("\n$flow  \n"))
        assertNotEquals(mermaidKey(flow), mermaidKey("flowchart TD\n  A --> C"))
        assertEquals(64, mermaidKey(flow).length)
        assertTrue(mermaidKey(flow).all { it in "0123456789abcdef" })
    }

    @Test fun aWideDiagramScalesDownToTheColumn() {
        val f = diagramFit(800f, 200f, column = 400f, max = 400f)
        assertEquals(400f, f.width)
        assertEquals(100f, f.height)
        assertEquals(100f, f.shown)
        assertFalse(f.cut)
    }

    @Test fun aSmallOneKeepsItsSize() {
        val f = diagramFit(200f, 100f, column = 400f, max = 400f)
        assertEquals(200f, f.width)
        assertEquals(100f, f.height)
        assertFalse(f.cut)
    }

    private val host = "appassets.androidplatform.net"

    @Test fun theDrawingPageGetsItsOwnFilesOnly() {
        assertEquals("index.html", mermaidFile("https", host, "/mermaid/index.html", viewer = false))
        assertEquals("mermaid.min.js", mermaidFile("https", host, "/mermaid/mermaid.min.js", viewer = false))
        assertEquals("PlusJakartaSans.ttf", mermaidFile("https", host, "/mermaid/PlusJakartaSans.ttf", viewer = false))
        assertNull(mermaidFile("https", host, "/mermaid/view.html", viewer = false))
        assertNull(mermaidFile("https", host, "/mermaid/", viewer = false))
        assertNull(mermaidFile("https", host, "/index.html", viewer = false))
        assertNull(mermaidFile("http", host, "/mermaid/index.html", viewer = false))
        assertNull(mermaidFile("https", "example.com", "/mermaid/index.html", viewer = false))
    }

    @Test fun theFullScreenViewGetsItsPageAndTheFontOnly() {
        assertEquals("view.html", mermaidFile("https", host, "/mermaid/view.html", viewer = true))
        assertEquals("PlusJakartaSans.ttf", mermaidFile("https", host, "/mermaid/PlusJakartaSans.ttf", viewer = true))
        // Not mermaid's scripts: the view has no JavaScript and needs none.
        assertNull(mermaidFile("https", host, "/mermaid/index.html", viewer = true))
        assertNull(mermaidFile("https", host, "/mermaid/mermaid.min.js", viewer = true))
        assertNull(mermaidFile("https", host, "/mermaid/", viewer = true))
        assertNull(mermaidFile("https", host, null, viewer = true))
        assertNull(mermaidFile("http", host, "/mermaid/view.html", viewer = true))
        assertNull(mermaidFile("https", "example.com", "/mermaid/view.html", viewer = true))
    }

    @Test fun theFullScreenPageHoldsTheSvgAndNoScripts() {
        val svg = """<svg id="m1" width="10" height="10"><style>#m1 .node rect{fill:#221F1B;}</style><rect style="stroke:red"/></svg>"""
        val page = viewerPage(svg)
        assertTrue(page.contains("<body>$svg</body>"))
        val csp = Regex("Content-Security-Policy\" content=\"([^\"]*)\"").find(page)!!.groupValues[1]
        assertTrue(csp.startsWith("default-src 'none'"))
        assertFalse(csp.contains("script-src"))
        // The SVG's own <style> and style attributes.
        assertTrue(csp.contains("style-src 'unsafe-inline'"))
    }

    @Test fun aTallOneIsCutAtTheMost() {
        val f = diagramFit(300f, 1200f, column = 360f, max = 400f)
        assertEquals(300f, f.width)
        assertEquals(1200f, f.height)
        assertEquals(400f, f.shown)
        assertTrue(f.cut)
    }
}

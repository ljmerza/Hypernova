package com.prudnikweb.hypernova.data

import okhttp3.OkHttpClient
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.Assert.assertFalse

class HelperRulesTermTicketTest {
    private val pinned = OkHttpClient()
    private val path = "/api/ttys/t-42/live?pass=abc123"

    @Test fun pathOnLocalHttpsRouteUsesRoutesClient() {
        val route = HttpLane("https://192.168.1.20:47323", LaneKind.Near, pinned)
        val t = TtyPass.forLane(path, route)
        assertEquals("wss://192.168.1.20:47323/api/ttys/t-42/live?pass=abc123", t.link)
        assertSame(pinned, t.http)
        assertSame(route.http, t.http)
    }

    @Test fun pathOnRemoteRouteHasNoClient() {
        val t = TtyPass.forLane(path, HttpLane.far("https://agents.example.net"))
        assertEquals("wss://agents.example.net/api/ttys/t-42/live?pass=abc123", t.link)
        assertNull(t.http)
        val t2 = TtyPass.forLane(path, HttpLane("https://agents.example.net:8443", LaneKind.Far, pinned))
        assertEquals("wss://agents.example.net:8443/api/ttys/t-42/live?pass=abc123", t2.link)
        assertNull(t2.http)
    }

    @Test fun plainHttpRouteGivesWs() {
        val t = TtyPass.forLane(path, HttpLane("http://10.0.0.5:8080", LaneKind.Near, pinned))
        assertEquals("ws://10.0.0.5:8080/api/ttys/t-42/live?pass=abc123", t.link)
        assertSame(pinned, t.http)
    }

    @Test fun wholeAddressFromAnotherHostMovedOntoRoute() {
        val ticket = "https://other.example.org:9999/api/ttys/t-42/live?pass=abc123"
        val local = TtyPass.forLane(ticket, HttpLane("https://192.168.1.20:47323", LaneKind.Near, pinned))
        assertEquals("wss://192.168.1.20:47323/api/ttys/t-42/live?pass=abc123", local.link)
        assertSame(pinned, local.http)
        val remote = TtyPass.forLane("http://127.0.0.1:3000/api/ttys/t-9/live?pass=z", HttpLane.far("https://agents.example.net"))
        assertEquals("wss://agents.example.net/api/ttys/t-9/live?pass=z", remote.link)
        assertNull(remote.http)
    }

    @Test fun routeBaseWithTrailingSlash() {
        val t = TtyPass.forLane(path, HttpLane.far("https://agents.example.net/"))
        assertEquals("wss://agents.example.net/api/ttys/t-42/live?pass=abc123", t.link)
        val l = TtyPass.forLane(path, HttpLane("http://10.0.0.5:8080/", LaneKind.Near, pinned))
        assertEquals("ws://10.0.0.5:8080/api/ttys/t-42/live?pass=abc123", l.link)
    }

    @Test fun ipv6LocalBaseKeepsBrackets() {
        val t = TtyPass.forLane(path, HttpLane("https://[fd00::7]:47323", LaneKind.Near, pinned))
        assertEquals("wss://[fd00::7]:47323/api/ttys/t-42/live?pass=abc123", t.link)
        assertSame(pinned, t.http)
    }

    @Test fun queryKeptExactly() {
        val q = "/api/ttys/t-1/live?pass=a%2Bb%3D%3D&x=1&x=2&empty="
        val t = TtyPass.forLane(q, HttpLane.far("https://agents.example.net"))
        assertEquals("wss://agents.example.net/api/ttys/t-1/live?pass=a%2Bb%3D%3D&x=1&x=2&empty=", t.link)
        val whole = "https://elsewhere.example:444/api/ttys/t-1/live?pass=Zz-_.~%20q"
        val t2 = TtyPass.forLane(whole, HttpLane("https://192.168.1.20:47323", LaneKind.Near, pinned))
        assertEquals("wss://192.168.1.20:47323/api/ttys/t-1/live?pass=Zz-_.~%20q", t2.link)
    }

    @Test fun fixtureUrlOnRemoteHttpRoute() {
        // The server's answer to POST /api/chats/{chat}/tty, in protocol 2's names, built inline.
        val json = JSONObject("""{"ttyRef": "term-id", "link": "/api/ttys/term-id/live?pass=ticket"}""")
        val url = json.getString("link")
        val t = TtyPass.forLane(url, HttpLane.far("http://agents.example.net:8080"))
        assertEquals("ws://agents.example.net:8080$url", t.link)
        assertEquals("ws://agents.example.net:8080/api/ttys/term-id/live?pass=ticket", t.link)
        assertNull(t.http)
        assertEquals(
            "ws://agents.example.net:8080/api/ttys/term-id/live?pass=ticket&width=80&height=24",
            TtyPass.withCols(t.link, 80, 24),
        )
    }

    @Test fun constructorDefaultsToNoClient() {
        val t = TtyPass("wss://x.example/api/ttys/t-7/live")
        assertEquals("wss://x.example/api/ttys/t-7/live", t.link)
        assertNull(t.http)
    }

    @Test fun sizedWithoutQuery() {
        assertEquals("wss://h.example/api/ttys/t-7/live?width=80&height=24", TtyPass.withCols("wss://h.example/api/ttys/t-7/live", 80, 24))
    }

    @Test fun sizedWithQuery() {
        assertEquals("wss://h.example/api/ttys/t-7/live?pass=t&width=80&height=24", TtyPass.withCols("wss://h.example/api/ttys/t-7/live?pass=t", 80, 24))
        assertEquals("/api/ttys/t-7/live?&width=1&height=2", TtyPass.withCols("/api/ttys/t-7/live?", 1, 2))
    }

    @Test fun sizedOtherSizes() {
        assertEquals("/api/ttys/t-7/live?width=132&height=50", TtyPass.withCols("/api/ttys/t-7/live", 132, 50))
        assertEquals("/api/ttys/t-7/live?width=1&height=1", TtyPass.withCols("/api/ttys/t-7/live", 1, 1))
        assertEquals("/api/ttys/t-7/live?pass=1&width=12000&height=3000", TtyPass.withCols("/api/ttys/t-7/live?pass=1", 12000, 3000))
    }

    @Test fun oldWireNamesNoLongerUsed() {
        // An answer in the old names has no `link`, so no ticket is read from it.
        val oldAnswer = JSONObject("""{"termId": "term-id", "url": "/v1/terms/term-id/ws?ticket=ticket"}""")
        assertFalse(oldAnswer.has("link"))
        assertNull(oldAnswer.optString("link", null))
        // The size goes out only under the new query names, never the old cols/rows.
        val sized = TtyPass.withCols("/api/ttys/t-1/live?pass=p", 80, 24)
        assertEquals("/api/ttys/t-1/live?pass=p&width=80&height=24", sized)
        assertFalse(sized.contains("cols="))
        assertFalse(sized.contains("rows="))
    }
}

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
        val route = NetRoute("https://192.168.1.20:47323", RouteKind.Local, pinned)
        val t = TermTicket.of(path, route)
        assertEquals("wss://192.168.1.20:47323/api/ttys/t-42/live?pass=abc123", t.url)
        assertSame(pinned, t.client)
        assertSame(route.client, t.client)
    }

    @Test fun pathOnRemoteRouteHasNoClient() {
        val t = TermTicket.of(path, NetRoute.remote("https://agents.example.net"))
        assertEquals("wss://agents.example.net/api/ttys/t-42/live?pass=abc123", t.url)
        assertNull(t.client)
        val t2 = TermTicket.of(path, NetRoute("https://agents.example.net:8443", RouteKind.Remote, pinned))
        assertEquals("wss://agents.example.net:8443/api/ttys/t-42/live?pass=abc123", t2.url)
        assertNull(t2.client)
    }

    @Test fun plainHttpRouteGivesWs() {
        val t = TermTicket.of(path, NetRoute("http://10.0.0.5:8080", RouteKind.Local, pinned))
        assertEquals("ws://10.0.0.5:8080/api/ttys/t-42/live?pass=abc123", t.url)
        assertSame(pinned, t.client)
    }

    @Test fun wholeAddressFromAnotherHostMovedOntoRoute() {
        val ticket = "https://other.example.org:9999/api/ttys/t-42/live?pass=abc123"
        val local = TermTicket.of(ticket, NetRoute("https://192.168.1.20:47323", RouteKind.Local, pinned))
        assertEquals("wss://192.168.1.20:47323/api/ttys/t-42/live?pass=abc123", local.url)
        assertSame(pinned, local.client)
        val remote = TermTicket.of("http://127.0.0.1:3000/api/ttys/t-9/live?pass=z", NetRoute.remote("https://agents.example.net"))
        assertEquals("wss://agents.example.net/api/ttys/t-9/live?pass=z", remote.url)
        assertNull(remote.client)
    }

    @Test fun routeBaseWithTrailingSlash() {
        val t = TermTicket.of(path, NetRoute.remote("https://agents.example.net/"))
        assertEquals("wss://agents.example.net/api/ttys/t-42/live?pass=abc123", t.url)
        val l = TermTicket.of(path, NetRoute("http://10.0.0.5:8080/", RouteKind.Local, pinned))
        assertEquals("ws://10.0.0.5:8080/api/ttys/t-42/live?pass=abc123", l.url)
    }

    @Test fun ipv6LocalBaseKeepsBrackets() {
        val t = TermTicket.of(path, NetRoute("https://[fd00::7]:47323", RouteKind.Local, pinned))
        assertEquals("wss://[fd00::7]:47323/api/ttys/t-42/live?pass=abc123", t.url)
        assertSame(pinned, t.client)
    }

    @Test fun queryKeptExactly() {
        val q = "/api/ttys/t-1/live?pass=a%2Bb%3D%3D&x=1&x=2&empty="
        val t = TermTicket.of(q, NetRoute.remote("https://agents.example.net"))
        assertEquals("wss://agents.example.net/api/ttys/t-1/live?pass=a%2Bb%3D%3D&x=1&x=2&empty=", t.url)
        val whole = "https://elsewhere.example:444/api/ttys/t-1/live?pass=Zz-_.~%20q"
        val t2 = TermTicket.of(whole, NetRoute("https://192.168.1.20:47323", RouteKind.Local, pinned))
        assertEquals("wss://192.168.1.20:47323/api/ttys/t-1/live?pass=Zz-_.~%20q", t2.url)
    }

    @Test fun fixtureUrlOnRemoteHttpRoute() {
        // The server's answer to POST /api/chats/{chat}/tty, in protocol 2's names, built inline.
        val json = JSONObject("""{"ttyRef": "term-id", "link": "/api/ttys/term-id/live?pass=ticket"}""")
        val url = json.getString("link")
        val t = TermTicket.of(url, NetRoute.remote("http://agents.example.net:8080"))
        assertEquals("ws://agents.example.net:8080$url", t.url)
        assertEquals("ws://agents.example.net:8080/api/ttys/term-id/live?pass=ticket", t.url)
        assertNull(t.client)
        assertEquals(
            "ws://agents.example.net:8080/api/ttys/term-id/live?pass=ticket&width=80&height=24",
            TermTicket.sized(t.url, 80, 24),
        )
    }

    @Test fun constructorDefaultsToNoClient() {
        val t = TermTicket("wss://x.example/api/ttys/t-7/live")
        assertEquals("wss://x.example/api/ttys/t-7/live", t.url)
        assertNull(t.client)
    }

    @Test fun sizedWithoutQuery() {
        assertEquals("wss://h.example/api/ttys/t-7/live?width=80&height=24", TermTicket.sized("wss://h.example/api/ttys/t-7/live", 80, 24))
    }

    @Test fun sizedWithQuery() {
        assertEquals("wss://h.example/api/ttys/t-7/live?pass=t&width=80&height=24", TermTicket.sized("wss://h.example/api/ttys/t-7/live?pass=t", 80, 24))
        assertEquals("/api/ttys/t-7/live?&width=1&height=2", TermTicket.sized("/api/ttys/t-7/live?", 1, 2))
    }

    @Test fun sizedOtherSizes() {
        assertEquals("/api/ttys/t-7/live?width=132&height=50", TermTicket.sized("/api/ttys/t-7/live", 132, 50))
        assertEquals("/api/ttys/t-7/live?width=1&height=1", TermTicket.sized("/api/ttys/t-7/live", 1, 1))
        assertEquals("/api/ttys/t-7/live?pass=1&width=12000&height=3000", TermTicket.sized("/api/ttys/t-7/live?pass=1", 12000, 3000))
    }

    @Test fun oldWireNamesNoLongerUsed() {
        // An answer in the old names has no `link`, so no ticket is read from it.
        val oldAnswer = JSONObject("""{"termId": "term-id", "url": "/v1/terms/term-id/ws?ticket=ticket"}""")
        assertFalse(oldAnswer.has("link"))
        assertNull(oldAnswer.optString("link", null))
        // The size goes out only under the new query names, never the old cols/rows.
        val sized = TermTicket.sized("/api/ttys/t-1/live?pass=p", 80, 24)
        assertEquals("/api/ttys/t-1/live?pass=p&width=80&height=24", sized)
        assertFalse(sized.contains("cols="))
        assertFalse(sized.contains("rows="))
    }
}

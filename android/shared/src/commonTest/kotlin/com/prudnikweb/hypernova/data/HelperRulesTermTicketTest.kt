package com.prudnikweb.hypernova.data

import okhttp3.OkHttpClient
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class HelperRulesTermTicketTest {
    private val pinned = OkHttpClient()
    private val path = "/v1/terms/t-42/ws?ticket=abc123"

    @Test fun pathOnLocalHttpsRouteUsesRoutesClient() {
        val route = NetRoute("https://192.168.1.20:47323", RouteKind.Local, pinned)
        val t = TermTicket.of(path, route)
        assertEquals("wss://192.168.1.20:47323/v1/terms/t-42/ws?ticket=abc123", t.url)
        assertSame(pinned, t.client)
        assertSame(route.client, t.client)
    }

    @Test fun pathOnRemoteRouteHasNoClient() {
        val t = TermTicket.of(path, NetRoute.remote("https://agents.example.net"))
        assertEquals("wss://agents.example.net/v1/terms/t-42/ws?ticket=abc123", t.url)
        assertNull(t.client)
        val t2 = TermTicket.of(path, NetRoute("https://agents.example.net:8443", RouteKind.Remote, pinned))
        assertEquals("wss://agents.example.net:8443/v1/terms/t-42/ws?ticket=abc123", t2.url)
        assertNull(t2.client)
    }

    @Test fun plainHttpRouteGivesWs() {
        val t = TermTicket.of(path, NetRoute("http://10.0.0.5:8080", RouteKind.Local, pinned))
        assertEquals("ws://10.0.0.5:8080/v1/terms/t-42/ws?ticket=abc123", t.url)
        assertSame(pinned, t.client)
    }

    @Test fun wholeAddressFromAnotherHostMovedOntoRoute() {
        val ticket = "https://other.example.org:9999/v1/terms/t-42/ws?ticket=abc123"
        val local = TermTicket.of(ticket, NetRoute("https://192.168.1.20:47323", RouteKind.Local, pinned))
        assertEquals("wss://192.168.1.20:47323/v1/terms/t-42/ws?ticket=abc123", local.url)
        assertSame(pinned, local.client)
        val remote = TermTicket.of("http://127.0.0.1:3000/v1/terms/t-9/ws?ticket=z", NetRoute.remote("https://agents.example.net"))
        assertEquals("wss://agents.example.net/v1/terms/t-9/ws?ticket=z", remote.url)
        assertNull(remote.client)
    }

    @Test fun routeBaseWithTrailingSlash() {
        val t = TermTicket.of(path, NetRoute.remote("https://agents.example.net/"))
        assertEquals("wss://agents.example.net/v1/terms/t-42/ws?ticket=abc123", t.url)
        val l = TermTicket.of(path, NetRoute("http://10.0.0.5:8080/", RouteKind.Local, pinned))
        assertEquals("ws://10.0.0.5:8080/v1/terms/t-42/ws?ticket=abc123", l.url)
    }

    @Test fun ipv6LocalBaseKeepsBrackets() {
        val t = TermTicket.of(path, NetRoute("https://[fd00::7]:47323", RouteKind.Local, pinned))
        assertEquals("wss://[fd00::7]:47323/v1/terms/t-42/ws?ticket=abc123", t.url)
        assertSame(pinned, t.client)
    }

    @Test fun queryKeptExactly() {
        val q = "/v1/terms/t-1/ws?ticket=a%2Bb%3D%3D&x=1&x=2&empty="
        val t = TermTicket.of(q, NetRoute.remote("https://agents.example.net"))
        assertEquals("wss://agents.example.net/v1/terms/t-1/ws?ticket=a%2Bb%3D%3D&x=1&x=2&empty=", t.url)
        val whole = "https://elsewhere.example:444/v1/terms/t-1/ws?ticket=Zz-_.~%20q"
        val t2 = TermTicket.of(whole, NetRoute("https://192.168.1.20:47323", RouteKind.Local, pinned))
        assertEquals("wss://192.168.1.20:47323/v1/terms/t-1/ws?ticket=Zz-_.~%20q", t2.url)
    }

    @Test fun fixtureUrlOnRemoteHttpRoute() {
        val text = javaClass.classLoader!!.getResource("fixtures/rest-session-terminal.json")!!.readText()
        val json = JSONObject(text)
        val url = json.getString("url")
        val t = TermTicket.of(url, NetRoute.remote("http://agents.example.net:8080"))
        assertEquals("ws://agents.example.net:8080$url", t.url)
        assertEquals("ws://agents.example.net:8080/v1/terms/term-id/ws?ticket=ticket", t.url)
        assertNull(t.client)
        assertEquals(
            "ws://agents.example.net:8080/v1/terms/term-id/ws?ticket=ticket&cols=80&rows=24",
            TermTicket.sized(t.url, 80, 24),
        )
    }

    @Test fun constructorDefaultsToNoClient() {
        val t = TermTicket("wss://x.example/ws")
        assertEquals("wss://x.example/ws", t.url)
        assertNull(t.client)
    }

    @Test fun sizedWithoutQuery() {
        assertEquals("wss://h.example/ws?cols=80&rows=24", TermTicket.sized("wss://h.example/ws", 80, 24))
    }

    @Test fun sizedWithQuery() {
        assertEquals("wss://h.example/ws?ticket=t&cols=80&rows=24", TermTicket.sized("wss://h.example/ws?ticket=t", 80, 24))
        assertEquals("/ws?&cols=1&rows=2", TermTicket.sized("/ws?", 1, 2))
    }

    @Test fun sizedOtherSizes() {
        assertEquals("/ws?cols=132&rows=50", TermTicket.sized("/ws", 132, 50))
        assertEquals("/ws?cols=1&rows=1", TermTicket.sized("/ws", 1, 1))
        assertEquals("/ws?t=1&cols=12000&rows=3000", TermTicket.sized("/ws?t=1", 12000, 3000))
    }
}

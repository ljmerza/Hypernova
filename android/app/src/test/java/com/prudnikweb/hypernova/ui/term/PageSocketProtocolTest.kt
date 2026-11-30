package com.prudnikweb.hypernova.ui.term

import com.prudnikweb.hypernova.data.Caller
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The phone's own terminal socket says which protocol it speaks, as every /api/… request must (0.28.140 refused it). */
class PageSocketProtocolTest {
    @Test fun theTerminalsUpgradeCarriesTheProtocolHeader() {
        val seen = AtomicReference<Request>()
        val done = CountDownLatch(1)
        // Keeps the request and ends the call there, so nothing goes on the network.
        val client = OkHttpClient.Builder()
            .addInterceptor { chain -> seen.set(chain.request()); throw IOException("kept, not sent") }
            .build()
        val listener = object : WebSocketListener() {
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = done.countDown()
        }
        try {
            openPageWebSocket(client, "wss://192.168.1.76:47323/api/ttys/t1/live?pass=abc", 80, 24,
                { url, cols, rows -> "$url&width=$cols&height=$rows" }, listener)
            assertTrue(done.await(10, TimeUnit.SECONDS))
        } finally {
            client.dispatcher.executorService.shutdown()
        }
        val r = seen.get()
        assertEquals(Caller.PROTOCOL.toString(), r.header(Caller.PROTOCOL_HEADER))
        assertEquals("/api/ttys/t1/live", r.url.encodedPath)
        assertEquals("abc", r.url.queryParameter("pass"))
        assertEquals("80", r.url.queryParameter("width"))
    }
}

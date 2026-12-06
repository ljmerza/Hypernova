package com.prudnikweb.hypernova.ui.term

import com.prudnikweb.hypernova.data.Caller
import java.io.IOException
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.junit.Assert.assertEquals
import org.junit.Test

/** The phone's own terminal socket says which protocol it speaks, as every /api/… request must (0.28.140 refused it). */
class PageSocketProtocolTest {
    /** Holds the one failure the socket reports. */
    private class FailureCatcher : WebSocketListener() {
        val caught = ArrayBlockingQueue<Throwable>(1)
        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) { caught.offer(t) }
    }

    @Test fun theTerminalsUpgradeCarriesTheProtocolHeader() {
        val kept = AtomicReference<Request>()
        val catcher = FailureCatcher()
        // Keeps the request and ends the call there, so nothing goes on the network.
        val client = OkHttpClient.Builder()
            .addInterceptor { chain -> kept.set(chain.request()); throw IOException("kept, not sent") }
            .build()
        try {
            openPageWebSocket(
                client, "wss://10.20.30.4:47323/api/ttys/q9/live?pass=x7y", 132, 41,
                { url, cols, rows -> "$url&width=$cols&height=$rows" }, catcher,
            )
            assertEquals("kept, not sent", catcher.caught.poll(10, TimeUnit.SECONDS)?.message)
        } finally {
            client.dispatcher.executorService.shutdown()
        }
        val r = kept.get()
        assertEquals(Caller.PROTOCOL.toString(), r.header(Caller.PROTOCOL_HEADER))
        assertEquals("/api/ttys/q9/live", r.url.encodedPath)
        assertEquals("x7y", r.url.queryParameter("pass"))
        assertEquals("132", r.url.queryParameter("width"))
    }
}

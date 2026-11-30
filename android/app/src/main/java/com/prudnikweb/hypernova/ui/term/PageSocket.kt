package com.prudnikweb.hypernova.ui.term

import android.os.Handler
import android.os.Looper
import com.prudnikweb.hypernova.data.Caller
import com.prudnikweb.hypernova.data.term.PageClock
import com.prudnikweb.hypernova.data.term.PagePacer
import com.prudnikweb.hypernova.data.term.PageQueue
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.decodeBase64

/**
 * The terminal's socket, held by the app when the page can't hold it itself. What arrives is queued
 * and handed to the page through a [PagePacer], one call at a time, on the main thread.
 */
class PageSocket(
    /** Runs on the main thread: a call with the items to the page. */
    private val deliver: (id: Int, items: List<String>) -> Unit,
    /** Adds the terminal's size to the url. */
    private val sized: (url: String, cols: Int, rows: Int) -> String,
) {
    private class Live(val id: Int, val queue: PageQueue) {
        lateinit var socket: WebSocket
        @Volatile var open = false
        fun close() {
            if (open) socket.close(1000, null) else socket.cancel()
        }
    }

    private val handler = Handler.createAsync(Looper.getMainLooper())
    private val clock = object : PageClock {
        override fun post(block: () -> Unit) {
            handler.post(block)
        }

        override fun postDelayed(ms: Long, block: () -> Unit): () -> Unit {
            val r = Runnable { block() }
            handler.postDelayed(r, ms)
            return { handler.removeCallbacks(r) }
        }
    }

    /** The id the pacer delivers for; only touched on the main thread, in step with [PagePacer.current]. */
    private var deliveringId = -1
    private val pacer = PagePacer(clock, { items -> if (deliveringId > 0) deliver(deliveringId, items) }, 2000)

    private val lock = Any()
    private var preparedUrl: String? = null
    private var preparedClient: OkHttpClient? = null
    private var nextId = 1
    private var current: Live? = null

    /** Stores a one-time url and client for the next [open]. */
    fun prepare(url: String, client: OkHttpClient) = synchronized(lock) {
        preparedUrl = url
        preparedClient = client
    }

    fun forget() = synchronized(lock) {
        preparedUrl = null
        preparedClient = null
    }

    /** Opens a socket to the prepared url and makes it current; its id, or -1 when nothing was prepared. */
    fun open(cols: Int, rows: Int): Int {
        val old: Live?
        val live: Live
        synchronized(lock) {
            old = current
            current = null
            val url = preparedUrl
            val client = preparedClient
            preparedUrl = null
            preparedClient = null
            if (url == null || client == null) {
                old?.close()
                switchTo(null)
                return -1
            }
            val id = nextId++
            val queue = PageQueue()
            switchTo(id to queue)
            live = Live(id, queue)
            live.socket = openPageWebSocket(client, url, cols, rows, sized, Listener(live))
            current = live
        }
        old?.close()
        return live.id
    }

    fun send(id: Int, base64: String) {
        val socket = currentSocket(id) ?: return
        val bytes = base64.decodeBase64() ?: return
        socket.send(bytes)
    }

    fun sendText(id: Int, text: String) {
        currentSocket(id)?.send(text)
    }

    /** Closes the socket with [id] if it's current and forgets it; nothing else for it reaches the page. */
    fun shut(id: Int) {
        val live = synchronized(lock) {
            val c = current
            if (c == null || c.id != id) return
            current = null
            switchTo(null)
            c
        }
        live.close()
    }

    /** Forgets what's prepared and closes the current socket, without telling the page. */
    fun closeAll() {
        val live = synchronized(lock) {
            preparedUrl = null
            preparedClient = null
            val c = current
            current = null
            switchTo(null)
            c
        }
        live?.close()
    }

    /** The page has handled the last call. */
    fun took() = pacer.took()

    private fun currentSocket(id: Int): WebSocket? = synchronized(lock) {
        current?.takeIf { it.id == id }?.socket
    }

    /** Changes what the pacer drains, on the main thread so it's in step with deliveries. */
    private fun switchTo(target: Pair<Int, PageQueue>?) {
        handler.post {
            deliveringId = target?.first ?: -1
            pacer.current(target?.second)
            if (target != null) pacer.wake()
        }
    }

    private inner class Listener(private val live: Live) : WebSocketListener() {
        private val queue = live.queue

        private fun overflow(webSocket: WebSocket) {
            webSocket.cancel()
            queue.overflowed()
        }

        override fun onOpen(webSocket: WebSocket, response: Response) {
            live.open = true
            queue.opened()
            pacer.wake()
        }

        override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
            if (!queue.bytes(bytes.toByteArray())) overflow(webSocket)
            pacer.wake()
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            if (!queue.text(text)) overflow(webSocket)
            pacer.wake()
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            live.open = false
            webSocket.close(1000, null)
            queue.closed(code)
            pacer.wake()
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            live.open = false
            queue.closed(code)
            pacer.wake()
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            live.open = false
            queue.closed(1006)
            pacer.wake()
        }
    }
}

/**
 * Opens the websocket to `sized(url, cols, rows)` with [client], its upgrade request carrying the host's protocol header
 * ([Caller.PROTOCOL_HEADER], [Caller.PROTOCOL] in decimal). Kept outside [PageSocket], with nothing of
 * Android in it, so a test can reach the request without loading Android.
 */
internal fun openPageWebSocket(
    client: OkHttpClient,
    url: String,
    cols: Int,
    rows: Int,
    sized: (url: String, cols: Int, rows: Int) -> String,
    listener: WebSocketListener,
): WebSocket {
    val request = Request.Builder()
        .url(sized(url, cols, rows))
        .header(Caller.PROTOCOL_HEADER, Caller.PROTOCOL.toString())
        .build()
    return client.newWebSocket(request, listener)
}

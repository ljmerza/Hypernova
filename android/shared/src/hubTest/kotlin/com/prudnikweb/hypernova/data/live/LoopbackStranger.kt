package com.prudnikweb.hypernova.data.live

import java.net.InetAddress
import java.net.Socket

/**
 * Another program on this computer trying a port that has just started listening on 127.0.0.1, as one on the
 * test machine really does (docs/DECISIONS.md, "No request after unpairing: the stray GET / (2026-11-17)"): two
 * `GET /` from Go's HTTP client, each on a connection of its own, one naming the address and one the name
 * `localhost`. Written on a plain socket, so nothing of the app's own client is in it.
 *
 * Each [knock] returns once the server has begun its answer (or closed the connection), so the server has seen
 * both requests by then: a test can count straight after, with no wait.
 */
object LoopbackStranger {
    private val LOOPBACK: InetAddress = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))

    fun knock(port: Int) {
        ask(port, "127.0.0.1:$port")
        ask(port, "localhost:$port")
    }

    private fun ask(port: Int, host: String) {
        Socket(LOOPBACK, port).use { s ->
            s.soTimeout = 10_000
            val request = "GET / HTTP/1.1\r\nHost: $host\r\nUser-Agent: Go-http-client/1.1\r\n" +
                "Connection: close\r\nAccept-Encoding: gzip\r\n\r\n"
            s.getOutputStream().apply {
                write(request.toByteArray(Charsets.ISO_8859_1))
                flush()
            }
            // The first byte of the answer, or the end of the stream when the server drops it, comes only once the
            // server has handled the request.
            s.getInputStream().read()
        }
    }
}

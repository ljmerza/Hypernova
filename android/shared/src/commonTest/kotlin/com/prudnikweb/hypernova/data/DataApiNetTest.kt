package com.prudnikweb.hypernova.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Test
import java.io.EOFException
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.net.UnknownServiceException
import javax.net.ssl.SSLException
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException

class DataApiNetTest {

    private fun problem(e: Throwable): Issue {
        val a = Http.problemOf(e)
        if (e !is CallerException) assertSame(e, a.cause)
        return a.issue
    }

    @Test fun anApiExceptionIsReturnedAsItIs() {
        val e = CallerException(Issue.CodeSpent, 410, "expired")
        assertSame(e, Http.problemOf(e))
    }

    @Test fun eachRow() {
        assertEquals(Issue.NoName, problem(UnknownHostException("nas.local")))
        assertEquals(Issue.Stopped, problem(ConnectException("Connection refused")))
        assertEquals(Issue.Stopped, problem(ConnectException("connect failed: ECONNREFUSED (Connection REFUSED)")))
        assertEquals(Issue.NoRoute, problem(ConnectException("connect timed out")))
        assertEquals(Issue.NoRoute, problem(ConnectException()))
        assertEquals(Issue.NoRoute, problem(NoRouteToHostException("No route to host")))
        assertEquals(Issue.NoRoute, problem(SocketTimeoutException("timeout")))
        assertEquals(Issue.BadTls, problem(SSLException("bad")))
        assertEquals(Issue.BadTls, problem(SSLHandshakeException("handshake")))
        assertEquals(Issue.BadTls, problem(SSLPeerUnverifiedException("pin")))
        assertEquals(Issue.Unencrypted, problem(UnknownServiceException("CLEARTEXT not permitted")))
        assertEquals(Issue.NoRoute, problem(EOFException()))
        assertEquals(Issue.NoRoute, problem(IOException("refused")))
        assertEquals(Issue.NoRoute, problem(RuntimeException("x")))
        assertEquals(Issue.NoRoute, problem(Error("x")))
    }

    @Test fun refusedOnlyInACause() {
        val e = ConnectException("Failed to connect to /10.0.0.2:47323")
        e.initCause(IOException("wrapped", IOException("isConnected failed: ECONNREFUSED (Connection refused)")))
        assertEquals(Issue.Stopped, problem(e))
    }

    @Test fun refusedOnlyInASuppressedException() {
        val e = ConnectException("Failed to connect to /10.0.0.2:47323")
        e.addSuppressed(ConnectException("Failed to connect to /10.0.0.3:47323"))
        e.addSuppressed(ConnectException("Connection refused"))
        assertEquals(Issue.Stopped, problem(e))
    }

    @Test fun refusedInACausesSuppressed() {
        val inner = IOException("inner")
        inner.addSuppressed(IOException("x", IOException("connection refused")))
        val e = ConnectException("Failed")
        e.initCause(inner)
        assertEquals(Issue.Stopped, problem(e))
    }

    /** [links] exceptions after the first, the last saying "refused". */
    private fun chain(links: Int): ConnectException {
        var last: Throwable = IOException("Connection refused")
        repeat(links - 1) { last = IOException("link", last) }
        return ConnectException("Failed").apply { initCause(last) }
    }

    @Test fun looksAtMostSixLinksDeep() {
        assertEquals(Issue.Stopped, problem(chain(1)))
        assertEquals(Issue.Stopped, problem(chain(6)))
        assertEquals(Issue.NoRoute, problem(chain(7)))
        assertEquals(Issue.NoRoute, problem(chain(20)))
    }

    @Test fun aLoopingChainEnds() {
        val a = ConnectException("a")
        val b = IOException("b")
        a.initCause(b)
        b.initCause(a)
        assertEquals(Issue.NoRoute, problem(a))
        val c = ConnectException("c")
        val d = IOException("d")
        c.addSuppressed(d)
        d.addSuppressed(c)
        d.initCause(c)
        assertEquals(Issue.NoRoute, problem(c))
        val self = object : ConnectException("self") {
            override val cause: Throwable get() = this
        }
        assertEquals(Issue.NoRoute, problem(self))
    }

    @Test fun aThrowableThatMisbehavesStillClassifies() {
        val odd = object : ConnectException("x") {
            override val message: String get() = throw IllegalStateException("no")
        }
        assertEquals(Issue.NoRoute, Http.problemOf(odd).issue)
    }

    @Test fun theClient() {
        val c = Http.plain
        assertEquals(8_000, c.connectTimeoutMillis)
        assertEquals(30_000, c.readTimeoutMillis)
        assertEquals(30_000, c.writeTimeoutMillis)
        assertEquals(20_000, c.pingIntervalMillis)
        assertSame(DebugNet.events, c.eventListenerFactory)
    }

    @Test fun theUploadsClient() {
        val c = Http.plain
        val u = Http.transfers
        assertEquals(8_000, u.connectTimeoutMillis)
        assertEquals(120_000, u.readTimeoutMillis)
        assertEquals(120_000, u.writeTimeoutMillis)
        assertEquals(20_000, u.pingIntervalMillis)
        assertSame(DebugNet.events, u.eventListenerFactory)
        assertNotSame(c.dispatcher, u.dispatcher)
        assertEquals(c.interceptors, u.interceptors)
        assertSame(c.connectionPool, u.connectionPool)
        assertSame(c.sslSocketFactory, u.sslSocketFactory)
        assertSame(Http.transfers, HttpLane.far("https://h:1").transfers)
    }

    @Test fun httpsOnlyStartsOff() {
        assertEquals(false, Http.httpsOnly)
    }
}

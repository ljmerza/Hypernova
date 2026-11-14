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

    private fun problem(e: Throwable): Problem {
        val a = Net.classify(e)
        if (e !is ApiException) assertSame(e, a.cause)
        return a.problem
    }

    @Test fun anApiExceptionIsReturnedAsItIs() {
        val e = ApiException(Problem.CodeExpired, 410, "expired")
        assertSame(e, Net.classify(e))
    }

    @Test fun eachRow() {
        assertEquals(Problem.NoName, problem(UnknownHostException("nas.local")))
        assertEquals(Problem.NotRunning, problem(ConnectException("Connection refused")))
        assertEquals(Problem.NotRunning, problem(ConnectException("connect failed: ECONNREFUSED (Connection REFUSED)")))
        assertEquals(Problem.Unreachable, problem(ConnectException("connect timed out")))
        assertEquals(Problem.Unreachable, problem(ConnectException()))
        assertEquals(Problem.Unreachable, problem(NoRouteToHostException("No route to host")))
        assertEquals(Problem.Unreachable, problem(SocketTimeoutException("timeout")))
        assertEquals(Problem.Tls, problem(SSLException("bad")))
        assertEquals(Problem.Tls, problem(SSLHandshakeException("handshake")))
        assertEquals(Problem.Tls, problem(SSLPeerUnverifiedException("pin")))
        assertEquals(Problem.Cleartext, problem(UnknownServiceException("CLEARTEXT not permitted")))
        assertEquals(Problem.Unreachable, problem(EOFException()))
        assertEquals(Problem.Unreachable, problem(IOException("refused")))
        assertEquals(Problem.Unreachable, problem(RuntimeException("x")))
        assertEquals(Problem.Unreachable, problem(Error("x")))
    }

    @Test fun refusedOnlyInACause() {
        val e = ConnectException("Failed to connect to /10.0.0.2:47323")
        e.initCause(IOException("wrapped", IOException("isConnected failed: ECONNREFUSED (Connection refused)")))
        assertEquals(Problem.NotRunning, problem(e))
    }

    @Test fun refusedOnlyInASuppressedException() {
        val e = ConnectException("Failed to connect to /10.0.0.2:47323")
        e.addSuppressed(ConnectException("Failed to connect to /10.0.0.3:47323"))
        e.addSuppressed(ConnectException("Connection refused"))
        assertEquals(Problem.NotRunning, problem(e))
    }

    @Test fun refusedInACausesSuppressed() {
        val inner = IOException("inner")
        inner.addSuppressed(IOException("x", IOException("connection refused")))
        val e = ConnectException("Failed")
        e.initCause(inner)
        assertEquals(Problem.NotRunning, problem(e))
    }

    /** [links] exceptions after the first, the last saying "refused". */
    private fun chain(links: Int): ConnectException {
        var last: Throwable = IOException("Connection refused")
        repeat(links - 1) { last = IOException("link", last) }
        return ConnectException("Failed").apply { initCause(last) }
    }

    @Test fun looksAtMostSixLinksDeep() {
        assertEquals(Problem.NotRunning, problem(chain(1)))
        assertEquals(Problem.NotRunning, problem(chain(6)))
        assertEquals(Problem.Unreachable, problem(chain(7)))
        assertEquals(Problem.Unreachable, problem(chain(20)))
    }

    @Test fun aLoopingChainEnds() {
        val a = ConnectException("a")
        val b = IOException("b")
        a.initCause(b)
        b.initCause(a)
        assertEquals(Problem.Unreachable, problem(a))
        val c = ConnectException("c")
        val d = IOException("d")
        c.addSuppressed(d)
        d.addSuppressed(c)
        d.initCause(c)
        assertEquals(Problem.Unreachable, problem(c))
        val self = object : ConnectException("self") {
            override val cause: Throwable get() = this
        }
        assertEquals(Problem.Unreachable, problem(self))
    }

    @Test fun aThrowableThatMisbehavesStillClassifies() {
        val odd = object : ConnectException("x") {
            override val message: String get() = throw IllegalStateException("no")
        }
        assertEquals(Problem.Unreachable, Net.classify(odd).problem)
    }

    @Test fun theClient() {
        val c = Net.client
        assertEquals(8_000, c.connectTimeoutMillis)
        assertEquals(30_000, c.readTimeoutMillis)
        assertEquals(30_000, c.writeTimeoutMillis)
        assertEquals(20_000, c.pingIntervalMillis)
        assertSame(DebugNet.events, c.eventListenerFactory)
    }

    @Test fun theUploadsClient() {
        val c = Net.client
        val u = Net.uploads
        assertEquals(8_000, u.connectTimeoutMillis)
        assertEquals(120_000, u.readTimeoutMillis)
        assertEquals(120_000, u.writeTimeoutMillis)
        assertEquals(20_000, u.pingIntervalMillis)
        assertSame(DebugNet.events, u.eventListenerFactory)
        assertNotSame(c.dispatcher, u.dispatcher)
        assertEquals(c.interceptors, u.interceptors)
        assertSame(c.connectionPool, u.connectionPool)
        assertSame(c.sslSocketFactory, u.sslSocketFactory)
        assertSame(Net.uploads, NetRoute.remote("https://h:1").uploads)
    }

    @Test fun httpsOnlyStartsOff() {
        assertEquals(false, Net.httpsOnly)
    }
}

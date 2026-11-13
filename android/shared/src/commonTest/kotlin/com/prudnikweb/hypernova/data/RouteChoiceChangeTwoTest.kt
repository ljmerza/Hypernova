package com.prudnikweb.hypernova.data

import com.prudnikweb.hypernova.data.RoutePolicy.Origin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The examples of CHANGE-2.md, plus the URL behaviour around them that the rewrite must keep. */
class RouteChoiceChangeTwoTest {

    @Test
    fun hostOf_examples() {
        assertEquals("mac.example.com", RoutePolicy.hostOf(" Mac.Example.COM "))
        assertEquals("fd00::1", RoutePolicy.hostOf("[FD00::1]"))
        assertEquals("fd00::1", RoutePolicy.hostOf("[fd00::1"))
        assertEquals("fd00::1", RoutePolicy.hostOf("fd00::1]"))
        assertEquals("[x]", RoutePolicy.hostOf("[[x]]"))
        assertEquals("", RoutePolicy.hostOf(""))
    }

    @Test
    fun hostOf_edgesOfTheBrackets() {
        assertEquals("", RoutePolicy.hostOf("["))
        assertEquals("", RoutePolicy.hostOf("]"))
        assertEquals("", RoutePolicy.hostOf("[]"))
        assertEquals(" ", RoutePolicy.hostOf(" [ ] "))
        assertEquals("][", RoutePolicy.hostOf("]["))
        assertEquals("a", RoutePolicy.hostOf(" \t[A]\n"))
        assertEquals(" a ", RoutePolicy.hostOf("[ A ]"))
    }

    @Test
    fun originOf_examples() {
        assertEquals(Origin("https", "mac.example.com", 443), RoutePolicy.originOf("https://MAC.example.com:443"))
        assertEquals(Origin("http", "fd00::1", 80), RoutePolicy.originOf(" HTTP://[FD00::1]/x "))
        assertEquals(Origin("ftp", "h", -1), RoutePolicy.originOf("ftp://h/x"))
        assertEquals(Origin("wss", "h", 9), RoutePolicy.originOf("wss://h:9/"))
    }

    @Test
    fun originOf_nullExamples() {
        assertNull(RoutePolicy.originOf("/v1/health"))
        assertNull(RoutePolicy.originOf("mailto:a@b"))
        assertNull(RoutePolicy.originOf("http://"))
        assertNull(RoutePolicy.originOf("::not a url"))
    }

    @Test
    fun originOf_defaultPortsAndStatedPorts() {
        assertEquals(Origin("ws", "h", 80), RoutePolicy.originOf("WS://h"))
        assertEquals(Origin("wss", "h", 443), RoutePolicy.originOf("wss://h/"))
        assertEquals(Origin("http", "h", 8080), RoutePolicy.originOf("http://h:8080"))
        assertEquals(Origin("https", "h", 80), RoutePolicy.originOf("https://h:80/"))
        assertEquals(Origin("https", "192.168.1.20", 47323), RoutePolicy.originOf("https://192.168.1.20:47323/p?q#f"))
    }

    @Test
    fun theUrlFunctionsAgreeAfterTheRewrite() {
        assertTrue(RoutePolicy.sameOrigin("https://MAC.example.com:443", "https://mac.example.com/x"))
        assertTrue(RoutePolicy.sameOrigin(" HTTP://[FD00::1]/x ", "http://[fd00::1]:80"))
        assertFalse(RoutePolicy.sameOrigin("http://", "http://"))
        assertFalse(RoutePolicy.sameOrigin("::not a url", "::not a url"))
        assertTrue(RoutePolicy.isListener("https://[FD00::1]:47323/", listOf("fd00::1%wlan0"), 47323))
        assertFalse(RoutePolicy.isListener("ftp://fd00::1:47323", listOf("fd00::1"), 47323))
        assertEquals("https://b:1/x%20y?q=%41#f%20g", RoutePolicy.rebase(" http://a/x%20y?q=%41#f%20g ", "https://b:1/"))
        assertEquals("https://b:1/", RoutePolicy.rebase("mailto:a@b", "https://b:1"))
        assertEquals("::not a url", RoutePolicy.rebase("::not a url", "https://b:1"))
    }
}

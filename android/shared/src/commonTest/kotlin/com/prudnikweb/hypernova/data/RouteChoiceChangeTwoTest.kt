package com.prudnikweb.hypernova.data

import com.prudnikweb.hypernova.data.LaneRules.Site
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The examples of CHANGE-2.md, plus the URL behaviour around them that the rewrite must keep. */
class RouteChoiceChangeTwoTest {

    @Test
    fun hostOf_examples() {
        assertEquals("mac.example.com", LaneRules.normalHost(" Mac.Example.COM "))
        assertEquals("fd00::1", LaneRules.normalHost("[FD00::1]"))
        assertEquals("fd00::1", LaneRules.normalHost("[fd00::1"))
        assertEquals("fd00::1", LaneRules.normalHost("fd00::1]"))
        assertEquals("[x]", LaneRules.normalHost("[[x]]"))
        assertEquals("", LaneRules.normalHost(""))
    }

    @Test
    fun hostOf_edgesOfTheBrackets() {
        assertEquals("", LaneRules.normalHost("["))
        assertEquals("", LaneRules.normalHost("]"))
        assertEquals("", LaneRules.normalHost("[]"))
        assertEquals(" ", LaneRules.normalHost(" [ ] "))
        assertEquals("][", LaneRules.normalHost("]["))
        assertEquals("a", LaneRules.normalHost(" \t[A]\n"))
        assertEquals(" a ", LaneRules.normalHost("[ A ]"))
    }

    @Test
    fun originOf_examples() {
        assertEquals(Site("https", "mac.example.com", 443), LaneRules.siteOf("https://MAC.example.com:443"))
        assertEquals(Site("http", "fd00::1", 80), LaneRules.siteOf(" HTTP://[FD00::1]/x "))
        assertEquals(Site("ftp", "h", -1), LaneRules.siteOf("ftp://h/x"))
        assertEquals(Site("wss", "h", 9), LaneRules.siteOf("wss://h:9/"))
    }

    @Test
    fun originOf_nullExamples() {
        assertNull(LaneRules.siteOf("/v1/health"))
        assertNull(LaneRules.siteOf("mailto:a@b"))
        assertNull(LaneRules.siteOf("http://"))
        assertNull(LaneRules.siteOf("::not a url"))
    }

    @Test
    fun originOf_defaultPortsAndStatedPorts() {
        assertEquals(Site("ws", "h", 80), LaneRules.siteOf("WS://h"))
        assertEquals(Site("wss", "h", 443), LaneRules.siteOf("wss://h/"))
        assertEquals(Site("http", "h", 8080), LaneRules.siteOf("http://h:8080"))
        assertEquals(Site("https", "h", 80), LaneRules.siteOf("https://h:80/"))
        assertEquals(Site("https", "192.168.1.20", 47323), LaneRules.siteOf("https://192.168.1.20:47323/p?q#f"))
    }

    @Test
    fun theUrlFunctionsAgreeAfterTheRewrite() {
        assertTrue(LaneRules.sameSite("https://MAC.example.com:443", "https://mac.example.com/x"))
        assertTrue(LaneRules.sameSite(" HTTP://[FD00::1]/x ", "http://[fd00::1]:80"))
        assertFalse(LaneRules.sameSite("http://", "http://"))
        assertFalse(LaneRules.sameSite("::not a url", "::not a url"))
        assertTrue(LaneRules.isListener("https://[FD00::1]:47323/", listOf("fd00::1%wlan0"), 47323))
        assertFalse(LaneRules.isListener("ftp://fd00::1:47323", listOf("fd00::1"), 47323))
        assertEquals("https://b:1/x%20y?q=%41#f%20g", LaneRules.moveTo(" http://a/x%20y?q=%41#f%20g ", "https://b:1/"))
        assertEquals("https://b:1/", LaneRules.moveTo("mailto:a@b", "https://b:1"))
        assertEquals("::not a url", LaneRules.moveTo("::not a url", "https://b:1"))
    }
}

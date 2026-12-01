package com.prudnikweb.hypernova.ui.term

import org.junit.Assert.assertEquals
import org.junit.Test

class TtyPageAsTypedTest {
    @Test fun crLfBecomesCr() = assertEquals("a\rb\r", asTyped("a\r\nb\r\n"))
    @Test fun loneLfBecomesCr() = assertEquals("a\rb", asTyped("a\nb"))
    @Test fun loneCrStays() = assertEquals("a\rb", asTyped("a\rb"))
    @Test fun mixed() = assertEquals("1\r2\r3\r\r4\r", asTyped("1\r\n2\n3\r\n\n4\r"))
    @Test fun lfCrIsTwoReturns() = assertEquals("\r\r", asTyped("\n\r"))
    @Test fun noneUnchanged() = assertEquals("plain text", asTyped("plain text"))
    @Test fun empty() = assertEquals("", asTyped(""))
}

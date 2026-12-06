package com.prudnikweb.hypernova.ui.session

import com.prudnikweb.hypernova.data.ChatCalls
import com.prudnikweb.hypernova.data.ChatSpend
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

// Reading a session's usage, choosing the model name its usage strip shows, and writing its cost.
class StripModelAndCostTest {

    private val unknown = "mystery"
    private val llm = "quillon-4-2"
    private val caption = "Quillon 4.2"
    private val family = "quillon"

    private fun usage(llm: String? = null, caption: String? = null): ChatSpend {
        val o = JSONObject().put("units", JSONObject())
        if (llm != null) o.put("llm", llm)
        if (caption != null) o.put("modelCaption", caption)
        return ChatCalls.readSpend(o)
    }

    private val full = usage(llm, caption)

    // R

    @Test
    fun usageWithBothNamesKeepsThemExactly() {
        val read = usage(" Vendor/Quillon-4.2[1m] ", "  Quillon 4.2 (big)  ")
        assertEquals(" Vendor/Quillon-4.2[1m] ", read.llm)
        assertEquals("  Quillon 4.2 (big)  ", read.modelCaption)
    }

    @Test
    fun usageWithNeitherNameHasBothNull() {
        val read = usage()
        assertNull(read.llm)
        assertNull(read.modelCaption)
    }

    // N

    @Test
    fun sameModelWithDateShowsCaption() {
        assertEquals(caption, stripLlm(full, "quillon-4-2-20261104", unknown))
    }

    @Test
    fun sameModelsFamilyWordShowsCaption() {
        assertEquals(caption, stripLlm(full, family, unknown))
    }

    @Test
    fun unknownSessionModelShowsCaption() {
        assertEquals(caption, stripLlm(full, unknown, unknown))
    }

    @Test
    fun differentModelsFullIdShowsSessionModel() {
        assertEquals("quillon-5-0-20261201", stripLlm(full, "quillon-5-0-20261201", unknown))
    }

    @Test
    fun anotherFamilysWordShowsSessionModel() {
        assertEquals("brambleton", stripLlm(full, "brambleton", unknown))
    }

    @Test
    fun usageWithoutNamesShowsSessionModel() {
        val empty = usage()
        assertEquals("quillon-4-2-20261104", stripLlm(empty, "quillon-4-2-20261104", unknown))
        assertEquals(family, stripLlm(empty, family, unknown))
        assertEquals(unknown, stripLlm(empty, unknown, unknown))
    }

    @Test
    fun sameModelWithoutCaptionShowsUsageId() {
        assertEquals(llm, stripLlm(usage(llm = llm), "quillon-4-2-20261104", unknown))
    }

    @Test
    fun captionWithoutIdShowsCaptionWhateverTheSessionModel() {
        val captionOnly = usage(caption = caption)
        assertEquals(caption, stripLlm(captionOnly, "brambleton-9-1", unknown))
        assertEquals(caption, stripLlm(captionOnly, "brambleton", unknown))
        assertEquals(caption, stripLlm(captionOnly, unknown, unknown))
    }

    @Test
    fun providerInFrontIsIgnored() {
        assertEquals(caption, stripLlm(full, "acmecloud/quillon-4-2", unknown))
    }

    @Test
    fun letterCaseIsIgnored() {
        assertEquals(caption, stripLlm(full, "QuilLon-4-2", unknown))
    }

    @Test
    fun oneMillionMarkIsIgnored() {
        assertEquals(caption, stripLlm(full, "quillon-4-2[1m]", unknown))
    }

    @Test
    fun dateAtTheEndIsIgnored() {
        assertEquals(caption, stripLlm(full, "quillon-4-2-20250317", unknown))
    }

    @Test
    fun dotsMatchDashes() {
        assertEquals(caption, stripLlm(full, "quillon-4.2", unknown))
    }

    @Test
    fun startOfAnotherFamilysWordIsNotTheSameModel() {
        assertEquals("quill", stripLlm(full, "quill", unknown))
    }

    // M

    @Test
    fun underOneCentIsLessThanACent() {
        assertEquals("<$0.01", dollars(0.004))
        assertEquals("<$0.01", dollars(0.0099))
    }

    @Test
    fun centsToUnderAHundredHaveTwoDecimals() {
        assertEquals("$0.01", dollars(0.01))
        assertEquals("$7.50", dollars(7.5))
        assertEquals("$99.99", dollars(99.99))
    }

    @Test
    fun centsRoundToNearest() {
        assertEquals("$3.46", dollars(3.456))
        assertEquals("$3.45", dollars(3.454))
    }

    @Test
    fun hundredOrMoreIsWholeDollarsWithThousandsCommas() {
        assertEquals("$100", dollars(100.0))
        assertEquals("$250", dollars(250.3))
        assertEquals("$251", dollars(250.7))
        assertEquals("$999", dollars(999.2))
        assertEquals("$1,000", dollars(1000.0))
        assertEquals("$1,234,568", dollars(1234567.89))
    }

    @Test
    fun zeroIsZeroDollars() {
        assertEquals("$0.00", dollars(0.0))
    }
}

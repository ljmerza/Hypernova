package com.prudnikweb.hypernova.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** An isolated session's time is nearly up (data/IsolatedEnding.kt; docs/PROTOCOL.md, `{topic:"isolated.ending"}`). */
class IsolatedEndingTest {
    @Test fun theMessageIsRead() {
        val e = IsolatedEnding.parse(JSONObject("""{"topic":"isolated.ending","chatRef":"s1","endBy":1700000600000,"moment":1700000000000}"""))
        assertEquals(IsolatedEnding("s1", 1700000600000L, 1700000000000L), e)
    }

    @Test fun aMessageWithNoMomentIsStillRead() {
        assertEquals(IsolatedEnding("s1", 5L, 0L), IsolatedEnding.parse(JSONObject("""{"chatRef":"s1","endBy":5}""")))
    }

    @Test fun aMessageThatNamesNoSessionOrNoEndIsNotRead() {
        assertNull(IsolatedEnding.parse(JSONObject("""{"endBy":5}""")))
        assertNull(IsolatedEnding.parse(JSONObject("""{"chatRef":"  ","endBy":5}""")))
        assertNull(IsolatedEnding.parse(JSONObject("""{"chatRef":"s1"}""")))
    }
}

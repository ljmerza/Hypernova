package com.prudnikweb.hypernova.data

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The tests' own JSON comparison (Android's `org.json` has no `similar`) tells alike from different. */
class CallsSameJsonTest {

    @Test
    fun sameKeysAndValuesInAnyOrderAreAlike() {
        assertTrue(callsSameJson(JSONObject("""{"a":1,"b":"x","c":[1,{"d":null}],"e":true}"""), JSONObject("""{"e":true,"c":[1,{"d":null}],"b":"x","a":1}""")))
        assertTrue(callsSameJson(JSONObject("{}"), JSONObject()))
        assertTrue(callsSameJson(JSONArray("[]"), JSONArray()))
    }

    @Test
    fun numbersCompareByValueWhateverTheirType() {
        assertTrue(callsSameJson(JSONObject().put("n", 1), JSONObject("""{"n":1}""")))
        assertTrue(callsSameJson(JSONObject().put("n", 1L), JSONObject().put("n", 1)))
        assertTrue(callsSameJson(JSONObject().put("n", 1.5), JSONObject("""{"n":1.50}""")))
        assertFalse(callsSameJson(JSONObject().put("n", 1), JSONObject().put("n", 2)))
        assertFalse(callsSameJson(JSONObject().put("n", 1), JSONObject().put("n", "1")))
    }

    @Test
    fun anyDifferenceIsSeen() {
        assertFalse(callsSameJson(JSONObject("""{"a":1}"""), JSONObject("""{"a":1,"b":2}""")))
        assertFalse(callsSameJson(JSONObject("""{"a":1,"b":2}"""), JSONObject("""{"a":1}""")))
        assertFalse(callsSameJson(JSONObject("""{"a":1}"""), JSONObject("""{"b":1}""")))
        assertFalse(callsSameJson(JSONObject("""{"a":null}"""), JSONObject("""{"a":"null"}""")))
        assertFalse(callsSameJson(JSONObject("""{"a":null}"""), JSONObject("""{}""")))
        assertFalse(callsSameJson(JSONObject("""{"a":{"b":[1,2]}}"""), JSONObject("""{"a":{"b":[2,1]}}""")))
        assertFalse(callsSameJson(JSONArray("[1,2]"), JSONArray("[1,2,3]")))
        assertFalse(callsSameJson(JSONArray("[true]"), JSONArray("[false]")))
        assertFalse(callsSameJson(JSONObject("{}"), JSONArray("[]")))
        assertFalse(callsSameJson(JSONObject("""{"a":[]}"""), JSONObject("""{"a":{}}""")))
    }
}

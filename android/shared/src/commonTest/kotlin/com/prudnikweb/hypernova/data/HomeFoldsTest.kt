package com.prudnikweb.hypernova.data

import org.junit.Assert.assertEquals
import org.junit.Test

/** Home's folded groups, kept for each view (data/HomeFolds.kt). */
class HomeFoldsTest {
    private class Map : KeyValue {
        val m = HashMap<String, String>()
        override fun get(key: String): String? = m[key]
        override fun put(key: String, value: String?) { if (value == null) m.remove(key) else m[key] = value }
    }

    @Test fun aGroupFoldsAndOpensInItsOwnViewOnly() {
        val kv = Map()
        assertEquals(emptySet<String>(), HomeFolds.load(kv, HomeFolds.ALL))
        assertEquals(setOf("group-working"), HomeFolds.toggle(kv, HomeFolds.ALL, "group-working"))
        assertEquals(setOf("group-done", "group-working"), HomeFolds.toggle(kv, HomeFolds.ALL, "group-done"))
        // Each server keeps its own; All servers its own.
        assertEquals(emptySet<String>(), HomeFolds.load(kv, "vega"))
        assertEquals(setOf("group-needs"), HomeFolds.toggle(kv, "vega", "group-needs"))
        assertEquals(setOf("group-done", "group-working"), HomeFolds.load(kv, HomeFolds.ALL))
        // Opened again: nothing kept once none is folded.
        HomeFolds.toggle(kv, "vega", "group-needs")
        assertEquals(emptySet<String>(), HomeFolds.load(kv, "vega"))
        assertEquals(null, kv.get("home_folded:vega"))
    }

    @Test fun aDamagedValueReadsAsWhatsThere() {
        val kv = Map()
        kv.put("home_folded:all", " group-working, ,")
        assertEquals(setOf("group-working"), HomeFolds.load(kv, HomeFolds.ALL))
    }
}

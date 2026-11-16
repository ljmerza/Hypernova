package com.prudnikweb.hypernova.widget

import com.prudnikweb.hypernova.widget.WidgetModel.Answering
import com.prudnikweb.hypernova.widget.WidgetModel.Kind
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NeedsModelJsonTest : NeedsModelBaseTest() {
    private val model = WidgetModel(
        paired = true, live = true, known = true, updatedAt = 1234,
        offline = listOf("attic"),
        groups = listOf(
            WidgetModel.Group(
                "srv", "studio",
                listOf(
                    row(title = "T", detail = "a\nb", deny = true, allow = true, answering = Answering.Allowing, since = 5, expiresAt = 9, more = 2),
                    row(sessionId = "s2", kind = Kind.Terminal, tool = "Bash command", askId = "m1", allowChoice = 0, denyChoice = 2, whole = false),
                    row(sessionId = "s3", kind = Kind.Waiting, tool = "", askId = null, whole = false),
                ),
                kept = false, offline = true,
            ),
        ),
    )

    @Test fun writesTheStoredShape() {
        val o = model.toJson()
        assertTrue(o.getBoolean("paired"))
        assertTrue(o.getBoolean("known"))
        assertEquals(1234L, o.getLong("updatedAt"))
        assertEquals("attic", o.getJSONArray("offline").getString(0))
        assertFalse(o.has("live"))
        val g = o.getJSONArray("groups").getJSONObject(0)
        assertEquals("srv", g.getString("server"))
        assertEquals("studio", g.getString("name"))
        assertFalse(g.has("kept"))
        assertFalse(g.has("offline"))
        val r = g.getJSONArray("rows").getJSONObject(0)
        assertEquals("Tool", r.getString("kind"))
        assertEquals("a\nb", r.getString("detail"))
        assertEquals(2, r.getInt("more"))
        assertEquals(5L, r.getLong("since"))
        assertEquals(9L, r.getLong("expiresAt"))
        assertTrue(r.getBoolean("whole"))
        assertFalse(r.has("deny"))
        assertFalse(r.has("allow"))
        assertFalse(r.has("answering"))
        val w = g.getJSONArray("rows").getJSONObject(2)
        assertTrue(w.has("askId"))
        assertTrue(w.isNull("askId"))
    }

    @Test fun readsBackAsKept() {
        val back = WidgetModel.fromJson(JSONObject(model.toJson().toString()))!!
        val expected = model.copy(
            live = false,
            groups = model.groups.map { g -> g.copy(kept = true, offline = false, rows = g.rows.map { it.copy(deny = false, allow = false, answering = null) }) },
        )
        assertEquals(expected, back)
        assertEquals(back, WidgetModel.fromJson(back.toJson()))
    }

    @Test fun theUnpairedModelRoundTrips() {
        assertEquals(WidgetModel.unpaired(), WidgetModel.fromJson(WidgetModel.unpaired().toJson()))
    }

    @Test fun aBadShapeIsNull() {
        val good = model.toJson().toString()
        fun without(edit: (JSONObject) -> Unit): WidgetModel? = WidgetModel.fromJson(JSONObject(good).also(edit))
        fun row(o: JSONObject) = o.getJSONArray("groups").getJSONObject(0).getJSONArray("rows").getJSONObject(0)
        assertNotNull(without { })
        assertNull(without { it.remove("paired") })
        assertNull(without { it.remove("groups") })
        assertNull(without { it.getJSONArray("groups").getJSONObject(0).remove("server") })
        assertNull(without { it.getJSONArray("groups").getJSONObject(0).remove("rows") })
        assertNull(without { row(it).remove("server") })
        assertNull(without { row(it).remove("sessionId") })
        assertNull(without { row(it).remove("kind") })
        assertNull(without { row(it).put("kind", "Banana") })
        assertNull(without { it.put("groups", "nope") })
        assertNull(without { it.put("paired", "maybe") })
        assertNull(WidgetModel.fromJson(JSONObject()))
    }

    @Test fun missingKeysTakeTheirDefaults() {
        val o = JSONObject()
            .put("paired", true)
            .put(
                "groups",
                JSONArray().put(
                    JSONObject().put("server", "srv").put(
                        "rows",
                        JSONArray()
                            .put(JSONObject().put("server", "srv").put("sessionId", "s1").put("kind", "Question"))
                            .put(JSONObject().put("server", "srv").put("sessionId", "s2").put("kind", "Tool").put("askId", "")),
                    ),
                ),
            )
        val m = WidgetModel.fromJson(o)!!
        assertTrue(m.paired)
        assertFalse(m.live)
        assertFalse(m.known)
        assertEquals(0L, m.updatedAt)
        assertTrue(m.offline.isEmpty())
        val g = m.groups.single()
        assertEquals("", g.name)
        assertTrue(g.kept)
        assertFalse(g.offline)
        val r = g.rows[0]
        assertEquals(
            WidgetModel.Row(
                server = "srv", sessionId = "s1", title = "", project = "", kind = Kind.Question, tool = "", detail = "",
                whole = false, askId = null, allowChoice = -1, denyChoice = -1, more = 0, since = 0, expiresAt = 0,
            ),
            r,
        )
        assertNull(g.rows[1].askId)
    }
}

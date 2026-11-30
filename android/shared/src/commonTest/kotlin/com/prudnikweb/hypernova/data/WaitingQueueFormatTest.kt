package com.prudnikweb.hypernova.data

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The stored format: json and parse. */
class WaitingQueueFormatTest : WaitingQueueBaseTest() {

    /** The object's keys, read through keys(): Android's org.json has no keySet(). */
    private fun keys(o: JSONObject): Set<String> {
        val out = HashSet<String>()
        val it = o.keys()
        while (it.hasNext()) out.add(it.next())
        return out
    }

    private val full = Pending(
        "id1", "s1", "hi", listOf(Enclosure("/up/a.png", "a.png", "image/png", 12), Enclosure("/up/b", "b", null, 0)),
        77, workFolder = "/w", permissionLevel = "plan", over = true, editing = true,
    )
    private val bare = Pending("id2", "s2", "", emptyList(), 78)

    @Test fun exactlyTheKeys() {
        val arr = JSONArray(Outbox.pack(listOf(full, bare)))
        assertEquals(2, arr.length())
        val f = arr.getJSONObject(0)
        assertEquals(setOf("id", "session", "text", "at", "files", "cwd", "mode", "ended", "editing"), keys(f))
        assertEquals("id1", f.getString("id")); assertEquals("s1", f.getString("session"))
        assertEquals("hi", f.getString("text")); assertEquals(77L, f.getLong("at"))
        assertEquals("/w", f.getString("cwd")); assertEquals("plan", f.getString("mode"))
        assertEquals(true, f.get("ended")); assertEquals(true, f.get("editing"))
        val files = f.getJSONArray("files")
        assertEquals(2, files.length())
        val a = files.getJSONObject(0)
        assertEquals(setOf("path", "name", "mime", "size"), keys(a))
        assertEquals("/up/a.png", a.getString("path")); assertEquals("a.png", a.getString("name"))
        assertEquals("image/png", a.getString("mime")); assertEquals(12L, a.getLong("size"))
        val b = files.getJSONObject(1)
        assertEquals(setOf("path", "name", "mime", "size"), keys(b))
        assertTrue("mime is JSON null", b.isNull("mime"))
        assertEquals(JSONObject.NULL, b.get("mime"))
        val s = arr.getJSONObject(1)
        assertEquals("optional keys left out", setOf("id", "session", "text", "at", "files"), keys(s))
        assertEquals(0, s.getJSONArray("files").length())
    }

    @Test fun emptyListIsEmptyArray() {
        assertEquals(0, JSONArray(Outbox.pack(emptyList())).length())
        assertEquals(emptyList<Pending>(), Outbox.unpack(Outbox.pack(emptyList())))
    }

    @Test fun roundTrip() {
        val list = listOf(full, bare, bare.copy(ref = "id3", content = "q\"uote\né / \\", moment = 78, workFolder = "c"))
        assertEquals(list, Outbox.unpack(Outbox.pack(list)))
    }

    @Test fun handWrittenText() {
        val text = """
            [
              {"id": "w1", "session": "sA", "text": "fix the build", "at": 1700000000000,
               "files": [{"path": "/srv/up/log.txt", "name": "log.txt", "mime": "text/plain", "size": 2048},
                         {"path": "/srv/up/raw", "name": "raw", "mime": null, "size": 5}],
               "cwd": "/home/me/app", "mode": "default"},
              {"id": "w2", "session": "sB", "text": "and again", "at": 1700000000500, "files": [], "ended": true, "editing": true}
            ]
        """.trimIndent()
        assertEquals(
            listOf(
                Pending(
                    "w1", "sA", "fix the build",
                    listOf(Enclosure("/srv/up/log.txt", "log.txt", "text/plain", 2048), Enclosure("/srv/up/raw", "raw", null, 5)),
                    1700000000000, "/home/me/app", "default",
                ),
                Pending("w2", "sB", "and again", emptyList(), 1700000000500, over = true, editing = true),
            ),
            Outbox.unpack(text),
        )
    }

    @Test fun damagedTextGivesEmptyList() {
        for (t in listOf(null, "", "   ", "{", "{}", "\"str\"", "42", "null", "true", "[1,", "not json at all", "{\"id\":\"a\"}")) {
            assertEquals("for $t", emptyList<Pending>(), Outbox.unpack(t))
        }
    }

    @Test fun badEntriesSkipped() {
        val text = """[
            1, "x", null, [], true,
            {"session": "s", "at": 1},
            {"id": "", "session": "s", "at": 2},
            {"id": "a", "at": 3},
            {"id": "a", "session": "", "at": 4},
            {"id": null, "session": "s", "at": 5},
            {"id": "ok", "session": "s", "at": 6, "files": []}
        ]"""
        assertEquals(listOf("ok"), ids(Outbox.unpack(text)))
    }

    @Test fun missingFieldsDefault() {
        val w = Outbox.unpack("""[{"id":"a","session":"s"}]""").single()
        assertEquals(Pending("a", "s", "", emptyList(), 0, null, null, false, false), w)
        val n = Outbox.unpack("""[{"id":"a","session":"s","text":null,"cwd":null,"mode":null,"files":null}]""").single()
        assertEquals(Pending("a", "s", "", emptyList(), 0), n)
    }

    @Test fun emptyCwdAndModeAreNull() {
        val w = Outbox.unpack("""[{"id":"a","session":"s","cwd":"","mode":""}]""").single()
        assertEquals(null, w.workFolder)
        assertEquals(null, w.permissionLevel)
    }

    @Test fun filesNotAnArrayIsNoFiles() {
        val w = Outbox.unpack("""[{"id":"a","session":"s","files":"oops"}]""").single()
        assertEquals(emptyList<Enclosure>(), w.documents)
        val o = Outbox.unpack("""[{"id":"a","session":"s","files":{"path":"/x"}}]""").single()
        assertEquals(emptyList<Enclosure>(), o.documents)
    }

    @Test fun badFileEntries() {
        val text = """[{"id":"a","session":"s","files":[
            1, "p", null, [],
            {"name": "n"},
            {"path": "", "name": "n"},
            {"path": null},
            {"path": "/srv/up/dir/photo.jpg"},
            {"path": "plain"},
            {"path": "/trailing/", "name": "given", "mime": "x/y", "size": 9}
        ]}]"""
        assertEquals(
            listOf(
                Enclosure("/srv/up/dir/photo.jpg", "photo.jpg", null, 0),
                Enclosure("plain", "plain", null, 0),
                Enclosure("/trailing/", "given", "x/y", 9),
            ),
            Outbox.unpack(text).single().documents,
        )
    }

    @Test fun mimeMissingOrNullIsNull() {
        val text = """[{"id":"a","session":"s","files":[{"path":"/a"},{"path":"/b","mime":null}]}]"""
        assertEquals(listOf(null, null), Outbox.unpack(text).single().documents.map { it.mediaType })
    }

    @Test fun orderedByAtStable() {
        val text = """[
            {"id":"c","session":"s","at":30},
            {"id":"a1","session":"s","at":10},
            {"id":"b","session":"s","at":20},
            {"id":"a2","session":"s","at":10},
            {"id":"z","session":"s"}
        ]"""
        assertEquals(listOf("z", "a1", "a2", "b", "c"), ids(Outbox.unpack(text)))
    }

    @Test fun wrongTypesDoNotThrow() {
        val text = """[{"id":"a","session":"s","at":"soon","text":{"x":1},"ended":"maybe","editing":5,
            "files":[{"path":"/p","size":"big","name":7}]}]"""
        val w = Outbox.unpack(text).single()
        assertEquals(0L, w.moment)
        assertEquals(false, w.over)
        assertEquals(0L, w.documents.single().byteCount)
    }

    @Test fun storeHoldsJsonOfTheList() {
        val q = queue()
        q.put("s1", "x", listOf(file()), cwd = "/c", id = "a")
        assertEquals(Outbox.pack(q.everything), store.text)
    }
}

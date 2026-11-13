package com.prudnikweb.hypernova.data

import org.json.JSONException
import org.json.JSONObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class WireCatalogSnapshotTest {
    private fun j(s: String) = JSONObject(s)

    // ── project ──

    @Test fun project() {
        assertEquals(Project("/a/b", "B", 5, 2), Wire.project(j("""{"path":"/a/b","name":"B","lastActivityAt":5,"sessionCount":2}""")))
        assertEquals(Project("/a/b/", "b", null, 0), Wire.project(j("""{"path":"/a/b/"}""")))
        assertEquals(Project("/", "", null, 0), Wire.project(j("""{"path":"/"}""")))
        assertEquals(Project("plain", "plain", null, 0), Wire.project(j("""{"path":"plain"}""")))
        assertEquals("", Wire.project(j("""{"path":"/a","name":""}""")).name)
        assertFailsWith<JSONException> { Wire.project(JSONObject()) }
        assertFailsWith<JSONException> { Wire.project(j("""{"path":7}""")) }
    }

    // ── provider ──

    @Test fun providerDefaults() {
        assertEquals(Provider("p", "p", "custom", null, false, ProviderModels(), false, null, null), Wire.provider(j("""{"id":"p"}""")))
        assertFailsWith<JSONException> { Wire.provider(JSONObject()) }
        assertFailsWith<JSONException> { Wire.provider(j("""{"id":true}""")) }
    }

    @Test fun providerEveryField() {
        val o = j(
            """{"id":"p","name":"Proxy","kind":"openai","baseUrl":"https://x.test","hasKey":true,
               "models":{"default":"d","opus":"o","sonnet":"s","haiku":"h"},"builtIn":true,"status":{"state":"down"},"balance":{"usd":3}}"""
        )
        assertEquals(
            Provider(
                "p", "Proxy", "openai", "https://x.test", true, ProviderModels("d", "o", "s", "h"), true,
                ProviderWire.status(j("""{"state":"down"}""")), ProviderWire.balance(j("""{"usd":3}""")),
            ),
            Wire.provider(o),
        )
        assertEquals(ProviderModels(opus = "o"), Wire.provider(j("""{"id":"p","models":{"opus":"o"}}""")).models)
    }

    // ── commands ──

    @Test fun commands() {
        val o = j(
            """{"commands":[{"name":"review","description":"Review","argumentHint":"[pr]","aliases":["r",null],"builtin":false},
               {"name":" "},"compact",{"description":"no name"},{"name":"config","aliases":["settings"],"builtin":true,"terminal":true}]}"""
        )
        assertEquals(
            listOf(
                SlashCommand("review", "Review", "[pr]", listOf("r"), false, false),
                SlashCommand("config", "", "", listOf("settings"), true, true),
            ),
            Wire.commands(o),
        )
        assertEquals(emptyList(), Wire.commands(JSONObject()))
        assertEquals(emptyList(), Wire.commands(j("""{"commands":{}}""")))
    }

    // ── attachment ──

    @Test fun attachment() {
        assertNull(Wire.attachment(JSONObject()))
        assertNull(Wire.attachment(j("""{"name":"x"}""")))
        assertEquals(Attachment("/a/b.png", "b.png", null, 0), Wire.attachment(j("""{"path":"/a/b.png"}""")))
        assertEquals(Attachment("b.png", "b.png", null, 0), Wire.attachment(j("""{"path":"b.png"}""")))
        assertEquals(Attachment("/a/b", "Shot", "image/png", 99), Wire.attachment(j("""{"path":"/a/b","name":"Shot","mime":"image/png","size":99}""")))
    }

    // ── snapshot ──

    @Test fun snapshotEmpty() {
        val s = Wire.snapshot(JSONObject())
        assertEquals(Snapshot(Wire.mac(JSONObject()), null, emptyList(), emptyList(), emptyList(), emptyList()), s)
        assertEquals("Mac", s.mac.name)
    }

    @Test fun snapshotDropsBadEntries() {
        val s = Wire.snapshot(
            j(
                """{"sessions":[{"id":"s1"},{"title":"no id"},{"id":2},{"id":"s2"}],"approvals":[{"id":"a1","createdAt":1},{}],
                   "projects":[{"path":"/p"},{"name":"x"}],"providers":[{"id":"anthropic"},{"name":"n"}],"account":"signed in",
                   "replaced":{"old":"new","blank":" ","none":null,"empty":""}}"""
            )
        )
        assertEquals(listOf("s1", "s2"), s.sessions.map { it.id })
        assertEquals(listOf("a1"), s.approvals.map { it.id })
        assertEquals(listOf("/p"), s.projects.map { it.path })
        assertEquals(listOf("anthropic"), s.providers.map { it.id })
        assertNull(s.account)
        assertEquals(mapOf("old" to "new"), s.replaced)
    }

    @Test fun snapshotEveryPart() {
        val o = j(
            """{"mac":{"id":"m","name":"server"},"usage":{"source":"official"},"account":{"plan":"max"},
               "lan":{"ip":"10.0.0.2"},"codex":{"installed":true},"claude":{"signedIn":true}}"""
        )
        val s = Wire.snapshot(o)
        assertEquals(Wire.mac(j("""{"id":"m","name":"server"}""")), s.mac)
        assertEquals(WUsage(null, null, "official", null), s.usage)
        assertEquals(Account(plan = "max"), s.account)
        assertEquals(LanInfo.parse(j("""{"ip":"10.0.0.2"}""")), s.lan)
        assertEquals(CodexWire.state(j("""{"installed":true}""")), s.codex)
        assertEquals(ClaudeState.parse(j("""{"signedIn":true}""")), s.claude)
    }

    @Test fun snapshotOddParts() {
        val s = Wire.snapshot(j("""{"mac":"x","usage":[],"sessions":{},"lan":5,"codex":null,"claude":"x","replaced":[]}"""))
        assertEquals(Wire.mac(JSONObject()), s.mac)
        assertNull(s.usage)
        assertEquals(emptyList(), s.sessions)
        assertNull(s.lan)
        assertNull(s.codex)
        assertNull(s.claude)
        assertEquals(emptyMap(), s.replaced)
    }
}

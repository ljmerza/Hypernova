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
        assertEquals(Project("/a/b", "B", 5, 2), Wire.project(j("""{"location":"/a/b","handle":"B","recentTime":5,"chatCount":2}""")))
        assertEquals(Project("/a/b/", "b", null, 0), Wire.project(j("""{"location":"/a/b/"}""")))
        assertEquals(Project("/", "", null, 0), Wire.project(j("""{"location":"/"}""")))
        assertEquals(Project("plain", "plain", null, 0), Wire.project(j("""{"location":"plain"}""")))
        assertEquals("", Wire.project(j("""{"location":"/a","handle":""}""")).name)
        assertFailsWith<JSONException> { Wire.project(JSONObject()) }
        assertFailsWith<JSONException> { Wire.project(j("""{"location":7}""")) }
    }

    // ── provider ──

    @Test fun providerDefaults() {
        assertEquals(Provider("p", "p", "self_hosted", null, false, ProviderModels(), false, null, null), Wire.provider(j("""{"ref":"p"}""")))
        assertFailsWith<JSONException> { Wire.provider(JSONObject()) }
        assertFailsWith<JSONException> { Wire.provider(j("""{"ref":true}""")) }
    }

    @Test fun providerEveryField() {
        val o = j(
            """{"ref":"p","handle":"Proxy","category":"openai","endpoint":"https://x.test","secretStored":true,
               "llms":{"main":"d","opus":"o","sonnet":"s","haiku":"h"},"shipped":true,"standing":{"condition":"unreachable_now"},"credit":{"usd":3}}"""
        )
        assertEquals(
            Provider(
                "p", "Proxy", "openai", "https://x.test", true, ProviderModels("d", "o", "s", "h"), true,
                ProviderWire.status(j("""{"condition":"unreachable_now"}""")), ProviderWire.balance(j("""{"usd":3}""")),
            ),
            Wire.provider(o),
        )
        assertEquals(ProviderModels(opus = "o"), Wire.provider(j("""{"ref":"p","llms":{"opus":"o"}}""")).models)
    }

    @Test fun providerStatusWords() {
        // Provider.state rows: no_credit→credit_out, bad_key→key_refused, limited→capped, down→unreachable_now.
        assertEquals("credit_out", ProviderStatus.NO_CREDIT)
        assertEquals("key_refused", ProviderStatus.BAD_KEY)
        assertEquals("capped", ProviderStatus.LIMITED)
        assertEquals("unreachable_now", ProviderStatus.DOWN)
        // The old word no longer matches the constant.
        assertEquals(false, "limited" == ProviderStatus.LIMITED)
        // A provider's standing in the new word reaches the host reader unchanged.
        assertEquals(
            ProviderWire.status(j("""{"condition":"capped"}""")),
            Wire.provider(j("""{"ref":"p","standing":{"condition":"capped"}}""")).status,
        )
    }

    // ── commands ──

    @Test fun commands() {
        val o = j(
            """{"shortcuts":[{"handle":"review","about":"Review","argHint":"[pr]","otherNames":["r",null],"stock":false},
               {"handle":" "},"compact",{"about":"no name"},{"handle":"config","otherNames":["settings"],"stock":true,"inTty":true}]}"""
        )
        assertEquals(
            listOf(
                SlashCommand("review", "Review", "[pr]", listOf("r"), false, false),
                SlashCommand("config", "", "", listOf("settings"), true, true),
            ),
            Wire.commands(o),
        )
        assertEquals(emptyList(), Wire.commands(JSONObject()))
        assertEquals(emptyList(), Wire.commands(j("""{"shortcuts":{}}""")))
    }

    @Test fun commandsConnector() {
        val skill = """"handle":"issue_tracker:triage","about":"Triage","argHint":"[id]","otherNames":["t"],"stock":false,"inTty":true"""
        val others = """{"handle":"review","about":"Review"},{"handle":"config","stock":true}"""
        val restOfList = listOf(
            SlashCommand("review", "Review", "", emptyList(), false, false),
            SlashCommand("config", "", "", emptyList(), true, false),
        )
        fun expected(connector: String?) =
            SlashCommand("issue_tracker:triage", "Triage", "[id]", listOf("t"), false, true, connector)

        assertEquals(
            listOf(expected("issue tracker")) + restOfList,
            Wire.commands(j("""{"shortcuts":[{$skill,"connector":"issue tracker"},$others]}""")),
        )
        assertEquals(
            listOf("issue tracker", null, null),
            Wire.commands(j("""{"shortcuts":[{$skill,"connector":"issue tracker"},$others]}""")).map { it.connector },
        )
        for (variant in listOf(
            "",
            ",\"connector\":null",
            ",\"connector\":\"\"",
            ",\"connector\":\"   \"",
            ",\"connector\":42",
            ",\"connector\":{\"name\":\"issue tracker\"}",
        )) {
            assertEquals(
                listOf(expected(null)) + restOfList,
                Wire.commands(j("""{"shortcuts":[{$skill$variant},$others]}""")),
                "variant: $variant",
            )
        }
    }

    // ── attachment ──

    @Test fun attachment() {
        assertNull(Wire.attachment(JSONObject()))
        assertNull(Wire.attachment(j("""{"handle":"x"}""")))
        assertEquals(Attachment("/a/b.png", "b.png", null, 0), Wire.attachment(j("""{"location":"/a/b.png"}""")))
        assertEquals(Attachment("b.png", "b.png", null, 0), Wire.attachment(j("""{"location":"b.png"}""")))
        assertEquals(Attachment("/a/b", "Shot", "image/png", 99), Wire.attachment(j("""{"location":"/a/b","handle":"Shot","mediaType":"image/png","byteCount":99}""")))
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
                """{"chats":[{"ref":"s1"},{"heading":"no id"},{"ref":2},{"ref":"s2"}],"permits":[{"ref":"a1","madeTime":1},{}],
                   "workspaces":[{"location":"/p"},{"handle":"x"}],"backends":[{"ref":"anthropic"},{"handle":"n"}],"identity":"signed in",
                   "supersededBy":{"old":"new","blank":" ","none":null,"empty":""}}"""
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
            """{"computer":{"ref":"m","handle":"server"},"allowance":{"comesFrom":"from_anthropic"},"identity":{"tier":"max"},
               "localNet":{"ip":"10.0.0.2"},"codex":{"installed":true},"claude":{"signedIn":true}}"""
        )
        val s = Wire.snapshot(o)
        assertEquals(Wire.mac(j("""{"ref":"m","handle":"server"}""")), s.mac)
        assertEquals(WUsage(null, null, "from_anthropic", null), s.usage)
        assertEquals(Account(state = "fine", plan = "max"), s.account)
        assertEquals(LanInfo.parse(j("""{"ip":"10.0.0.2"}""")), s.lan)
        assertEquals(CodexWire.state(j("""{"installed":true}""")), s.codex)
        assertEquals(ClaudeState.parse(j("""{"signedIn":true}""")), s.claude)
    }

    @Test fun snapshotOddParts() {
        val s = Wire.snapshot(j("""{"computer":"x","allowance":[],"chats":{},"localNet":5,"codex":null,"claude":"x","supersededBy":[]}"""))
        assertEquals(Wire.mac(JSONObject()), s.mac)
        assertNull(s.usage)
        assertEquals(emptyList(), s.sessions)
        assertNull(s.lan)
        assertNull(s.codex)
        assertNull(s.claude)
        assertEquals(emptyMap(), s.replaced)
    }

    // ── Change 5: only the new wire names are read ──

    @Test fun snapshotOldNamesNoLongerRead() {
        val old = j(
            """{"mac":{"id":"m","name":"server"},"usage":{"source":"official"},"sessions":[{"ref":"s1"}],"approvals":[{"ref":"a1","madeTime":1}],
               "projects":[{"location":"/p"}],"providers":[{"ref":"anthropic"}],"account":{"tier":"max"},
               "lan":{"ip":"10.0.0.2"},"replaced":{"old":"new"}}"""
        )
        assertEquals(Wire.snapshot(JSONObject()), Wire.snapshot(old))
        // Old names inside the new parts aren't read either: those entries lack their (new) ids and are dropped.
        val inner = Wire.snapshot(
            j("""{"computer":{"id":"m"},"chats":[{"id":"s1"}],"permits":[{"id":"a1"}],"workspaces":[{"path":"/p"}],"backends":[{"id":"x"}],"identity":{"plan":"max"}}""")
        )
        assertEquals(Wire.mac(JSONObject()), inner.mac)
        assertEquals(emptyList(), inner.sessions)
        assertEquals(emptyList(), inner.approvals)
        assertEquals(emptyList(), inner.projects)
        assertEquals(emptyList(), inner.providers)
        assertEquals(Account(state = "fine"), inner.account)
    }
}

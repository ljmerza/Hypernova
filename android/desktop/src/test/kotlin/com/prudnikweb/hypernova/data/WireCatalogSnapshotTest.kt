package com.prudnikweb.hypernova.data

import org.json.JSONException
import org.json.JSONObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class WireCatalogSnapshotTest {
    private fun j(s: String) = JSONObject(s)

    // ── workspace ──

    @Test fun project() {
        assertEquals(Workspace("/a/b", "B", 5, 2), Decode.workspace(j("""{"location":"/a/b","handle":"B","recentTime":5,"chatCount":2}""")))
        assertEquals(Workspace("/a/b/", "b", null, 0), Decode.workspace(j("""{"location":"/a/b/"}""")))
        assertEquals(Workspace("/", "", null, 0), Decode.workspace(j("""{"location":"/"}""")))
        assertEquals(Workspace("plain", "plain", null, 0), Decode.workspace(j("""{"location":"plain"}""")))
        assertEquals("", Decode.workspace(j("""{"location":"/a","handle":""}""")).name)
        assertFailsWith<JSONException> { Decode.workspace(JSONObject()) }
        assertFailsWith<JSONException> { Decode.workspace(j("""{"location":7}""")) }
    }

    // ── backend ──

    @Test fun providerDefaults() {
        assertEquals(BackendInfo("p", "p", "self_hosted", null, false, BackendLlms(), false, null, null), Decode.backend(j("""{"ref":"p"}""")))
        assertFailsWith<JSONException> { Decode.backend(JSONObject()) }
        assertFailsWith<JSONException> { Decode.backend(j("""{"ref":true}""")) }
    }

    @Test fun providerEveryField() {
        val o = j(
            """{"ref":"p","handle":"Proxy","category":"openai","endpoint":"https://x.test","secretStored":true,
               "llms":{"main":"d","opus":"o","sonnet":"s","haiku":"h"},"shipped":true,"standing":{"condition":"unreachable_now"},"credit":{"usd":3}}"""
        )
        assertEquals(
            BackendInfo(
                "p", "Proxy", "openai", "https://x.test", true, BackendLlms("d", "o", "s", "h"), true,
                BackendDecode.health(j("""{"condition":"unreachable_now"}""")), BackendDecode.credit(j("""{"usd":3}""")),
            ),
            Decode.backend(o),
        )
        assertEquals(BackendLlms(opus = "o"), Decode.backend(j("""{"ref":"p","llms":{"opus":"o"}}""")).llms)
    }

    @Test fun providerStatusWords() {
        // Provider.state rows: no_credit→credit_out, bad_key→key_refused, limited→capped, down→unreachable_now.
        assertEquals("credit_out", BackendStatus.CREDIT_OUT)
        assertEquals("key_refused", BackendStatus.KEY_REFUSED)
        assertEquals("capped", BackendStatus.CAPPED)
        assertEquals("unreachable_now", BackendStatus.UNREACHABLE_NOW)
        // The old word no longer matches the constant.
        assertEquals(false, "limited" == BackendStatus.CAPPED)
        // A provider's standing in the new word reaches the host reader unchanged.
        assertEquals(
            BackendDecode.health(j("""{"condition":"capped"}""")),
            Decode.backend(j("""{"ref":"p","standing":{"condition":"capped"}}""")).standing,
        )
    }

    // ── shortcuts ──

    @Test fun commands() {
        val o = j(
            """{"shortcuts":[{"handle":"review","about":"Review","argHint":"[pr]","otherNames":["r",null],"stock":false},
               {"handle":" "},"compact",{"about":"no name"},{"handle":"config","otherNames":["settings"],"stock":true,"inTty":true}]}"""
        )
        assertEquals(
            listOf(
                Shortcut("review", "Review", "[pr]", listOf("r"), false, false),
                Shortcut("config", "", "", listOf("settings"), true, true),
            ),
            Decode.shortcuts(o),
        )
        assertEquals(emptyList(), Decode.shortcuts(JSONObject()))
        assertEquals(emptyList(), Decode.shortcuts(j("""{"shortcuts":{}}""")))
    }

    @Test fun commandsConnector() {
        val skill = """"handle":"issue_tracker:triage","about":"Triage","argHint":"[id]","otherNames":["t"],"stock":false,"inTty":true"""
        val others = """{"handle":"review","about":"Review"},{"handle":"config","stock":true}"""
        val restOfList = listOf(
            Shortcut("review", "Review", "", emptyList(), false, false),
            Shortcut("config", "", "", emptyList(), true, false),
        )
        fun expected(connector: String?) =
            Shortcut("issue_tracker:triage", "Triage", "[id]", listOf("t"), false, true, connector)

        assertEquals(
            listOf(expected("issue tracker")) + restOfList,
            Decode.shortcuts(j("""{"shortcuts":[{$skill,"connector":"issue tracker"},$others]}""")),
        )
        assertEquals(
            listOf("issue tracker", null, null),
            Decode.shortcuts(j("""{"shortcuts":[{$skill,"connector":"issue tracker"},$others]}""")).map { it.connector },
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
                Decode.shortcuts(j("""{"shortcuts":[{$skill$variant},$others]}""")),
                "variant: $variant",
            )
        }
    }

    @Test fun commandsConnectorPrompt() {
        val prompt = """"handle":"mcp__team_notes__outline","about":"Outline","argHint":"[topic]","otherNames":["o"],"stock":false,"inTty":true,"connector":"team notes""""
        val others = """{"handle":"review","about":"Review"},{"handle":"config","stock":true},{"handle":"issue_tracker:triage","connector":"issue tracker"}"""
        val restOfList = listOf(
            Shortcut("review", "Review", "", emptyList(), false, false),
            Shortcut("config", "", "", emptyList(), true, false),
            Shortcut("issue_tracker:triage", "", "", emptyList(), false, false, "issue tracker"),
        )
        fun expected(connectorPrompt: String?) =
            Shortcut("mcp__team_notes__outline", "Outline", "[topic]", listOf("o"), false, true, "team notes", connectorPrompt)

        val full = Decode.shortcuts(j("""{"shortcuts":[{$prompt,"connectorPrompt":"outline"},$others]}"""))
        assertEquals(listOf(expected("outline")) + restOfList, full)
        assertEquals(listOf("outline", null, null, null), full.map { it.connectorPrompt })
        assertEquals(listOf("team notes", null, null, "issue tracker"), full.map { it.connector })

        for (variant in listOf(
            "",
            ",\"connectorPrompt\":null",
            ",\"connectorPrompt\":\"\"",
            ",\"connectorPrompt\":\"   \"",
            ",\"connectorPrompt\":42",
            ",\"connectorPrompt\":{\"name\":\"outline\"}",
        )) {
            assertEquals(
                listOf(expected(null)) + restOfList,
                Decode.shortcuts(j("""{"shortcuts":[{$prompt$variant},$others]}""")),
                "variant: $variant",
            )
        }

        // Read on its own: a connectorPrompt without a connector is still kept.
        assertEquals(
            listOf(Shortcut("mcp__team_notes__outline", "", "", emptyList(), false, false, null, "outline")),
            Decode.shortcuts(j("""{"shortcuts":[{"handle":"mcp__team_notes__outline","connectorPrompt":"outline"}]}""")),
        )
    }

    // ── enclosure ──

    @Test fun attachment() {
        assertNull(Decode.enclosure(JSONObject()))
        assertNull(Decode.enclosure(j("""{"handle":"x"}""")))
        assertEquals(Enclosure("/a/b.png", "b.png", null, 0), Decode.enclosure(j("""{"location":"/a/b.png"}""")))
        assertEquals(Enclosure("b.png", "b.png", null, 0), Decode.enclosure(j("""{"location":"b.png"}""")))
        assertEquals(Enclosure("/a/b", "Shot", "image/png", 99), Decode.enclosure(j("""{"location":"/a/b","handle":"Shot","mediaType":"image/png","byteCount":99}""")))
    }

    // ── overview ──

    @Test fun snapshotEmpty() {
        val s = Decode.overview(JSONObject())
        assertEquals(Overview(Decode.computer(JSONObject()), null, emptyList(), emptyList(), emptyList(), emptyList()), s)
        assertEquals("Mac", s.computer.name)
    }

    @Test fun snapshotDropsBadEntries() {
        val s = Decode.overview(
            j(
                """{"chats":[{"ref":"s1"},{"heading":"no id"},{"ref":2},{"ref":"s2"}],"permits":[{"ref":"a1","madeTime":1},{}],
                   "workspaces":[{"location":"/p"},{"handle":"x"}],"backends":[{"ref":"anthropic"},{"handle":"n"}],"identity":"signed in",
                   "supersededBy":{"old":"new","blank":" ","none":null,"empty":""}}"""
            )
        )
        assertEquals(listOf("s1", "s2"), s.chats.map { it.ref })
        assertEquals(listOf("a1"), s.permits.map { it.ref })
        assertEquals(listOf("/p"), s.workspaces.map { it.location })
        assertEquals(listOf("anthropic"), s.backends.map { it.ref })
        assertNull(s.identity)
        assertEquals(mapOf("old" to "new"), s.replaced)
    }

    @Test fun snapshotEveryPart() {
        val o = j(
            """{"computer":{"ref":"m","handle":"server"},"allowance":{"comesFrom":"from_anthropic"},"identity":{"tier":"max"},
               "localNet":{"ip":"10.0.0.2"},"codex":{"installed":true},"claude":{"signedIn":true}}"""
        )
        val s = Decode.overview(o)
        assertEquals(Decode.computer(j("""{"ref":"m","handle":"server"}""")), s.computer)
        assertEquals(AllowanceRecord(null, null, "from_anthropic", null), s.allowance)
        assertEquals(Identity(condition = "fine", tier = "max"), s.identity)
        assertEquals(LocalNetFacts.read(j("""{"ip":"10.0.0.2"}""")), s.localNet)
        assertEquals(CodexDecode.facts(j("""{"installed":true}""")), s.codex)
        assertEquals(ClaudeFacts.read(j("""{"signedIn":true}""")), s.claude)
    }

    @Test fun snapshotOddParts() {
        val s = Decode.overview(j("""{"computer":"x","allowance":[],"chats":{},"localNet":5,"codex":null,"claude":"x","supersededBy":[]}"""))
        assertEquals(Decode.computer(JSONObject()), s.computer)
        assertNull(s.allowance)
        assertEquals(emptyList(), s.chats)
        assertNull(s.localNet)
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
        assertEquals(Decode.overview(JSONObject()), Decode.overview(old))
        // Old names inside the new parts aren't read either: those entries lack their (new) ids and are dropped.
        val inner = Decode.overview(
            j("""{"computer":{"id":"m"},"chats":[{"id":"s1"}],"permits":[{"id":"a1"}],"workspaces":[{"path":"/p"}],"backends":[{"id":"x"}],"identity":{"plan":"max"}}""")
        )
        assertEquals(Decode.computer(JSONObject()), inner.computer)
        assertEquals(emptyList(), inner.chats)
        assertEquals(emptyList(), inner.permits)
        assertEquals(emptyList(), inner.workspaces)
        assertEquals(emptyList(), inner.backends)
        assertEquals(Identity(condition = "fine"), inner.identity)
    }
}

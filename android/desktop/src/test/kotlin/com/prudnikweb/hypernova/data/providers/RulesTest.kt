package com.prudnikweb.hypernova.data.providers

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RulesTest {

    @Test
    fun addressLooksRightCases() {
        assertTrue(addressLooksRight("https://a"))
        assertTrue(addressLooksRight("  HTTPS://example.com  "))
        assertTrue(addressLooksRight("http://ab"))
        assertTrue(addressLooksRight("Http://localhost:4000"))
        assertFalse(addressLooksRight("https://"))
        assertFalse(addressLooksRight("http://a"), "exactly 8 characters is not longer than 8")
        assertFalse(addressLooksRight("ftp://example.com"))
        assertFalse(addressLooksRight("example.com"))
        assertFalse(addressLooksRight(""))
        assertFalse(addressLooksRight("   "))
    }

    @Test
    fun sendsKeyInTheClearCases() {
        assertFalse(sendsKeyInTheClear("https://example.com"))
        assertFalse(sendsKeyInTheClear("ftp://example.com"))
        assertFalse(sendsKeyInTheClear("example.com"))
        assertTrue(sendsKeyInTheClear("http://example.com"))
        assertTrue(sendsKeyInTheClear("  HTTP://Example.COM/v1  "))
        assertFalse(sendsKeyInTheClear("http://localhost:8080"))
        assertFalse(sendsKeyInTheClear("http://192.168.1.5:4000"))
        assertFalse(sendsKeyInTheClear("http://box.tail1234.ts.net"))
        assertFalse(sendsKeyInTheClear("http://[::1]:8080/"))
        assertFalse(sendsKeyInTheClear("http://[fd12:3456::1]/"))
        assertTrue(sendsKeyInTheClear("http://[2001:db8::1]/"))
        assertTrue(sendsKeyInTheClear("http://8.8.8.8"))
        // A bad URI, or one with no host.
        assertFalse(sendsKeyInTheClear("http://exa mple.com"))
        assertFalse(sendsKeyInTheClear("http://"))
        assertFalse(sendsKeyInTheClear("http:///path"))
        assertFalse(sendsKeyInTheClear("http://under_score.example/"))
    }

    @Test
    fun ownNetworkNames() {
        assertTrue(isOnOwnNetwork("localhost"))
        assertTrue(isOnOwnNetwork("LOCALHOST."))
        assertTrue(isOnOwnNetwork("app.localhost"))
        assertTrue(isOnOwnNetwork("printer.local"))
        assertTrue(isOnOwnNetwork("box.tailnet.ts.net"))
        assertTrue(isOnOwnNetwork("box.tailnet.ts.net."))
        assertFalse(isOnOwnNetwork("local"))
        assertFalse(isOnOwnNetwork("example.com"))
        assertFalse(isOnOwnNetwork("notlocalhost"))
        assertFalse(isOnOwnNetwork("ts.net.example.com"))
    }

    @Test
    fun ownNetworkIpv6() {
        assertTrue(isOnOwnNetwork("::1"))
        assertTrue(isOnOwnNetwork("fe80::1"))
        assertTrue(isOnOwnNetwork("FE80::abcd"))
        assertTrue(isOnOwnNetwork("fc00::1"))
        assertTrue(isOnOwnNetwork("fd12:3456::1"))
        assertFalse(isOnOwnNetwork("2001:db8::1"))
        assertFalse(isOnOwnNetwork("fdexample.com"), "fd without a colon is a name")
        assertFalse(isOnOwnNetwork("fcc.example"))
        assertFalse(isOnOwnNetwork("fe81::1"))
    }

    @Test
    fun ownNetworkIpv4() {
        assertTrue(isOnOwnNetwork("127.0.0.1"))
        assertTrue(isOnOwnNetwork("127.255.255.255"))
        assertTrue(isOnOwnNetwork("10.1.2.3"))
        assertTrue(isOnOwnNetwork("172.16.0.1"))
        assertTrue(isOnOwnNetwork("172.31.255.255"))
        assertFalse(isOnOwnNetwork("172.15.0.1"))
        assertFalse(isOnOwnNetwork("172.32.0.1"))
        assertTrue(isOnOwnNetwork("192.168.0.1"))
        assertFalse(isOnOwnNetwork("192.169.0.1"))
        assertTrue(isOnOwnNetwork("169.254.10.10"))
        assertFalse(isOnOwnNetwork("169.253.10.10"))
        assertTrue(isOnOwnNetwork("100.64.0.1"))
        assertTrue(isOnOwnNetwork("100.127.255.255"))
        assertFalse(isOnOwnNetwork("100.63.0.1"))
        assertFalse(isOnOwnNetwork("100.128.0.1"))
        assertFalse(isOnOwnNetwork("8.8.8.8"))
        assertFalse(isOnOwnNetwork("10.0.0"))
        assertFalse(isOnOwnNetwork("10.0.0.0.1"))
        assertFalse(isOnOwnNetwork("10.0.0.256"))
        assertFalse(isOnOwnNetwork("10.0.-1.1"))
        assertFalse(isOnOwnNetwork("10.a.0.1"))
        assertFalse(isOnOwnNetwork("192.168..1"))
    }

    @Test
    fun editorParts() {
        assertEquals(EditorPart.Name, editorPartFor("handle_wrong"))
        assertEquals(EditorPart.Address, editorPartFor("address_wrong"))
        assertEquals(EditorPart.Address, editorPartFor("address_not_safe"))
        assertEquals(EditorPart.Address, editorPartFor("endpoint_missing"))
        assertEquals(EditorPart.Key, editorPartFor("key_shape_wrong"))
        assertEquals(EditorPart.Elsewhere, editorPartFor("something_else"))
        assertEquals(EditorPart.Elsewhere, editorPartFor(""))
        assertEquals(EditorPart.Elsewhere, editorPartFor(null))
    }

    @Test
    fun oldRefusalCodesAreNowUnknown() {
        assertEquals(EditorPart.Elsewhere, editorPartFor("bad_name"))
        assertEquals(EditorPart.Elsewhere, editorPartFor("bad_url"))
        assertEquals(EditorPart.Elsewhere, editorPartFor("insecure_url"))
    }

    @Test
    fun wireLastRefusalCodes() {
        assertEquals(EditorPart.Address, editorPartFor("endpoint_missing"))
        assertEquals(EditorPart.Key, editorPartFor("key_shape_wrong"))
        assertEquals(EditorPart.Elsewhere, editorPartFor("missing_url"))
        assertEquals(EditorPart.Elsewhere, editorPartFor("bad_key_format"))
    }

    private fun backend(id: String = "b", kind: BackendKind = BackendKind.OpenRouter) =
        Backend(id, "B", kind, "https://x.example", true, ModelPicks(), false)

    @Test
    fun keepsEditorOpenCases() {
        val b = backend()
        assertTrue(keepsEditorOpen(SavedBackend(b, null, keyRemoved = true)))
        assertTrue(keepsEditorOpen(SavedBackend(b, KeyCheck(KeyCheckState.KeyRejected, ""), keyRemoved = false)))
        assertFalse(keepsEditorOpen(SavedBackend(b, null, keyRemoved = false)))
        KeyCheckState.entries.filter { it != KeyCheckState.KeyRejected }.forEach {
            assertFalse(keepsEditorOpen(SavedBackend(b, KeyCheck(it, ""), keyRemoved = false)), it.name)
        }
    }

    @Test
    fun olderThan() {
        assertTrue(isOlderThan("0.1.0", "0.2.0"))
        assertTrue(isOlderThan("codex-cli 0.169.9", "0.170.0"))
        assertFalse(isOlderThan("codex-cli 0.170.0", "0.170.0"), "equal")
        assertFalse(isOlderThan("0.171", "0.170.5"))
        assertTrue(isOlderThan("1.2", "1.2.1"), "missing parts count as 0")
        assertFalse(isOlderThan("1.2.0", "1.2"), "missing parts count as 0, equal")
        assertFalse(isOlderThan("1.10", "1.9"), "numbers, not text")
        assertFalse(isOlderThan("unknown", "1.0"))
        assertFalse(isOlderThan("1.0", "none"))
        assertFalse(isOlderThan("", ""))
        // A part too big to read counts as 0.
        assertTrue(isOlderThan("1.99999999999999999999", "1.1"))
        assertFalse(isOlderThan("1.1", "1.99999999999999999999"))
        assertTrue(isOlderThan("v2 build 7", "3"), "first run only")
    }

    private fun codex(usable: Boolean = false, version: String? = "0.1.0", oldest: String? = "0.2.0") =
        CodexFacts(usable, inUse = true, reached = true, version = version, oldestAllowed = oldest, problem = null, signIn = null)

    @Test
    fun codexOutdated() {
        assertFalse(codexIsOutdated(codex(version = null)))
        assertFalse(codexIsOutdated(codex(usable = true)))
        assertTrue(codexIsOutdated(codex(oldest = null)))
        assertTrue(codexIsOutdated(codex(version = "0.1.0", oldest = "0.2.0")))
        assertFalse(codexIsOutdated(codex(version = "0.3.0", oldest = "0.2.0")))
        assertFalse(codexIsOutdated(codex(version = "0.2.0", oldest = "0.2.0")))
    }

    @Test
    fun choicesFromOwnOffer() {
        val offers = listOf(
            ModelOffer("other", listOf(OfferedModel("x/other", null, "Other"))),
            ModelOffer("mine", listOf(OfferedModel("a/one", null, "One"), OfferedModel("a/two", null, "a/two"))),
        )
        val got = choicesFor(offers, listOf(backend("mine", BackendKind.Compatible)), "mine", BackendKind.Compatible, null)
        assertEquals(listOf(ModelChoice("a/one", "One"), ModelChoice("a/two", null)), got)
    }

    @Test
    fun choicesBorrowAnotherOpenRoutersList() {
        val offers = listOf(
            ModelOffer("compat", listOf(OfferedModel("c/1", null, "C"))),
            ModelOffer("or1", listOf(OfferedModel("o/1", null, "O"))),
        )
        val backends = listOf(backend("compat", BackendKind.Compatible), backend("or1", BackendKind.OpenRouter))
        assertEquals(listOf(ModelChoice("o/1", "O")), choicesFor(offers, backends, null, BackendKind.OpenRouter, null))
        assertEquals(listOf(ModelChoice("o/1", "O")), choicesFor(offers, backends, "new", BackendKind.OpenRouter, null))
        // A compatible provider doesn't borrow.
        assertEquals(emptyList(), choicesFor(offers, backends, null, BackendKind.Compatible, null))
        assertEquals(emptyList(), choicesFor(offers, backends, "c2", BackendKind.Compatible, null))
    }

    @Test
    fun choicesAliasesAndSkips() {
        val offers = listOf(
            ModelOffer(
                "b",
                listOf(
                    OfferedModel(null, "my-alias", "Aliased"),
                    OfferedModel(null, "opus", "Opus"),
                    OfferedModel("sonnet", null, "Sonnet"),
                    OfferedModel(null, "haiku", "Haiku"),
                    OfferedModel("fable", null, "Fable"),
                    OfferedModel(" ", null, "Blank"),
                    OfferedModel(null, null, "Nothing"),
                    OfferedModel("", "", "Empty"),
                    OfferedModel("same", null, "same"),
                    OfferedModel("dup", null, "First"),
                    OfferedModel("dup", null, "Second"),
                ),
            ),
        )
        val check = KeyCheck(KeyCheckState.Works, "", models = listOf("checked/1", "dup", "same", "checked/1"))
        val got = choicesFor(offers, emptyList(), "b", BackendKind.Compatible, check)
        assertEquals(
            listOf(
                ModelChoice("my-alias", "Aliased"),
                ModelChoice("same", null),
                ModelChoice("dup", "First"),
                ModelChoice("checked/1", null),
            ),
            got,
        )
    }

    @Test
    fun choicesNullOffers() {
        assertEquals(emptyList(), choicesFor(null, emptyList(), "b", BackendKind.OpenRouter, null))
        val check = KeyCheck(KeyCheckState.Works, "", models = listOf("m/1"))
        assertEquals(listOf(ModelChoice("m/1", null)), choicesFor(null, emptyList(), null, BackendKind.Compatible, check))
    }

    @Test
    fun draftToStringHidesTheKey() {
        val secret = "sk-or-v1-supersecret123"
        val d = BackendDraft("Mine", BackendKind.OpenRouter, "https://openrouter.ai/api", secret, ModelPicks(main = "a/b"))
        val s = d.toString()
        assertFalse(s.contains(secret))
        assertFalse(s.contains("supersecret"))
        assertTrue(s.contains("present"))
        val none = BackendDraft("Mine", BackendKind.OpenRouter, "https://x", null, ModelPicks())
        assertTrue(none.toString().contains("absent"))
        assertEquals(d, BackendDraft("Mine", BackendKind.OpenRouter, "https://openrouter.ai/api", secret, ModelPicks(main = "a/b")))
    }
}

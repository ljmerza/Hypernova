package com.prudnikweb.hypernova.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CallsProvidersTest {

    private val modelsAnswer = """{"backends":[{"backendRef":"anthropic","comesFrom":"live","llms":[{"setTo":null,"handle":"Default"}]}]}"""
    private val modelsWithError = """{"backends":[{"backendRef":"p1","comesFrom":"cache","llms":[],"trouble":"key refused"}]}"""

    // ── providers ──

    @Test
    fun checkProviderAppliesAndGivesTheProvider() = callsTest { rig ->
        val p = JSONObject("""{"ref":"p1","handle":"Proxy renamed","category":"self_hosted","standing":{"condition":"key_refused","content":"Key refused"}}""")
        rig.answer(JSONObject().put("backend", p).toString())
        val got = rig.calls.checkProvider("p1").getOrThrow()
        assertEquals(Wire.provider(p), got)
        assertEquals(got, rig.state.providers.first { it.id == "p1" })
    }

    @Test
    fun checkProviderWithoutAProviderFails() = callsTest { rig ->
        rig.answer("{}")
        assertEquals("err_generic", callsFailure(rig.calls.checkProvider("p1")).message)
        rig.answer("""{"backend":{"handle":"no id"}}""")
        assertEquals("err_generic", callsFailure(rig.calls.checkProvider("p1")).message)
    }

    @Test
    fun saveProviderPutsAnExistingOneAndGivesWhatWasSaved() = callsTest { rig ->
        val p = JSONObject("""{"ref":"p1","handle":"Proxy","category":"self_hosted","secretStored":true}""")
        val check = JSONObject("""{"condition":"fine","content":"Works","verifiedTime":5}""")
        rig.answer(JSONObject().put("backend", p).put("trial", check).put("keyLost", true).toString())
        val input = ProviderInput("Proxy", "self_hosted", null, "  ", ProviderModels())
        val saved = rig.calls.saveProvider("p1", input).getOrThrow()
        callsAssertRequest(rig.take(), "PUT", "/api/backends/p1", input.toJson().toString())
        assertEquals(Wire.provider(p), saved.provider)
        assertEquals(ProviderWire.check(check), saved.check)
        assertTrue(saved.keyDropped)
        assertEquals(saved.provider, rig.state.providers.first { it.id == "p1" })
    }

    @Test
    fun saveProviderWithoutACheckOrKeyDropped() = callsTest { rig ->
        rig.answer("""{"backend":{"ref":"p4"}}""")
        val saved = rig.calls.saveProvider(null, ProviderInput("New", "self_hosted", "https://x.test", "k", ProviderModels())).getOrThrow()
        assertNull(saved.check)
        assertFalse(saved.keyDropped)
        assertTrue(rig.state.providers.any { it.id == "p4" })
    }

    @Test
    fun saveProviderWithoutAProviderFails() = callsTest { rig ->
        rig.answer("""{"trial":{"condition":"fine"}}""")
        val e = callsFailure(rig.calls.saveProvider(null, ProviderInput("New", "self_hosted", null, null, ProviderModels())))
        assertEquals("err_provider_save", e.message)
    }

    @Test
    fun theProviderRuleGivesTheFieldsCodeAndWords() = callsTest { rig ->
        rig.refuse(400, "address_not_safe", "Use the https:// address.")
        val e = callsFailure(rig.calls.saveProvider(null, ProviderInput("New", "self_hosted", "http://x.test", "k", ProviderModels())))
        assertTrue(e is ProviderRefused)
        assertEquals("address_not_safe", (e as ProviderRefused).code)
        assertEquals("Use the https:// address.", e.message)
        rig.refuse(400, "handle_wrong", "")
        val e2 = callsFailure(rig.calls.checkNewProvider("self_hosted", null, null, null)) as ProviderRefused
        assertEquals("handle_wrong", e2.code)
        assertEquals("err_provider_check", e2.message)
        assertEquals(0, rig.unpaired)
    }

    @Test
    fun theProviderRuleSaysANetworkProblemOrA401AsTheUsualFailure() = callsTest { rig ->
        rig.refuse(401, null, null)
        val e2 = callsFailure(rig.calls.saveProvider("p1", ProviderInput("P", "self_hosted", null, null, ProviderModels())))
        assertFalse(e2 is ProviderRefused)
        assertEquals(1, rig.unpaired)
        rig.goAway()
        val e = callsFailure(rig.calls.checkNewProvider("self_hosted", "https://x.test", "k", "p1"))
        assertFalse(e is ProviderRefused)
        assertTrue(e is HubException)
        assertTrue(e.message, e.message in setOf("problem_not_running", "problem_unreachable"))
    }

    @Test
    fun checkNewProviderSendsOnlyWhatIsThereAndReadsTheCheck() = callsTest { rig ->
        val check = JSONObject("""{"condition":"fine","content":"Works"}""")
        rig.answer(JSONObject().put("trial", check).toString())
        assertEquals(ProviderWire.check(check), rig.calls.checkNewProvider("deepseek", "  ", null, "p1").getOrThrow())
        callsAssertRequest(rig.take(), "POST", "/api/backends/try", """{"category":"deepseek","ref":"p1"}""")
    }

    @Test
    fun checkNewProviderWithoutACheckFails() = callsTest { rig ->
        rig.answer("{}")
        assertEquals("err_provider_check", callsFailure(rig.calls.checkNewProvider("self_hosted", null, null, null)).message)
    }

    @Test
    fun deleteProviderRemovesIt() = callsTest { rig ->
        assertTrue(rig.state.providers.any { it.id == "p1" })
        rig.answer("{}")
        rig.calls.deleteProvider("p1").getOrThrow()
        assertFalse(rig.state.providers.any { it.id == "p1" })
    }

    // ── models and its cache ──

    @Test
    fun modelsReadsTheCatalogAndKeepsIt() = callsTest { rig ->
        var now = 1_000_000L
        rig.calls.clock = { now }
        rig.answer(modelsAnswer)
        val first = rig.calls.models().getOrThrow()
        assertEquals(ModelCatalog.wire(JSONObject(modelsAnswer)), first)
        now += 9 * 60_000L
        assertEquals(first, rig.calls.models().getOrThrow())
        assertEquals(1, rig.server.requestCount)
        now += 60_001L
        rig.answer(modelsAnswer)
        rig.calls.models().getOrThrow()
        assertEquals(2, rig.server.requestCount)
    }

    @Test
    fun modelsFreshAsksAgain() = callsTest { rig ->
        rig.calls.clock = { 5L }
        rig.answer(modelsAnswer)
        rig.answer(modelsAnswer)
        rig.calls.models().getOrThrow()
        rig.calls.models(fresh = true).getOrThrow()
        assertEquals(2, rig.server.requestCount)
        assertEquals("/api/llms", rig.take().path)
        assertEquals("/api/llms", rig.take().path)
    }

    @Test
    fun modelsAsksAgainWhenTheProvidersChange() = callsTest { rig ->
        rig.calls.clock = { 5L }
        rig.answer(modelsAnswer)
        rig.calls.models().getOrThrow()
        val epoch = rig.state.modelsEpoch
        rig.state.message(HubMessage.ProvidersChanged(listOf(Provider("p1", "Proxy", "self_hosted", null, true, ProviderModels(default = "other"), false))))
        assertTrue(rig.state.modelsEpoch != epoch)
        rig.answer(modelsAnswer)
        rig.calls.models().getOrThrow()
        assertEquals(2, rig.server.requestCount)
    }

    @Test
    fun modelsWithAnErrorAreKeptOnlyAMinute() = callsTest { rig ->
        var now = 0L
        rig.calls.clock = { now }
        rig.answer(modelsWithError)
        rig.calls.models().getOrThrow()
        now += 59_000L
        rig.calls.models().getOrThrow()
        assertEquals(1, rig.server.requestCount)
        now += 1_001L
        rig.answer(modelsAnswer)
        rig.calls.models().getOrThrow()
        assertEquals(2, rig.server.requestCount)
    }

    @Test
    fun modelsOnAnOlderServerAreEmptyAndNotKept() = callsTest { rig ->
        rig.calls.clock = { 5L }
        rig.refuse(404, null, null)
        assertEquals(emptyList<Any>(), rig.calls.models().getOrThrow())
        rig.answer(modelsAnswer)
        assertEquals(ModelCatalog.wire(JSONObject(modelsAnswer)), rig.calls.models().getOrThrow())
        assertEquals(2, rig.server.requestCount)
        assertEquals(0, rig.unpaired)
    }

    @Test
    fun aFailedModelsFetchIsNotKept() = callsTest { rig ->
        rig.calls.clock = { 5L }
        rig.refuse(500, "x", null)
        assertEquals("err_models", callsFailure(rig.calls.models()).message)
        rig.answer(modelsAnswer)
        assertTrue(rig.calls.models().isSuccess)
    }

    // ── Codex's models ──

    @Test
    fun codexModelsAreKeptTenMinutesAndFreshSkipsTheCache() = callsTest { rig ->
        var now = 0L
        rig.calls.clock = { now }
        val answer = """{"llms":[{"setTo":"gpt-5","handle":"GPT-5","isUsual":true}]}"""
        rig.answer(answer)
        assertEquals(CodexWire.models(JSONObject(answer)), rig.calls.codexModels().getOrThrow())
        now += 599_000L
        rig.calls.codexModels().getOrThrow()
        assertEquals(1, rig.server.requestCount)
        rig.answer(answer)
        rig.calls.codexModels(fresh = true).getOrThrow()
        assertEquals(2, rig.server.requestCount)
        rig.take()
        assertEquals("/api/codex-engine/llms", rig.take().path)
        now += 599_000L
        rig.calls.codexModels().getOrThrow()
        assertEquals(2, rig.server.requestCount)
        now += 1_001L
        rig.answer(answer)
        rig.calls.codexModels().getOrThrow()
        assertEquals(3, rig.server.requestCount)
    }

    @Test
    fun codexModelsAskAgainWhenCodexTurnsOn() = callsTest { rig ->
        rig.calls.clock = { 0L }
        val answer = """{"llms":[]}"""
        rig.answer(answer)
        rig.calls.codexModels().getOrThrow()
        rig.state.codexChanged(CodexState(available = true, enabled = true, connected = true))
        rig.answer(answer)
        rig.calls.codexModels().getOrThrow()
        assertEquals(2, rig.server.requestCount)
    }

    // ── commands ──

    @Test
    fun commandsAreKeptFiveMinutesPerFolder() = callsTest { rig ->
        var now = 0L
        rig.calls.clock = { now }
        val answer = """{"shortcuts":[{"handle":"review","about":"Review"}]}"""
        rig.answer(answer)
        assertEquals(Wire.commands(JSONObject(answer)), rig.calls.commands(null).getOrThrow())
        assertEquals("/api/shortcuts", rig.take().path)
        rig.answer(answer)
        rig.calls.commands("/p/a b").getOrThrow()
        assertEquals("/api/shortcuts?workspace=%2Fp%2Fa+b", rig.take().path)
        now += 299_000L
        rig.calls.commands(null).getOrThrow()
        rig.calls.commands("/p/a b").getOrThrow()
        assertEquals(2, rig.server.requestCount)
        now += 1_001L
        rig.answer(answer)
        rig.calls.commands(null).getOrThrow()
        assertEquals(3, rig.server.requestCount)
    }

    @Test
    fun commandsForTheEmptyFolderShareTheNullFoldersCache() = callsTest { rig ->
        rig.calls.clock = { 0L }
        rig.answer("""{"shortcuts":[]}""")
        rig.calls.commands(null).getOrThrow()
        rig.calls.commands("").getOrThrow()
        assertEquals(1, rig.server.requestCount)
    }
}

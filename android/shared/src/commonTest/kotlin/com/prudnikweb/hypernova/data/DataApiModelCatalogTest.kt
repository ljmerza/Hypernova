package com.prudnikweb.hypernova.data

import com.prudnikweb.hypernova.data.ModelCatalog.Part
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class DataApiModelCatalogTest {

    private val example = """
        {"backends": [
          {"backendRef": "anthropic", "comesFrom": "claude", "llms": [
             {"setTo": null, "handle": "Default", "llm": "claude-opus-5-5", "about": "Claude Code’s own choice", "windowTokens": 1000000},
             {"setTo": "opus", "handle": "Opus 5.5", "llm": "claude-opus-5-5", "windowTokens": 1000000},
             {"setTo": "claude-opus-4-7", "handle": "Opus 4.7", "earlierVersions": true}],
           "setDefault": {"setTo": "sonnet", "llm": "claude-sonnet-5-5", "handle": "Sonnet 5.5"}},
          {"backendRef": "openrouter", "comesFrom": "catalogue", "trouble": "no_route", "llms": [
             {"setTo": "x/free", "handle": "Free one", "seat": "default", "cost": {"promptRate": 0, "replyRate": 0}}]}
        ]}
    """.trimIndent()

    private fun provider(id: String, builtIn: Boolean = false, kind: String = "self_hosted", models: ProviderModels = ProviderModels()) =
        Provider(id, "P $id", kind, null, true, models, builtIn)

    private val sub = provider("anthropic", builtIn = true, kind = "anthropic")

    // ── Reading ──

    @Test fun theExampleAnswer() {
        val lists = ModelCatalog.wire(JSONObject(example))
        assertEquals(2, lists.size)
        val a = lists[0]
        assertEquals("anthropic", a.providerId); assertEquals("claude", a.source); assertNull(a.error)
        assertEquals(SetDefault("sonnet", "claude-sonnet-5-5", "Sonnet 5.5"), a.setDefault)
        assertEquals(
            listOf(
                ModelOption(null, "Default", "claude-opus-5-5", "Claude Code’s own choice", 1_000_000),
                ModelOption("opus", "Opus 5.5", "claude-opus-5-5", context = 1_000_000),
                ModelOption("claude-opus-4-7", "Opus 4.7", older = true),
            ),
            a.models,
        )
        val o = lists[1]
        assertEquals(ModelList("openrouter", "catalogue", listOf(ModelOption("x/free", "Free one", slot = "default", price = ModelPrice(0.0, 0.0))), "no_route", null), o)
    }

    @Test fun wireLeavesOutAndReadsAsAbsent() {
        assertEquals(emptyList<ModelList>(), ModelCatalog.wire(JSONObject()))
        assertEquals(emptyList<ModelList>(), ModelCatalog.wire(JSONObject("""{"backends":{}}""")))
        assertEquals(emptyList<ModelList>(), ModelCatalog.wire(JSONObject("""{"backends":"x"}""")))
        val lists = ModelCatalog.wire(
            JSONObject(
                """{"backends":[1, null, {"comesFrom":"x"}, {"backendRef":"  "}, {"backendRef":"p", "llms":"no", "setDefault":"no", "trouble":""},
                   {"backendRef":"q", "llms":[{"handle":""}, {"setTo":"v"}, 3, {"handle":"Ok"}], "setDefault":{"setTo":" "}}]}""",
            ),
        )
        assertEquals(listOf("p", "q"), lists.map { it.providerId })
        assertEquals(ModelList("p", "", emptyList(), "", null), lists[0])
        assertEquals(listOf(ModelOption(null, "Ok")), lists[1].models)
        assertNull(lists[1].setDefault)
    }

    @Test fun optionRules() {
        assertNull(ModelCatalog.option(JSONObject()))
        assertNull(ModelCatalog.option(JSONObject("""{"handle":"  ","setTo":"v"}""")))
        assertEquals(
            ModelOption("v", "N", "m", "d", 5, ModelPrice(1.5, 3.0), true, ""),
            ModelCatalog.option(JSONObject("""{"handle":"N","setTo":"v","llm":"m","about":"d","windowTokens":5,"cost":{"promptRate":1.5,"replyRate":"3"},"earlierVersions":true,"seat":""}""")),
        )
        assertEquals(
            ModelOption(null, "N"),
            ModelCatalog.option(JSONObject("""{"handle":"N","setTo":" ","llm":"","about":" ","windowTokens":0,"cost":{"promptRate":-1,"replyRate":3},"earlierVersions":"no","seat":null}""")),
        )
        assertNull(ModelCatalog.option(JSONObject("""{"handle":"N","windowTokens":-5}"""))!!.context)
        assertNull(ModelCatalog.option(JSONObject("""{"handle":"N","windowTokens":"big"}"""))!!.context)
        assertNull(ModelCatalog.option(JSONObject("""{"handle":"N","cost":{"promptRate":1}}"""))!!.price)
        assertNull(ModelCatalog.option(JSONObject("""{"handle":"N","cost":{"promptRate":1,"replyRate":"x"}}"""))!!.price)
        assertNull(ModelCatalog.option(JSONObject("""{"handle":"N","cost":[1,2]}"""))!!.price)
        assertEquals(ModelPrice(0.0, 0.0), ModelCatalog.option(JSONObject("""{"handle":"N","cost":{"promptRate":0,"replyRate":0}}"""))!!.price)
        assertEquals("  ", ModelCatalog.option(JSONObject("""{"handle":"N","seat":"  "}"""))!!.slot)
    }

    @Test fun setDefaultRules() {
        assertNull(ModelCatalog.setDefault(JSONObject()))
        assertNull(ModelCatalog.setDefault(JSONObject("""{"setTo":" ","handle":"x"}""")))
        assertEquals(SetDefault("opus", null, "opus"), ModelCatalog.setDefault(JSONObject("""{"setTo":"opus","llm":" ","handle":""}""")))
        assertEquals(SetDefault("opus", "m", "Opus"), ModelCatalog.setDefault(JSONObject("""{"setTo":"opus","llm":"m","handle":"Opus"}""")))
    }

    // ── The lists ──

    @Test fun claudeIsExactlyTheFive() {
        assertEquals(
            listOf(
                ModelOption(null, "Default", "claude-opus-5-5", "Claude Code’s own choice", 1_000_000),
                ModelOption("opus", "Opus 5.5", "claude-opus-5-5", "For complex work and everyday tasks", 1_000_000),
                ModelOption("fable", "Fable 5.1", "claude-fable-5-1", "For your toughest challenges", 1_000_000),
                ModelOption("sonnet", "Sonnet 5.5", "claude-sonnet-5-5", "Most efficient for simpler tasks", 1_000_000),
                ModelOption("haiku", "Haiku 5.5", "claude-haiku-5-5", "Fastest for quick answers", 1_000_000),
            ),
            ModelCatalog.CLAUDE,
        )
    }

    @Test fun settingsOfAProvider() {
        assertEquals(listOf(ModelOption(null, "Default", slot = "default")), ModelCatalog.settings(provider("p")))
        val p = provider("p", models = ProviderModels("anthropic/claude-sonnet-4.5", "claude-opus-4-5-20251101", null, "z/haiku-x"))
        assertEquals(
            listOf(
                ModelOption(null, "Sonnet 4.5", "anthropic/claude-sonnet-4.5", slot = "default"),
                ModelOption("opus", "Opus 4.5", "claude-opus-4-5-20251101", slot = "opus"),
                ModelOption("haiku", "haiku-x", "z/haiku-x", slot = "haiku"),
            ),
            ModelCatalog.settings(p),
        )
        val q = provider("q", models = ProviderModels(sonnet = "s"))
        assertEquals(listOf(null, "sonnet"), ModelCatalog.settings(q).map { it.value })
    }

    @Test fun ofAProvider() {
        val lists = ModelCatalog.wire(JSONObject(example))
        assertEquals(lists[0].models, ModelCatalog.of(sub, lists))
        assertEquals(lists[1].models, ModelCatalog.of(provider("openrouter"), lists))
        assertSame(ModelCatalog.CLAUDE, ModelCatalog.of(sub, null))
        assertSame(ModelCatalog.CLAUDE, ModelCatalog.of(provider("gw", kind = "anthropic"), lists))
        val custom = provider("gw", models = ProviderModels("m1"))
        assertEquals(ModelCatalog.settings(custom), ModelCatalog.of(custom, null))
        assertEquals(ModelCatalog.settings(custom), ModelCatalog.of(custom, listOf(ModelList("gw", "catalogue", emptyList()))))
        assertSame(ModelCatalog.CLAUDE, ModelCatalog.of(sub, listOf(ModelList("anthropic", "claude", emptyList()))))
    }

    private val rows = listOf(
        ModelOption(null, "Default", "claude-opus-5-5", "own", 1_000_000, slot = "default"),
        ModelOption("opus", "Opus 5.5", "claude-opus-5-5", "big", 1_000_000),
        ModelOption("sonnet", "Sonnet 5.5", "claude-sonnet-5-5", "mid", 400_000),
        ModelOption("claude-sonnet-5-5", "Sonnet 5.5 (id)", "claude-sonnet-5-5", "id", 300_000),
    )

    @Test fun startingOnFoundByValue() {
        val got = ModelCatalog.startingOn(rows, SetDefault("sonnet", "something-else", "Sonnet"))
        assertEquals(ModelOption(null, "Default", "claude-sonnet-5-5", "mid", 400_000, slot = "default"), got[0])
        assertEquals(rows.drop(1), got.drop(1))
        assertSame(rows, ModelCatalog.startingOn(rows, null))
    }

    @Test fun startingOnFoundByModel() {
        val got = ModelCatalog.startingOn(rows, SetDefault("sonnet-latest", "claude-sonnet-5-5", "Sonnet"))
        assertEquals(ModelOption(null, "Default", "claude-sonnet-5-5", "mid", 400_000, slot = "default"), got[0])
    }

    @Test fun startingOnNotFound() {
        val got = ModelCatalog.startingOn(rows, SetDefault("x", "claude-x-1", "X"))
        assertEquals(ModelOption(null, "Default", "claude-x-1", null, null, slot = "default"), got[0])
        val noModel = ModelCatalog.startingOn(rows, SetDefault("x", null, "X"))
        assertEquals(ModelOption(null, "Default", "x", null, null, slot = "default"), noModel[0])
        // A found row without a model: set.model, else set.value.
        val bare = listOf(ModelOption(null, "Default"), ModelOption("y", "Y"))
        assertEquals("m", ModelCatalog.startingOn(bare, SetDefault("y", "m", "Y"))[0].model)
        assertEquals("y", ModelCatalog.startingOn(bare, SetDefault("y", null, "Y"))[0].model)
    }

    @Test fun startingOnChangesEveryDefaultRowOnly() {
        val two = listOf(ModelOption(null, "A", price = ModelPrice(1.0, 2.0)), ModelOption("v", "V", "mv", "dv", 9), ModelOption(null, "B", older = true))
        val got = ModelCatalog.startingOn(two, SetDefault("v", null, "V"))
        assertEquals(ModelOption(null, "A", "mv", "dv", 9, price = ModelPrice(1.0, 2.0)), got[0])
        assertEquals(two[1], got[1])
        assertEquals(ModelOption(null, "B", "mv", "dv", 9, older = true), got[2])
    }

    @Test fun forNewSessionUsesTheSetDefault() {
        val lists = ModelCatalog.wire(JSONObject(example))
        val got = ModelCatalog.forNewSession(sub, lists)
        // "sonnet" isn't in the list by value or model: the Default row runs the set model, without description.
        assertEquals(ModelOption(null, "Default", "claude-sonnet-5-5", null, null), got[0])
        assertEquals(ModelCatalog.CLAUDE, ModelCatalog.forNewSession(sub, null))
        assertEquals(lists[1].models, ModelCatalog.forNewSession(provider("openrouter"), lists))
    }

    @Test fun defaultNameForCodex() {
        val models = listOf(CodexModel("a", "A", null, emptyList(), null, false), CodexModel("b", "B", null, emptyList(), null, true))
        assertEquals("B", ModelCatalog.defaultName(null, models, true))
        assertNull(ModelCatalog.defaultName(null, null, true))
        assertNull(ModelCatalog.defaultName(null, models.take(1), true))
        assertNull(ModelCatalog.defaultName(null, listOf(CodexModel("b", " ", null, emptyList(), null, true)), true))
        assertNull(ModelCatalog.defaultName(ModelCatalog.wire(JSONObject(example)), null, true))
    }

    @Test fun defaultNameForClaude() {
        assertNull(ModelCatalog.defaultName(null, null, false))
        assertNull(ModelCatalog.defaultName(listOf(ModelList("openrouter", "catalogue", ModelCatalog.CLAUDE)), null, false))
        // The server's stand-in before Claude Code answered.
        assertNull(ModelCatalog.defaultName(listOf(ModelList("anthropic", "stock", ModelCatalog.CLAUDE)), null, false))
        // A stand-in with a set default does say.
        assertEquals(
            "Sonnet 5.5",
            ModelCatalog.defaultName(listOf(ModelList("anthropic", "stock", ModelCatalog.CLAUDE, setDefault = SetDefault("sonnet", null, "S"))), null, false),
        )
        assertEquals("Opus 5.5", ModelCatalog.defaultName(listOf(ModelList("anthropic", "claude", ModelCatalog.CLAUDE)), null, false))
        assertEquals("Sonnet 5.5", ModelCatalog.defaultName(ModelCatalog.wire(JSONObject(example)), null, false))
        // A Default row without a model: the set default's name, else null.
        val bare = listOf(ModelOption(null, "Default"))
        assertNull(ModelCatalog.defaultName(listOf(ModelList("anthropic", "claude", bare)), null, false))
        // No Default row at all: the set default's name.
        assertEquals("Mine", ModelCatalog.defaultName(listOf(ModelList("anthropic", "claude", listOf(ModelOption("x", "X")), setDefault = SetDefault("y", null, "Mine"))), null, false))
        assertNull(ModelCatalog.defaultName(listOf(ModelList("anthropic", "claude", emptyList())), null, false))
    }

    @Test fun findByValue() {
        assertSame(rows[0], ModelCatalog.find(rows, null))
        assertSame(rows[2], ModelCatalog.find(rows, "sonnet"))
        assertNull(ModelCatalog.find(rows, "nope"))
        assertNull(ModelCatalog.find(rows.drop(1), null))
    }

    @Test fun currentRules() {
        assertNull(ModelCatalog.current(rows, null))
        assertNull(ModelCatalog.current(rows, "  "))
        // Exactly a value.
        assertSame(rows[3], ModelCatalog.current(rows, "claude-sonnet-5-5"))
        // An alias before a Default running the same id.
        assertSame(rows[1], ModelCatalog.current(rows, "claude-opus-5-5"))
        // A dated id, and one with [1m], find the alias.
        assertSame(rows[1], ModelCatalog.current(rows, "claude-opus-5-5-20261001"))
        assertSame(rows[1], ModelCatalog.current(rows, "claude-opus-5-5[1m]"))
        assertSame(rows[2], ModelCatalog.current(rows, "sonnet"))
        // Only the Default row runs it.
        val onlyDefault = listOf(ModelOption(null, "Default", "claude-haiku-5-5"), ModelOption("opus", "Opus", "claude-opus-5-5"))
        assertSame(onlyDefault[0], ModelCatalog.current(onlyDefault, "claude-haiku-5-5-20260101"))
        assertNull(ModelCatalog.current(onlyDefault, "gpt-5"))
        // A value matched by its key.
        val byValue = listOf(ModelOption("anthropic/claude-sonnet-4.5", "S"))
        assertSame(byValue[0], ModelCatalog.current(byValue, "claude-sonnet-4-5-20250929"))
    }

    // ── Names, money and size ──

    @Test fun paidAndFree() {
        val custom = provider("p")
        assertTrue(ModelCatalog.free(ModelPrice(0.0, 0.0)))
        assertFalse(ModelCatalog.free(ModelPrice(0.0, 0.1)))
        assertFalse(ModelCatalog.free(ModelPrice(0.1, 0.0)))
        assertFalse(ModelCatalog.paid(sub, ModelOption("x", "X")))
        assertFalse(ModelCatalog.paid(sub, ModelOption("x", "X", price = ModelPrice(5.0, 5.0))))
        assertTrue(ModelCatalog.paid(custom, ModelOption("x", "X")))
        assertTrue(ModelCatalog.paid(custom, ModelOption("x", "X", price = ModelPrice(0.0, 1.0))))
        assertFalse(ModelCatalog.paid(custom, ModelOption("x", "X", price = ModelPrice(0.0, 0.0))))
    }

    @Test fun shownRules() {
        assertEquals("Opus 5.5", ModelCatalog.shown(rows[1], rows))
        assertEquals("Default", ModelCatalog.shown(ModelOption(null, "Default"), rows))
        assertEquals("Mine", ModelCatalog.shown(ModelOption(null, "Mine"), rows))
        // Named by the choice with a value running the same model.
        assertEquals("Opus 5.5", ModelCatalog.shown(rows[0], rows))
        // None: the chip when its name is "Default", else its own name.
        assertEquals("Haiku 5.5", ModelCatalog.shown(ModelOption(null, "Default", "claude-haiku-5-5"), rows))
        assertEquals("Gateway pick", ModelCatalog.shown(ModelOption(null, "Gateway pick", "claude-haiku-5-5"), rows))
    }

    @Test fun familyFromEachSource() {
        assertEquals("fable", ModelCatalog.family(ModelOption("fable", "Fable 5.1", "claude-fable-5-1")))
        assertEquals("sonnet", ModelCatalog.family(ModelOption(null, "Default", "claude-sonnet-5-5")))
        assertEquals("opus", ModelCatalog.family(ModelOption("x", "  Opus  ")))
        // A first word with a digit, or "default": from the model.
        assertEquals("haiku", ModelCatalog.family(ModelOption("x", "4o mini", "claude-haiku-5-5")))
        assertEquals("haiku", ModelCatalog.family(ModelOption("x", "Default", "claude-haiku-5-5")))
        assertEquals("gpt", ModelCatalog.family(ModelOption(null, "Default", "openai/gpt-5")))
        assertEquals("opus", ModelCatalog.family(ModelOption(null, "Default", "opus")))
        assertNull(ModelCatalog.family(ModelOption(null, "Default")))
        assertNull(ModelCatalog.family(ModelOption("x", "gpt5")))
        assertNull(ModelCatalog.family(ModelOption(null, "Default", "-x")))
    }

    @Test fun weekOfAChoice() {
        val weeks = listOf(ModelWeek("Sonnet weekly", 0.5f, null), ModelWeek(" Fable 5.1", 0.2f, 5L), ModelWeek("Fable", 0.9f, null))
        assertSame(weeks[1], ModelCatalog.week(ModelOption("fable", "Fable 5.1"), weeks))
        assertSame(weeks[0], ModelCatalog.week(ModelOption(null, "Default", "claude-sonnet-5-5"), weeks))
        assertNull(ModelCatalog.week(ModelOption("opus", "Opus 5.5"), weeks))
        assertNull(ModelCatalog.week(ModelOption(null, "Default"), weeks))
    }

    @Test fun contextTextExamples() {
        assertEquals("1M", ModelCatalog.contextText(1_000_000))
        assertEquals("1M", ModelCatalog.contextText(1_050_000))
        assertEquals("1.5M", ModelCatalog.contextText(1_500_000))
        assertEquals("1.9M", ModelCatalog.contextText(1_999_999))
        assertEquals("2M", ModelCatalog.contextText(2_000_000))
        assertEquals("400K", ModelCatalog.contextText(400_000))
        assertEquals("164K", ModelCatalog.contextText(163_840))
        assertEquals("1000K", ModelCatalog.contextText(999_999))
        assertEquals("1K", ModelCatalog.contextText(1_000))
        assertEquals("2K", ModelCatalog.contextText(1_500))
        assertEquals("999", ModelCatalog.contextText(999))
        assertEquals("0", ModelCatalog.contextText(0))
    }

    @Test fun contextTextIgnoresTheDevicesLanguage() {
        val before = java.util.Locale.getDefault()
        try {
            java.util.Locale.setDefault(java.util.Locale.GERMANY)
            assertEquals("1.5M", ModelCatalog.contextText(1_500_000))
            assertEquals("$1.25", ModelCatalog.dollars(1.25))
        } finally {
            java.util.Locale.setDefault(before)
        }
    }

    @Test fun dollarsExamples() {
        assertEquals("$10", ModelCatalog.dollars(10.0))
        assertEquals("$0", ModelCatalog.dollars(0.0))
        assertEquals("$9999", ModelCatalog.dollars(9999.0))
        assertEquals("$1.25", ModelCatalog.dollars(1.25))
        assertEquals("$0.08", ModelCatalog.dollars(0.075))
        assertEquals("$0.01", ModelCatalog.dollars(0.01))
        assertEquals("$12345.00", ModelCatalog.dollars(12345.0))
        assertEquals("$0.0075", ModelCatalog.dollars(0.0075))
        assertEquals("$0.001", ModelCatalog.dollars(0.001))
        assertEquals("$0", ModelCatalog.dollars(0.00001))
        assertEquals("$0.005", ModelCatalog.dollars(0.005))
    }

    // ── Search and sections ──

    private val picks = listOf(
        ModelOption("x/alpha", "Gamma"),
        ModelOption("gamma/one", "Other"),
        ModelOption("z/beta", "Beta one", "z/beta-model"),
        ModelOption("z/beta2", "Beta two", "z/beta-model-2"),
    )

    @Test fun searchWithNoWordsIsEverything() {
        assertSame(picks, ModelCatalog.search(picks, ""))
        assertSame(picks, ModelCatalog.search(picks, "   "))
    }

    @Test fun aNameMatchRanksAboveTheSameIdMatch() {
        // "gamma" is the whole name of the first and the start of the second's id.
        assertEquals(listOf(picks[0], picks[1]), ModelCatalog.search(picks, "gamma"))
        val reversed = listOf(ModelOption("gamma", "Zed"), ModelOption("q", "Gamma"))
        // The same score (1000) in the id and in the name: the name wins.
        assertEquals(listOf(reversed[1], reversed[0]), ModelCatalog.search(reversed, "GAMMA"))
    }

    @Test fun tiesKeepTheirOrder() {
        assertEquals(listOf(picks[2], picks[3]), ModelCatalog.search(picks, "beta"))
        assertEquals(listOf(picks[3], picks[2]), ModelCatalog.search(picks.reversed(), "beta"))
    }

    @Test fun everyWordMustMatch() {
        assertEquals(listOf(picks[3]), ModelCatalog.search(picks, "beta two"))
        assertEquals(emptyList<ModelOption>(), ModelCatalog.search(picks, "beta qqq"))
        assertEquals(emptyList<ModelOption>(), ModelCatalog.search(picks, "qqq"))
        // A word matched only by the id.
        assertEquals(listOf(picks[3]), ModelCatalog.search(picks, "model-2"))
    }

    @Test fun scatteredLettersOnlyWhenNothingStrongMatches() {
        val list = listOf(ModelOption("a", "Hypernova"), ModelOption("b", "hnv"))
        assertEquals(listOf(list[1]), ModelCatalog.search(list, "hnv"))
        assertEquals(listOf(list[0]), ModelCatalog.search(listOf(list[0]), "hnv"))
    }

    @Test fun partsForTheSubscription() {
        val all = listOf(ModelOption(null, "D"), ModelOption("o", "Old", older = true), ModelOption("n", "New"))
        assertEquals(listOf(Part.Current to listOf(all[0], all[2]), Part.Older to listOf(all[1])), ModelCatalog.parts(all, true))
        assertEquals(listOf(Part.Current to listOf(all[0])), ModelCatalog.parts(all.take(1), true))
        assertEquals(listOf(Part.Older to listOf(all[1])), ModelCatalog.parts(listOf(all[1]), true))
        assertEquals(emptyList<Pair<Part, List<ModelOption>>>(), ModelCatalog.parts(emptyList(), true))
    }

    @Test fun partsForOtherProviders() {
        val own = listOf(ModelOption(null, "D", slot = "default"), ModelOption("opus", "O", slot = "opus", older = true))
        val rest = listOf(ModelOption("a/b", "AB"), ModelOption("c/d", "CD"))
        assertEquals(listOf(Part.Current to own), ModelCatalog.parts(own, false))
        assertEquals(listOf(Part.Current to emptyList<ModelOption>()), ModelCatalog.parts(emptyList(), false))
        assertEquals(listOf(Part.Own to own, Part.Catalogue to rest), ModelCatalog.parts(listOf(rest[0], own[0], rest[1], own[1]), false))
        assertEquals(listOf(Part.Catalogue to rest), ModelCatalog.parts(rest, false))
    }
}

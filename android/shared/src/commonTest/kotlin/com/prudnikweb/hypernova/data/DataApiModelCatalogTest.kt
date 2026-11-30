package com.prudnikweb.hypernova.data

import com.prudnikweb.hypernova.data.LlmCatalog.Shelf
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

    private fun provider(id: String, builtIn: Boolean = false, kind: String = "self_hosted", models: BackendLlms = BackendLlms()) =
        BackendInfo(id, "P $id", kind, null, true, models, builtIn)

    private val sub = provider("anthropic", builtIn = true, kind = "anthropic")

    // ── Reading ──

    @Test fun theExampleAnswer() {
        val lists = LlmCatalog.decode(JSONObject(example))
        assertEquals(2, lists.size)
        val a = lists[0]
        assertEquals("anthropic", a.backendId); assertEquals("claude", a.comesFrom); assertNull(a.trouble)
        assertEquals(SetDefault("sonnet", "claude-sonnet-5-5", "Sonnet 5.5"), a.setDefault)
        assertEquals(
            listOf(
                LlmChoice(null, "Default", "claude-opus-5-5", "Claude Code’s own choice", 1_000_000),
                LlmChoice("opus", "Opus 5.5", "claude-opus-5-5", windowTokens = 1_000_000),
                LlmChoice("claude-opus-4-7", "Opus 4.7", earlierVersions = true),
            ),
            a.llms,
        )
        val o = lists[1]
        assertEquals(LlmList("openrouter", "catalogue", listOf(LlmChoice("x/free", "Free one", seat = "default", cost = LlmCost(0.0, 0.0))), "no_route", null), o)
    }

    @Test fun wireLeavesOutAndReadsAsAbsent() {
        assertEquals(emptyList<LlmList>(), LlmCatalog.decode(JSONObject()))
        assertEquals(emptyList<LlmList>(), LlmCatalog.decode(JSONObject("""{"backends":{}}""")))
        assertEquals(emptyList<LlmList>(), LlmCatalog.decode(JSONObject("""{"backends":"x"}""")))
        val lists = LlmCatalog.decode(
            JSONObject(
                """{"backends":[1, null, {"comesFrom":"x"}, {"backendRef":"  "}, {"backendRef":"p", "llms":"no", "setDefault":"no", "trouble":""},
                   {"backendRef":"q", "llms":[{"handle":""}, {"setTo":"v"}, 3, {"handle":"Ok"}], "setDefault":{"setTo":" "}}]}""",
            ),
        )
        assertEquals(listOf("p", "q"), lists.map { it.backendId })
        assertEquals(LlmList("p", "", emptyList(), "", null), lists[0])
        assertEquals(listOf(LlmChoice(null, "Ok")), lists[1].llms)
        assertNull(lists[1].setDefault)
    }

    @Test fun optionRules() {
        assertNull(LlmCatalog.choice(JSONObject()))
        assertNull(LlmCatalog.choice(JSONObject("""{"handle":"  ","setTo":"v"}""")))
        assertEquals(
            LlmChoice("v", "N", "m", "d", 5, LlmCost(1.5, 3.0), true, ""),
            LlmCatalog.choice(JSONObject("""{"handle":"N","setTo":"v","llm":"m","about":"d","windowTokens":5,"cost":{"promptRate":1.5,"replyRate":"3"},"earlierVersions":true,"seat":""}""")),
        )
        assertEquals(
            LlmChoice(null, "N"),
            LlmCatalog.choice(JSONObject("""{"handle":"N","setTo":" ","llm":"","about":" ","windowTokens":0,"cost":{"promptRate":-1,"replyRate":3},"earlierVersions":"no","seat":null}""")),
        )
        assertNull(LlmCatalog.choice(JSONObject("""{"handle":"N","windowTokens":-5}"""))!!.windowTokens)
        assertNull(LlmCatalog.choice(JSONObject("""{"handle":"N","windowTokens":"big"}"""))!!.windowTokens)
        assertNull(LlmCatalog.choice(JSONObject("""{"handle":"N","cost":{"promptRate":1}}"""))!!.cost)
        assertNull(LlmCatalog.choice(JSONObject("""{"handle":"N","cost":{"promptRate":1,"replyRate":"x"}}"""))!!.cost)
        assertNull(LlmCatalog.choice(JSONObject("""{"handle":"N","cost":[1,2]}"""))!!.cost)
        assertEquals(LlmCost(0.0, 0.0), LlmCatalog.choice(JSONObject("""{"handle":"N","cost":{"promptRate":0,"replyRate":0}}"""))!!.cost)
        assertEquals("  ", LlmCatalog.choice(JSONObject("""{"handle":"N","seat":"  "}"""))!!.seat)
    }

    @Test fun setDefaultRules() {
        assertNull(LlmCatalog.setDefault(JSONObject()))
        assertNull(LlmCatalog.setDefault(JSONObject("""{"setTo":" ","handle":"x"}""")))
        assertEquals(SetDefault("opus", null, "opus"), LlmCatalog.setDefault(JSONObject("""{"setTo":"opus","llm":" ","handle":""}""")))
        assertEquals(SetDefault("opus", "m", "Opus"), LlmCatalog.setDefault(JSONObject("""{"setTo":"opus","llm":"m","handle":"Opus"}""")))
    }

    // ── The lists ──

    @Test fun claudeIsExactlyTheFive() {
        assertEquals(
            listOf(
                LlmChoice(null, "Default", "claude-opus-5-5", "Claude Code’s own choice", 1_000_000),
                LlmChoice("opus", "Opus 5.5", "claude-opus-5-5", "For complex work and everyday tasks", 1_000_000),
                LlmChoice("fable", "Fable 5.1", "claude-fable-5-1", "For your toughest challenges", 1_000_000),
                LlmChoice("sonnet", "Sonnet 5.5", "claude-sonnet-5-5", "Most efficient for simpler tasks", 1_000_000),
                LlmChoice("haiku", "Haiku 5.5", "claude-haiku-5-5", "Fastest for quick answers", 1_000_000),
            ),
            LlmCatalog.STOCK,
        )
    }

    @Test fun settingsOfAProvider() {
        assertEquals(listOf(LlmChoice(null, "Default", seat = "default")), LlmCatalog.configured(provider("p")))
        val p = provider("p", models = BackendLlms("anthropic/claude-sonnet-4.5", "claude-opus-4-5-20251101", null, "z/haiku-x"))
        assertEquals(
            listOf(
                LlmChoice(null, "Sonnet 4.5", "anthropic/claude-sonnet-4.5", seat = "default"),
                LlmChoice("opus", "Opus 4.5", "claude-opus-4-5-20251101", seat = "opus"),
                LlmChoice("haiku", "haiku-x", "z/haiku-x", seat = "haiku"),
            ),
            LlmCatalog.configured(p),
        )
        val q = provider("q", models = BackendLlms(sonnet = "s"))
        assertEquals(listOf(null, "sonnet"), LlmCatalog.configured(q).map { it.setTo })
    }

    @Test fun ofAProvider() {
        val lists = LlmCatalog.decode(JSONObject(example))
        assertEquals(lists[0].llms, LlmCatalog.forBackend(sub, lists))
        assertEquals(lists[1].llms, LlmCatalog.forBackend(provider("openrouter"), lists))
        assertSame(LlmCatalog.STOCK, LlmCatalog.forBackend(sub, null))
        assertSame(LlmCatalog.STOCK, LlmCatalog.forBackend(provider("gw", kind = "anthropic"), lists))
        val custom = provider("gw", models = BackendLlms("m1"))
        assertEquals(LlmCatalog.configured(custom), LlmCatalog.forBackend(custom, null))
        assertEquals(LlmCatalog.configured(custom), LlmCatalog.forBackend(custom, listOf(LlmList("gw", "catalogue", emptyList()))))
        assertSame(LlmCatalog.STOCK, LlmCatalog.forBackend(sub, listOf(LlmList("anthropic", "claude", emptyList()))))
    }

    private val rows = listOf(
        LlmChoice(null, "Default", "claude-opus-5-5", "own", 1_000_000, seat = "default"),
        LlmChoice("opus", "Opus 5.5", "claude-opus-5-5", "big", 1_000_000),
        LlmChoice("sonnet", "Sonnet 5.5", "claude-sonnet-5-5", "mid", 400_000),
        LlmChoice("claude-sonnet-5-5", "Sonnet 5.5 (id)", "claude-sonnet-5-5", "id", 300_000),
    )

    @Test fun startingOnFoundByValue() {
        val got = LlmCatalog.startingOn(rows, SetDefault("sonnet", "something-else", "Sonnet"))
        assertEquals(LlmChoice(null, "Default", "claude-sonnet-5-5", "mid", 400_000, seat = "default"), got[0])
        assertEquals(rows.drop(1), got.drop(1))
        assertSame(rows, LlmCatalog.startingOn(rows, null))
    }

    @Test fun startingOnFoundByModel() {
        val got = LlmCatalog.startingOn(rows, SetDefault("sonnet-latest", "claude-sonnet-5-5", "Sonnet"))
        assertEquals(LlmChoice(null, "Default", "claude-sonnet-5-5", "mid", 400_000, seat = "default"), got[0])
    }

    @Test fun startingOnNotFound() {
        val got = LlmCatalog.startingOn(rows, SetDefault("x", "claude-x-1", "X"))
        assertEquals(LlmChoice(null, "Default", "claude-x-1", null, null, seat = "default"), got[0])
        val noModel = LlmCatalog.startingOn(rows, SetDefault("x", null, "X"))
        assertEquals(LlmChoice(null, "Default", "x", null, null, seat = "default"), noModel[0])
        // A found row without a model: set.model, else set.value.
        val bare = listOf(LlmChoice(null, "Default"), LlmChoice("y", "Y"))
        assertEquals("m", LlmCatalog.startingOn(bare, SetDefault("y", "m", "Y"))[0].llm)
        assertEquals("y", LlmCatalog.startingOn(bare, SetDefault("y", null, "Y"))[0].llm)
    }

    @Test fun startingOnChangesEveryDefaultRowOnly() {
        val two = listOf(LlmChoice(null, "A", cost = LlmCost(1.0, 2.0)), LlmChoice("v", "V", "mv", "dv", 9), LlmChoice(null, "B", earlierVersions = true))
        val got = LlmCatalog.startingOn(two, SetDefault("v", null, "V"))
        assertEquals(LlmChoice(null, "A", "mv", "dv", 9, cost = LlmCost(1.0, 2.0)), got[0])
        assertEquals(two[1], got[1])
        assertEquals(LlmChoice(null, "B", "mv", "dv", 9, earlierVersions = true), got[2])
    }

    @Test fun forNewSessionUsesTheSetDefault() {
        val lists = LlmCatalog.decode(JSONObject(example))
        val got = LlmCatalog.forNewSession(sub, lists)
        // "sonnet" isn't in the list by value or model: the Default row runs the set model, without description.
        assertEquals(LlmChoice(null, "Default", "claude-sonnet-5-5", null, null), got[0])
        assertEquals(LlmCatalog.STOCK, LlmCatalog.forNewSession(sub, null))
        assertEquals(lists[1].llms, LlmCatalog.forNewSession(provider("openrouter"), lists))
    }

    @Test fun defaultNameForCodex() {
        val models = listOf(CodexLlm("a", "A", null, emptyList(), null, false), CodexLlm("b", "B", null, emptyList(), null, true))
        assertEquals("B", LlmCatalog.defaultName(null, models, true))
        assertNull(LlmCatalog.defaultName(null, null, true))
        assertNull(LlmCatalog.defaultName(null, models.take(1), true))
        assertNull(LlmCatalog.defaultName(null, listOf(CodexLlm("b", " ", null, emptyList(), null, true)), true))
        assertNull(LlmCatalog.defaultName(LlmCatalog.decode(JSONObject(example)), null, true))
    }

    @Test fun defaultNameForClaude() {
        assertNull(LlmCatalog.defaultName(null, null, false))
        assertNull(LlmCatalog.defaultName(listOf(LlmList("openrouter", "catalogue", LlmCatalog.STOCK)), null, false))
        // The server's stand-in before Claude Code answered.
        assertNull(LlmCatalog.defaultName(listOf(LlmList("anthropic", "stock", LlmCatalog.STOCK)), null, false))
        // A stand-in with a set default does say.
        assertEquals(
            "Sonnet 5.5",
            LlmCatalog.defaultName(listOf(LlmList("anthropic", "stock", LlmCatalog.STOCK, setDefault = SetDefault("sonnet", null, "S"))), null, false),
        )
        assertEquals("Opus 5.5", LlmCatalog.defaultName(listOf(LlmList("anthropic", "claude", LlmCatalog.STOCK)), null, false))
        assertEquals("Sonnet 5.5", LlmCatalog.defaultName(LlmCatalog.decode(JSONObject(example)), null, false))
        // A Default row without a model: the set default's name, else null.
        val bare = listOf(LlmChoice(null, "Default"))
        assertNull(LlmCatalog.defaultName(listOf(LlmList("anthropic", "claude", bare)), null, false))
        // No Default row at all: the set default's name.
        assertEquals("Mine", LlmCatalog.defaultName(listOf(LlmList("anthropic", "claude", listOf(LlmChoice("x", "X")), setDefault = SetDefault("y", null, "Mine"))), null, false))
        assertNull(LlmCatalog.defaultName(listOf(LlmList("anthropic", "claude", emptyList())), null, false))
    }

    @Test fun findByValue() {
        assertSame(rows[0], LlmCatalog.byValue(rows, null))
        assertSame(rows[2], LlmCatalog.byValue(rows, "sonnet"))
        assertNull(LlmCatalog.byValue(rows, "nope"))
        assertNull(LlmCatalog.byValue(rows.drop(1), null))
    }

    @Test fun currentRules() {
        assertNull(LlmCatalog.inUse(rows, null))
        assertNull(LlmCatalog.inUse(rows, "  "))
        // Exactly a value.
        assertSame(rows[3], LlmCatalog.inUse(rows, "claude-sonnet-5-5"))
        // An alias before a Default running the same id.
        assertSame(rows[1], LlmCatalog.inUse(rows, "claude-opus-5-5"))
        // A dated id, and one with [1m], find the alias.
        assertSame(rows[1], LlmCatalog.inUse(rows, "claude-opus-5-5-20261001"))
        assertSame(rows[1], LlmCatalog.inUse(rows, "claude-opus-5-5[1m]"))
        assertSame(rows[2], LlmCatalog.inUse(rows, "sonnet"))
        // Only the Default row runs it.
        val onlyDefault = listOf(LlmChoice(null, "Default", "claude-haiku-5-5"), LlmChoice("opus", "Opus", "claude-opus-5-5"))
        assertSame(onlyDefault[0], LlmCatalog.inUse(onlyDefault, "claude-haiku-5-5-20260101"))
        assertNull(LlmCatalog.inUse(onlyDefault, "gpt-5"))
        // A value matched by its key.
        val byValue = listOf(LlmChoice("anthropic/claude-sonnet-4.5", "S"))
        assertSame(byValue[0], LlmCatalog.inUse(byValue, "claude-sonnet-4-5-20250929"))
    }

    // ── Names, money and size ──

    @Test fun paidAndFree() {
        val custom = provider("p")
        assertTrue(LlmCatalog.noCost(LlmCost(0.0, 0.0)))
        assertFalse(LlmCatalog.noCost(LlmCost(0.0, 0.1)))
        assertFalse(LlmCatalog.noCost(LlmCost(0.1, 0.0)))
        assertFalse(LlmCatalog.costsMoney(sub, LlmChoice("x", "X")))
        assertFalse(LlmCatalog.costsMoney(sub, LlmChoice("x", "X", cost = LlmCost(5.0, 5.0))))
        assertTrue(LlmCatalog.costsMoney(custom, LlmChoice("x", "X")))
        assertTrue(LlmCatalog.costsMoney(custom, LlmChoice("x", "X", cost = LlmCost(0.0, 1.0))))
        assertFalse(LlmCatalog.costsMoney(custom, LlmChoice("x", "X", cost = LlmCost(0.0, 0.0))))
    }

    @Test fun shownRules() {
        assertEquals("Opus 5.5", LlmCatalog.caption(rows[1], rows))
        assertEquals("Default", LlmCatalog.caption(LlmChoice(null, "Default"), rows))
        assertEquals("Mine", LlmCatalog.caption(LlmChoice(null, "Mine"), rows))
        // Named by the choice with a value running the same model.
        assertEquals("Opus 5.5", LlmCatalog.caption(rows[0], rows))
        // None: the chip when its name is "Default", else its own name.
        assertEquals("Haiku 5.5", LlmCatalog.caption(LlmChoice(null, "Default", "claude-haiku-5-5"), rows))
        assertEquals("Gateway pick", LlmCatalog.caption(LlmChoice(null, "Gateway pick", "claude-haiku-5-5"), rows))
    }

    @Test fun familyFromEachSource() {
        assertEquals("fable", LlmCatalog.line(LlmChoice("fable", "Fable 5.1", "claude-fable-5-1")))
        assertEquals("sonnet", LlmCatalog.line(LlmChoice(null, "Default", "claude-sonnet-5-5")))
        assertEquals("opus", LlmCatalog.line(LlmChoice("x", "  Opus  ")))
        // A first word with a digit, or "default": from the model.
        assertEquals("haiku", LlmCatalog.line(LlmChoice("x", "4o mini", "claude-haiku-5-5")))
        assertEquals("haiku", LlmCatalog.line(LlmChoice("x", "Default", "claude-haiku-5-5")))
        assertEquals("gpt", LlmCatalog.line(LlmChoice(null, "Default", "openai/gpt-5")))
        assertEquals("opus", LlmCatalog.line(LlmChoice(null, "Default", "opus")))
        assertNull(LlmCatalog.line(LlmChoice(null, "Default")))
        assertNull(LlmCatalog.line(LlmChoice("x", "gpt5")))
        assertNull(LlmCatalog.line(LlmChoice(null, "Default", "-x")))
    }

    @Test fun weekOfAChoice() {
        val weeks = listOf(LlmWeek("Sonnet weekly", 0.5f, null), LlmWeek(" Fable 5.1", 0.2f, 5L), LlmWeek("Fable", 0.9f, null))
        assertSame(weeks[1], LlmCatalog.sevenDayFor(LlmChoice("fable", "Fable 5.1"), weeks))
        assertSame(weeks[0], LlmCatalog.sevenDayFor(LlmChoice(null, "Default", "claude-sonnet-5-5"), weeks))
        assertNull(LlmCatalog.sevenDayFor(LlmChoice("opus", "Opus 5.5"), weeks))
        assertNull(LlmCatalog.sevenDayFor(LlmChoice(null, "Default"), weeks))
    }

    @Test fun contextTextExamples() {
        assertEquals("1M", LlmCatalog.windowText(1_000_000))
        assertEquals("1M", LlmCatalog.windowText(1_050_000))
        assertEquals("1.5M", LlmCatalog.windowText(1_500_000))
        assertEquals("1.9M", LlmCatalog.windowText(1_999_999))
        assertEquals("2M", LlmCatalog.windowText(2_000_000))
        assertEquals("400K", LlmCatalog.windowText(400_000))
        assertEquals("164K", LlmCatalog.windowText(163_840))
        assertEquals("1000K", LlmCatalog.windowText(999_999))
        assertEquals("1K", LlmCatalog.windowText(1_000))
        assertEquals("2K", LlmCatalog.windowText(1_500))
        assertEquals("999", LlmCatalog.windowText(999))
        assertEquals("0", LlmCatalog.windowText(0))
    }

    @Test fun contextTextIgnoresTheDevicesLanguage() {
        val before = java.util.Locale.getDefault()
        try {
            java.util.Locale.setDefault(java.util.Locale.GERMANY)
            assertEquals("1.5M", LlmCatalog.windowText(1_500_000))
            assertEquals("$1.25", LlmCatalog.priceText(1.25))
        } finally {
            java.util.Locale.setDefault(before)
        }
    }

    @Test fun dollarsExamples() {
        assertEquals("$10", LlmCatalog.priceText(10.0))
        assertEquals("$0", LlmCatalog.priceText(0.0))
        assertEquals("$9999", LlmCatalog.priceText(9999.0))
        assertEquals("$1.25", LlmCatalog.priceText(1.25))
        assertEquals("$0.08", LlmCatalog.priceText(0.075))
        assertEquals("$0.01", LlmCatalog.priceText(0.01))
        assertEquals("$12345.00", LlmCatalog.priceText(12345.0))
        assertEquals("$0.0075", LlmCatalog.priceText(0.0075))
        assertEquals("$0.001", LlmCatalog.priceText(0.001))
        assertEquals("$0", LlmCatalog.priceText(0.00001))
        assertEquals("$0.005", LlmCatalog.priceText(0.005))
    }

    // ── Search and sections ──

    private val picks = listOf(
        LlmChoice("x/alpha", "Gamma"),
        LlmChoice("gamma/one", "Other"),
        LlmChoice("z/beta", "Beta one", "z/beta-model"),
        LlmChoice("z/beta2", "Beta two", "z/beta-model-2"),
    )

    @Test fun searchWithNoWordsIsEverything() {
        assertSame(picks, LlmCatalog.seek(picks, ""))
        assertSame(picks, LlmCatalog.seek(picks, "   "))
    }

    @Test fun aNameMatchRanksAboveTheSameIdMatch() {
        // "gamma" is the whole name of the first and the start of the second's id.
        assertEquals(listOf(picks[0], picks[1]), LlmCatalog.seek(picks, "gamma"))
        val reversed = listOf(LlmChoice("gamma", "Zed"), LlmChoice("q", "Gamma"))
        // The same score (1000) in the id and in the name: the name wins.
        assertEquals(listOf(reversed[1], reversed[0]), LlmCatalog.seek(reversed, "GAMMA"))
    }

    @Test fun tiesKeepTheirOrder() {
        assertEquals(listOf(picks[2], picks[3]), LlmCatalog.seek(picks, "beta"))
        assertEquals(listOf(picks[3], picks[2]), LlmCatalog.seek(picks.reversed(), "beta"))
    }

    @Test fun everyWordMustMatch() {
        assertEquals(listOf(picks[3]), LlmCatalog.seek(picks, "beta two"))
        assertEquals(emptyList<LlmChoice>(), LlmCatalog.seek(picks, "beta qqq"))
        assertEquals(emptyList<LlmChoice>(), LlmCatalog.seek(picks, "qqq"))
        // A word matched only by the id.
        assertEquals(listOf(picks[3]), LlmCatalog.seek(picks, "model-2"))
    }

    @Test fun scatteredLettersOnlyWhenNothingStrongMatches() {
        val list = listOf(LlmChoice("a", "Hypernova"), LlmChoice("b", "hnv"))
        assertEquals(listOf(list[1]), LlmCatalog.seek(list, "hnv"))
        assertEquals(listOf(list[0]), LlmCatalog.seek(listOf(list[0]), "hnv"))
    }

    @Test fun partsForTheSubscription() {
        val all = listOf(LlmChoice(null, "D"), LlmChoice("o", "Old", earlierVersions = true), LlmChoice("n", "New"))
        assertEquals(listOf(Shelf.Latest to listOf(all[0], all[2]), Shelf.Earlier to listOf(all[1])), LlmCatalog.shelves(all, true))
        assertEquals(listOf(Shelf.Latest to listOf(all[0])), LlmCatalog.shelves(all.take(1), true))
        assertEquals(listOf(Shelf.Earlier to listOf(all[1])), LlmCatalog.shelves(listOf(all[1]), true))
        assertEquals(emptyList<Pair<Shelf, List<LlmChoice>>>(), LlmCatalog.shelves(emptyList(), true))
    }

    @Test fun partsForOtherProviders() {
        val own = listOf(LlmChoice(null, "D", seat = "default"), LlmChoice("opus", "O", seat = "opus", earlierVersions = true))
        val rest = listOf(LlmChoice("a/b", "AB"), LlmChoice("c/d", "CD"))
        assertEquals(listOf(Shelf.Latest to own), LlmCatalog.shelves(own, false))
        assertEquals(listOf(Shelf.Latest to emptyList<LlmChoice>()), LlmCatalog.shelves(emptyList(), false))
        assertEquals(listOf(Shelf.Mine to own, Shelf.Everyone to rest), LlmCatalog.shelves(listOf(rest[0], own[0], rest[1], own[1]), false))
        assertEquals(listOf(Shelf.Everyone to rest), LlmCatalog.shelves(rest, false))
    }
}

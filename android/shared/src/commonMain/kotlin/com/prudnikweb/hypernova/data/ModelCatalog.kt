// Modified by Leonardo Merza, 2026. See NOTICE.
// The model picker without the screen: the models each provider offers, the names shown, search, the
// picker's sections, prices and context sizes in a few characters (SPEC.md, section 2).
package com.prudnikweb.hypernova.data

import androidx.compose.runtime.Immutable
import org.json.JSONObject
import java.math.BigDecimal
import java.math.RoundingMode

/** What a model costs: [input] is the US-dollar rate for prompt tokens, [output] for generated ones, each per 1M. */
@Immutable data class ModelPrice(val input: Double, val output: Double)

/**
 * One choice in the picker: [value] is what a session starts with (null: the Default row), [name] what it's
 * called, [model] the id it runs, [context] its window in tokens, [price] per million tokens, [older] an
 * earlier version, [slot] which of a provider's own settings names it (null for a catalogue entry).
 */
@Immutable
data class ModelOption(
    val value: String?,
    val name: String,
    val model: String? = null,
    val description: String? = null,
    val context: Long? = null,
    val price: ModelPrice? = null,
    val older: Boolean = false,
    val slot: String? = null,
)

/** One provider's models as the server lists them (`GET /api/llms`). */
@Immutable
data class ModelList(
    val providerId: String,
    val source: String,
    val models: List<ModelOption>,
    val error: String? = null,
    val setDefault: SetDefault? = null,
)

/** The default the owner set for a provider: the [value] new sessions start on. */
@Immutable data class SetDefault(val value: String, val model: String?, val name: String)

object ModelCatalog {
    const val SUBSCRIPTION = "anthropic"

    // ── Reading the server ──

    fun wire(o: JSONObject): List<ModelList> = try {
        o.arr("backends").mapObjects { p ->
            val id = p.str("backendRef")?.takeIf { it.isNotBlank() } ?: return@mapObjects null
            ModelList(
                providerId = id,
                source = p.str("comesFrom") ?: "",
                models = p.arr("llms").mapObjects { option(it) },
                error = p.str("trouble"),
                setDefault = p.obj("setDefault")?.let { setDefault(it) },
            )
        }
    } catch (e: Exception) {
        emptyList()
    }

    fun setDefault(o: JSONObject): SetDefault? {
        val value = o.text("setTo") ?: return null
        return SetDefault(value, o.text("llm"), o.text("handle") ?: value)
    }

    fun option(o: JSONObject): ModelOption? {
        val name = o.text("handle") ?: return null
        return ModelOption(
            value = o.text("setTo"),
            name = name,
            model = o.text("llm"),
            description = o.text("about"),
            context = o.long("windowTokens")?.takeIf { it > 0 },
            price = o.obj("cost")?.let { p ->
                val input = p.dbl("promptRate")
                val output = p.dbl("replyRate")
                if (input != null && output != null && input >= 0 && output >= 0) ModelPrice(input, output) else null
            },
            older = o.bool("earlierVersions"),
            slot = o.str("seat"),
        )
    }

    private fun JSONObject.text(key: String): String? = str(key)?.takeIf { it.isNotBlank() }

    // ── The lists ──

    val CLAUDE: List<ModelOption> = listOf(
        ModelOption(null, "Default", "claude-opus-5-5", "Claude Code’s own choice", 1_000_000),
        ModelOption("opus", "Opus 5.5", "claude-opus-5-5", "For complex work and everyday tasks", 1_000_000),
        ModelOption("fable", "Fable 5.1", "claude-fable-5-1", "For your toughest challenges", 1_000_000),
        ModelOption("sonnet", "Sonnet 5.5", "claude-sonnet-5-5", "Most efficient for simpler tasks", 1_000_000),
        ModelOption("haiku", "Haiku 5.5", "claude-haiku-5-5", "Fastest for quick answers", 1_000_000),
    )

    fun settings(p: Provider): List<ModelOption> {
        val m = p.models
        val out = ArrayList<ModelOption>(4)
        out += ModelOption(null, m.default?.let { ModelNames.chip(it) } ?: "Default", model = m.default, slot = "default")
        for ((role, id) in listOf("opus" to m.opus, "sonnet" to m.sonnet, "haiku" to m.haiku)) {
            if (id != null) out += ModelOption(role, ModelNames.chip(id), model = id, slot = role)
        }
        return out
    }

    fun of(p: Provider, lists: List<ModelList>?): List<ModelOption> {
        lists?.firstOrNull { it.providerId == p.id }?.models?.takeIf { it.isNotEmpty() }?.let { return it }
        return if (p.builtIn || p.kind == "anthropic") CLAUDE else settings(p)
    }

    fun startingOn(all: List<ModelOption>, set: SetDefault?): List<ModelOption> {
        if (set == null) return all
        val runs = all.firstOrNull { it.value == set.value }
            ?: set.model?.let { m -> all.firstOrNull { it.value != null && it.model == m } }
        return all.map { o ->
            if (o.value != null) o
            else o.copy(model = runs?.model ?: set.model ?: set.value, description = runs?.description, context = runs?.context)
        }
    }

    fun forNewSession(p: Provider, lists: List<ModelList>?): List<ModelOption> =
        startingOn(of(p, lists), lists?.firstOrNull { it.providerId == p.id }?.setDefault)

    fun defaultName(lists: List<ModelList>?, codex: List<CodexModel>?, isCodex: Boolean): String? {
        if (isCodex) return codex?.firstOrNull { it.isDefault }?.name?.takeIf { it.isNotBlank() }
        val list = lists?.firstOrNull { it.providerId == SUBSCRIPTION } ?: return null
        if (list.setDefault == null && list.source == "stock") return null
        val row = startingOn(list.models, list.setDefault).firstOrNull { it.value == null }
        row?.model?.let { return ModelNames.chip(it) }
        return list.setDefault?.name
    }

    fun find(all: List<ModelOption>, value: String?): ModelOption? = all.firstOrNull { it.value == value }

    fun current(all: List<ModelOption>, model: String?): ModelOption? {
        if (model.isNullOrBlank()) return null
        all.firstOrNull { it.value == model }?.let { return it }
        val key = ModelNames.key(model)
        val same = all.filter { o ->
            (o.value != null && ModelNames.key(o.value) == key) || (o.model != null && ModelNames.key(o.model) == key)
        }
        return same.firstOrNull { it.value != null } ?: same.firstOrNull()
    }

    // ── Names, money and size ──

    fun paid(p: Provider, o: ModelOption): Boolean = !p.builtIn && (o.price == null || !free(o.price))

    fun free(p: ModelPrice): Boolean = p.input == 0.0 && p.output == 0.0

    fun shown(o: ModelOption, all: List<ModelOption>): String {
        if (o.value != null) return o.name
        val model = o.model ?: return o.name
        all.firstOrNull { it.value != null && it.model == model }?.let { return it.name }
        return if (o.name == "Default") ModelNames.chip(model) else o.name
    }

    fun family(o: ModelOption): String? {
        if (o.value != null) {
            val word = o.name.trim().substringBefore(' ').lowercase()
            if (word.isNotEmpty() && word != "default" && word.none { it.isDigit() }) return word
        }
        val model = o.model ?: return null
        val chip = ModelNames.chip(model).substringBefore('-').substringBefore(' ').lowercase()
        return chip.takeIf { it.isNotEmpty() }
    }

    fun week(o: ModelOption, weeks: List<ModelWeek>): ModelWeek? {
        val family = family(o) ?: return null
        return weeks.firstOrNull { it.label.trim().substringBefore(' ').lowercase() == family }
    }

    fun contextText(tokens: Long): String = when {
        tokens >= 1_000_000 -> {
            val tenths = tokens / 100_000
            val whole = tenths / 10
            val frac = tenths % 10
            if (frac == 0L) "${whole}M" else "$whole.${frac}M"
        }
        tokens >= 1_000 -> "${(tokens + 500) / 1_000}K"
        else -> tokens.toString()
    }

    fun dollars(v: Double): String {
        if (v.isNaN() || v.isInfinite()) return "$0"
        if (v == Math.floor(v) && v < 10_000) return "$" + BigDecimal.valueOf(v).toBigInteger().toString()
        val d = BigDecimal.valueOf(v)
        if (v >= 0.01) return "$" + d.setScale(2, RoundingMode.HALF_UP).toPlainString()
        val text = d.setScale(4, RoundingMode.HALF_UP).toPlainString().trimEnd('0').trimEnd('.')
        return "$" + (if (text.isEmpty() || text == "-" || text == "-0") "0" else text)
    }

    // ── Search and sections ──

    fun search(all: List<ModelOption>, query: String): List<ModelOption> {
        val words = Fuzzy.words(query)
        if (words.isEmpty()) return all
        class Scored(val option: ModelOption, val rank: Int, val weakest: Int)
        val scored = ArrayList<Scored>()
        for (o in all) {
            var rank = 0
            var weakest = Int.MAX_VALUE
            var matched = true
            for (w in words) {
                val byName = Fuzzy.word(w, o.name)
                val byId = listOfNotNull(o.model?.let { Fuzzy.word(w, it) }, o.value?.let { Fuzzy.word(w, it) }).maxOrNull()
                if (byName == null && byId == null) {
                    matched = false
                    break
                }
                val plain = maxOf(byName ?: Int.MIN_VALUE, byId ?: Int.MIN_VALUE)
                val ranking = maxOf(byName?.let { it + 100 } ?: Int.MIN_VALUE, byId ?: Int.MIN_VALUE)
                rank += ranking
                weakest = minOf(weakest, plain)
            }
            if (matched) scored += Scored(o, rank, weakest)
        }
        val ordered = scored.sortedByDescending { it.rank }
        return Fuzzy.keepStrong(ordered.map { it.option to it.weakest })
    }

    enum class Part { Current, Older, Own, Catalogue }

    fun parts(all: List<ModelOption>, builtIn: Boolean): List<Pair<Part, List<ModelOption>>> {
        if (builtIn) {
            val (older, current) = all.partition { it.older }
            return listOf(Part.Current to current, Part.Older to older).filter { it.second.isNotEmpty() }
        }
        val (own, rest) = all.partition { it.slot != null }
        if (rest.isEmpty()) return listOf(Part.Current to own)
        return listOf(Part.Own to own, Part.Catalogue to rest).filter { it.second.isNotEmpty() }
    }
}

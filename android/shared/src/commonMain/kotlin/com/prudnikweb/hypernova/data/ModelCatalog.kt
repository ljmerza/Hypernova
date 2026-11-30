// Modified by Leonardo Merza, 2026. See NOTICE.
// The model picker without the screen: the models each provider offers, the names shown, search, the
// picker's sections, prices and context sizes in a few characters (SPEC.md, section 2).
package com.prudnikweb.hypernova.data

import androidx.compose.runtime.Immutable
import org.json.JSONObject
import java.math.BigDecimal
import java.math.RoundingMode

/** What a model costs: [promptRate] is the US-dollar rate for prompt tokens, [replyRate] for generated ones, each per 1M. */
@Immutable data class LlmCost(val promptRate: Double, val replyRate: Double)

/**
 * One choice in the picker: [setTo] is what a session starts with (null: the Default row), [name] what it's
 * called, [llm] the id it runs, [windowTokens] its window in tokens, [cost] per million tokens, [earlierVersions] an
 * earlier version, [seat] which of a provider's own settings names it (null for a catalogue entry).
 */
@Immutable
data class LlmChoice(
    val setTo: String?,
    val name: String,
    val llm: String? = null,
    val about: String? = null,
    val windowTokens: Long? = null,
    val cost: LlmCost? = null,
    val earlierVersions: Boolean = false,
    val seat: String? = null,
)

/** One provider's models as the server lists them (`GET /api/llms`). */
@Immutable
data class LlmList(
    val backendId: String,
    val comesFrom: String,
    val llms: List<LlmChoice>,
    val trouble: String? = null,
    val setDefault: SetDefault? = null,
)

/** The default the owner set for a provider: the [value] new sessions start on. */
@Immutable data class SetDefault(val value: String, val model: String?, val name: String)

object LlmCatalog {
    const val SUBSCRIPTION = "anthropic"

    // ── Reading the server ──

    fun decode(o: JSONObject): List<LlmList> = try {
        o.list("backends").eachChild { p ->
            val id = p.text("backendRef")?.takeIf { it.isNotBlank() } ?: return@eachChild null
            LlmList(
                backendId = id,
                comesFrom = p.text("comesFrom") ?: "",
                llms = p.list("llms").eachChild { choice(it) },
                trouble = p.text("trouble"),
                setDefault = p.child("setDefault")?.let { setDefault(it) },
            )
        }
    } catch (e: Exception) {
        emptyList()
    }

    fun setDefault(o: JSONObject): SetDefault? {
        val value = o.filledText("setTo") ?: return null
        return SetDefault(value, o.filledText("llm"), o.filledText("handle") ?: value)
    }

    fun choice(o: JSONObject): LlmChoice? {
        val name = o.filledText("handle") ?: return null
        return LlmChoice(
            setTo = o.filledText("setTo"),
            name = name,
            llm = o.filledText("llm"),
            about = o.filledText("about"),
            windowTokens = o.bigNumber("windowTokens")?.takeIf { it > 0 },
            cost = o.child("cost")?.let { p ->
                val input = p.real("promptRate")
                val output = p.real("replyRate")
                if (input != null && output != null && input >= 0 && output >= 0) LlmCost(input, output) else null
            },
            earlierVersions = o.flag("earlierVersions"),
            seat = o.text("seat"),
        )
    }

    private fun JSONObject.filledText(key: String): String? = text(key)?.takeIf { it.isNotBlank() }

    // ── The lists ──

    val STOCK: List<LlmChoice> = listOf(
        LlmChoice(null, "Default", "claude-opus-5-5", "Claude Code’s own choice", 1_000_000),
        LlmChoice("opus", "Opus 5.5", "claude-opus-5-5", "For complex work and everyday tasks", 1_000_000),
        LlmChoice("fable", "Fable 5.1", "claude-fable-5-1", "For your toughest challenges", 1_000_000),
        LlmChoice("sonnet", "Sonnet 5.5", "claude-sonnet-5-5", "Most efficient for simpler tasks", 1_000_000),
        LlmChoice("haiku", "Haiku 5.5", "claude-haiku-5-5", "Fastest for quick answers", 1_000_000),
    )

    fun configured(p: BackendInfo): List<LlmChoice> {
        val m = p.llms
        val out = ArrayList<LlmChoice>(4)
        out += LlmChoice(null, m.main?.let { LlmNames.short(it) } ?: "Default", llm = m.main, seat = "default")
        for ((role, id) in listOf("opus" to m.opus, "sonnet" to m.sonnet, "haiku" to m.haiku)) {
            if (id != null) out += LlmChoice(role, LlmNames.short(id), llm = id, seat = role)
        }
        return out
    }

    fun forBackend(p: BackendInfo, lists: List<LlmList>?): List<LlmChoice> {
        lists?.firstOrNull { it.backendId == p.ref }?.llms?.takeIf { it.isNotEmpty() }?.let { return it }
        return if (p.shipped || p.category == "anthropic") STOCK else configured(p)
    }

    fun startingOn(all: List<LlmChoice>, set: SetDefault?): List<LlmChoice> {
        if (set == null) return all
        val runs = all.firstOrNull { it.setTo == set.value }
            ?: set.model?.let { m -> all.firstOrNull { it.setTo != null && it.llm == m } }
        return all.map { o ->
            if (o.setTo != null) o
            else o.copy(llm = runs?.llm ?: set.model ?: set.value, about = runs?.about, windowTokens = runs?.windowTokens)
        }
    }

    fun forNewSession(p: BackendInfo, lists: List<LlmList>?): List<LlmChoice> =
        startingOn(forBackend(p, lists), lists?.firstOrNull { it.backendId == p.ref }?.setDefault)

    fun defaultName(lists: List<LlmList>?, codex: List<CodexLlm>?, isCodex: Boolean): String? {
        if (isCodex) return codex?.firstOrNull { it.isUsual }?.name?.takeIf { it.isNotBlank() }
        val list = lists?.firstOrNull { it.backendId == SUBSCRIPTION } ?: return null
        if (list.setDefault == null && list.comesFrom == "stock") return null
        val row = startingOn(list.llms, list.setDefault).firstOrNull { it.setTo == null }
        row?.llm?.let { return LlmNames.short(it) }
        return list.setDefault?.name
    }

    fun byValue(all: List<LlmChoice>, value: String?): LlmChoice? = all.firstOrNull { it.setTo == value }

    fun inUse(all: List<LlmChoice>, model: String?): LlmChoice? {
        if (model.isNullOrBlank()) return null
        all.firstOrNull { it.setTo == model }?.let { return it }
        val key = LlmNames.rank(model)
        val same = all.filter { o ->
            (o.setTo != null && LlmNames.rank(o.setTo) == key) || (o.llm != null && LlmNames.rank(o.llm) == key)
        }
        return same.firstOrNull { it.setTo != null } ?: same.firstOrNull()
    }

    // ── Names, money and size ──

    fun costsMoney(p: BackendInfo, o: LlmChoice): Boolean = !p.shipped && (o.cost == null || !noCost(o.cost))

    fun noCost(p: LlmCost): Boolean = p.promptRate == 0.0 && p.replyRate == 0.0

    fun caption(o: LlmChoice, all: List<LlmChoice>): String {
        if (o.setTo != null) return o.name
        val model = o.llm ?: return o.name
        all.firstOrNull { it.setTo != null && it.llm == model }?.let { return it.name }
        return if (o.name == "Default") LlmNames.short(model) else o.name
    }

    fun line(o: LlmChoice): String? {
        if (o.setTo != null) {
            val word = o.name.trim().substringBefore(' ').lowercase()
            if (word.isNotEmpty() && word != "default" && word.none { it.isDigit() }) return word
        }
        val model = o.llm ?: return null
        val chip = LlmNames.short(model).substringBefore('-').substringBefore(' ').lowercase()
        return chip.takeIf { it.isNotEmpty() }
    }

    fun sevenDayFor(o: LlmChoice, weeks: List<LlmWeek>): LlmWeek? {
        val family = line(o) ?: return null
        return weeks.firstOrNull { it.caption.trim().substringBefore(' ').lowercase() == family }
    }

    fun windowText(tokens: Long): String = when {
        tokens >= 1_000_000 -> {
            val tenths = tokens / 100_000
            val whole = tenths / 10
            val frac = tenths % 10
            if (frac == 0L) "${whole}M" else "$whole.${frac}M"
        }
        tokens >= 1_000 -> "${(tokens + 500) / 1_000}K"
        else -> tokens.toString()
    }

    fun priceText(v: Double): String {
        if (v.isNaN() || v.isInfinite()) return "$0"
        if (v == Math.floor(v) && v < 10_000) return "$" + BigDecimal.valueOf(v).toBigInteger().toString()
        val d = BigDecimal.valueOf(v)
        if (v >= 0.01) return "$" + d.setScale(2, RoundingMode.HALF_UP).toPlainString()
        val text = d.setScale(4, RoundingMode.HALF_UP).toPlainString().trimEnd('0').trimEnd('.')
        return "$" + (if (text.isEmpty() || text == "-" || text == "-0") "0" else text)
    }

    // ── Search and sections ──

    fun seek(all: List<LlmChoice>, query: String): List<LlmChoice> {
        val words = Loose.split(query)
        if (words.isEmpty()) return all
        class Scored(val option: LlmChoice, val rank: Int, val weakest: Int)
        val scored = ArrayList<Scored>()
        for (o in all) {
            var rank = 0
            var weakest = Int.MAX_VALUE
            var matched = true
            for (w in words) {
                val byName = Loose.termHit(w, o.name)
                val byId = listOfNotNull(o.llm?.let { Loose.termHit(w, it) }, o.setTo?.let { Loose.termHit(w, it) }).maxOrNull()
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
        return Loose.sureOnly(ordered.map { it.option to it.weakest })
    }

    enum class Shelf { Latest, Earlier, Mine, Everyone }

    fun shelves(all: List<LlmChoice>, builtIn: Boolean): List<Pair<Shelf, List<LlmChoice>>> {
        if (builtIn) {
            val (older, current) = all.partition { it.earlierVersions }
            return listOf(Shelf.Latest to current, Shelf.Earlier to older).filter { it.second.isNotEmpty() }
        }
        val (own, rest) = all.partition { it.seat != null }
        if (rest.isEmpty()) return listOf(Shelf.Latest to own)
        return listOf(Shelf.Mine to own, Shelf.Everyone to rest).filter { it.second.isNotEmpty() }
    }
}

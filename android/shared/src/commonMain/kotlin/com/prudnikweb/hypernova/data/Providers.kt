// Modified by Leonardo Merza, 2026. See NOTICE.
// Other model providers (OpenRouter, a gateway): reading their parts of the server's messages, and saying
// their trouble and balance in words, with the notices they raise (SPEC.md, section 3).
package com.prudnikweb.hypernova.data

import androidx.compose.runtime.Immutable
import org.json.JSONObject
import java.math.BigDecimal
import java.math.RoundingMode

/**
 * Whether a session a limit stopped carries on by itself: [ARMED] (at [at]), [OFF], or [READY] (the owner
 * presses Continue). [byClaude]: Claude Code decides, in its terminal. [why]: one of the server's reasons.
 */
@Immutable
data class Resume(val state: String, val at: Long?, val byClaude: Boolean, val canCancel: Boolean, val canArm: Boolean, val why: String?) {
    val armed: Boolean get() = state == ARMED
    val off: Boolean get() = state == OFF
    val ready: Boolean get() = state == READY

    companion object {
        const val ARMED = "scheduled"
        const val OFF = "inactive"
        const val READY = "due"
    }
}

/** What's left on a provider as far as its API tells (dollars, free requests), and the last read's [error]. */
@Immutable
data class Balance(val remaining: Double?, val usedToday: Double?, val freeLeft: Int?, val freeLimit: Int?, val checkedAt: Long, val error: String?)

/** A key tried (or found on saving): [text] the server's own words, [models] a custom provider's model ids. */
@Immutable
data class ProviderCheck(val state: String, val text: String, val models: List<String>?, val balance: Balance?, val checkedAt: Long) {
    val ok: Boolean get() = state == OK

    companion object {
        const val OK = "fine"
        const val BAD_KEY = "key_refused"
        const val NO_CREDIT = "credit_out"
        const val LIMITED = "capped"
        const val NOT_FOUND = "nothing_there"
        const val UNREACHABLE = "no_route"
    }
}

/** A provider as the server now has it, its check, and whether its key was dropped. */
data class ProviderSaved(val provider: Provider, val check: ProviderCheck?, val keyDropped: Boolean)

/** The server refused a provider's address, key or name, with its own [code]. */
class ProviderRefused(val code: String?, message: String) : HubException(message)

/** The providers' parts of the server's messages. Anything malformed reads as absent. */
object ProviderWire {
    fun check(o: JSONObject?): ProviderCheck? = lenient {
        if (o == null) return@lenient null
        val state = o.str("condition")?.takeIf { it.isNotBlank() } ?: return@lenient null
        val models = o.arr("llms")?.let { a -> (0 until a.length()).map { a.optString(it) }.filter { it.isNotBlank() } }
        ProviderCheck(state, o.str("content") ?: "", models, balance(o.obj("credit")), o.long("verifiedTime") ?: 0L)
    }

    fun resume(o: JSONObject?): Resume? = lenient {
        if (o == null) return@lenient null
        val state = o.str("condition")?.takeIf { it.isNotBlank() } ?: return@lenient null
        Resume(state, o.long("moment")?.takeIf { it > 0 }, o.str("actor") == "claude", o.bool("canAbort"), o.bool("canSchedule"), o.str("because"))
    }

    fun balance(o: JSONObject?): Balance? = lenient {
        if (o == null) return@lenient null
        Balance(o.dbl("leftOver"), o.dbl("spentToday"), o.int("freeRemaining"), o.int("freeCap"), o.long("verifiedTime") ?: 0L, o.str("trouble"))
    }

    fun status(o: JSONObject?): ProviderStatus? = lenient {
        if (o == null) return@lenient null
        val state = o.str("condition")?.takeIf { it.isNotBlank() } ?: return@lenient null
        ProviderStatus(state, o.str("content") ?: "", o.long("beganTime"), o.long("refillTime")?.takeIf { it > 0 }, o.bool("spendCap"))
    }

    private inline fun <T> lenient(read: () -> T?): T? = try {
        read()
    } catch (e: Exception) {
        null
    }
}

/** A Claude Code session on a provider other than the subscription (a Codex session is the other agent's). */
val Session.onOtherProvider: Boolean
    get() = providerId != null && providerId != ModelCatalog.SUBSCRIPTION && !codex

/** Providers' trouble and balance in words. Dollars are always US-style dollars: it's what providers bill in. */
object ProviderWords {
    private const val PREFS = "hypernova"
    private const val NOTICED = "providerNoticed"
    private const val KEEP = 20
    private const val SOON_MS = 300_000L
    private const val OLD_NEWS_MS = 600_000L

    fun usd(v: Double): String {
        if (v.isNaN() || v < 0) return "$0.00"
        if (v.isInfinite()) return "$0.00"
        return "$" + BigDecimal.valueOf(v).setScale(2, RoundingMode.HALF_UP).toPlainString()
    }

    fun state(res: Strings, st: ProviderStatus): String = res.getString(
        when (st.state) {
            ProviderStatus.NO_CREDIT -> if (st.budget) Str.provider_state_budget else Str.provider_state_no_credit
            ProviderStatus.BAD_KEY -> Str.provider_state_bad_key
            ProviderStatus.LIMITED -> Str.provider_state_limited
            ProviderStatus.DOWN -> Str.provider_state_down
            else -> Str.provider_state_other
        },
    )

    fun needsYou(st: ProviderStatus?): Boolean =
        st != null && (st.state == ProviderStatus.NO_CREDIT || st.state == ProviderStatus.BAD_KEY)

    fun capLeft(b: Balance?, st: ProviderStatus?): Double? {
        if (b == null) return null
        if (st != null && st.state == ProviderStatus.NO_CREDIT && !st.budget) return null
        return b.remaining
    }

    fun balance(res: Strings, b: Balance?, st: ProviderStatus? = null): String? {
        if (b == null) return null
        capLeft(b, st)?.let { return res.getString(Str.balance_left, usd(it)) }
        val today = b.usedToday
        if (today != null && today > 0) return res.getString(Str.balance_today, usd(today))
        val left = b.freeLeft
        val limit = b.freeLimit
        if (left != null && limit != null && limit > 0) return res.getString(Str.balance_free, left, limit)
        if (today != null) return res.getString(Str.balance_today, usd(today))
        return null
    }

    fun trail(res: Strings, p: Provider, now: Long = System.currentTimeMillis()): Pair<String, Boolean>? {
        val st = p.status ?: return balance(res, p.balance)?.let { it to false }
        val back = st.resetsAt
        if (st.state == ProviderStatus.LIMITED && back != null && back > now) {
            return res.getString(Str.provider_limited_back, AccountWords.clock(res, back, now)) to true
        }
        return state(res, st) to true
    }

    fun sentence(res: Strings, name: String, st: ProviderStatus): String = res.getString(
        when (st.state) {
            ProviderStatus.NO_CREDIT -> if (st.budget) Str.provider_card_budget else Str.provider_card_no_credit
            ProviderStatus.BAD_KEY -> Str.provider_is_bad_key
            ProviderStatus.LIMITED -> Str.provider_card_limited
            ProviderStatus.DOWN -> Str.provider_card_down
            else -> Str.provider_card_other
        },
        name,
    )

    fun title(res: Strings, name: String, st: ProviderStatus?): String =
        if (st == null) res.getString(Str.blocked_provider, name) else sentence(res, name, st)

    fun activity(res: Strings, b: Blocked, provider: Provider?, now: Long = System.currentTimeMillis()): String {
        if (provider == null) return b.text
        val name = provider.name
        val r = b.resume
        val at = r?.at
        return when {
            r != null && r.armed && at != null -> res.getString(Str.activity_provider_auto, name, AccountWords.clock(res, at, now))
            r != null && r.ready -> res.getString(Str.activity_provider_ready, name)
            provider.status != null -> sentence(res, name, provider.status)
            else -> res.getString(Str.activity_provider, name)
        }
    }

    fun worthNotice(st: ProviderStatus, now: Long): Boolean {
        val back = st.resetsAt
        return !(st.state == ProviderStatus.LIMITED && back != null && back - now <= SOON_MS)
    }

    fun notice(res: Strings, storage: Storage, before: Provider?, after: Provider, paused: Int, now: Long = System.currentTimeMillis()): Notice? {
        if (after.builtIn) return null
        val name = after.name
        val id = "provider:${after.id}"
        val old = before?.status
        val st = after.status
        if (st == null) {
            if (old == null || old.state != ProviderStatus.NO_CREDIT || paused <= 0) return null
            if (!firstTime(storage, "${after.id}:back:${old.since}")) return null
            val title = if (old.budget) res.getString(Str.notice_provider_back_title, name)
            else res.getString(Str.notice_provider_answering_title, name)
            return Notice(id, Notice.Kind.Limit, null, title, res.getString(Str.notice_provider_back))
        }
        if (old != null && old.state == st.state && old.since == st.since) return null
        val since = st.since
        if (since != null && now - since > OLD_NEWS_MS) return null
        if (!worthNotice(st, now)) return null
        if (!firstTime(storage, "${after.id}:${storedState(st.state)}:${st.since}")) return null
        return when (st.state) {
            ProviderStatus.NO_CREDIT -> Notice(
                id, Notice.Kind.Account, null,
                if (st.budget) res.getString(Str.notice_provider_budget_title, name) else res.getString(Str.notice_provider_no_credit_title, name),
                if (paused > 0) res.getQuantityString(Plural.notice_provider_no_credit, paused, paused) else res.getString(Str.notice_provider_no_credit_none),
            )
            ProviderStatus.BAD_KEY -> Notice(
                id, Notice.Kind.Account, null,
                res.getString(Str.notice_provider_bad_key_title, name),
                res.getString(Str.notice_provider_bad_key),
            )
            ProviderStatus.LIMITED -> Notice(
                id, Notice.Kind.Limit, null,
                res.getString(Str.notice_provider_limited_title, name),
                st.resetsAt?.let { res.getString(Str.notice_provider_limited, AccountWords.atClock(res, it, now)) }
                    ?: res.getString(Str.notice_provider_limited_unknown),
            )
            else -> null
        }
    }

    /**
     * The word an episode is remembered under on the device. Episodes saved before the server's protocol 2
     * hold its old state words; they are kept, so an episode already said isn't said again.
     */
    private fun storedState(state: String): String = when (state) {
        ProviderStatus.NO_CREDIT -> "no_credit"
        ProviderStatus.BAD_KEY -> "bad_key"
        ProviderStatus.LIMITED -> "limited"
        ProviderStatus.DOWN -> "down"
        else -> state
    }

    /** True the first time [episode] comes up on this device, which then remembers it (the last [KEEP] kept). */
    private fun firstTime(storage: Storage, episode: String): Boolean {
        val prefs = storage.prefs(PREFS)
        val said = (prefs.getString(NOTICED, null) ?: "").split('\n').filter { it.isNotBlank() }
        if (episode in said) return false
        val kept = (said + episode).takeLast(KEEP)
        prefs.edit().putString(NOTICED, kept.joinToString("\n")).apply()
        return true
    }
}

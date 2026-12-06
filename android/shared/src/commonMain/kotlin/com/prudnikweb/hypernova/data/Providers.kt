// Other model providers (OpenRouter, a gateway): reading their parts of the server's messages, and saying
// their trouble and balance in words, with the notices they raise (SPEC.md, section 3).
package com.prudnikweb.hypernova.data

import androidx.compose.runtime.Immutable
import org.json.JSONObject
import java.math.BigDecimal
import java.math.RoundingMode

/**
 * Whether a session a limit stopped carries on by itself: [SCHEDULED] (at [moment]), [INACTIVE], or [DUE] (the owner
 * presses Continue). [claudeDoesIt]: Claude Code decides, in its terminal. [because]: one of the server's reasons.
 */
@Immutable
data class PickUp(val condition: String, val moment: Long?, val claudeDoesIt: Boolean, val canAbort: Boolean, val canSchedule: Boolean, val because: String?) {
    val scheduled: Boolean get() = condition == SCHEDULED
    val inactive: Boolean get() = condition == INACTIVE
    val due: Boolean get() = condition == DUE

    companion object {
        const val SCHEDULED = "scheduled"
        const val INACTIVE = "inactive"
        const val DUE = "due"
    }
}

/** What's left on a provider as far as its API tells (dollars, free requests), and the last read's [trouble]. */
@Immutable
data class Credit(val leftOver: Double?, val spentToday: Double?, val freeRemaining: Int?, val freeCap: Int?, val verifiedTime: Long, val trouble: String?)

/** A key tried (or found on saving): [content] the server's own words, [llms] a custom provider's model ids. */
@Immutable
data class BackendTrial(val condition: String, val content: String, val llms: List<String>?, val credit: Credit?, val verifiedTime: Long) {
    val success: Boolean get() = condition == FINE

    companion object {
        const val FINE = "fine"
        const val KEY_REFUSED = "key_refused"
        const val CREDIT_OUT = "credit_out"
        const val CAPPED = "capped"
        const val NOTHING_THERE = "nothing_there"
        const val NO_ROUTE = "no_route"
    }
}

/** A provider as the server now has it, its check, and whether its key was dropped. */
data class BackendStored(val backend: BackendInfo, val trial: BackendTrial?, val secretCleared: Boolean)

/** The server refused a provider's address, key or name, with its own [causeWord]. */
class BackendRejected(val causeWord: String?, message: String) : StationException(message)

/** The providers' parts of the server's messages. Anything malformed reads as absent. */
object BackendDecode {
    fun trial(o: JSONObject?): BackendTrial? = lenient {
        if (o == null) return@lenient null
        val state = o.text("condition")?.takeIf { it.isNotBlank() } ?: return@lenient null
        val models = o.list("llms")?.let { a -> (0 until a.length()).map { a.optString(it) }.filter { it.isNotBlank() } }
        BackendTrial(state, o.text("content") ?: "", models, credit(o.child("credit")), o.bigNumber("verifiedTime") ?: 0L)
    }

    fun pickUp(o: JSONObject?): PickUp? = lenient {
        if (o == null) return@lenient null
        val state = o.text("condition")?.takeIf { it.isNotBlank() } ?: return@lenient null
        PickUp(state, o.bigNumber("moment")?.takeIf { it > 0 }, o.text("actor") == "claude", o.flag("canAbort"), o.flag("canSchedule"), o.text("because"))
    }

    fun credit(o: JSONObject?): Credit? = lenient {
        if (o == null) return@lenient null
        Credit(o.real("leftOver"), o.real("spentToday"), o.wholeNumber("freeRemaining"), o.wholeNumber("freeCap"), o.bigNumber("verifiedTime") ?: 0L, o.text("trouble"))
    }

    fun health(o: JSONObject?): BackendStatus? = lenient {
        if (o == null) return@lenient null
        val state = o.text("condition")?.takeIf { it.isNotBlank() } ?: return@lenient null
        BackendStatus(state, o.text("content") ?: "", o.bigNumber("beganTime"), o.bigNumber("refillTime")?.takeIf { it > 0 }, o.flag("spendCap"))
    }

    private inline fun <T> lenient(read: () -> T?): T? = try {
        read()
    } catch (e: Exception) {
        null
    }
}

/** A Claude Code session on a provider other than the subscription (a Codex session is the other agent's). */
val Chat.onOtherBackend: Boolean
    get() = backendRef != null && backendRef != LlmCatalog.SUBSCRIPTION && !codex

/** Providers' trouble and balance in words. Dollars are always US-style dollars: it's what providers bill in. */
object BackendText {
    private const val PREFS = "hypernova"
    private const val NOTICED = "providerNoticed"
    private const val KEEP = 20
    private const val SOON_MS = 300_000L
    private const val OLD_NEWS_MS = 600_000L

    fun dollarText(v: Double): String {
        if (v.isNaN() || v < 0) return "$0.00"
        if (v.isInfinite()) return "$0.00"
        return "$" + BigDecimal.valueOf(v).setScale(2, RoundingMode.HALF_UP).toPlainString()
    }

    fun healthText(res: Strings, st: BackendStatus): String = res.getString(
        when (st.condition) {
            BackendStatus.CREDIT_OUT -> if (st.spendCap) Str.backend_condition_allotment else Str.backend_condition_no_funds
            BackendStatus.KEY_REFUSED -> Str.backend_condition_invalid_secret
            BackendStatus.CAPPED -> Str.backend_condition_capped
            BackendStatus.UNREACHABLE_NOW -> Str.backend_condition_unresponsive
            else -> Str.backend_condition_misc
        },
    )

    fun yourMove(st: BackendStatus?): Boolean =
        st != null && (st.condition == BackendStatus.CREDIT_OUT || st.condition == BackendStatus.KEY_REFUSED)

    fun roomUnderCap(b: Credit?, st: BackendStatus?): Double? {
        if (b == null) return null
        if (st != null && st.condition == BackendStatus.CREDIT_OUT && !st.spendCap) return null
        return b.leftOver
    }

    fun creditText(res: Strings, b: Credit?, st: BackendStatus? = null): String? {
        if (b == null) return null
        roomUnderCap(b, st)?.let { return res.getString(Str.wallet_left, dollarText(it)) }
        val today = b.spentToday
        if (today != null && today > 0) return res.getString(Str.wallet_today, dollarText(today))
        val left = b.freeRemaining
        val limit = b.freeCap
        if (left != null && limit != null && limit > 0) return res.getString(Str.wallet_gratis, left, limit)
        if (today != null) return res.getString(Str.wallet_today, dollarText(today))
        return null
    }

    fun tail(res: Strings, p: BackendInfo, now: Long = System.currentTimeMillis()): Pair<String, Boolean>? {
        val st = p.standing ?: return creditText(res, p.credit)?.let { it to false }
        val back = st.refillTime
        if (st.condition == BackendStatus.CAPPED && back != null && back > now) {
            return res.getString(Str.backend_capped_return, IdentityText.timeText(res, back, now)) to true
        }
        return healthText(res, st) to true
    }

    fun line(res: Strings, name: String, st: BackendStatus): String = res.getString(
        when (st.condition) {
            BackendStatus.CREDIT_OUT -> if (st.spendCap) Str.backend_panel_allotment else Str.backend_panel_no_funds
            BackendStatus.KEY_REFUSED -> Str.backend_is_invalid_secret
            BackendStatus.CAPPED -> Str.backend_panel_capped
            BackendStatus.UNREACHABLE_NOW -> Str.backend_panel_unresponsive
            else -> Str.backend_panel_misc
        },
        name,
    )

    fun heading(res: Strings, name: String, st: BackendStatus?): String =
        if (st == null) res.getString(Str.stalled_backend, name) else line(res, name, st)

    fun busyWith(res: Strings, b: HoldUp, provider: BackendInfo?, now: Long = System.currentTimeMillis()): String {
        if (provider == null) return b.content
        val name = provider.name
        val r = b.pickUp
        val at = r?.moment
        return when {
            r != null && r.scheduled && at != null -> res.getString(Str.doing_backend_auto, name, IdentityText.timeText(res, at, now))
            r != null && r.due -> res.getString(Str.doing_backend_primed, name)
            provider.standing != null -> line(res, name, provider.standing)
            else -> res.getString(Str.doing_backend, name)
        }
    }

    fun worthAlert(st: BackendStatus, now: Long): Boolean {
        val back = st.refillTime
        return !(st.condition == BackendStatus.CAPPED && back != null && back - now <= SOON_MS)
    }

    fun alert(res: Strings, storage: Storage, before: BackendInfo?, after: BackendInfo, paused: Int, now: Long = System.currentTimeMillis()): Alert? {
        if (after.shipped) return null
        val name = after.name
        val id = "provider:${after.ref}"
        val old = before?.standing
        val st = after.standing
        if (st == null) {
            if (old == null || old.condition != BackendStatus.CREDIT_OUT || paused <= 0) return null
            if (!firstTime(storage, "${after.ref}:back:${old.beganTime}")) return null
            val title = if (old.spendCap) res.getString(Str.alert_backend_return_heading, name)
            else res.getString(Str.alert_backend_replying_heading, name)
            return Alert(id, Alert.Sort.Cap, null, title, res.getString(Str.alert_backend_return))
        }
        if (old != null && old.condition == st.condition && old.beganTime == st.beganTime) return null
        val since = st.beganTime
        if (since != null && now - since > OLD_NEWS_MS) return null
        if (!worthAlert(st, now)) return null
        if (!firstTime(storage, "${after.ref}:${storedState(st.condition)}:${st.beganTime}")) return null
        return when (st.condition) {
            BackendStatus.CREDIT_OUT -> Alert(
                id, Alert.Sort.Identity, null,
                if (st.spendCap) res.getString(Str.alert_backend_allotment_heading, name) else res.getString(Str.alert_backend_no_funds_heading, name),
                if (paused > 0) res.getQuantityString(Plural.alert_backend_no_funds, paused, paused) else res.getString(Str.alert_backend_no_funds_none),
            )
            BackendStatus.KEY_REFUSED -> Alert(
                id, Alert.Sort.Identity, null,
                res.getString(Str.alert_backend_invalid_secret_heading, name),
                res.getString(Str.alert_backend_invalid_secret),
            )
            BackendStatus.CAPPED -> Alert(
                id, Alert.Sort.Cap, null,
                res.getString(Str.alert_backend_capped_heading, name),
                st.refillTime?.let { res.getString(Str.alert_backend_capped, IdentityText.atTimeText(res, it, now)) }
                    ?: res.getString(Str.alert_backend_capped_unclear),
            )
            else -> null
        }
    }

    /**
     * The word an episode is remembered under on the device. Episodes saved before the server's protocol 2
     * hold its old state words; they are kept, so an episode already said isn't said again.
     */
    private fun storedState(state: String): String = when (state) {
        BackendStatus.CREDIT_OUT -> "no_credit"
        BackendStatus.KEY_REFUSED -> "bad_key"
        BackendStatus.CAPPED -> "limited"
        BackendStatus.UNREACHABLE_NOW -> "down"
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

// Modified by Leonardo Merza, 2026. See NOTICE.
package com.prudnikweb.hypernova.data

import androidx.compose.runtime.Immutable
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// ── Notices ───────────────────────────────────────────────────────────────────────────────────────

/** One thing the app tells the person. Other code decides whether it becomes a banner or an Android notification. */
@Immutable
data class Alert(
    val ref: String,
    val category: Sort,
    val chatId: String?,
    val heading: String,
    val content: String,
    val menu: Dialog? = null,
) {
    enum class Sort { Permit, Inquiry, Proposal, Pending, Done, Broke, Upgrade, Cap, Identity, Power, Later, ServerUpdateFailed }
}

/**
 * Remembers banners the person just dismissed, so the same kind of banner for the same session
 * doesn't pop straight back within [QUIET_MS]. Notices without a session are never remembered.
 */
class PutAway {
    private data class Key(val sessionId: String, val kind: Alert.Sort)

    private val dismissed = HashMap<Key, Long>()

    /** Records that [n] was dismissed at [now]. The latest dismissal (by time) counts. */
    fun put(n: Alert, now: Long) {
        val session = n.chatId ?: return
        // Forget what can no longer be quiet, so the map stays small.
        dismissed.entries.removeAll { now - it.value >= QUIET_MS }
        val key = Key(session, n.category)
        val before = dismissed[key]
        dismissed[key] = if (before == null) now else maxOf(before, now)
    }

    /** True when a notice of the same kind for the same session was dismissed less than [QUIET_MS] before [now]. */
    fun quiet(n: Alert, now: Long): Boolean {
        val session = n.chatId ?: return false
        val at = dismissed[Key(session, n.category)] ?: return false
        return now - at < QUIET_MS
    }

    companion object {
        const val QUIET_MS: Long = 30_000L
    }
}

// ── Announced once ────────────────────────────────────────────────────────────────────────────────

private const val PREFS_FILE = "hypernova"
private const val KEY_UPDATE_NOTICED = "updateNoticed"
private const val KEY_ACCOUNT_NOTICED = "accountNoticed"
private const val KEY_SERVER_UPDATE_FAIL_NOTICED = "serverUpdateFailNoticed"

/** The app's own update, as offered to the person. */
@Immutable
data class AppOffer(val release: String, val build: Int, val link: String, val server: String? = null)

/** True (and remembered) the first time an update with a version code higher than any announced before is asked about. */
fun upgradeAlerted(storage: Storage, versionCode: Int): Boolean {
    val prefs = storage.prefs(PREFS_FILE)
    if (versionCode <= prefs.getInt(KEY_UPDATE_NOTICED, 0)) return false
    prefs.edit().putInt(KEY_UPDATE_NOTICED, versionCode).apply()
    return true
}

fun upgradeAlert(res: Strings, u: AppOffer): Alert = Alert(
    ref = "update:${u.build}",
    category = Alert.Sort.Upgrade,
    chatId = null,
    heading = res.getString(Str.update_title),
    content = res.getString(Str.update_body, u.release),
)

const val SERVER_UPDATE_NOTICE: String = "server-update-failed"

/**
 * True (and remembered) when this failure differs from the last one announced for [server]: a release's
 * first failure is told once, and once more when the server gives up on it.
 */
fun serverUpdateFailNoticed(storage: Storage, server: String, f: ServerUpdate.Failure): Boolean {
    val prefs = storage.prefs(PREFS_FILE)
    val key = Servers.scoped(KEY_SERVER_UPDATE_FAIL_NOTICED, server)
    val value = "${f.tag}:${f.next == null}"
    if (prefs.getString(key, null) == value) return false
    prefs.edit().putString(key, value).apply()
    return true
}

fun serverUpdateFailedNotice(res: Strings, macName: String, f: ServerUpdate.Failure): Alert = Alert(
    ref = SERVER_UPDATE_NOTICE,
    category = Alert.Sort.ServerUpdateFailed,
    chatId = null,
    heading = macName,
    content = serverUpdateFailedText(res, f),
)

fun serverUpdateFailedText(res: Strings, f: ServerUpdate.Failure): String {
    val why = f.why?.trim()?.trimEnd('.')?.trimEnd()
    val first = if (why.isNullOrEmpty()) res.getString(Str.su_failed, f.version)
    else res.getString(Str.su_failed_why, f.version, why)
    val second = res.getString(if (f.next == null) Str.su_failed_final else Str.su_failed_again)
    return "$first $second"
}

/** True (and remembered) when [episode] differs from the last account episode announced. */
fun identityAlerted(storage: Storage, episode: String): Boolean {
    val prefs = storage.prefs(PREFS_FILE)
    if (prefs.getString(KEY_ACCOUNT_NOTICED, null) == episode) return false
    prefs.edit().putString(KEY_ACCOUNT_NOTICED, episode).apply()
    return true
}

// ── The account's words ───────────────────────────────────────────────────────────────────────────

/** The Claude subscription account's state and usage limits as short phrases. */
object IdentityText {
    const val ALERT_ID = "account"
    const val ALLOWANCE_URL = "https://claude.ai/settings/usage"
    const val UPGRADE_URL = "https://claude.ai/upgrade"
    const val CONSOLE_BILLING_URL = "https://console.anthropic.com/settings/billing"
    const val RESTRICTED_URL = "https://claude.ai/restricted"

    /** A time less than this far ahead (or already past) is "near": shown without its day. */
    private const val NEAR_MS = 20L * 60 * 60 * 1000

    // The server's words for a limit's window (protocol 2: Account.limit.window / Account.window).
    private const val WINDOW_FIVE_HOUR = "short_window"
    private const val WINDOW_SEVEN_DAY = "weekly_window"
    private const val WINDOW_MODEL = "llm_window"
    private const val WINDOW_CREDITS = "prepaid"

    private const val HIT_YOUR = "hit your "
    private const val LIMIT_SUFFIX = " limit"
    private const val HTTPS = "https://"

    private fun near(at: Long, now: Long): Boolean = at - now < NEAR_MS

    private fun capitalized(s: String): String = s.replaceFirstChar { it.uppercase() }

    fun timeText(res: Strings, at: Long, now: Long = System.currentTimeMillis()): String =
        SimpleDateFormat(res.timePattern(withDay = !near(at, now)), Locale.getDefault()).format(Date(at))

    fun atTimeText(res: Strings, at: Long, now: Long = System.currentTimeMillis()): String {
        val time = timeText(res, at, now)
        return if (near(at, now)) res.getString(Str.at_clock, time) else time
    }

    /** A limit's name: Claude Code's own label when it gave one, else a name by its window. */
    fun caption(res: Strings, limit: Identity.Cap?): String {
        val own = limit?.caption?.trim().orEmpty()
        if (own.isNotEmpty()) return capitalized(own)
        return res.getString(
            when (limit?.bucket) {
                WINDOW_SEVEN_DAY -> Str.limit_weekly
                WINDOW_MODEL -> Str.limit_model
                WINDOW_CREDITS -> Str.limit_credits
                else -> Str.limit_session
            }
        )
    }

    /** The name of the limit holding a session blocked by [b]. */
    fun caption(res: Strings, b: HoldUp, account: Identity): String {
        val limit = account.cap
        if (limit != null && (b.cause == HoldUp.LLM) == (limit.bucket == WINDOW_MODEL)) return caption(res, limit)
        val at = b.content.indexOf(HIT_YOUR)
        if (at >= 0) {
            val rest = b.content.substring(at + HIT_YOUR.length)
            val dot = rest.indexOf('·')
            val words = (if (dot >= 0) rest.substring(0, dot) else rest).trim()
            if (words.isNotEmpty()) return capitalized(words)
        }
        return res.getString(if (b.cause == HoldUp.LLM) Str.limit_model else Str.limit_session)
    }

    /** Which model a per-model limit stops ("haiku limit" → "Haiku"), or null. */
    fun llm(limit: Identity.Cap?): String? {
        if (limit == null || limit.bucket != WINDOW_MODEL) return null
        val label = limit.caption?.trim() ?: return null
        if (!label.endsWith(LIMIT_SUFFIX, ignoreCase = true)) return null
        val name = label.dropLast(LIMIT_SUFFIX.length).trim()
        return if (name.isEmpty()) null else capitalized(name)
    }

    /** The first `https://` address in [text], without trailing `.`, `)` or `,`; [fallback] when there is none. */
    fun safeUrl(text: String?, fallback: String): String {
        if (text == null) return fallback
        var from = 0
        while (true) {
            val start = text.indexOf(HTTPS, from)
            if (start < 0) return fallback
            var end = start
            while (end < text.length && !text[end].isWhitespace()) end++
            val address = text.substring(start, end).trimEnd('.', ')', ',')
            if (address.length > HTTPS.length) return address
            from = start + HTTPS.length
        }
    }

    /** What a stuck session's card says: a short lower-case phrase. */
    fun busyWith(
        res: Strings,
        b: HoldUp,
        account: Identity,
        provider: String?,
        now: Long = System.currentTimeMillis(),
        p: BackendInfo? = null,
    ): String = when (b.cause) {
        HoldUp.CAP, HoldUp.LLM -> {
            val l = caption(res, b, account).lowercase()
            val auto = b.wakeTime
            val resets = b.refillTime
            when {
                b.pickUp?.due == true -> res.getString(Str.activity_limit_ready, l)
                auto != null && auto > now -> res.getString(Str.activity_limit_auto, l, timeText(res, auto, now))
                resets != null && resets > now -> res.getString(Str.activity_limit, l, timeText(res, resets, now))
                b.cause == HoldUp.LLM && resets == null -> res.getString(Str.activity_model_unavailable)
                else -> res.getString(Str.activity_limit_paused, l)
            }
        }
        HoldUp.SIGNED_OUT -> res.getString(Str.activity_signed_out)
        HoldUp.SIGNED_IN -> res.getString(Str.activity_signed_in)
        HoldUp.PLAN_ABSENT -> res.getString(Str.activity_no_plan)
        HoldUp.PAUSED_NOW -> res.getString(Str.activity_on_hold)
        HoldUp.CREDIT_OUT -> res.getString(Str.activity_no_credit)
        else -> when {
            p != null -> BackendText.busyWith(res, b, p, now)
            provider != null -> res.getString(Str.activity_provider, provider)
            else -> b.content
        }
    }

    /** One line for the always-on notification, or null when the account needs no words. */
    fun heading(
        res: Strings,
        account: Identity,
        usage: Allowance,
        macName: String,
        now: Long = System.currentTimeMillis(),
        both: Boolean = false,
    ): String? {
        fun until(name: String, reset: Long): String =
            res.getString(if (both) Str.headline_limit_claude else Str.headline_limit, name, timeText(res, reset, now))

        when (account.condition) {
            Identity.SIGNED_OUT ->
                return res.getString(if (both) Str.headline_signed_out_claude else Str.headline_signed_out, macName)
            Identity.PLAN_ABSENT -> return res.getString(Str.headline_no_plan)
            Identity.PAUSED_NOW -> return res.getString(if (both) Str.headline_on_hold_claude else Str.headline_on_hold)
            Identity.CREDIT_OUT -> return res.getString(if (both) Str.headline_no_credit_claude else Str.headline_no_credit)
            Identity.CAPPED -> if (account.cap?.onCredits == true) return null
        }
        val resting = account.capNow(now)
        val restingReset = resting?.refillTime
        if (resting != null && restingReset != null && resting.bucket == WINDOW_SEVEN_DAY) {
            return until(caption(res, resting), restingReset)
        }
        if (usage.weekCapped && usage.weeklyRefillTime > now) {
            return until(res.getString(Str.limit_weekly), usage.weeklyRefillTime)
        }
        if (resting != null && restingReset != null && resting.bucket == WINDOW_FIVE_HOUR) {
            return until(caption(res, resting), restingReset)
        }
        if (usage.capped && usage.shortRefillTime > now) {
            return until(res.getString(Str.limit_session), usage.shortRefillTime)
        }
        if (resting != null && restingReset != null) {
            return until(caption(res, resting), restingReset)
        }
        return null
    }

    /** The banner for a new account episode, or null when the account's state needs none. */
    fun alert(
        res: Strings,
        account: Identity,
        macName: String,
        now: Long = System.currentTimeMillis(),
        both: Boolean = false,
    ): Alert? {
        fun make(kind: Alert.Sort, text: String) =
            Alert(ref = ALERT_ID, category = kind, chatId = null, heading = macName, content = text)

        return when (account.condition) {
            Identity.SIGNED_OUT ->
                make(Alert.Sort.Identity, res.getString(if (both) Str.notice_signed_out_both else Str.notice_signed_out))
            Identity.PLAN_ABSENT -> make(Alert.Sort.Identity, res.getString(Str.notice_no_plan))
            Identity.PAUSED_NOW ->
                make(Alert.Sort.Identity, res.getString(if (both) Str.notice_on_hold_both else Str.notice_on_hold))
            Identity.CREDIT_OUT ->
                make(Alert.Sort.Identity, res.getString(if (both) Str.notice_no_credit_both else Str.notice_no_credit))
            Identity.CAPPED -> {
                val limit = account.capNow(now)
                if (limit == null || limit.onCredits) return null
                val name = caption(res, limit)
                val auto = limit.wakeTime
                val autoAhead = auto != null && auto > now
                val time = if (autoAhead) auto else limit.refillTime
                val text = when {
                    time == null -> name
                    limit.bucket == WINDOW_MODEL -> res.getString(Str.notice_model, name, atTimeText(res, time, now))
                    autoAhead -> res.getString(Str.notice_limit_auto, name, atTimeText(res, time, now))
                    else -> res.getString(Str.notice_limit, name, atTimeText(res, time, now))
                }
                make(Alert.Sort.Cap, text)
            }
            else -> null
        }
    }
}

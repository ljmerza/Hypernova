// Modified by Leonardo Merza, 2026. See NOTICE.
package com.prudnikweb.hypernova.data

import androidx.compose.runtime.Immutable
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// ── Notices ───────────────────────────────────────────────────────────────────────────────────────

/** One thing the app tells the person. Other code decides whether it becomes a banner or an Android notification. */
@Immutable
data class Notice(
    val id: String,
    val kind: Kind,
    val sessionId: String?,
    val title: String,
    val text: String,
    val menu: TermMenu? = null,
) {
    enum class Kind { Approval, Question, Plan, Waiting, Finished, Error, Update, Limit, Account, Power, Later, ServerUpdateFailed }
}

/**
 * Remembers banners the person just dismissed, so the same kind of banner for the same session
 * doesn't pop straight back within [QUIET_MS]. Notices without a session are never remembered.
 */
class PutAway {
    private data class Key(val sessionId: String, val kind: Notice.Kind)

    private val dismissed = HashMap<Key, Long>()

    /** Records that [n] was dismissed at [now]. The latest dismissal (by time) counts. */
    fun put(n: Notice, now: Long) {
        val session = n.sessionId ?: return
        // Forget what can no longer be quiet, so the map stays small.
        dismissed.entries.removeAll { now - it.value >= QUIET_MS }
        val key = Key(session, n.kind)
        val before = dismissed[key]
        dismissed[key] = if (before == null) now else maxOf(before, now)
    }

    /** True when a notice of the same kind for the same session was dismissed less than [QUIET_MS] before [now]. */
    fun quiet(n: Notice, now: Long): Boolean {
        val session = n.sessionId ?: return false
        val at = dismissed[Key(session, n.kind)] ?: return false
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
data class AppUpdate(val versionName: String, val versionCode: Int, val url: String, val server: String? = null)

/** True (and remembered) the first time an update with a version code higher than any announced before is asked about. */
fun updateNoticed(storage: Storage, versionCode: Int): Boolean {
    val prefs = storage.prefs(PREFS_FILE)
    if (versionCode <= prefs.getInt(KEY_UPDATE_NOTICED, 0)) return false
    prefs.edit().putInt(KEY_UPDATE_NOTICED, versionCode).apply()
    return true
}

fun updateNotice(res: Strings, u: AppUpdate): Notice = Notice(
    id = "update:${u.versionCode}",
    kind = Notice.Kind.Update,
    sessionId = null,
    title = res.getString(Str.update_title),
    text = res.getString(Str.update_body, u.versionName),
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

fun serverUpdateFailedNotice(res: Strings, macName: String, f: ServerUpdate.Failure): Notice = Notice(
    id = SERVER_UPDATE_NOTICE,
    kind = Notice.Kind.ServerUpdateFailed,
    sessionId = null,
    title = macName,
    text = serverUpdateFailedText(res, f),
)

fun serverUpdateFailedText(res: Strings, f: ServerUpdate.Failure): String {
    val why = f.why?.trim()?.trimEnd('.')?.trimEnd()
    val first = if (why.isNullOrEmpty()) res.getString(Str.su_failed, f.version)
    else res.getString(Str.su_failed_why, f.version, why)
    val second = res.getString(if (f.next == null) Str.su_failed_final else Str.su_failed_again)
    return "$first $second"
}

/** True (and remembered) when [episode] differs from the last account episode announced. */
fun accountNoticed(storage: Storage, episode: String): Boolean {
    val prefs = storage.prefs(PREFS_FILE)
    if (prefs.getString(KEY_ACCOUNT_NOTICED, null) == episode) return false
    prefs.edit().putString(KEY_ACCOUNT_NOTICED, episode).apply()
    return true
}

// ── The account's words ───────────────────────────────────────────────────────────────────────────

/** The Claude subscription account's state and usage limits as short phrases. */
object AccountWords {
    const val NOTICE_ID = "account"
    const val USAGE_URL = "https://claude.ai/settings/usage"
    const val RENEW_URL = "https://claude.ai/upgrade"
    const val API_BILLING_URL = "https://console.anthropic.com/settings/billing"
    const val HOLD_URL = "https://claude.ai/restricted"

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

    fun clock(res: Strings, at: Long, now: Long = System.currentTimeMillis()): String =
        SimpleDateFormat(res.timePattern(withDay = !near(at, now)), Locale.getDefault()).format(Date(at))

    fun atClock(res: Strings, at: Long, now: Long = System.currentTimeMillis()): String {
        val time = clock(res, at, now)
        return if (near(at, now)) res.getString(Str.at_clock, time) else time
    }

    /** A limit's name: Claude Code's own label when it gave one, else a name by its window. */
    fun label(res: Strings, limit: Account.Limit?): String {
        val own = limit?.label?.trim().orEmpty()
        if (own.isNotEmpty()) return capitalized(own)
        return res.getString(
            when (limit?.window) {
                WINDOW_SEVEN_DAY -> Str.limit_weekly
                WINDOW_MODEL -> Str.limit_model
                WINDOW_CREDITS -> Str.limit_credits
                else -> Str.limit_session
            }
        )
    }

    /** The name of the limit holding a session blocked by [b]. */
    fun label(res: Strings, b: Blocked, account: Account): String {
        val limit = account.limit
        if (limit != null && (b.kind == Blocked.MODEL) == (limit.window == WINDOW_MODEL)) return label(res, limit)
        val at = b.text.indexOf(HIT_YOUR)
        if (at >= 0) {
            val rest = b.text.substring(at + HIT_YOUR.length)
            val dot = rest.indexOf('·')
            val words = (if (dot >= 0) rest.substring(0, dot) else rest).trim()
            if (words.isNotEmpty()) return capitalized(words)
        }
        return res.getString(if (b.kind == Blocked.MODEL) Str.limit_model else Str.limit_session)
    }

    /** Which model a per-model limit stops ("haiku limit" → "Haiku"), or null. */
    fun model(limit: Account.Limit?): String? {
        if (limit == null || limit.window != WINDOW_MODEL) return null
        val label = limit.label?.trim() ?: return null
        if (!label.endsWith(LIMIT_SUFFIX, ignoreCase = true)) return null
        val name = label.dropLast(LIMIT_SUFFIX.length).trim()
        return if (name.isEmpty()) null else capitalized(name)
    }

    /** The first `https://` address in [text], without trailing `.`, `)` or `,`; [fallback] when there is none. */
    fun link(text: String?, fallback: String): String {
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
    fun activity(
        res: Strings,
        b: Blocked,
        account: Account,
        provider: String?,
        now: Long = System.currentTimeMillis(),
        p: Provider? = null,
    ): String = when (b.kind) {
        Blocked.LIMIT, Blocked.MODEL -> {
            val l = label(res, b, account).lowercase()
            val auto = b.autoResumeAt
            val resets = b.resetsAt
            when {
                b.resume?.ready == true -> res.getString(Str.activity_limit_ready, l)
                auto != null && auto > now -> res.getString(Str.activity_limit_auto, l, clock(res, auto, now))
                resets != null && resets > now -> res.getString(Str.activity_limit, l, clock(res, resets, now))
                b.kind == Blocked.MODEL && resets == null -> res.getString(Str.activity_model_unavailable)
                else -> res.getString(Str.activity_limit_paused, l)
            }
        }
        Blocked.LOGGED_OUT -> res.getString(Str.activity_signed_out)
        Blocked.SIGNED_IN -> res.getString(Str.activity_signed_in)
        Blocked.NO_SUBSCRIPTION -> res.getString(Str.activity_no_plan)
        Blocked.ON_HOLD -> res.getString(Str.activity_on_hold)
        Blocked.NO_CREDIT -> res.getString(Str.activity_no_credit)
        else -> when {
            p != null -> ProviderWords.activity(res, b, p, now)
            provider != null -> res.getString(Str.activity_provider, provider)
            else -> b.text
        }
    }

    /** One line for the always-on notification, or null when the account needs no words. */
    fun headline(
        res: Strings,
        account: Account,
        usage: Usage,
        macName: String,
        now: Long = System.currentTimeMillis(),
        both: Boolean = false,
    ): String? {
        fun until(name: String, reset: Long): String =
            res.getString(if (both) Str.headline_limit_claude else Str.headline_limit, name, clock(res, reset, now))

        when (account.state) {
            Account.LOGGED_OUT ->
                return res.getString(if (both) Str.headline_signed_out_claude else Str.headline_signed_out, macName)
            Account.NO_SUBSCRIPTION -> return res.getString(Str.headline_no_plan)
            Account.ON_HOLD -> return res.getString(if (both) Str.headline_on_hold_claude else Str.headline_on_hold)
            Account.NO_CREDIT -> return res.getString(if (both) Str.headline_no_credit_claude else Str.headline_no_credit)
            Account.LIMITED -> if (account.limit?.usingCredits == true) return null
        }
        val resting = account.resting(now)
        val restingReset = resting?.resetsAt
        if (resting != null && restingReset != null && resting.window == WINDOW_SEVEN_DAY) {
            return until(label(res, resting), restingReset)
        }
        if (usage.weekLimited && usage.sevenDayResetAt > now) {
            return until(res.getString(Str.limit_weekly), usage.sevenDayResetAt)
        }
        if (resting != null && restingReset != null && resting.window == WINDOW_FIVE_HOUR) {
            return until(label(res, resting), restingReset)
        }
        if (usage.limited && usage.fiveHourResetAt > now) {
            return until(res.getString(Str.limit_session), usage.fiveHourResetAt)
        }
        if (resting != null && restingReset != null) {
            return until(label(res, resting), restingReset)
        }
        return null
    }

    /** The banner for a new account episode, or null when the account's state needs none. */
    fun notice(
        res: Strings,
        account: Account,
        macName: String,
        now: Long = System.currentTimeMillis(),
        both: Boolean = false,
    ): Notice? {
        fun make(kind: Notice.Kind, text: String) =
            Notice(id = NOTICE_ID, kind = kind, sessionId = null, title = macName, text = text)

        return when (account.state) {
            Account.LOGGED_OUT ->
                make(Notice.Kind.Account, res.getString(if (both) Str.notice_signed_out_both else Str.notice_signed_out))
            Account.NO_SUBSCRIPTION -> make(Notice.Kind.Account, res.getString(Str.notice_no_plan))
            Account.ON_HOLD ->
                make(Notice.Kind.Account, res.getString(if (both) Str.notice_on_hold_both else Str.notice_on_hold))
            Account.NO_CREDIT ->
                make(Notice.Kind.Account, res.getString(if (both) Str.notice_no_credit_both else Str.notice_no_credit))
            Account.LIMITED -> {
                val limit = account.resting(now)
                if (limit == null || limit.usingCredits) return null
                val name = label(res, limit)
                val auto = limit.autoResumeAt
                val autoAhead = auto != null && auto > now
                val time = if (autoAhead) auto else limit.resetsAt
                val text = when {
                    time == null -> name
                    limit.window == WINDOW_MODEL -> res.getString(Str.notice_model, name, atClock(res, time, now))
                    autoAhead -> res.getString(Str.notice_limit_auto, name, atClock(res, time, now))
                    else -> res.getString(Str.notice_limit, name, atClock(res, time, now))
                }
                make(Notice.Kind.Limit, text)
            }
            else -> null
        }
    }
}

// Modified by Leonardo Merza, 2026. See NOTICE.
// Pairing: a pairing and a pairing link, reading links, keeping the pairing on the device, and pairing itself
// (`POST /api/link-phone`, SPEC.md's `POST /v1/pair`). SPEC.md, "Pairing.kt"; the security rules referred to below are SPEC.md's SECURITY section.
package com.prudnikweb.hypernova.data

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.CancellationException
import org.json.JSONObject
import java.net.URLDecoder
import java.util.UUID

/**
 * A server this device is paired with. [secret] is a secret; [pinnedAt] is only ever set by [Enroller.enrol] when the
 * answer came over the pinned listener (rule 9) and is never stored.
 */
@Immutable
data class Enrolment(
    val address: String,
    val secret: String,
    val computerName: String,
    val computerId: String?,
    val phoneId: String?,
    val certHash: String? = null,
    val localnetAddresses: List<String> = emptyList(),
    val localnetPort: Int = LocalNetFacts.USUAL_PORT,
    val pinnedAt: String? = null,
) {
    /** Rule 1: the name only, never the token, the fingerprint or the addresses. */
    override fun toString(): String = "Pairing($computerName)"
}

/** What a pairing link carries. [passcode] is a secret. */
@Immutable
data class EnrolUrl(
    val address: String,
    val passcode: String,
    val computerName: String,
    val certHash: String? = null,
    val localNet: List<String> = emptyList(),
    val localnetPort: Int = LocalNetFacts.USUAL_PORT,
) {
    /** The link names a listener: a fingerprint and at least one address. */
    val hasLocalnet: Boolean
        get() = certHash != null && localNet.isNotEmpty()

    /** Every place [Enroller.enrol] may send [passcode], in the order it tries them, as `host:port`. */
    val places: List<String>
        get() {
            val out = ArrayList<String>()
            if (hasLocalnet) for (a in localNet) out += EnrolUrls.place(LaneRules.urlFor(a, localnetPort))
            out += EnrolUrls.place(address)
            return out.distinct()
        }

    /** Rule 1: the name only, never the code, the fingerprint or the addresses. */
    override fun toString(): String = "PairLink($computerName)"
}

/** Reading the app's links. */
object EnrolUrls {
    const val URL_HOST = "hypernova.observer"

    enum class Sort { Enrol }

    private const val APP_SCHEME = "hypernova"
    private const val APP_HOST = "pair"
    private const val MAX_NAME = 60

    /** Rule 4: hosts that are the upstream link domain, never a server. */
    private val UPSTREAM = setOf(URL_HOST, "api.$URL_HOST")

    private val SCHEME = Regex("^[A-Za-z][A-Za-z0-9+.-]*$")
    private val OLD_LINK = Regex("(?i)https://hypernova\\.observer/pair#\\S*")
    private val APP_LINK = Regex("(?i)hypernova://\\S*")
    private val INTENT_LINK = Regex("(?i)intent://pair\\S*")
    private val WEB_LINK = Regex("(?i)(https?)://([^/\\s?#@]+)/pair\\?\\S*")
    private val HEX64 = Regex("^[0-9a-fA-F]{64}$")
    private val DIGITS = Regex("^[0-9]{1,5}$")

    /** Which of the app's own links [uri] is: `hypernova://pair` with no path, or null. */
    fun sortOf(uri: String?): Sort? {
        val s = uri?.trim() ?: return null
        val sep = s.indexOf("://")
        if (sep <= 0) return null
        val scheme = s.substring(0, sep)
        if (!SCHEME.matches(scheme) || !scheme.equals(APP_SCHEME, ignoreCase = true)) return null
        val rest = s.substring(sep + 3)
        val authorityEnd = firstOf(rest, "/?#")
        if (!rest.substring(0, authorityEnd).equals(APP_HOST, ignoreCase = true)) return null
        val afterAuthority = rest.substring(authorityEnd)
        val path = afterAuthority.substring(0, firstOf(afterAuthority, "?#"))
        if (path.isNotEmpty() && path != "/") return null
        return Sort.Enrol
    }

    /** A pairing link found in [text], words around it allowed; null when there is none or it fails its checks. */
    fun read(text: String?): EnrolUrl? {
        val t = text?.trim() ?: return null
        if (t.isEmpty()) return null
        OLD_LINK.find(t)?.let { m ->
            // Rule 4: the upstream domain is never an address; the details are in the fragment.
            return appParams(pairs(m.value.substringAfter('#')))
        }
        APP_LINK.find(t)?.let { m -> return appLink(m.value) }
        INTENT_LINK.find(t)?.let { m ->
            var s = m.value
            val cut = s.indexOf("#Intent", ignoreCase = true)
            if (cut >= 0) s = s.substring(0, cut)
            s = when {
                s.startsWith("intent://") -> "hypernova://" + s.substring("intent://".length)
                s.startsWith("INTENT://") -> "hypernova://" + s.substring("INTENT://".length)
                else -> s
            }
            return appLink(s)
        }
        WEB_LINK.find(t)?.let { m -> return webLink(m) }
        return null
    }

    /** One line, no control or format characters, at most 60 UTF-16 units. */
    fun cleanName(raw: String): String {
        val sb = StringBuilder(raw.length)
        var space = false
        for (c in raw) {
            when {
                Character.isWhitespace(c) || Character.isSpaceChar(c) -> space = true
                Character.isISOControl(c) || Character.getType(c) == Character.FORMAT.toInt() -> Unit
                else -> {
                    if (space && sb.isNotEmpty()) sb.append(' ')
                    space = false
                    sb.append(c)
                }
            }
        }
        // Leading spaces were never written and trailing ones are dropped: the result is already trimmed.
        return sb.toString().trim().take(MAX_NAME)
    }

    /** [url]'s `host:port` as a connection reads it; else [cleanName] of what follows its `://`. */
    fun place(url: String): String {
        val o = LaneRules.siteOf(url)
        if (o != null && o.listenOn >= 0) return "${bracketed(o.hostname)}:${o.listenOn}"
        val i = url.indexOf("://")
        return cleanName(if (i >= 0) url.substring(i + 3) else url)
    }

    /** The query of [raw] (after its first `?`, before any `#`) as a map in first-appearance order. */
    fun fields(raw: String): Map<String, String> {
        val q = raw.indexOf('?')
        if (q < 0) return emptyMap()
        return pairs(raw.substring(q + 1).substringBefore('#'))
    }

    /** The base URL a new pairing keeps (see SPEC.md, `keptBase`). */
    fun keptBase(link: EnrolUrl, winner: String?): String {
        if (winner == null) return link.address
        if (link.address.trim().startsWith("https://", ignoreCase = true)) return link.address
        return LaneRules.urlFor(winner, link.localnetPort)
    }

    // ---- internals ------------------------------------------------------------------------------

    private fun firstOf(s: String, chars: String): Int {
        for (i in s.indices) if (s[i] in chars) return i
        return s.length
    }

    private fun bracketed(host: String) = if (host.contains(':') && !host.startsWith("[")) "[$host]" else host

    private fun pairs(qs: String): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        for (piece in qs.split('&')) {
            if (piece.isEmpty()) continue
            val eq = piece.indexOf('=')
            val k = decode(if (eq >= 0) piece.substring(0, eq) else piece)
            val v = if (eq >= 0) decode(piece.substring(eq + 1)) else ""
            if (!out.containsKey(k)) out[k] = v
        }
        return out
    }

    private fun decode(s: String): String = try {
        URLDecoder.decode(s, "UTF-8")
    } catch (e: Exception) {
        s
    }

    /** A host (brackets and a trailing dot aside, any letter case) of the upstream link domain (rule 4). */
    private fun isUpstream(host: String): Boolean =
        LaneRules.normalHost(host).trimEnd('.') in UPSTREAM

    /** The host of a URL's authority as written: `[v6]` through its bracket, else up to the first `:`. */
    private fun hostOfAuthority(authority: String): String {
        val a = authority.substringAfterLast('@')
        if (a.startsWith("[")) {
            val end = a.indexOf(']')
            return if (end >= 0) a.substring(0, end + 1) else a
        }
        return a.substringBefore(':')
    }

    /** The app link `hypernova://pair?…`: its scheme and host checked, then its query. */
    private fun appLink(s: String): EnrolUrl? {
        val sep = s.indexOf("://")
        if (sep <= 0 || !s.substring(0, sep).equals(APP_SCHEME, ignoreCase = true)) return null
        val rest = s.substring(sep + 3)
        val authority = rest.substring(0, firstOf(rest, "/?#"))
        if (authority.contains('@') || !authority.substringBefore(':').equals(APP_HOST, ignoreCase = true)) return null
        return appParams(fields(s))
    }

    /** The app link's parameters (also an older link's fragment). */
    private fun appParams(q: Map<String, String>): EnrolUrl? {
        val v = q["v"]
        if (v != null && v.trim() != "1") return null
        val base = q["u"]?.trim()?.trimEnd('/') ?: return null
        if (!base.startsWith("https://") && !base.startsWith("http://")) return null
        val authority = base.substringAfter("://").let { it.substring(0, firstOf(it, "/?#")) }
        val host = hostOfAuthority(authority)
        if (isUpstream(host)) return null // rule 4: never an address
        val code = q["c"]?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val name = q["n"]?.let(::cleanName)?.takeIf { it.isNotEmpty() }
            ?: cleanName(host).takeIf { it.isNotEmpty() }
            ?: "Mac"
        return withListener(EnrolUrl(base, code, name), q)
    }

    /** The server's own pairing page `http(s)://<host>[:port]/pair?…`. */
    private fun webLink(m: MatchResult): EnrolUrl? {
        val scheme = m.groupValues[1].lowercase()
        val authority = m.groupValues[2]
        val host = hostOfAuthority(authority)
        if (host.isEmpty() || isUpstream(host)) return null // rule 4
        val q = fields(m.value)
        val code = q["c"]?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val u = q["u"]?.trim()?.trimEnd('/')
        val base = if (u != null && (u.startsWith("https://") || u.startsWith("http://"))) {
            val uHost = hostOfAuthority(u.substringAfter("://").let { it.substring(0, firstOf(it, "/?#")) })
            if (uHost.isEmpty() || isUpstream(uHost)) return null // rule 4
            u
        } else {
            "$scheme://$authority"
        }
        val name = q["n"]?.let(::cleanName)?.takeIf { it.isNotEmpty() }
            ?: cleanName(host.substringBefore('.')).takeIf { it.isNotEmpty() }
            ?: "Mac"
        return withListener(EnrolUrl(base, code, name), q)
    }

    /** Rule 5: `fp`, `lan` and `lp` only together, and only with a real fingerprint. */
    private fun withListener(link: EnrolUrl, q: Map<String, String>): EnrolUrl {
        val fp = q["fp"]?.trim()?.takeIf { HEX64.matches(it) }?.lowercase() ?: return link
        val lan = q["lan"].orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }
        val lp = q["lp"]?.trim()?.takeIf { DIGITS.matches(it) }?.toInt()?.takeIf { it in 1..65535 } ?: LocalNetFacts.USUAL_PORT
        return link.copy(certHash = fp, localNet = lan, localnetPort = lp)
    }
}

/** The first server's pairing and the app's few preferences, in `storage.prefs("hypernova")`. */
class EnrolmentStore(storage: Storage) : LegacyPairing {
    private val prefs: Prefs = storage.prefs(PREFS)

    val servers: ServerBook = ServerBook(PrefsKeyValue(prefs), this)

    init {
        if (prefs.contains(DEMO)) prefs.edit().remove(DEMO).apply()
    }

    override fun load(): Enrolment? {
        val base = prefs.getString(BASE, null)?.takeIf { it.isNotEmpty() } ?: return null
        val token = prefs.getString(TOKEN, null)?.takeIf { it.isNotEmpty() } ?: return null
        return Enrolment(
            address = base,
            secret = token,
            computerName = prefs.getString(NAME, null) ?: "Mac",
            computerId = prefs.getString(MAC_ID, null),
            phoneId = prefs.getString(DEVICE_ID, null),
            certHash = prefs.getString(FINGERPRINT, null),
            localnetAddresses = prefs.getString(LAN, null).orEmpty().split(',').filter { it.isNotEmpty() },
            localnetPort = try {
                prefs.getInt(LAN_PORT, LocalNetFacts.USUAL_PORT)
            } catch (e: Exception) {
                LocalNetFacts.USUAL_PORT
            },
            pinnedAt = null, // rule 9: never stored, never loaded
        )
    }

    /** Every key of the pairing in one edit; [Enrolment.pinnedAt] is never written (rule 9). */
    override fun save(p: Enrolment) {
        val e = prefs.edit()
        e.string(BASE, p.address)
        e.string(TOKEN, p.secret)
        e.string(NAME, p.computerName)
        e.string(MAC_ID, p.computerId)
        e.string(DEVICE_ID, p.phoneId)
        e.string(FINGERPRINT, p.certHash)
        e.string(LAN, p.localnetAddresses.joinToString(","))
        e.putInt(LAN_PORT, p.localnetPort)
        e.apply()
    }

    override fun clear() {
        val e = prefs.edit()
        for (k in PAIRING_KEYS + LEGACY_KEYS) e.remove(k)
        e.apply()
    }

    var detached: Boolean
        get() = prefs.getBoolean(BACKGROUND, true)
        set(v) = prefs.edit().putBoolean(BACKGROUND, v).apply()

    var askedForAlerts: Boolean
        get() = prefs.getBoolean(ASKED, false)
        set(v) = prefs.edit().putBoolean(ASKED, v).apply()

    private fun PrefsEditor.string(key: String, value: String?) {
        if (value == null) remove(key) else putString(key, value)
    }

    internal companion object {
        const val PREFS = "hypernova"
        const val BASE = "baseUrl"
        const val TOKEN = "token"
        const val NAME = "macName"
        const val MAC_ID = "macId"
        const val DEVICE_ID = "deviceId"
        const val FINGERPRINT = "fingerprint"
        const val LAN = "lan"
        const val LAN_PORT = "lanPort"
        const val BACKGROUND = "background"
        const val ASKED = "askedNotifications"
        const val DEMO = "demo"
        val PAIRING_KEYS = listOf(BASE, TOKEN, NAME, MAC_ID, DEVICE_ID, FINGERPRINT, LAN, LAN_PORT)
        val LEGACY_KEYS = listOf("tailnetName", "tailnetIp", "tailnetUrl", "tailnetAccount", "controlUrl", "controlConfirmed")
    }
}

/** Pairing itself. */
object Enroller {
    private const val INSTALL_ID = "installId"
    private const val PATH = "/api/link-phone"
    private const val TOO_MANY_TRIES = "attempts_used_up"
    private const val LISTENER_TIMEOUT_MS = 6_000L
    private val INSTALL_SHAPE = Regex("^[A-Za-z0-9_-]{8,64}$")

    /** This install's stable id, kept with the app's data (not with a pairing). */
    fun copyId(storage: Storage): String {
        val prefs = storage.prefs(EnrolmentStore.PREFS)
        val kept = prefs.getString(INSTALL_ID, null)
        if (kept != null && INSTALL_SHAPE.matches(kept)) return kept
        val id = UUID.randomUUID().toString()
        prefs.edit().putString(INSTALL_ID, id).apply()
        return id
    }

    /** Pairs with the server [link] names (SPEC.md, `pair`; rules 2, 3, 6 to 10). */
    suspend fun enrol(platform: Platform, link: EnrolUrl): Enrolment {
        // Rule 2: the code is named to the debug log before anything travels; one developer-log line.
        DebugScrub.remember(link.passcode)
        platform.log.d("Hypernova", "pair: base=${link.address} lan=${link.hasLocalnet}")

        // Rule 3: the code goes only in this body, only by POST /api/link-phone. Built once, and only when a route has
        // passed the version check, so a server that speaks another protocol leaves nothing stored (not even the
        // install id).
        val body by lazy {
            JSONObject()
                .put("passcode", link.passcode)
                .put("phoneName", platform.device.name)
                .put("llm", platform.device.model)
                .put("appRelease", platform.appInfo.versionName)
                .put("appCopyRef", copyId(platform.storage))
                .toString()
        }

        var answer: JSONObject? = null
        var winner: String? = null

        if (link.hasLocalnet) {
            val fp = link.certHash!!
            // Rule 6: pinned to the link's fingerprint, presenting nothing.
            val client = AnchoredTls.http(fp, identity = null)
            val answers = java.util.concurrent.ConcurrentHashMap<String, JSONObject>()
            val refusals = java.util.concurrent.ConcurrentLinkedQueue<CallerException>()
            val outdated = java.util.concurrent.atomic.AtomicReference<CallerException?>(null)
            winner = LaneRules.pick(link.localNet.distinct(), timeoutMs = LISTENER_TIMEOUT_MS) { address ->
                val api = Caller(link.address, token = null, fixed = HttpLane(LaneRules.urlFor(address, link.localnetPort), LaneKind.Near, client))
                try {
                    checkWire(api)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val a = Http.problemOf(e)
                    if (!isOutdated(a)) return@pick false // this address failed: silence, never a refusal
                    outdated.compareAndSet(null, a)
                    return@pick true // final: ends the race at once
                }
                try {
                    answers[address] = api.send(PATH, JSONObject(body))
                    true
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val r = refused(e)
                    when {
                        // An outdated answer is final: it ends the race at once (no other address goes on).
                        isOutdated(r) -> { outdated.compareAndSet(null, r); true }
                        r.issue == Issue.CodeSpent || r.causeWord == TOO_MANY_TRIES -> { refusals.add(r); false }
                        else -> false
                    }
                }
            }
            outdated.get()?.let { throw it }
            if (winner != null) {
                answer = answers[winner]
            } else {
                // Rule 7: a refusal from the listener is final.
                refusals.peek()?.let { throw it }
            }
        }

        if (answer == null) {
            winner = null
            // Rule 8: the listener isn't tried twice.
            if (link.hasLocalnet && LaneRules.isListener(link.address, link.localNet, link.localnetPort)) {
                throw CallerException(Issue.NoRoute)
            }
            // Rule 3 (b): the base URL exactly as given, on a route of its own (never OpenLanes).
            val api = Caller(link.address, token = null, fixed = HttpLane.far(link.address))
            try {
                checkWire(api)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // The version check failed: never "the code is no good", since the code wasn't sent.
                val a = Http.problemOf(e)
                throw if (isOutdated(a)) a else failedOverBase(a, link)
            }
            answer = try {
                api.send(PATH, JSONObject(body))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val r = refused(e)
                throw if (isOutdated(r)) r else failedOverBase(r, link)
            }
        }

        val token = answer.text("secret")?.takeIf { it.isNotEmpty() }
            ?: throw CallerException(Issue.HostFault, 200, "no_token")
        DebugScrub.remember(token)
        val mac = answer.child("computer")
        val name = mac?.text("handle")?.let(EnrolUrls::cleanName)?.takeIf { it.isNotEmpty() } ?: link.computerName
        return Enrolment(
            address = EnrolUrls.keptBase(link, winner),
            secret = token,
            computerName = name,
            computerId = mac?.text("ref"),
            phoneId = answer.text("phoneRef"),
            certHash = link.certHash,
            localnetAddresses = link.localNet,
            localnetPort = link.localnetPort,
            // Rule 9: proof that the answer came over the pinned listener, and nothing else.
            pinnedAt = winner?.let { LaneRules.urlFor(it, link.localnetPort) },
        )
    }

    /**
     * The server's protocol, asked before the code goes to it: returns when it speaks this app's; throws
     * [Issue.AppOutdated] (`app_too_old`) when it speaks a newer one, and whatever [WireCheck.check] threw otherwise.
     */
    private suspend fun checkWire(api: Caller) {
        val fit = WireCheck.check(api)
        if (fit.newer) throw CallerException(Issue.AppOutdated, 200, WireCheck.APP_TOO_OLD)
    }

    /** One side or the other must be updated: final wherever it comes from. */
    private fun isOutdated(e: CallerException) = e.issue == Issue.AppOutdated || e.issue == Issue.ServerOutdated

    /** A failure over the base URL as thrown (SPEC.md, `pair` step 3). */
    private fun failedOverBase(r: CallerException, link: EnrolUrl): CallerException =
        if (r.issue == Issue.CodeSpent || r.issue == Issue.HostFault || !link.hasLocalnet) r
        else CallerException(Issue.NoRoute, cause = r)

    /**
     * Any failure as an [CallerException]; a 401 or another 4xx but 429 is the code being no good. A 426 (the
     * protocol doesn't fit) keeps its own problem.
     */
    private fun refused(e: Exception): CallerException {
        val a = e as? CallerException ?: Http.problemOf(e)
        val s = a.httpCode
        if (isOutdated(a)) return a
        if (s == 401 || (s in 400..499 && s != 429)) {
            return CallerException(Issue.CodeSpent, s, a.causeWord, a.sentence, cause = a, trouble = a.trouble)
        }
        return a
    }
}

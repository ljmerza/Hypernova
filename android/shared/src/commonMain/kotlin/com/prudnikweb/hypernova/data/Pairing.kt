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
 * A server this device is paired with. [token] is a secret; [pinnedAt] is only ever set by [Pairer.pair] when the
 * answer came over the pinned listener (rule 9) and is never stored.
 */
@Immutable
data class Pairing(
    val baseUrl: String,
    val token: String,
    val macName: String,
    val macId: String?,
    val deviceId: String?,
    val fingerprint: String? = null,
    val lanAddresses: List<String> = emptyList(),
    val lanPort: Int = LanInfo.DEFAULT_PORT,
    val pinnedAt: String? = null,
) {
    /** Rule 1: the name only, never the token, the fingerprint or the addresses. */
    override fun toString(): String = "Pairing($macName)"
}

/** What a pairing link carries. [code] is a secret. */
@Immutable
data class PairLink(
    val baseUrl: String,
    val code: String,
    val macName: String,
    val fingerprint: String? = null,
    val lan: List<String> = emptyList(),
    val lanPort: Int = LanInfo.DEFAULT_PORT,
) {
    /** The link names a listener: a fingerprint and at least one address. */
    val hasLan: Boolean
        get() = fingerprint != null && lan.isNotEmpty()

    /** Every place [Pairer.pair] may send [code], in the order it tries them, as `host:port`. */
    val places: List<String>
        get() {
            val out = ArrayList<String>()
            if (hasLan) for (a in lan) out += PairLinks.place(RoutePolicy.baseOf(a, lanPort))
            out += PairLinks.place(baseUrl)
            return out.distinct()
        }

    /** Rule 1: the name only, never the code, the fingerprint or the addresses. */
    override fun toString(): String = "PairLink($macName)"
}

/** Reading the app's links. */
object PairLinks {
    const val LINK_HOST = "hypernova.observer"

    enum class Kind { Pair }

    private const val APP_SCHEME = "hypernova"
    private const val APP_HOST = "pair"
    private const val MAX_NAME = 60

    /** Rule 4: hosts that are the upstream link domain, never a server. */
    private val UPSTREAM = setOf(LINK_HOST, "api.$LINK_HOST")

    private val SCHEME = Regex("^[A-Za-z][A-Za-z0-9+.-]*$")
    private val OLD_LINK = Regex("(?i)https://hypernova\\.observer/pair#\\S*")
    private val APP_LINK = Regex("(?i)hypernova://\\S*")
    private val INTENT_LINK = Regex("(?i)intent://pair\\S*")
    private val WEB_LINK = Regex("(?i)(https?)://([^/\\s?#@]+)/pair\\?\\S*")
    private val HEX64 = Regex("^[0-9a-fA-F]{64}$")
    private val DIGITS = Regex("^[0-9]{1,5}$")

    /** Which of the app's own links [uri] is: `hypernova://pair` with no path, or null. */
    fun kind(uri: String?): Kind? {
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
        return Kind.Pair
    }

    /** A pairing link found in [text], words around it allowed; null when there is none or it fails its checks. */
    fun parse(text: String?): PairLink? {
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
        val o = RoutePolicy.originOf(url)
        if (o != null && o.port >= 0) return "${bracketed(o.host)}:${o.port}"
        val i = url.indexOf("://")
        return cleanName(if (i >= 0) url.substring(i + 3) else url)
    }

    /** The query of [raw] (after its first `?`, before any `#`) as a map in first-appearance order. */
    fun query(raw: String): Map<String, String> {
        val q = raw.indexOf('?')
        if (q < 0) return emptyMap()
        return pairs(raw.substring(q + 1).substringBefore('#'))
    }

    /** The base URL a new pairing keeps (see SPEC.md, `keptBase`). */
    fun keptBase(link: PairLink, winner: String?): String {
        if (winner == null) return link.baseUrl
        if (link.baseUrl.trim().startsWith("https://", ignoreCase = true)) return link.baseUrl
        return RoutePolicy.baseOf(winner, link.lanPort)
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
        RoutePolicy.hostOf(host).trimEnd('.') in UPSTREAM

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
    private fun appLink(s: String): PairLink? {
        val sep = s.indexOf("://")
        if (sep <= 0 || !s.substring(0, sep).equals(APP_SCHEME, ignoreCase = true)) return null
        val rest = s.substring(sep + 3)
        val authority = rest.substring(0, firstOf(rest, "/?#"))
        if (authority.contains('@') || !authority.substringBefore(':').equals(APP_HOST, ignoreCase = true)) return null
        return appParams(query(s))
    }

    /** The app link's parameters (also an older link's fragment). */
    private fun appParams(q: Map<String, String>): PairLink? {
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
        return withListener(PairLink(base, code, name), q)
    }

    /** The server's own pairing page `http(s)://<host>[:port]/pair?…`. */
    private fun webLink(m: MatchResult): PairLink? {
        val scheme = m.groupValues[1].lowercase()
        val authority = m.groupValues[2]
        val host = hostOfAuthority(authority)
        if (host.isEmpty() || isUpstream(host)) return null // rule 4
        val q = query(m.value)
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
        return withListener(PairLink(base, code, name), q)
    }

    /** Rule 5: `fp`, `lan` and `lp` only together, and only with a real fingerprint. */
    private fun withListener(link: PairLink, q: Map<String, String>): PairLink {
        val fp = q["fp"]?.trim()?.takeIf { HEX64.matches(it) }?.lowercase() ?: return link
        val lan = q["lan"].orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }
        val lp = q["lp"]?.trim()?.takeIf { DIGITS.matches(it) }?.toInt()?.takeIf { it in 1..65535 } ?: LanInfo.DEFAULT_PORT
        return link.copy(fingerprint = fp, lan = lan, lanPort = lp)
    }
}

/** The first server's pairing and the app's few preferences, in `storage.prefs("hypernova")`. */
class PairingStore(storage: Storage) : LegacyPairing {
    private val prefs: Prefs = storage.prefs(PREFS)

    val servers: ServerBook = ServerBook(PrefsKeyValue(prefs), this)

    init {
        if (prefs.contains(DEMO)) prefs.edit().remove(DEMO).apply()
    }

    override fun load(): Pairing? {
        val base = prefs.getString(BASE, null)?.takeIf { it.isNotEmpty() } ?: return null
        val token = prefs.getString(TOKEN, null)?.takeIf { it.isNotEmpty() } ?: return null
        return Pairing(
            baseUrl = base,
            token = token,
            macName = prefs.getString(NAME, null) ?: "Mac",
            macId = prefs.getString(MAC_ID, null),
            deviceId = prefs.getString(DEVICE_ID, null),
            fingerprint = prefs.getString(FINGERPRINT, null),
            lanAddresses = prefs.getString(LAN, null).orEmpty().split(',').filter { it.isNotEmpty() },
            lanPort = try {
                prefs.getInt(LAN_PORT, LanInfo.DEFAULT_PORT)
            } catch (e: Exception) {
                LanInfo.DEFAULT_PORT
            },
            pinnedAt = null, // rule 9: never stored, never loaded
        )
    }

    /** Every key of the pairing in one edit; [Pairing.pinnedAt] is never written (rule 9). */
    override fun save(p: Pairing) {
        val e = prefs.edit()
        e.string(BASE, p.baseUrl)
        e.string(TOKEN, p.token)
        e.string(NAME, p.macName)
        e.string(MAC_ID, p.macId)
        e.string(DEVICE_ID, p.deviceId)
        e.string(FINGERPRINT, p.fingerprint)
        e.string(LAN, p.lanAddresses.joinToString(","))
        e.putInt(LAN_PORT, p.lanPort)
        e.apply()
    }

    override fun clear() {
        val e = prefs.edit()
        for (k in PAIRING_KEYS + LEGACY_KEYS) e.remove(k)
        e.apply()
    }

    var background: Boolean
        get() = prefs.getBoolean(BACKGROUND, true)
        set(v) = prefs.edit().putBoolean(BACKGROUND, v).apply()

    var askedNotifications: Boolean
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
object Pairer {
    private const val INSTALL_ID = "installId"
    private const val PATH = "/api/link-phone"
    private const val TOO_MANY_TRIES = "attempts_used_up"
    private const val LISTENER_TIMEOUT_MS = 6_000L
    private val INSTALL_SHAPE = Regex("^[A-Za-z0-9_-]{8,64}$")

    /** This install's stable id, kept with the app's data (not with a pairing). */
    fun installId(storage: Storage): String {
        val prefs = storage.prefs(PairingStore.PREFS)
        val kept = prefs.getString(INSTALL_ID, null)
        if (kept != null && INSTALL_SHAPE.matches(kept)) return kept
        val id = UUID.randomUUID().toString()
        prefs.edit().putString(INSTALL_ID, id).apply()
        return id
    }

    /** Pairs with the server [link] names (SPEC.md, `pair`; rules 2, 3, 6 to 10). */
    suspend fun pair(platform: Platform, link: PairLink): Pairing {
        // Rule 2: the code is named to the debug log before anything travels; one developer-log line.
        DebugScrub.remember(link.code)
        platform.log.d("Hypernova", "pair: base=${link.baseUrl} lan=${link.hasLan}")

        // Rule 3: the code goes only in this body, only by POST /api/link-phone. Built once, and only when a route has
        // passed the version check, so a server that speaks another protocol leaves nothing stored (not even the
        // install id).
        val body by lazy {
            JSONObject()
                .put("passcode", link.code)
                .put("phoneName", platform.device.name)
                .put("llm", platform.device.model)
                .put("appRelease", platform.appInfo.versionName)
                .put("appCopyRef", installId(platform.storage))
                .toString()
        }

        var answer: JSONObject? = null
        var winner: String? = null

        if (link.hasLan) {
            val fp = link.fingerprint!!
            // Rule 6: pinned to the link's fingerprint, presenting nothing.
            val client = PinnedTls.client(fp, identity = null)
            val answers = java.util.concurrent.ConcurrentHashMap<String, JSONObject>()
            val refusals = java.util.concurrent.ConcurrentLinkedQueue<ApiException>()
            val outdated = java.util.concurrent.atomic.AtomicReference<ApiException?>(null)
            winner = RoutePolicy.choose(link.lan.distinct(), timeoutMs = LISTENER_TIMEOUT_MS) { address ->
                val api = Api(link.baseUrl, token = null, fixed = NetRoute(RoutePolicy.baseOf(address, link.lanPort), RouteKind.Local, client))
                try {
                    checkWire(api)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val a = Net.classify(e)
                    if (!isOutdated(a)) return@choose false // this address failed: silence, never a refusal
                    outdated.compareAndSet(null, a)
                    return@choose true // final: ends the race at once
                }
                try {
                    answers[address] = api.post(PATH, JSONObject(body))
                    true
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val r = refused(e)
                    when {
                        // An outdated answer is final: it ends the race at once (no other address goes on).
                        isOutdated(r) -> { outdated.compareAndSet(null, r); true }
                        r.problem == Problem.CodeExpired || r.code == TOO_MANY_TRIES -> { refusals.add(r); false }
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
            if (link.hasLan && RoutePolicy.isListener(link.baseUrl, link.lan, link.lanPort)) {
                throw ApiException(Problem.Unreachable)
            }
            // Rule 3 (b): the base URL exactly as given, on a route of its own (never ActiveRoutes).
            val api = Api(link.baseUrl, token = null, fixed = NetRoute.remote(link.baseUrl))
            try {
                checkWire(api)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // The version check failed: never "the code is no good", since the code wasn't sent.
                val a = Net.classify(e)
                throw if (isOutdated(a)) a else failedOverBase(a, link)
            }
            answer = try {
                api.post(PATH, JSONObject(body))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val r = refused(e)
                throw if (isOutdated(r)) r else failedOverBase(r, link)
            }
        }

        val token = answer.str("secret")?.takeIf { it.isNotEmpty() }
            ?: throw ApiException(Problem.Server, 200, "no_token")
        DebugScrub.remember(token)
        val mac = answer.obj("computer")
        val name = mac?.str("handle")?.let(PairLinks::cleanName)?.takeIf { it.isNotEmpty() } ?: link.macName
        return Pairing(
            baseUrl = PairLinks.keptBase(link, winner),
            token = token,
            macName = name,
            macId = mac?.str("ref"),
            deviceId = answer.str("phoneRef"),
            fingerprint = link.fingerprint,
            lanAddresses = link.lan,
            lanPort = link.lanPort,
            // Rule 9: proof that the answer came over the pinned listener, and nothing else.
            pinnedAt = winner?.let { RoutePolicy.baseOf(it, link.lanPort) },
        )
    }

    /**
     * The server's protocol, asked before the code goes to it: returns when it speaks this app's; throws
     * [Problem.AppOutdated] (`app_too_old`) when it speaks a newer one, and whatever [WireCheck.check] threw otherwise.
     */
    private suspend fun checkWire(api: Api) {
        val fit = WireCheck.check(api)
        if (fit.newer) throw ApiException(Problem.AppOutdated, 200, WireCheck.APP_TOO_OLD)
    }

    /** One side or the other must be updated: final wherever it comes from. */
    private fun isOutdated(e: ApiException) = e.problem == Problem.AppOutdated || e.problem == Problem.ServerOutdated

    /** A failure over the base URL as thrown (SPEC.md, `pair` step 3). */
    private fun failedOverBase(r: ApiException, link: PairLink): ApiException =
        if (r.problem == Problem.CodeExpired || r.problem == Problem.Server || !link.hasLan) r
        else ApiException(Problem.Unreachable, cause = r)

    /**
     * Any failure as an [ApiException]; a 401 or another 4xx but 429 is the code being no good. A 426 (the
     * protocol doesn't fit) keeps its own problem.
     */
    private fun refused(e: Exception): ApiException {
        val a = e as? ApiException ?: Net.classify(e)
        val s = a.status
        if (isOutdated(a)) return a
        if (s == 401 || (s in 400..499 && s != 429)) {
            return ApiException(Problem.CodeExpired, s, a.code, a.serverMessage, cause = a, error = a.error)
        }
        return a
    }
}

package com.prudnikweb.hypernova.data

import androidx.compose.runtime.Immutable
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/*
 * Several paired computers (docs/DECISIONS.md, "Before the fork (summary)", "One phone,
 * several servers"). Each keeps its own pairing (token, device id, pin), its own
 * device certificate and its own offline queue, under [Server.id]. One is active: the screens,
 * the widgets and the glasses show it, as they showed the one pairing before. The others are
 * watched in the background by a LiveHub of their own, only for their notifications and their
 * needs-you counts (data/Core.kt).
 *
 * Plain Kotlin and org.json, so it runs in unit tests.
 */

/** A paired computer: its pairing, kept under [id] (the key of everything that is its own on the phone). */
@Immutable
data class Server(val id: String, val pairing: Enrolment)

/** What the switcher and the chip say about one computer; [problem] is why its link is down, when it knows. */
@Immutable
data class ServerStatus(
    val id: String, val name: String, val state: ReachState, val needsYou: Int, val active: Boolean,
    val problem: Issue? = null,
)

/** Where the list of computers is kept: a few strings (the app's SharedPreferences, a map in tests). */
interface KeyValue {
    fun get(key: String): String?
    fun put(key: String, value: String?)
}

class PrefsKeyValue(private val prefs: Prefs) : KeyValue {
    override fun get(key: String): String? = prefs.getString(key, null)
    override fun put(key: String, value: String?) {
        prefs.edit().apply { if (value == null) remove(key) else putString(key, value) }.apply()
    }
}

/** The one pairing the app kept before it knew several (data/Pairing.kt, [EnrolmentStore]). */
interface LegacyPairing {
    fun load(): Enrolment?
    fun save(p: Enrolment)
    fun clear()
}

/**
 * The paired computers and the active one, kept between runs. The first run after the update finds
 * no list and makes one from the single pairing kept before ([LegacyPairing]): it becomes the
 * server [Servers.LEGACY_ID], whose own keys (offline queue, device certificate) are the ones it
 * always had, so nothing has to be paired again. That server's pairing is still written to the old
 * keys too, so an older app installed over this one still finds it.
 */
class ServerBook(private val kv: KeyValue, private val legacy: LegacyPairing) {
    /** The list and the active server's id (null: nothing is paired). */
    fun load(): Pair<List<Server>, String?> {
        val raw = kv.get(SERVERS)
        if (raw == null) {
            val p = legacy.load()
            val list = if (p != null) listOf(Server(Servers.LEGACY_ID, p)) else emptyList()
            val active = list.firstOrNull()?.id
            kv.put(SERVERS, Servers.encode(list))
            kv.put(ACTIVE, active)
            return list to active
        }
        val list = Servers.decode(raw)
        val active = kv.get(ACTIVE)?.takeIf { id -> list.any { it.id == id } } ?: list.firstOrNull()?.id
        return list to active
    }

    fun save(list: List<Server>, active: String?) {
        kv.put(SERVERS, Servers.encode(list))
        kv.put(ACTIVE, active?.takeIf { id -> list.any { it.id == id } })
        val old = list.firstOrNull { it.id == Servers.LEGACY_ID }
        if (old != null) legacy.save(old.pairing) else legacy.clear()
    }

    /**
     * "All servers" chosen in the switcher (Home shows every computer's sessions together), kept
     * between runs. It only shows while two or more are paired ([Servers.allShown]).
     */
    var all: Boolean
        get() = kv.get(ALL) == "1"
        set(v) = kv.put(ALL, if (v) "1" else null)

    companion object {
        const val SERVERS = "servers"
        const val ACTIVE = "activeServer"
        const val ALL = "allServers"
    }
}

object Servers {
    /** The computer this phone was paired with before it could pair with several. */
    const val LEGACY_ID = "0"

    /** A new server's id: short, letters and digits only (it ends up in file and key names). */
    fun newId(): String = UUID.randomUUID().toString().replace("-", "").take(12)

    /**
     * A key (or a preferences file's name) that belongs to one server: the old key as it is for
     * [LEGACY_ID], so what the single pairing kept stays its own; `<base>.<id>` for the others.
     */
    fun scoped(base: String, id: String): String = if (id == LEGACY_ID) base else "$base.$id"

    /**
     * Whether [a] and [b] pair the same computer: the same Mac id when both know one, else the same
     * name ([replacesAnother]'s rule). Pairing
     * one again (it forgot this phone, say) takes its old place in the list.
     */
    fun sameComputer(a: Enrolment, b: Enrolment): Boolean {
        if (a.computerId != null && b.computerId != null) return a.computerId == b.computerId
        return a.computerName.equals(b.computerName, ignoreCase = true)
    }

    /**
     * Whether pairing [new] may take [old]'s place. The id and the name are only what the answer
     * says, and a link can point anywhere, so they alone never put a server's token aside
     * (docs/DECISIONS.md, "Scan in the app"): it must also have answered with [old]'s certificate,
     * pinned, or at [old]'s very address, which is where [old]'s requests go anyway.
     */
    fun takesPlaceOf(old: Enrolment, new: Enrolment): Boolean {
        if (!sameComputer(old, new)) return false
        return if (new.pinnedAt != null) old.certHash == new.certHash else sameBase(old, new.address)
    }

    private fun sameBase(p: Enrolment, base: String) = p.address.trimEnd('/') == base.trimEnd('/')

    /**
     * The list with [p] in it: in the place of the same computer ([takesPlaceOf]; its id kept), or
     * added at the end under [newId], on a base URL no other server has when it can (the routes go
     * by it: [OpenLanes]). Returns the list and the id [p] is kept under.
     */
    fun withPairing(list: List<Server>, p: Enrolment, newId: () -> String = ::newId): Pair<List<Server>, String> {
        val i = list.indexOfFirst { takesPlaceOf(it.pairing, p) }
        if (i >= 0) {
            val id = list[i].id
            return list.toMutableList().also { it[i] = Server(id, p.copy(pinnedAt = null)) } to id
        }
        val id = generateSequence { newId() }.first { n -> list.none { it.id == n } }
        val base = p.pinnedAt?.takeIf { list.any { s -> sameBase(s.pairing, p.address) } } ?: p.address
        return list + Server(id, p.copy(address = base, pinnedAt = null)) to id
    }

    /** The active server after [removed] goes: the same one, or the first left (null: none left). */
    fun activeAfterRemoval(list: List<Server>, removed: String, active: String?): String? {
        val left = list.filter { it.id != removed }
        return active?.takeIf { it != removed && left.any { s -> s.id == it } } ?: left.firstOrNull()?.id
    }

    /** The order the switcher lists them in: the active one first. */
    fun activeFirst(list: List<Server>, active: String?): List<Server> =
        list.filter { it.id == active } + list.filter { it.id != active }

    /**
     * Holding Home's server key: the computer after the one on screen in the order they were paired
     * (never the switcher's active-first order, which would bounce between two of three), the last
     * back to the first. "All servers" isn't a stop: from it ([all]), the first. Null with fewer than two.
     */
    fun nextAfter(list: List<Server>, active: String?, all: Boolean): String? {
        if (list.size < 2) return null
        if (all) return list.first().id
        val at = list.indexOfFirst { it.id == active }
        return list[(at + 1) % list.size].id
    }

    /**
     * Which computer a notification's tap or answer goes to: the one it names ([server]) while it is
     * still paired (never another in its place), the active one for a notification that names none
     * (posted before there were several).
     */
    fun target(server: String?, active: String?, known: Collection<String>): String? =
        if (server == null) active else server.takeIf { it in known }

    /**
     * Which computer an Allow or Deny goes to: the one named ([target]); a widget names none, so the
     * one the approval waits on ([waiting]: each computer's pending approval ids), else the active one.
     */
    fun approvalTarget(server: String?, approvalId: String, active: String?, waiting: Map<String, Collection<String>>): String? {
        if (server != null) return target(server, active, waiting.keys)
        return waiting.entries.firstOrNull { approvalId in it.value }?.key ?: active
    }

    /** Sessions that need the owner now (the permanent notification's rule): alive and waiting on them. */
    fun needsYou(sessions: List<Chat>): Int = sessions.count { it.stage != ChatStage.Over && it.condition == ChatState.YourTurn }

    /**
     * What the chip's amber count says: the other servers' sessions that need the owner, counted
     * from those that are linked or only reconnecting (an offline one's list is too old to say).
     */
    fun elsewhere(statuses: List<ServerStatus>): Int =
        statuses.filter { !it.active && (it.state == ReachState.Open || it.state == ReachState.Reopening) }.sumOf { it.needsYou }

    /** Whether Home shows every computer together: "All servers" chosen, and two or more paired. */
    fun allShown(chosen: Boolean, paired: Int): Boolean = chosen && paired > 1

    /** A computer's list is current enough to act on: linked, or only reconnecting (the rule of [elsewhere]). */
    fun fresh(state: ReachState): Boolean = state == ReachState.Open || state == ReachState.Reopening

    /**
     * The "All" chip's link: the worst of the computers' (unpaired, offline, reconnecting, connecting,
     * connected), so one in trouble shows in the mark's colour. Connecting for none.
     */
    fun worst(states: List<ReachState>): ReachState {
        val order = listOf(ReachState.Unenrolled, ReachState.Cut, ReachState.Reopening, ReachState.Opening, ReachState.Open)
        return order.firstOrNull { it in states } ?: ReachState.Opening
    }

    /** How many computers aren't linked now (for the "All" chip's TalkBack line). */
    fun notLinked(states: List<ReachState>): Int = states.count { it != ReachState.Open }

    fun encode(list: List<Server>): String = JSONArray().apply { for (s in list) put(encode(s)) }.toString()

    private fun encode(s: Server): JSONObject {
        val p = s.pairing
        return JSONObject()
            .put("id", s.id)
            .put("baseUrl", p.address).put("token", p.secret).put("macName", p.computerName)
            .putOpt("macId", p.computerId).putOpt("deviceId", p.phoneId)
            .putOpt("fingerprint", p.certHash)
            .put("lan", JSONArray(p.localnetAddresses)).put("lanPort", p.localnetPort)
    }

    /** The list as kept; an entry without its id, base URL or token is dropped, a list that isn't one is empty. */
    fun decode(raw: String): List<Server> {
        val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
        val out = ArrayList<Server>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optString("id").takeIf { it.isNotEmpty() } ?: continue
            val base = o.optString("baseUrl").takeIf { it.isNotEmpty() } ?: continue
            val token = o.optString("token").takeIf { it.isNotEmpty() } ?: continue
            if (out.any { it.id == id }) continue
            val lan = o.optJSONArray("lan")?.let { a -> (0 until a.length()).mapNotNull { a.optString(it).takeIf { s -> s.isNotEmpty() } } }.orEmpty()
            out += Server(
                id,
                Enrolment(
                    address = base,
                    secret = token,
                    computerName = o.optString("macName").takeIf { it.isNotEmpty() } ?: "Mac",
                    computerId = o.text("macId"),
                    phoneId = o.text("deviceId"),
                    certHash = o.text("fingerprint"),
                    localnetAddresses = lan,
                    localnetPort = o.optInt("lanPort", LocalNetFacts.USUAL_PORT),
                ),
            )
        }
        return out
    }
}

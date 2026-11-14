// Modified by Leonardo Merza, 2026. See NOTICE.
package com.prudnikweb.hypernova.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

// Prompts typed while the server can't be reached. They wait here, in the order typed, and the host sends
// them once the server is back. Layout of this file:
//   1. Waiting          – one waiting prompt (a plain value).
//   2. QueueStore       – where the list is kept between runs; PrefsQueueStore keeps it in Prefs.
//   3. OfflineQueue     – the list itself: what screens read, edits, what goes next, what's in flight,
//                         and (companion) the stored JSON format.
//   4. Waiting.item()   – the prompt as the chat draws it.

/**
 * One prompt typed while the server was away.
 *
 * [id] is the send's idempotency key (the client id the host sends with it); [sessionId] the session it's
 * for; [text] its words; [files] attachments already uploaded; [at] when it was typed (the queue's clock);
 * [cwd] and [mode] what a new session would need if [sessionId] is gone; [ended] the server has no such
 * session any more; [editing] the owner has it open to change, so it and everything behind it in its
 * session wait.
 */
data class Waiting(
    val id: String,
    val sessionId: String,
    val text: String,
    val files: List<Attachment>,
    val at: Long,
    val cwd: String? = null,
    val mode: String? = null,
    val ended: Boolean = false,
    val editing: Boolean = false,
)

/** Where the queue's list is kept as text between runs of the app. */
interface QueueStore {
    /** The stored text, or null when nothing is stored. */
    fun read(): String?

    /** Replaces the stored text with [json]. */
    fun write(json: String)
}

/** A [QueueStore] that keeps the list in [prefs] under [key] (the host gives each server its own key). */
class PrefsQueueStore(private val prefs: Prefs, private val key: String = "offlineQueue") : QueueStore {
    override fun read(): String? = prefs.getString(key, null)

    override fun write(json: String) {
        prefs.edit().putString(key, json).apply()
    }
}

/**
 * The waiting list. Read from [store] once when made; the whole list is written back after every change
 * to it. What's in flight (being sent right now) is kept in memory only.
 *
 * Not thread-safe: the host calls it from one thread (the main thread), like the rest of its UI state.
 */
class OfflineQueue(private val store: QueueStore, private val clock: () -> Long = System::currentTimeMillis) {

    /** Compose state that grows on every change to the list and every change of what's in flight. */
    var version: Int by mutableIntStateOf(0)
        private set

    /** The list, in order. Replaced (never mutated in place) so a list handed out never changes under a caller. */
    private var list: List<Waiting> = parse(store.read())

    /** Ids of the prompts in flight. */
    private val inFlight = HashSet<String>()

    /** Every prompt in the list, in order, in flight or not. */
    val all: List<Waiting>
        get() {
            version
            return list
        }

    /** That session's prompts, in order, without the ones in flight (what the session's screen shows). */
    fun of(sessionId: String): List<Waiting> {
        version
        return list.filter { it.sessionId == sessionId && it.id !in inFlight }
    }

    /** How many of that session's prompts are not ended (in flight ones count). */
    fun count(sessionId: String): Int {
        version
        return list.count { it.sessionId == sessionId && !it.ended }
    }

    /** Every ended prompt not in flight, in order. */
    fun orphans(): List<Waiting> {
        version
        return list.filter { it.ended && it.id !in inFlight }
    }

    /** The prompt with that id, in flight or not. */
    fun get(id: String): Waiting? {
        version
        return list.firstOrNull { it.id == id }
    }

    /**
     * Puts a new prompt at the end and returns it. When a prompt with [id] is already in the list, the add
     * is a repeat of that same send: nothing changes and the existing prompt is returned.
     */
    fun add(
        sessionId: String,
        text: String,
        files: List<Attachment>,
        cwd: String? = null,
        mode: String? = null,
        id: String = UUID.randomUUID().toString(),
    ): Waiting {
        list.firstOrNull { it.id == id }?.let { return it }
        val w = Waiting(
            id = id,
            sessionId = sessionId,
            text = text.trim(),
            files = files.toList(),
            at = clock(),
            cwd = cwd,
            mode = mode,
        )
        commit(list + w)
        return w
    }

    /** New words for a prompt; it's no longer being edited. False when it's missing, in flight, or would be empty. */
    fun edit(id: String, text: String): Boolean {
        val w = find(id) ?: return false
        if (id in inFlight) return false
        val words = text.trim()
        if (words.isEmpty() && w.files.isEmpty()) return false
        replace(id) { it.copy(text = words, editing = false) }
        return true
    }

    /** Marks it as being edited. False when it's missing or in flight. */
    fun startEditing(id: String): Boolean {
        find(id) ?: return false
        if (id in inFlight) return false
        replace(id) { it.copy(editing = true) }
        return true
    }

    /** The owner stopped without changing it: no longer being edited. */
    fun stopEditing(id: String) {
        replace(id) { it.copy(editing = false) }
    }

    /** Takes it out. False when it's missing or in flight. */
    fun remove(id: String): Boolean {
        find(id) ?: return false
        if (id in inFlight) return false
        commit(list.filter { it.id != id })
        return true
    }

    /** Its files are gone from the server: its file list becomes empty, the words stay. */
    fun dropFiles(id: String) {
        replace(id) { it.copy(files = emptyList()) }
    }

    /** The server has no such session: it's marked ended. */
    fun markEnded(id: String) {
        replace(id) { it.copy(ended = true) }
    }

    /** A rewind replaced session [old] with session [to]: every prompt for [old] is now for [to], in place. */
    fun moved(old: String, to: String) {
        if (old == to || list.none { it.sessionId == old }) return
        commit(list.map { if (it.sessionId == old) it.copy(sessionId = to) else it })
    }

    /**
     * What to send now: per session, its first prompt that isn't ended — unless the session has a prompt in
     * flight or that first prompt is being edited — ordered by [Waiting.at] (ties in list order).
     */
    fun due(): List<Waiting> {
        version
        val busy = list.filter { it.id in inFlight }.mapTo(HashSet()) { it.sessionId }
        val seen = HashSet<String>()
        val firsts = ArrayList<Waiting>()
        for (w in list) {
            if (w.ended || w.id in inFlight || w.sessionId in busy) continue
            if (!seen.add(w.sessionId)) continue
            if (!w.editing) firsts.add(w)
        }
        return firsts.sortedBy { it.at }
    }

    /** Marks it in flight. False when it's missing, being edited, or already in flight. */
    fun sending(id: String): Boolean {
        val w = find(id) ?: return false
        if (w.editing || id in inFlight) return false
        inFlight.add(id)
        version++
        return true
    }

    /** The server has it: no longer in flight, and it leaves the list. */
    fun sent(id: String) {
        val wasInFlight = inFlight.remove(id)
        if (find(id) != null) {
            commit(list.filter { it.id != id })
        } else if (wasInFlight) {
            version++
        }
    }

    /** The send didn't get through: no longer in flight, waiting again in the same place. */
    fun failed(id: String) {
        if (inFlight.remove(id)) version++
    }

    private fun find(id: String): Waiting? = list.firstOrNull { it.id == id }

    /** Applies [change] to the prompt with [id]; writes and bumps [version] only if that changed anything. */
    private fun replace(id: String, change: (Waiting) -> Waiting) {
        val i = list.indexOfFirst { it.id == id }
        if (i < 0) return
        val before = list[i]
        val after = change(before)
        if (after == before) return
        commit(list.toMutableList().also { it[i] = after })
    }

    /** Makes [next] the list, writes it to the store, and bumps [version]. */
    private fun commit(next: List<Waiting>) {
        list = next
        store.write(json(next))
        version++
    }

    companion object {
        /** The stored format: a JSON array with one object per prompt, in list order. */
        fun json(list: List<Waiting>): String {
            val arr = JSONArray()
            for (w in list) {
                val o = JSONObject()
                o.put("id", w.id)
                o.put("session", w.sessionId)
                o.put("text", w.text)
                o.put("at", w.at)
                val files = JSONArray()
                for (f in w.files) {
                    val fo = JSONObject()
                    fo.put("path", f.path)
                    fo.put("name", f.name)
                    fo.put("mime", f.mime ?: JSONObject.NULL)
                    fo.put("size", f.size)
                    files.put(fo)
                }
                o.put("files", files)
                if (w.cwd != null) o.put("cwd", w.cwd)
                if (w.mode != null) o.put("mode", w.mode)
                if (w.ended) o.put("ended", true)
                if (w.editing) o.put("editing", true)
                arr.put(o)
            }
            return arr.toString()
        }

        /** Reads the stored format. Never throws: damaged entries are skipped, damaged text gives an empty list. */
        fun parse(json: String?): List<Waiting> {
            if (json == null) return emptyList()
            return try {
                val arr = JSONArray(json)
                val out = ArrayList<Waiting>(arr.length())
                for (i in 0 until arr.length()) {
                    val w = try {
                        entry(arr.opt(i))
                    } catch (_: Exception) {
                        null
                    }
                    if (w != null) out.add(w)
                }
                out.sortedBy { it.at }
            } catch (_: Exception) {
                emptyList()
            }
        }

        private fun entry(value: Any?): Waiting? {
            val o = value as? JSONObject ?: return null
            val id = str(o, "id")
            val session = str(o, "session")
            if (id.isNullOrEmpty() || session.isNullOrEmpty()) return null
            val files = ArrayList<Attachment>()
            val arr = o.optJSONArray("files")
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val f = arr.opt(i) as? JSONObject ?: continue
                    val path = str(f, "path")
                    if (path.isNullOrEmpty()) continue
                    files.add(
                        Attachment(
                            path = path,
                            name = str(f, "name") ?: path.substringAfterLast('/'),
                            mime = str(f, "mime"),
                            size = f.optLong("size", 0L),
                        ),
                    )
                }
            }
            return Waiting(
                id = id,
                sessionId = session,
                text = str(o, "text") ?: "",
                files = files,
                at = o.optLong("at", 0L),
                cwd = str(o, "cwd")?.takeIf { it.isNotEmpty() },
                mode = str(o, "mode")?.takeIf { it.isNotEmpty() },
                ended = o.optBoolean("ended", false),
                editing = o.optBoolean("editing", false),
            )
        }

        /** The value under [key] as text; null when it's missing or JSON null (older org.json gives "null"). */
        private fun str(o: JSONObject, key: String): String? =
            if (!o.has(key) || o.isNull(key)) null else o.optString(key, "")
    }
}

/** The prompt as the chat draws it: the person's own message, saying what it waits for. */
fun Waiting.item(): Item.User = Item.User(
    key = "waiting:$id",
    text = text,
    status = if (ended) SendStatus.SessionGone else SendStatus.WaitingMac,
    files = files,
    sentAt = at,
    waitingId = id,
    editing = editing,
)

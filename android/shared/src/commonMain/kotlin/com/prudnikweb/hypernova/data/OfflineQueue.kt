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
//   1. Pending          – one waiting prompt (a plain value).
//   2. OutboxStore      – where the list is kept between runs; PrefsOutboxStore keeps it in Prefs.
//   3. Outbox           – the list itself: what screens read, edits, what goes next, what's in flight,
//                         and (companion) the stored JSON format.
//   4. Pending.post()   – the prompt as the chat draws it.

/**
 * One prompt typed while the server was away.
 *
 * [ref] is the send's idempotency key (the client id the host sends with it); [chatId] the session it's
 * for; [content] its words; [documents] attachments already uploaded; [moment] when it was typed (the queue's
 * clock); [workFolder] and [permissionLevel] what a new session would need if [chatId] is gone; [over] the
 * server has no such session any more; [editing] the owner has it open to change, so it and everything behind
 * it in its session wait.
 */
data class Pending(
    val ref: String,
    val chatId: String,
    val content: String,
    val documents: List<Enclosure>,
    val moment: Long,
    val workFolder: String? = null,
    val permissionLevel: String? = null,
    val over: Boolean = false,
    val editing: Boolean = false,
)

/** Where the queue's list is kept as text between runs of the app. */
interface OutboxStore {
    /** The stored text, or null when nothing is stored. */
    fun load(): String?

    /** Replaces the stored text with [json]. */
    fun store(json: String)
}

/** An [OutboxStore] that keeps the list in [prefs] under [key] (the host gives each server its own key). */
class PrefsOutboxStore(private val prefs: Prefs, private val key: String = "offlineQueue") : OutboxStore {
    override fun load(): String? = prefs.getString(key, null)

    override fun store(json: String) {
        prefs.edit().putString(key, json).apply()
    }
}

/**
 * The waiting list. Read from [store] once when made; the whole list is written back after every change
 * to it. What's in flight (being sent right now) is kept in memory only.
 *
 * Not thread-safe: the host calls it from one thread (the main thread), like the rest of its UI state.
 */
class Outbox(private val store: OutboxStore, private val clock: () -> Long = System::currentTimeMillis) {

    /** Compose state that grows on every change to the list and every change of what's in flight. */
    var layoutNo: Int by mutableIntStateOf(0)
        private set

    /** The list, in order. Replaced (never mutated in place) so a list handed out never changes under a caller. */
    private var list: List<Pending> = unpack(store.load())

    /** Ids of the prompts in flight. */
    private val inFlight = HashSet<String>()

    /** Every prompt in the list, in order, in flight or not. */
    val everything: List<Pending>
        get() {
            layoutNo
            return list
        }

    /** That session's prompts, in order, without the ones in flight (what the session's screen shows). */
    fun forChat(sessionId: String): List<Pending> {
        layoutNo
        return list.filter { it.chatId == sessionId && it.ref !in inFlight }
    }

    /** How many of that session's prompts are not ended (in flight ones count). */
    fun sizeFor(sessionId: String): Int {
        layoutNo
        return list.count { it.chatId == sessionId && !it.over }
    }

    /** Every ended prompt not in flight, in order. */
    fun strays(): List<Pending> {
        layoutNo
        return list.filter { it.over && it.ref !in inFlight }
    }

    /** The prompt with that id, in flight or not. */
    fun get(id: String): Pending? {
        layoutNo
        return list.firstOrNull { it.ref == id }
    }

    /**
     * Puts a new prompt at the end and returns it. When a prompt with [id] is already in the list, the add
     * is a repeat of that same send: nothing changes and the existing prompt is returned.
     */
    fun put(
        sessionId: String,
        text: String,
        files: List<Enclosure>,
        cwd: String? = null,
        mode: String? = null,
        id: String = UUID.randomUUID().toString(),
    ): Pending {
        list.firstOrNull { it.ref == id }?.let { return it }
        val w = Pending(
            ref = id,
            chatId = sessionId,
            content = text.trim(),
            documents = files.toList(),
            moment = clock(),
            workFolder = cwd,
            permissionLevel = mode,
        )
        commit(list + w)
        return w
    }

    /** New words for a prompt; it's no longer being edited. False when it's missing, in flight, or would be empty. */
    fun reword(id: String, text: String): Boolean {
        val w = find(id) ?: return false
        if (id in inFlight) return false
        val words = text.trim()
        if (words.isEmpty() && w.documents.isEmpty()) return false
        replace(id) { it.copy(content = words, editing = false) }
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
    fun drop(id: String): Boolean {
        find(id) ?: return false
        if (id in inFlight) return false
        commit(list.filter { it.ref != id })
        return true
    }

    /** Its files are gone from the server: its file list becomes empty, the words stay. */
    fun dropDocuments(id: String) {
        replace(id) { it.copy(documents = emptyList()) }
    }

    /** The server has no such session: it's marked ended. */
    fun markOver(id: String) {
        replace(id) { it.copy(over = true) }
    }

    /** A rewind replaced session [old] with session [to]: every prompt for [old] is now for [to], in place. */
    fun moved(old: String, to: String) {
        if (old == to || list.none { it.chatId == old }) return
        commit(list.map { if (it.chatId == old) it.copy(chatId = to) else it })
    }

    /**
     * What to send now: per session, its first prompt that isn't ended — unless the session has a prompt in
     * flight or that first prompt is being edited — ordered by [Pending.moment] (ties in list order).
     */
    fun ready(): List<Pending> {
        layoutNo
        val busy = list.filter { it.ref in inFlight }.mapTo(HashSet()) { it.chatId }
        val seen = HashSet<String>()
        val firsts = ArrayList<Pending>()
        for (w in list) {
            if (w.over || w.ref in inFlight || w.chatId in busy) continue
            if (!seen.add(w.chatId)) continue
            if (!w.editing) firsts.add(w)
        }
        return firsts.sortedBy { it.moment }
    }

    /** Marks it in flight. False when it's missing, being edited, or already in flight. */
    fun delivering(id: String): Boolean {
        val w = find(id) ?: return false
        if (w.editing || id in inFlight) return false
        inFlight.add(id)
        layoutNo++
        return true
    }

    /** The server has it: no longer in flight, and it leaves the list. */
    fun delivered(id: String) {
        val wasInFlight = inFlight.remove(id)
        if (find(id) != null) {
            commit(list.filter { it.ref != id })
        } else if (wasInFlight) {
            layoutNo++
        }
    }

    /** The send didn't get through: no longer in flight, waiting again in the same place. */
    fun broke(id: String) {
        if (inFlight.remove(id)) layoutNo++
    }

    private fun find(id: String): Pending? = list.firstOrNull { it.ref == id }

    /** Applies [change] to the prompt with [id]; writes and bumps [layoutNo] only if that changed anything. */
    private fun replace(id: String, change: (Pending) -> Pending) {
        val i = list.indexOfFirst { it.ref == id }
        if (i < 0) return
        val before = list[i]
        val after = change(before)
        if (after == before) return
        commit(list.toMutableList().also { it[i] = after })
    }

    /** Makes [next] the list, writes it to the store, and bumps [layoutNo]. */
    private fun commit(next: List<Pending>) {
        list = next
        store.store(pack(next))
        layoutNo++
    }

    companion object {
        /** The stored format: a JSON array with one object per prompt, in list order. */
        fun pack(list: List<Pending>): String {
            val arr = JSONArray()
            for (w in list) {
                val o = JSONObject()
                o.put("id", w.ref)
                o.put("session", w.chatId)
                o.put("text", w.content)
                o.put("at", w.moment)
                val files = JSONArray()
                for (f in w.documents) {
                    val fo = JSONObject()
                    fo.put("path", f.location)
                    fo.put("name", f.name)
                    fo.put("mime", f.mediaType ?: JSONObject.NULL)
                    fo.put("size", f.byteCount)
                    files.put(fo)
                }
                o.put("files", files)
                if (w.workFolder != null) o.put("cwd", w.workFolder)
                if (w.permissionLevel != null) o.put("mode", w.permissionLevel)
                if (w.over) o.put("ended", true)
                if (w.editing) o.put("editing", true)
                arr.put(o)
            }
            return arr.toString()
        }

        /** Reads the stored format. Never throws: damaged entries are skipped, damaged text gives an empty list. */
        fun unpack(json: String?): List<Pending> {
            if (json == null) return emptyList()
            return try {
                val arr = JSONArray(json)
                val out = ArrayList<Pending>(arr.length())
                for (i in 0 until arr.length()) {
                    val w = try {
                        entry(arr.opt(i))
                    } catch (_: Exception) {
                        null
                    }
                    if (w != null) out.add(w)
                }
                out.sortedBy { it.moment }
            } catch (_: Exception) {
                emptyList()
            }
        }

        private fun entry(value: Any?): Pending? {
            val o = value as? JSONObject ?: return null
            val id = str(o, "id")
            val session = str(o, "session")
            if (id.isNullOrEmpty() || session.isNullOrEmpty()) return null
            val files = ArrayList<Enclosure>()
            val arr = o.optJSONArray("files")
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val f = arr.opt(i) as? JSONObject ?: continue
                    val path = str(f, "path")
                    if (path.isNullOrEmpty()) continue
                    files.add(
                        Enclosure(
                            location = path,
                            name = str(f, "name") ?: path.substringAfterLast('/'),
                            mediaType = str(f, "mime"),
                            byteCount = f.optLong("size", 0L),
                        ),
                    )
                }
            }
            return Pending(
                ref = id,
                chatId = session,
                content = str(o, "text") ?: "",
                documents = files,
                moment = o.optLong("at", 0L),
                workFolder = str(o, "cwd")?.takeIf { it.isNotEmpty() },
                permissionLevel = str(o, "mode")?.takeIf { it.isNotEmpty() },
                over = o.optBoolean("ended", false),
                editing = o.optBoolean("editing", false),
            )
        }

        /** The value under [key] as text; null when it's missing or JSON null (older org.json gives "null"). */
        private fun str(o: JSONObject, key: String): String? =
            if (!o.has(key) || o.isNull(key)) null else o.optString(key, "")
    }
}

/** The prompt as the chat draws it: the person's own message, saying what it waits for. */
fun Pending.post(): Post.Mine = Post.Mine(
    rowId = "waiting:$ref",
    content = content,
    delivery = if (over) Delivery.ChatGone else Delivery.AwaitingComputer,
    documents = documents,
    deliveredAt = moment,
    pendingId = ref,
    editing = editing,
)

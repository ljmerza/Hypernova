package com.prudnikweb.hypernova.data

/** Shared fixtures for the WaitingQueue tests: an in-memory store, a fake clock, and a small in-memory Prefs. */
abstract class WaitingQueueBaseTest {

    /** A [QueueStore] in memory that counts its writes. */
    protected class MemStore(var text: String? = null) : QueueStore {
        var writes = 0
        override fun read(): String? = text
        override fun write(json: String) {
            text = json
            writes++
        }
    }

    /** A clock that moves only when told to. */
    protected class FakeClock(var now: Long = 1000L) : () -> Long {
        override fun invoke(): Long = now
    }

    /** SharedPreferences' behaviour, in memory: edits land on [apply]. */
    protected class MemPrefs : Prefs {
        val map = HashMap<String, Any?>()
        var applies = 0
        override fun getString(key: String, default: String?): String? = map[key] as? String ?: default
        override fun getInt(key: String, default: Int): Int = map[key] as? Int ?: default
        override fun getLong(key: String, default: Long): Long = map[key] as? Long ?: default
        override fun getBoolean(key: String, default: Boolean): Boolean = map[key] as? Boolean ?: default
        override fun contains(key: String): Boolean = map.containsKey(key)
        override val all: Map<String, *> get() = HashMap(map)
        override fun edit(): PrefsEditor = Editor()

        private inner class Editor : PrefsEditor {
            private val puts = LinkedHashMap<String, Any?>()
            private val removes = HashSet<String>()
            private var clear = false
            override fun putString(key: String, value: String?): PrefsEditor { puts[key] = value; return this }
            override fun putInt(key: String, value: Int): PrefsEditor { puts[key] = value; return this }
            override fun putLong(key: String, value: Long): PrefsEditor { puts[key] = value; return this }
            override fun putBoolean(key: String, value: Boolean): PrefsEditor { puts[key] = value; return this }
            override fun remove(key: String): PrefsEditor { removes.add(key); return this }
            override fun clear(): PrefsEditor { clear = true; return this }
            override fun apply() {
                if (clear) map.clear()
                removes.forEach { map.remove(it) }
                puts.forEach { (k, v) -> if (v == null) map.remove(k) else map[k] = v }
                applies++
            }
        }
    }

    protected val store = MemStore()
    protected val clock = FakeClock()

    protected fun queue(s: MemStore = store): OfflineQueue = OfflineQueue(s, clock)

    /** Adds a prompt, moving the clock on by 10 first so each has its own time. */
    protected fun OfflineQueue.put(
        session: String,
        text: String,
        files: List<Attachment> = emptyList(),
        id: String,
    ): Waiting {
        clock.now += 10
        return add(session, text, files, id = id)
    }

    protected fun file(path: String = "/up/a.png", name: String = "a.png", mime: String? = "image/png", size: Long = 42L) =
        Attachment(path, name, mime, size)

    protected fun ids(list: List<Waiting>): List<String> = list.map { it.id }
}

package com.prudnikweb.hypernova.data

import okhttp3.mockwebserver.MockWebServer
import java.io.File
import java.net.InetAddress
import java.nio.file.Files
import java.util.Locale

/** What the tests share: words that show their ids, prefs in memory, a server on 127.0.0.1. */
object DataApiFakes {
    /** Each id's name followed by its arguments: `balance_left($4.20)`, `notice_provider_no_credit[2](2)`. */
    class Res : Strings {
        override fun text(key: Str): String = key.name
        override fun quantityText(key: Plural, quantity: Int): String = key.name
        override val locale: Locale = Locale.US
        override fun timePattern(withDay: Boolean): String = if (withDay) "EEE HH:mm" else "HH:mm"
        override fun getString(key: Str, vararg args: Any?): String = key.name + "(" + args.joinToString(",") + ")"
        override fun getQuantityString(key: Plural, quantity: Int, vararg args: Any?): String =
            key.name + "[" + quantity + "](" + args.joinToString(",") + ")"
    }

    /** Prefs in memory, kept in [files] by name so a second [Storage] over the same map reads what the first wrote. */
    class Mem(val files: MutableMap<String, MutableMap<String, Any?>> = HashMap()) : Storage {
        override fun prefs(name: String): Prefs = MemPrefs(files.getOrPut(name) { HashMap() })
        override val filesDir: File get() = Files.createTempDirectory("dataapi").toFile()
    }

    private class MemPrefs(private val map: MutableMap<String, Any?>) : Prefs {
        override fun getString(key: String, default: String?): String? = map[key] as? String ?: default
        override fun getInt(key: String, default: Int): Int = map[key] as? Int ?: default
        override fun getLong(key: String, default: Long): Long = map[key] as? Long ?: default
        override fun getBoolean(key: String, default: Boolean): Boolean = map[key] as? Boolean ?: default
        override fun contains(key: String): Boolean = key in map
        override val all: Map<String, *> get() = HashMap(map)
        override fun edit(): PrefsEditor = object : PrefsEditor {
            private val pending = LinkedHashMap<String, Any?>()
            private val removed = HashSet<String>()
            private var clear = false
            override fun putString(key: String, value: String?) = apply { pending[key] = value }
            override fun putInt(key: String, value: Int) = apply { pending[key] = value }
            override fun putLong(key: String, value: Long) = apply { pending[key] = value }
            override fun putBoolean(key: String, value: Boolean) = apply { pending[key] = value }
            override fun remove(key: String) = apply { removed += key }
            override fun clear() = apply { clear = true }
            override fun apply() {
                if (clear) map.clear()
                removed.forEach { map.remove(it) }
                for ((k, v) in pending) if (v == null) map.remove(k) else map[k] = v
            }
        }
    }

    /** A server on 127.0.0.1, always shut down after [block]. */
    inline fun <T> server(block: (MockWebServer, String) -> T): T {
        val server = MockWebServer()
        try {
            server.start(InetAddress.getByName("127.0.0.1"), 0)
            return block(server, "http://127.0.0.1:${server.port}")
        } finally {
            server.shutdown()
        }
    }

    /** Waits for [cond], at most [ms]; true when it held. */
    fun waitFor(ms: Long = 10_000, cond: () -> Boolean): Boolean {
        val end = System.nanoTime() + ms * 1_000_000
        while (System.nanoTime() < end) {
            if (cond()) return true
            Thread.sleep(5)
        }
        return cond()
    }
}

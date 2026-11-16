package com.prudnikweb.hypernova.data.phone

/** The most recently used [keep] entries, least recently used dropped first; safe from any thread. */
class RecentCache<K : Any, V : Any>(private val keep: Int) {
    private val map = object : LinkedHashMap<K, V>(keep + 1, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, V>?) = size > keep
    }

    @Synchronized operator fun get(key: K): V? = map[key]
    @Synchronized operator fun set(key: K, value: V) { map[key] = value }
    val size: Int @Synchronized get() = map.size
}

/** The picture previews kept by path. */
object Thumbnails {
    const val KEEP = 40
}

/**
 * One wrapper per base, by identity, as long as the base's configuration equals the one the wrapper
 * was made with; only the [keep] most recently used are kept. Safe from any thread.
 * [configOf] must give a snapshot (a copy), not a live object.
 */
class WrapperCache<R : Any, C>(
    private val keep: Int,
    private val configOf: (R) -> C,
    private val isWrapper: (R) -> Boolean,
    private val make: (R) -> R,
) {
    private class Entry<R, C>(val base: R, val config: C, val wrapper: R)

    /** Most recently used first. */
    private val entries = ArrayList<Entry<R, C>>(keep + 1)

    @Synchronized
    fun get(base: R): R {
        if (isWrapper(base)) return base
        val config = configOf(base)
        val i = entries.indexOfFirst { it.base === base }
        if (i >= 0) {
            val e = entries.removeAt(i)
            if (e.config == config) {
                entries.add(0, e)
                return e.wrapper
            }
        }
        val e = Entry(base, config, make(base))
        entries.add(0, e)
        while (entries.size > keep) entries.removeAt(entries.size - 1)
        return e.wrapper
    }

    val size: Int @Synchronized get() = entries.size

    companion object {
        /** Resources wrappers kept. */
        const val KEEP = 4
    }
}

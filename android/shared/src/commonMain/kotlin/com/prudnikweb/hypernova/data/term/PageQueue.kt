package com.prudnikweb.hypernova.data.term

import java.util.Base64

/**
 * What's waiting to be handed to the page, in the order it happened. Safe to call from any thread.
 * Adjacent byte frames are joined into one item so a character split across frames comes back whole.
 */
class PageQueue(private val limit: Long = DEFAULT_LIMIT) {
    private sealed class Item {
        object Opened : Item()
        class Bytes(first: ByteArray) : Item() {
            var data: ByteArray = first.copyOf()
            var size: Int = first.size
            fun append(b: ByteArray) {
                if (size + b.size > data.size) data = data.copyOf(maxOf(data.size * 2, size + b.size))
                b.copyInto(data, size)
                size += b.size
            }
        }
        class Text(val s: String) : Item()
        class Closed(val code: Int) : Item()
    }

    private val items = ArrayList<Item>()
    private var waiting = 0L
    private var isClosed = false

    @Synchronized fun opened() {
        if (isClosed) return
        items.add(Item.Opened)
    }

    /** False when more than [limit] bytes would now be waiting; then nothing is added. */
    @Synchronized fun bytes(b: ByteArray): Boolean {
        if (isClosed) return true
        if (waiting + b.size > limit) return false
        waiting += b.size
        if (b.isEmpty()) return true
        val last = items.lastOrNull()
        if (last is Item.Bytes) last.append(b) else items.add(Item.Bytes(b))
        return true
    }

    /** False when more than [limit] characters would now be waiting; then nothing is added. */
    @Synchronized fun text(s: String): Boolean {
        if (isClosed) return true
        if (waiting + s.length > limit) return false
        waiting += s.length
        items.add(Item.Text(s))
        return true
    }

    /** Only the first close counts; after a close nothing else is added. */
    @Synchronized fun closed(code: Int) {
        if (isClosed) return
        isClosed = true
        items.add(Item.Closed(code))
    }

    /** Too much waited: everything is dropped and [BEHIND] is queued as the close. */
    @Synchronized fun overflowed() {
        items.clear()
        waiting = 0
        isClosed = true
        items.add(Item.Closed(BEHIND))
    }

    /** Everything waiting as items, or null when nothing is. Nothing waits afterwards. */
    @Synchronized fun drain(): List<String>? {
        waiting = 0
        if (items.isEmpty()) return null
        val out = items.map {
            when (it) {
                Item.Opened -> "o"
                is Item.Bytes -> "b" + Base64.getEncoder().encodeToString(it.data.copyOf(it.size))
                is Item.Text -> "t" + it.s
                is Item.Closed -> "c" + it.code
            }
        }
        items.clear()
        return out
    }

    companion object { const val DEFAULT_LIMIT = 8L * 1024 * 1024; const val BEHIND = 4008 }
}

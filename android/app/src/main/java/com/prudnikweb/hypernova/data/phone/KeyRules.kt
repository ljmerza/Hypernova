package com.prudnikweb.hypernova.data.phone

/**
 * How `ensure()` sees the keystore, one try at a time. Each call may throw; a throw is a failed read.
 * [K] is whatever the caller hands back (on Android, the public and private key).
 */
interface KeyShelf<K> {
    /** Loads the keystore and says whether it holds anything under the alias. Throws when it can't tell. */
    fun holdsAlias(): Boolean

    /** Reads the entry under the alias: the key, or null when the entry is not a private key with a certificate. */
    fun read(): K?

    /** Makes a new key under the alias and returns it. Only ever called when [holdsAlias] said no. */
    fun make(): K
}

/** The phone's key is there (or may be there) but couldn't be read. Nothing was made, deleted or written. */
class DeviceKeyUnreadable(cause: Throwable) :
    IllegalStateException("the phone's key couldn't be read: ${cause.message ?: cause.javaClass.name}", cause)

/** Change 2: a key that can't be read is never replaced. */
object DeviceKeyLookup {
    /** Three tries in all; these are the waits between them, in milliseconds. */
    val WAITS: List<Long> = listOf(100L, 300L)

    /**
     * The key under the alias if the keystore can be read and holds one. A new key is made only when the keystore
     * clearly says it holds nothing under the alias. Any failure to read is retried after [WAITS]; if every try
     * fails, [DeviceKeyUnreadable] is thrown with the last error as its cause, and nothing is made.
     * A failure inside [KeyShelf.make] itself is not a read failure and goes straight to the caller.
     */
    fun <K> ensure(shelf: KeyShelf<K>, sleep: (Long) -> Unit = { Thread.sleep(it) }): K {
        var last: Throwable? = null
        for (attempt in 0..WAITS.size) {
            if (attempt > 0) sleep(WAITS[attempt - 1])
            val holds = try {
                shelf.holdsAlias()
            } catch (e: Exception) {
                last = e
                continue
            }
            if (!holds) return shelf.make()
            try {
                val key = shelf.read()
                if (key != null) return key
                last = IllegalStateException("the entry under the alias is not a private key with a certificate")
            } catch (e: Exception) {
                last = e
            }
        }
        throw DeviceKeyUnreadable(last!!)
    }
}

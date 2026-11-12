package com.prudnikweb.hypernova.data.share

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

sealed interface ShareTarget {
    data class Session(val id: String) : ShareTarget
    data class NewSession(val projectPath: String?) : ShareTarget // null: the sheet chooses
}

/** The shared files once copied and turned into the host's attachments. */
class ShareStaged<T>(val items: List<T>, val failed: Int, val tooBig: Int)

interface ShareDeliveryHost<T> {
    fun attach(sessionId: String?, items: List<T>)   // into that session's box, or (null) the New session sheet's draft
    fun warn(tooBig: Boolean)                        // one short note: a file too big (true) or one that couldn't be read (false)
    fun giveBack(sessionId: String, text: String)    // put text in that session's box
    fun openSession(sessionId: String)               // open the app on that session
    fun openApp()                                    // open the app (the New session sheet then opens by itself)
    fun finish()                                     // close the share screen
}

class ShareDelivery<T>(private val handOff: NewSessionHandOff) {
    private val lock = Any()
    private var started = false

    /** Compose state: true from the first tap on. */
    var delivering: Boolean by mutableStateOf(false)
        private set

    /** Starts delivering in [scope], once: false when it had already started. */
    fun deliver(
        scope: CoroutineScope,
        target: ShareTarget,
        text: String?,
        staged: suspend () -> ShareStaged<T>?,
        host: ShareDeliveryHost<T>,
    ): Boolean {
        synchronized(lock) {
            if (started) return false
            started = true
        }
        delivering = true
        scope.launch {
            try {
                val ready = try {
                    staged()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    return@launch // Nothing more to do; the finally still closes the screen.
                }
                hand(target, text, ready, host)
            } finally {
                host.finish()
            }
        }
        return true
    }

    private fun hand(target: ShareTarget, text: String?, ready: ShareStaged<T>?, host: ShareDeliveryHost<T>) {
        val sessionId = (target as? ShareTarget.Session)?.id
        if (ready != null) {
            if (ready.items.isNotEmpty()) host.attach(sessionId, ready.items)
            if (ready.failed > 0 || ready.tooBig > 0) host.warn(ready.tooBig > 0)
        }
        when (target) {
            is ShareTarget.Session -> {
                if (!text.isNullOrBlank()) host.giveBack(target.id, text)
                host.openSession(target.id)
            }
            is ShareTarget.NewSession -> {
                handOff.openNewSession(target.projectPath, text)
                host.openApp()
            }
        }
    }
}

// Modified by Leonardo Merza, 2026. See NOTICE.
package com.prudnikweb.hypernova.data

import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONObject

/** Asks the server for a fresh reading of the account's usage, at most once every [EVERY_MS]. */
object UsageRefresh {
    const val EVERY_MS: Long = 300_000L

    /** When the last request went out (0: none yet), for the life of the process, whatever server is on screen. */
    private val last = AtomicLong(0L)

    /** Whether a request asked for at [now] goes out, given the last one went at [last] (0: none yet). */
    fun due(now: Long, last: Long): Boolean = last == 0L || now < last || now - last >= EVERY_MS

    /** Forgets the last time, as if none had gone. */
    fun reset() {
        last.set(0L)
    }

    /** Sends `POST /api/allowance/recheck` on [Core.scope] when one is due; returns at once. The answer is ignored. */
    fun ask() {
        val pairing = Core.pairing ?: return
        val now = System.currentTimeMillis()
        while (true) {
            val before = last.get()
            if (!due(now, before)) return
            if (last.compareAndSet(before, now)) break
        }
        Core.scope.launch {
            try {
                Api(pairing.baseUrl, pairing.token).post("/api/allowance/recheck", JSONObject())
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // The answer isn't used, and neither is a failure.
            }
        }
    }
}

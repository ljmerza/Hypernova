// Modified by Leonardo Merza, 2026. See NOTICE.
package com.prudnikweb.hypernova.data

import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONObject

/** Asks the server for a fresh reading of the account's usage, at most once every [PERIOD_MS]. */
object AllowanceRefresh {
    const val PERIOD_MS: Long = 300_000L

    /** When the last request went out (0: none yet), for the life of the process, whatever server is on screen. */
    private val last = AtomicLong(0L)

    /** Whether a request asked for at [now] goes out, given the last one went at [last] (0: none yet). */
    fun time(now: Long, last: Long): Boolean = last == 0L || now < last || now - last >= PERIOD_MS

    /** Forgets the last time, as if none had gone. */
    fun reset() {
        last.set(0L)
    }

    /** Sends `POST /api/allowance/recheck` on [Kernel.jobs] when one is due; returns at once. The answer is ignored. */
    fun request() {
        val pairing = Kernel.enrolment ?: return
        val now = System.currentTimeMillis()
        while (true) {
            val before = last.get()
            if (!time(now, before)) return
            if (last.compareAndSet(before, now)) break
        }
        Kernel.jobs.launch {
            try {
                Caller(pairing.address, pairing.secret).send("/api/allowance/recheck", JSONObject())
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // The answer isn't used, and neither is a failure.
            }
        }
    }
}

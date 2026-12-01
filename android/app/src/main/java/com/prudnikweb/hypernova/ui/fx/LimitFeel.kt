package com.prudnikweb.hypernova.ui.fx

import com.prudnikweb.hypernova.data.Allowance
import kotlin.math.abs

/**
 * Decides, reading by reading, whether the phone should buzz because the 5-hour limit was just hit.
 * Keeps the current limit (if any), when it started lifting, and the start and reset of the limit before.
 */
internal class LimitFeel() {
    private var current = false
    private var currentReset = 0L
    private var liftingSince: Long? = null
    private var lastStart: Long? = null
    private var lastReset: Long? = null

    fun see(usage: Allowance, now: Long, reduced: Boolean): Boolean {
        if (usage.weekCapped) return false
        val start = usage.cappedAt ?: now
        return if (usage.capped && !isStale(usage, start, now)) limited(usage, start, now, reduced) else free(now)
    }

    private fun isStale(usage: Allowance, start: Long, now: Long): Boolean {
        val reset = lastReset ?: return false
        if (current || now < reset - SLACK) return false
        return start == lastStart || abs(usage.shortRefillTime - reset) <= STALE_MATCH
    }

    private fun limited(usage: Allowance, start: Long, now: Long, reduced: Boolean): Boolean {
        liftingSince = null
        currentReset = usage.shortRefillTime
        if (current) return false
        current = true
        val previousStart = lastStart
        lastStart = start
        val justHit = now - start < FRESH
        val sameWindow = lastReset?.let { it > now && abs(usage.shortRefillTime - it) <= SAME_WINDOW } ?: false
        val comingBack = start == previousStart || sameWindow
        return justHit && !reduced && !comingBack
    }

    private fun free(now: Long): Boolean {
        if (!current) return false
        val since = liftingSince ?: now.also { liftingSince = it }
        if (now >= currentReset - SLACK || now - since >= HOLD) {
            current = false
            liftingSince = null
            lastReset = currentReset
        }
        return false
    }

    private companion object {
        const val FRESH = 4_000L
        const val HOLD = 15_000L
        const val SAME_WINDOW = 3 * 60_000L
        const val STALE_MATCH = 10_000L
        const val SLACK = 2_000L
    }
}

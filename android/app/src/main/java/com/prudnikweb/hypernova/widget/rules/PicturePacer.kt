package com.prudnikweb.hypernova.widget.rules

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What a [PicturePacer] asks of whoever draws. */
interface PacerHooks<M> {
    /** The current model, now. */
    fun fresh(): M

    /** The screen is on (unknown counts as on). */
    fun screenOn(): Boolean

    /** [a] shows the same as [b]. */
    fun same(a: M, b: M): Boolean

    /** Nothing waits, but the picture shown isn't live and its alarm's time has passed. */
    fun staleOnWake(): Boolean

    /** Draws one picture of [m]; may suspend (the views are built off the main thread). */
    suspend fun paint(m: M)
}

/**
 * When a picture is drawn. Everything here runs in [scope], which must run one thing at a time (the main thread
 * in the app, a test dispatcher in the tests); the public calls only post to it.
 *
 * - Never more often than once per [gapMs], counted from the start of the last picture: a change within the gap
 *   waits for it, and what comes meanwhile is drawn together, once, with the newest model.
 * - A model the same as the last picture draws nothing and drops what waits.
 * - Nothing while the screen is off; [wake] draws what waits at once (or a fresh model when the shown one is stale).
 * - [now] (the platform asking, a tap's feedback, the alarm) drops what waits and draws the current model at once,
 *   past the gap and with the screen on or off, then calls its `done`, also when drawing fails.
 * - Pictures never overlap, and one that has begun is always finished.
 */
class PicturePacer<M : Any>(
    private val scope: CoroutineScope,
    private val clock: () -> Long,
    private val hooks: PacerHooks<M>,
    private val gapMs: Long = GAP_MS,
) {
    private var waiting: M? = null
    private var lastBegun: M? = null
    private var lastStart: Long? = null
    private var drawing = false
    private var timer: Job? = null
    private var asked: MutableList<() -> Unit>? = null

    /** A new current model. */
    fun offer(m: M) {
        scope.launch {
            val last = lastBegun
            if (last != null && hooks.same(m, last)) {
                waiting = null
                stopTimer()
            } else {
                waiting = m
                pump()
            }
        }
    }

    /** The screen came on, or the phone was unlocked. */
    fun wake() {
        scope.launch {
            if (waiting != null || hooks.staleOnWake()) ask(null) else pump()
        }
    }

    /** Draws the current model at once, past the gap; then [done]. */
    fun now(done: (() -> Unit)? = null) {
        scope.launch { ask(done) }
    }

    private fun ask(done: (() -> Unit)?) {
        waiting = null
        stopTimer()
        val list = asked ?: mutableListOf<() -> Unit>().also { asked = it }
        if (done != null) list += done
        pump()
    }

    private fun stopTimer() {
        timer?.cancel()
        timer = null
    }

    private fun pump() {
        if (drawing) return
        val list = asked
        if (list != null) {
            asked = null
            // The current model is the newest: whatever was offered meanwhile is in it.
            waiting = null
            stopTimer()
            val m = try {
                hooks.fresh()
            } catch (t: Throwable) {
                list.forEach { runDone(it) }
                return
            }
            draw(m, list)
            return
        }
        val m = waiting ?: return
        if (!hooks.screenOn()) {
            stopTimer()
            return
        }
        val start = lastStart
        val wait = if (start == null) 0L else start + gapMs - clock()
        if (wait <= 0) {
            waiting = null
            stopTimer()
            draw(m, emptyList())
        } else if (timer == null) {
            timer = scope.launch {
                delay(wait)
                timer = null
                pump()
            }
        }
    }

    private fun draw(m: M, done: List<() -> Unit>) {
        drawing = true
        lastStart = clock()
        lastBegun = m
        scope.launch {
            try {
                withContext(NonCancellable) { hooks.paint(m) }
            } catch (_: Throwable) {
                // A picture Android refuses is skipped; the next goes on.
            } finally {
                drawing = false
                done.forEach { runDone(it) }
                pump()
            }
        }
    }

    private fun runDone(f: () -> Unit) {
        try {
            f()
        } catch (_: Throwable) {
        }
    }

    companion object {
        const val GAP_MS = 1500L
    }
}

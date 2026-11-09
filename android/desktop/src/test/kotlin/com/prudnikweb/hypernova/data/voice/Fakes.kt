package com.prudnikweb.hypernova.data.voice

/** Delays on a virtual clock: blocks run only when the test advances time. */
class FakeDelays : Delays {
    var now = 0L
        private set

    private class Pending(val due: Long, val order: Int, val block: () -> Unit) {
        var cancelled = false
    }

    private val pending = mutableListOf<Pending>()
    private var counter = 0
    val requested = mutableListOf<Long>()

    override fun after(ms: Long, block: () -> Unit): TimerHandle {
        requested += ms
        val p = Pending(now + ms, counter++, block)
        pending += p
        return TimerHandle { p.cancelled = true }
    }

    val waiting: Int get() = pending.count { !it.cancelled }

    fun advance(ms: Long) {
        val target = now + ms
        while (true) {
            val next = pending.filter { !it.cancelled && it.due <= target }.minWithOrNull(compareBy({ it.due }, { it.order }))
                ?: break
            pending.remove(next)
            now = maxOf(now, next.due)
            next.block()
        }
        now = target
        pending.removeAll { it.cancelled }
    }

    /** Runs whatever is due now, such as zero-length delays. */
    fun runDue() = advance(0)
}

class FakeHearing(override val startedAtMs: Long = 0L) : Hearing {
    var phase: HearingPhase = HearingPhase.Warming
    var watcher: ((HearingPhase) -> Unit)? = null
    /** The last watcher ever given, even after watching stopped: to play a late report. */
    var lastWatcher: ((HearingPhase) -> Unit)? = null
    var wrapUps = 0
    var discards = 0
    var level = 0f
    var finishOnWrapUp: String? = null

    override fun watch(watcher: ((HearingPhase) -> Unit)?) {
        this.watcher = watcher
        if (watcher != null) {
            lastWatcher = watcher
            watcher(phase)
        }
    }

    override fun loudness(): Float = level

    override fun wrapUp() {
        wrapUps++
        finishOnWrapUp?.let { emit(HearingPhase.Finished(it)) }
    }

    override fun discard() {
        discards++
        emit(HearingPhase.Discarded)
    }

    fun emit(next: HearingPhase) {
        phase = next
        watcher?.invoke(next)
    }

    fun emitLate(next: HearingPhase) {
        phase = next
        lastWatcher?.invoke(next)
    }
}

class FakeMemory(
    override var firstTipShown: Boolean = false,
    override var moreTipShown: Boolean = false,
    override var micRequestedBefore: Boolean = false,
) : TalkMemory

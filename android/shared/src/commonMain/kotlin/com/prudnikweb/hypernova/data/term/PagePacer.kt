package com.prudnikweb.hypernova.data.term

/** Where the pacer's passes run: the page's thread. */
interface PageClock {
    /** To run soon, on the page's thread. */
    fun post(block: () -> Unit)
    /** To run after [ms] on the page's thread; returns a cancel. */
    fun postDelayed(ms: Long, block: () -> Unit): () -> Unit
}

/**
 * One call to the page at a time: at most one call is in flight, and everything arriving
 * meanwhile is collected and goes in the next one. [wake] may be called from any thread.
 */
class PagePacer(
    private val clock: PageClock,
    /** Hands [items] to the page. */
    private val deliver: (items: List<String>) -> Unit,
    private val stuckMs: Long = 2000,
) {
    private val lock = Any()
    private var posted = false
    private var inFlight = false
    private var stuckCancel: (() -> Unit)? = null
    /** Which call the stuck timer belongs to, so a stale timer does nothing. */
    private var callNumber = 0L
    @Volatile private var queue: PageQueue? = null

    /** Something is waiting: pass it on as soon as the page's thread is free. */
    fun wake() {
        synchronized(lock) {
            if (posted) return
            posted = true
        }
        clock.post { pass() }
    }

    /** The page has taken the last call. */
    fun took() {
        val cancel: (() -> Unit)?
        synchronized(lock) {
            cancel = stuckCancel
            stuckCancel = null
            inFlight = false
            callNumber++
        }
        cancel?.invoke()
        wake()
    }

    /** The queue to drain from; null means nothing to deliver. */
    fun current(queue: PageQueue?) {
        this.queue = queue
    }

    private fun pass() {
        val items: List<String>
        val number: Long
        synchronized(lock) {
            posted = false
            if (inFlight) return
            items = queue?.drain() ?: return
            inFlight = true
            number = ++callNumber
        }
        val cancel = clock.postDelayed(stuckMs) { stuck(number) }
        val stale: Boolean
        synchronized(lock) {
            stale = callNumber != number
            if (!stale) stuckCancel = cancel
        }
        if (stale) cancel()
        deliver(items)
    }

    private fun stuck(number: Long) {
        synchronized(lock) {
            if (callNumber != number || !inFlight) return
            inFlight = false
            stuckCancel = null
            callNumber++
        }
        pass()
    }
}

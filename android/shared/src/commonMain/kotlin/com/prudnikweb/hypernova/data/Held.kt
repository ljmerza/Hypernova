package com.prudnikweb.hypernova.data

/**
 * Fork: held prompts (docs/PROTOCOL.md, "Held prompts"). A prompt sent while Claude waits for the
 * owner's answer is held on the Mac (`session.held`) and typed in once Claude Code's input box is
 * back. The chat draws each as the owner's own bubble, "Held", just above the asks waiting at the
 * bottom. Pure, unit-tested.
 */
object Held {
    /** How far back the chat looks for a held prompt's own event. */
    private const val LOOKBACK = 20

    /**
     * [held] as the chat draws them, oldest first. One the Mac has typed in already (an event or a
     * queue entry names the same send) is left out: the session's own update is a moment behind.
     */
    fun items(held: List<UpcomingRecord>, events: List<PostRecord>, queue: List<UpcomingRecord>): List<Post.Mine> {
        if (held.isEmpty()) return emptyList()
        val shown = HashSet<String>()
        for (e in events.asReversed().take(LOOKBACK)) (e as? PostRecord.Mine)?.sendRef?.let(shown::add)
        for (q in queue) q.sendRef?.let(shown::add)
        return held.filter { it.sendRef == null || it.sendRef !in shown }.map(::item)
    }

    fun item(h: UpcomingRecord) = Post.Mine(
        rowId = "held:${h.ref}",
        content = h.content,
        delivery = Delivery.Held,
        documents = h.documents,
        invocation = if (h.documents.isEmpty()) ShortcutCall.fromText(h.content) else null,
        heldId = h.ref,
        editing = h.editing,
    )

    /**
     * Held prompts in [before] that [after] no longer has: the Mac typed them in (or let them go,
     * and its notice says so), except the ones this phone took back itself ([removed]).
     */
    fun left(before: List<UpcomingRecord>, after: List<UpcomingRecord>, removed: Set<String>): List<UpcomingRecord> {
        if (before.isEmpty()) return emptyList()
        val still = after.mapTo(HashSet()) { it.ref }
        return before.filter { it.ref !in still && it.ref !in removed }
    }
}

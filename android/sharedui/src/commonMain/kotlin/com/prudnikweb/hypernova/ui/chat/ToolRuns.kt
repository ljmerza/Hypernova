package com.prudnikweb.hypernova.ui.chat

import com.prudnikweb.hypernova.data.Post

/**
 * Fork: the chat's rows. A run of Claude's work between messages (tool rows, terminals and the
 * thinking between them) with at least [ToolRuns.MIN] tool calls folds into one line ("8 tools ·
 * Read ×3 · Bash ×2"), so the chat reads as messages and replies with the detail a tap away. A
 * run of MCP calls, alone or with lookups, folds from one call, named by server ("home-assistant
 * ×3"). Diffs, failed calls and charts are never folded away: the run folds around them
 * (docs/DECISIONS.md, "MCP and tool runs fold like Claude Code").
 */
internal sealed interface ChatRow {
    val key: String

    /** True when [itemKey] is this row's item, or one of its run's. */
    fun has(itemKey: String): Boolean

    data class One(val item: Post) : ChatRow {
        override val key: String get() = item.rowId
        override fun has(itemKey: String) = item.rowId == itemKey
    }

    /** Keyed by its first item, so a run that grows at the tail keeps its place and its open state. */
    data class Run(val items: List<Post>) : ChatRow {
        override val key: String = PREFIX + items.first().rowId
        override fun has(itemKey: String) = items.any { it.rowId == itemKey }
        val calls: Int get() = items.count(ToolRuns::isCall)
        val running: Boolean get() = items.any(ToolRuns::running)

        /**
         * Each verb with how often it ran, in the order they first ran: ("Read", 3), ("Bash", 2);
         * an MCP call by its server: ("home-assistant", 3).
         */
        val verbs: List<Pair<String, Int>>
            get() {
                val counts = LinkedHashMap<String, Int>()
                for (it in items) ToolRuns.name(it)?.let { v -> counts[v] = (counts[v] ?: 0) + 1 }
                return counts.map { (v, n) -> v to n }
            }

        /** The latest call in words, for the fold line while it runs: "ha_get_state · light.kitchen". */
        val hint: String? get() = items.lastOrNull(ToolRuns::isCall)?.let(ToolRuns::hint)

        companion object {
            const val PREFIX = "run:"
        }
    }

    /** Fork: the asks still waiting for an answer, stacked in one row at the end (AskStack.kt). */
    data class Asks(val asks: List<Post.Permit>) : ChatRow {
        override val key: String get() = "asks"
        override fun has(itemKey: String) = asks.any { it.rowId == itemKey }
    }

    /**
     * Fork: Claude Code's own permission dialog in the session's terminal, where the asks go (the
     * last row), as an approval card (TerminalAskCard.kt). Only with no approval waiting: one
     * that is answers the same dialog.
     */
    data class TermAsk(val ask: com.prudnikweb.hypernova.data.TerminalAsk) : ChatRow {
        override val key: String get() = "term-ask"
        override fun has(itemKey: String) = false
    }
}

/** Pure, unit-tested. */
internal object ToolRuns {
    /** Fewer calls than this stay as they are: folding two rows saves next to nothing. */
    const val MIN = 3

    /** Built-in tools that only look things up: with MCP calls, a run of them folds from one call. */
    private val LOOKUPS = setOf("Read", "Grep", "Glob", "LS", "ToolSearch", "WebSearch", "WebFetch")

    fun isMcp(it: Post) = it is Post.Call && it.server != null
    private fun isLookup(it: Post) = it is Post.Call && it.server == null && it.action in LOOKUPS

    /**
     * Never folded away: what a change did, a call that failed, and a chart Claude Code drew (owner, 2026-11-22: "draw chart
     * functionality"). They split a run instead.
     */
    fun standsOut(it: Post) = it is Post.Patch || failed(it) || (it is Post.Call && it.chart != null)

    /** A stretch of work folds with [MIN] calls, or from one when they're MCP calls and lookups only. */
    fun folds(work: List<Post>): Boolean {
        val calls = work.filter(::isCall)
        if (calls.isEmpty()) return false
        if (calls.any(::isMcp) && calls.all { isMcp(it) || isLookup(it) }) return true
        return calls.size >= MIN
    }

    /** What the fold line calls a call: its verb, or an MCP call's server. */
    fun name(it: Post): String? = (it as? Post.Call)?.server ?: verb(it)

    /** A call in a few words: "ha_get_state · light.kitchen", "Read · App.kt", "Bash · npm test". */
    fun hint(it: Post): String? = when (it) {
        is Post.Call -> listOf(it.action, it.aim)
        is Post.Shell -> listOf("Bash", it.invocation.lineSequence().firstOrNull().orEmpty())
        is Post.Patch -> listOf(it.action ?: "Edit", it.document)
        else -> emptyList()
    }.map { s -> s.trim() }.filter { s -> s.isNotEmpty() }.joinToString(" · ").ifEmpty { null }

    fun isWork(it: Post) = it is Post.Call || it is Post.Shell || it is Post.Patch || it is Post.Musing
    fun isCall(it: Post) = it is Post.Call || it is Post.Shell || it is Post.Patch

    fun verb(it: Post): String? = when (it) {
        is Post.Call -> it.action
        is Post.Shell -> "Bash"
        is Post.Patch -> it.action ?: "Edit"
        else -> null
    }

    fun failed(it: Post) = when (it) {
        is Post.Call -> it.broke
        is Post.Shell -> !it.inFlight && (it.exitStatus ?: 0) != 0
        else -> false
    }

    fun running(it: Post) = when (it) {
        is Post.Call -> it.inFlight
        is Post.Shell -> it.inFlight
        else -> false
    }

    fun rows(items: List<Post>): List<ChatRow> {
        val out = ArrayList<ChatRow>(items.size)
        var i = 0
        while (i < items.size) {
            if (!isWork(items[i])) {
                out += ChatRow.One(items[i])
                i++
                continue
            }
            var j = i
            while (j < items.size && isWork(items[j]) && !standsOut(items[j])) j++
            if (j == i) {
                // A diff or a failure: its own row, between the folds before and after it.
                out += ChatRow.One(items[i])
                i++
                continue
            }
            val run = items.subList(i, j)
            if (folds(run)) out += ChatRow.Run(run.toList()) else run.forEach { out += ChatRow.One(it) }
            i = j
        }
        return out
    }
}

package com.prudnikweb.hypernova.data.notify

import com.prudnikweb.hypernova.data.PermitRecord

/**
 * An approval's kind as the server says it: `call` (a tool's ask), `inquiry` (a question), `proposal` (a plan). The
 * host's helpers (`NeedsYouSummary`, `NotifyButtons`, `AllowRule`) compare these same words since Change 5, so each
 * approval reaches them exactly as it came; an old word (`tool`, `question`, `plan`) is a word they don't know.
 */
object AskKind {
    /** A tool's ask. */
    const val CALL = "call"
    /** A question (AskUserQuestion). */
    const val INQUIRY = "inquiry"
    /** A plan. */
    const val PROPOSAL = "proposal"

    /** Whether [a] is a tool's ask. */
    fun isCall(a: PermitRecord): Boolean = a.category == CALL
}

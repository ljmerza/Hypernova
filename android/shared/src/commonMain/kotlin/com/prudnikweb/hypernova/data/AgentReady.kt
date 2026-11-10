package com.prudnikweb.hypernova.data

import androidx.compose.runtime.Immutable

/**
 * Why an agent can't start a new session on a server (docs/DECISIONS.md, "Only an agent that's set up can be
 * picked", 2026-11-10). The words are the app's own, or the server's for Codex's problems ([AgentReady.words]).
 */
enum class NotReady {
    /** Claude Code isn't installed there. */
    ClaudeMissing,
    /** Claude Code is signed out, and no provider other than the subscription can run it. */
    ClaudeSignedOut,
    /** The account has no Claude plan, and no provider other than the subscription can run it. */
    ClaudeNoPlan,
    /** Codex isn't installed there. */
    CodexMissing,
    /** Codex is older than the version Hypernova needs. */
    CodexTooOld,
    /** Codex is on and signed out. */
    CodexSignedOut,
    /** Codex is on and the server reports a problem with it (it can't reach Codex, say). */
    CodexProblem,
}

/**
 * Which agents are set up to start a session on one server, and why not: the New session sheet's and the desktop's
 * form's one rule. The owner (2026-11-10): "when starting a new session if codex or Claude isn't set up for that
 * server you shouldn't be able to even select the button".
 *
 * - **Claude Code** is set up when it's installed (an older server that doesn't say always had it) and its account
 *   isn't signed out or without a plan, unless a provider other than the subscription can run it, as the sheet's
 *   provider choice already allows ([healthyOther]). A limit, a hold or no credit isn't "not set up": the sheet
 *   says those as before.
 * - **Codex** is set up when it's installed, not too old, signed in, with no problem reported. Off for Hypernova
 *   still counts: its first session turns it on by design ("Codex as a second agent"), and while it's off the
 *   server reads neither its account nor a problem.
 *
 * [codexProblem]: the server's own words for [NotReady.CodexTooOld] and [NotReady.CodexProblem].
 */
@Immutable
data class AgentReady(val claude: NotReady?, val codex: NotReady?, val codexProblem: String? = null) {
    val claudeReady: Boolean get() = claude == null
    val codexReady: Boolean get() = codex == null
    /** Something can start here. With nothing ready the sheet says so and Start stays off. */
    val any: Boolean get() = claudeReady || codexReady
    /** Both agents installed: the sheet offers the choice, the one that isn't ready greyed. */
    val choice: Boolean get() = claude != NotReady.ClaudeMissing && codex != NotReady.CodexMissing

    fun ready(agent: String): Boolean = if (agent == AgentKind.CODEX) codexReady else claudeReady

    private fun installed(agent: String): Boolean = if (agent == AgentKind.CODEX) codex != NotReady.CodexMissing else claude != NotReady.ClaudeMissing

    /**
     * The agent the sheet is on, for the one [picked] (or remembered): that one while it's ready, else the other one
     * if that is. With neither ready, [picked], unless only the other one is installed.
     */
    fun on(picked: String): String {
        val other = if (picked == AgentKind.CODEX) AgentKind.CLAUDE else AgentKind.CODEX
        return when {
            ready(picked) -> picked
            ready(other) -> other
            !installed(picked) && installed(other) -> other
            else -> picked
        }
    }

    /**
     * What the sheet says under the agents, one line each: every installed agent that isn't ready, but Claude Code's
     * when [subscriptionSays] (the sheet's own line about the subscription already says it, with Add a provider).
     * With neither agent installed, that Claude Code isn't.
     */
    fun reasons(subscriptionSays: Boolean): List<NotReady> {
        if (claude == NotReady.ClaudeMissing && codex == NotReady.CodexMissing) return listOf(NotReady.ClaudeMissing)
        return listOfNotNull(
            claude?.takeIf { it != NotReady.ClaudeMissing && !subscriptionSays },
            codex?.takeIf { it != NotReady.CodexMissing },
        )
    }

    /** One short line for [n] on server [server] ("Codex is signed out on k1"). */
    fun words(r: Strings, n: NotReady, server: String): String = when (n) {
        NotReady.ClaudeMissing -> r.getString(Str.ns_claude_missing, server)
        NotReady.ClaudeSignedOut -> r.getString(Str.why_signed_out, server)
        NotReady.ClaudeNoPlan -> r.getString(Str.why_no_plan)
        NotReady.CodexMissing -> r.getString(Str.ns_codex_missing, server)
        NotReady.CodexSignedOut -> r.getString(Str.notif_codex_signed_out, server)
        NotReady.CodexTooOld, NotReady.CodexProblem -> codexProblem ?: r.getString(Str.ns_codex_not_ready, server)
    }

    companion object {
        fun of(claude: ClaudeState?, codex: CodexState?, account: Account, providers: List<Provider>, now: Long): AgentReady {
            val otherProvider = providers.healthyOther(account, null, now) != null
            val c = when {
                !AgentLead.claudeAvailable(claude) -> NotReady.ClaudeMissing
                otherProvider -> null
                account.state == Account.LOGGED_OUT -> NotReady.ClaudeSignedOut
                account.state == Account.NO_SUBSCRIPTION -> NotReady.ClaudeNoPlan
                else -> null
            }
            val x = when {
                codex == null -> NotReady.CodexMissing
                !codex.available -> NotReady.CodexTooOld
                !codex.problem.isNullOrBlank() -> NotReady.CodexProblem
                codex.account?.signedIn == false -> NotReady.CodexSignedOut
                else -> null
            }
            val problem = codex?.problem?.takeIf { it.isNotBlank() && (x == NotReady.CodexTooOld || x == NotReady.CodexProblem) }
            return AgentReady(c, x, problem)
        }
    }
}

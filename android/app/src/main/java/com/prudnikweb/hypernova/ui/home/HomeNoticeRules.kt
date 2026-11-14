package com.prudnikweb.hypernova.ui.home

import com.prudnikweb.hypernova.data.Account
import com.prudnikweb.hypernova.data.Blocked
import com.prudnikweb.hypernova.data.Link
import com.prudnikweb.hypernova.data.Phase
import com.prudnikweb.hypernova.data.Provider
import com.prudnikweb.hypernova.data.ProviderStatus
import com.prudnikweb.hypernova.data.ProviderWords
import com.prudnikweb.hypernova.data.Session

internal const val ACCOUNT_CARD = "account"
internal const val REMOVED_CARD = "provider:removed"

/**
 * A state text built from parts: each part is written with its length first (and null as a lone mark), so two different
 * lists of parts can never give the same text, whatever characters the parts hold.
 */
private fun stateText(vararg parts: Any?): String = parts.joinToString("") { part ->
    if (part == null) "~" else part.toString().let { "${it.length}:$it" }
}

internal fun offlineAttention(link: Link): String = stateText(link.problem?.name, link.failedOver?.name)

internal fun accountAttention(a: Account, now: Long): String {
    val limit = a.resting(now)
    return stateText(a.state, a.reason, limit?.window, limit?.resetsAt)
}

internal fun accountCardShown(a: Account, now: Long): Boolean = when (a.state) {
    Account.OK -> false
    Account.LIMITED -> a.resting(now) != null
    Account.UNKNOWN -> !a.text.isNullOrBlank()
    else -> true
}

internal fun providerAttention(st: ProviderStatus): String = stateText(st.state, st.budget)

internal class Troubled(val provider: Provider, val sessions: Int)

internal fun troubledProviders(providers: List<Provider>, sessions: List<Session>): List<Troubled> =
    providers.mapNotNull { p ->
        val st = p.status ?: return@mapNotNull null
        if (p.builtIn) return@mapNotNull null
        val count = sessions.count { it.providerId == p.id && it.phase != Phase.Ended }
        if (ProviderWords.needsYou(st) || count > 0) Troubled(p, count) else null
    }

internal fun removedProviderSessions(providers: List<Provider>, sessions: List<Session>): List<Session> {
    if (providers.isEmpty()) return emptyList()
    val known = providers.mapTo(HashSet()) { it.id }
    return sessions.filter { s ->
        s.phase != Phase.Ended && s.blocked?.kind == Blocked.PROVIDER && s.providerId != null && s.providerId !in known
    }
}

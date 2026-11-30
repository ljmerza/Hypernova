package com.prudnikweb.hypernova.ui.home

import com.prudnikweb.hypernova.data.Identity
import com.prudnikweb.hypernova.data.HoldUp
import com.prudnikweb.hypernova.data.Reach
import com.prudnikweb.hypernova.data.ChatStage
import com.prudnikweb.hypernova.data.BackendInfo
import com.prudnikweb.hypernova.data.BackendStatus
import com.prudnikweb.hypernova.data.BackendText
import com.prudnikweb.hypernova.data.Chat

internal const val ACCOUNT_CARD = "account"
internal const val REMOVED_CARD = "provider:removed"

/**
 * A state text built from parts: each part is written with its length first (and null as a lone mark), so two different
 * lists of parts can never give the same text, whatever characters the parts hold.
 */
private fun stateText(vararg parts: Any?): String = parts.joinToString("") { part ->
    if (part == null) "~" else part.toString().let { "${it.length}:$it" }
}

internal fun offlineAttention(link: Reach): String = stateText(link.issue?.name, link.fellBackTo?.name)

internal fun accountAttention(a: Identity, now: Long): String {
    val limit = a.capNow(now)
    return stateText(a.condition, a.cause, limit?.bucket, limit?.refillTime)
}

internal fun accountCardShown(a: Identity, now: Long): Boolean = when (a.condition) {
    Identity.FINE -> false
    Identity.CAPPED -> a.capNow(now) != null
    Identity.UNCLEAR -> !a.content.isNullOrBlank()
    else -> true
}

internal fun providerAttention(st: BackendStatus): String = stateText(st.condition, st.spendCap)

internal class Struggling(val provider: BackendInfo, val sessions: Int)

internal fun troubledProviders(providers: List<BackendInfo>, sessions: List<Chat>): List<Struggling> =
    providers.mapNotNull { p ->
        val st = p.standing ?: return@mapNotNull null
        if (p.shipped) return@mapNotNull null
        val count = sessions.count { it.backendRef == p.ref && it.stage != ChatStage.Over }
        if (BackendText.yourMove(st) || count > 0) Struggling(p, count) else null
    }

internal fun removedProviderSessions(providers: List<BackendInfo>, sessions: List<Chat>): List<Chat> {
    if (providers.isEmpty()) return emptyList()
    val known = providers.mapTo(HashSet()) { it.ref }
    return sessions.filter { s ->
        s.stage != ChatStage.Over && s.heldUp?.cause == HoldUp.BACKEND && s.backendRef != null && s.backendRef !in known
    }
}

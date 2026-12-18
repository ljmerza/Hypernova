package com.prudnikweb.hypernova.ui.home

import com.prudnikweb.hypernova.data.BackendInfo
import com.prudnikweb.hypernova.data.BackendStatus
import com.prudnikweb.hypernova.data.BackendText
import com.prudnikweb.hypernova.data.Chat
import com.prudnikweb.hypernova.data.ChatStage
import com.prudnikweb.hypernova.data.HoldUp
import com.prudnikweb.hypernova.data.Identity
import com.prudnikweb.hypernova.data.Reach

internal const val IDENTITY_CARD = "account"
internal const val DROPPED_CARD = "provider:removed"

// A state text is its parts, each written either as "~" (null) or as "<length>:<chars>". Reading left to right, the
// first character of a part says which form it is, and a length says exactly where the part ends, so no two lists of
// parts can produce the same text, whatever characters the parts hold.
private fun stateText(vararg parts: String?): String = buildString {
    for (p in parts) {
        if (p == null) append('~') else append(p.length).append(':').append(p)
    }
}

internal fun unreachableCallout(link: Reach): String =
    stateText(link.issue?.name, link.fellBackTo?.name)

internal fun identityCallout(a: Identity, now: Long): String {
    val c = a.capNow(now)
    return stateText(a.condition, a.cause, c?.bucket, c?.refillTime?.toString())
}

internal fun identityCardShown(a: Identity, now: Long): Boolean = when (a.condition) {
    Identity.FINE -> false
    Identity.CAPPED -> a.capNow(now) != null
    Identity.UNCLEAR -> !a.content.isNullOrBlank()
    else -> true
}

internal fun backendCallout(st: BackendStatus): String =
    stateText(st.condition, st.spendCap.toString())

internal class Struggling(val backend: BackendInfo, val chats: Int)

internal fun troubledBackends(providers: List<BackendInfo>, sessions: List<Chat>): List<Struggling> =
    providers.mapNotNull { p ->
        val trouble = p.standing ?: return@mapNotNull null
        if (p.shipped) return@mapNotNull null
        val live = sessions.count { it.backendRef == p.ref && it.stage != ChatStage.Over }
        if (BackendText.yourMove(trouble) || live > 0) Struggling(p, live) else null
    }

internal fun removedBackendChats(providers: List<BackendInfo>, sessions: List<Chat>): List<Chat> {
    if (providers.isEmpty()) return emptyList()
    val known = providers.map { it.ref }.toSet()
    return sessions.filter { s ->
        val ref = s.backendRef
        s.stage != ChatStage.Over && s.heldUp?.cause == HoldUp.BACKEND && ref != null && ref !in known
    }
}

package com.prudnikweb.hypernova.ui.home

import com.prudnikweb.hypernova.data.ModelNames
import com.prudnikweb.hypernova.data.Session
import com.prudnikweb.hypernova.data.SessionState

/** Home's three groups, in the order they show. */
internal enum class HomeGroup(val key: String) { NeedsInput("group-needs"), Working("group-working"), Completed("group-done") }

/** The group a session's card sits in: it needs you, it is busy, or anything else (completed). */
internal fun homeGroup(s: Session): HomeGroup = when {
    s.state == SessionState.NeedsYou -> HomeGroup.NeedsInput
    s.busy -> HomeGroup.Working
    else -> HomeGroup.Completed
}

/** The non-empty groups of [sessions], in group order, each in [sort]'s order. */
internal fun homeGroups(sessions: List<Session>, sort: HomeSort = HomeSort.DEFAULT): List<Pair<HomeGroup, List<Session>>> =
    homeGroupsOf(sessions, { it }, sort = sort)

/** The non-empty groups of [items] by their [session], in group order, each in [sort]'s order. */
internal fun <T> homeGroupsOf(
    items: List<T>,
    session: (T) -> Session,
    server: (T) -> String? = { null },
    sort: HomeSort = HomeSort.DEFAULT,
): List<Pair<HomeGroup, List<T>>> {
    val order = sort.comparator(session, server)
    val by = items.groupBy { homeGroup(session(it)) }
    return HomeGroup.entries.mapNotNull { g -> by[g]?.takeIf { it.isNotEmpty() }?.let { g to it.sortedWith(order) } }
}

/** The model a card names: the agent's default ([defaultModel], else [word]) or the session's model in short words. */
internal fun cardModel(s: Session, defaultModel: String?, word: String): String? = when {
    s.modelDefault -> defaultModel ?: word
    s.model.isNotBlank() -> ModelNames.chip(s.model)
    else -> null
}

/** How much an offline server's cards are dimmed (the list applies it). */
internal const val OFFLINE_ALPHA = 0.5f

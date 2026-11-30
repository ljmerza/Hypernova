package com.prudnikweb.hypernova.ui.home

import com.prudnikweb.hypernova.data.LlmNames
import com.prudnikweb.hypernova.data.Chat
import com.prudnikweb.hypernova.data.ChatStage
import com.prudnikweb.hypernova.data.ChatState

/** Home's four groups, in the order they show (Claude Code's own order for its background jobs). */
internal enum class HomeGroup(val key: String) {
    ReadyForReview("group-review"), NeedsInput("group-needs"), Working("group-working"), Completed("group-done"),
}

/**
 * The group a session's card sits in: it needs you; it rests with pull requests waiting for review (even while agents
 * or monitors it started still run), unless it has ended or stopped on an error; it is busy; or anything else (completed).
 */
internal fun homeGroup(s: Chat): HomeGroup = when {
    s.condition == ChatState.YourTurn -> HomeGroup.NeedsInput
    s.reviewPrs > 0 && s.condition != ChatState.Busy && s.stage != ChatStage.Over && s.stage != ChatStage.Broke ->
        HomeGroup.ReadyForReview
    s.occupied -> HomeGroup.Working
    else -> HomeGroup.Completed
}

/** The non-empty groups of [sessions], in group order, each in [sort]'s order. */
internal fun homeGroups(sessions: List<Chat>, sort: HomeSort = HomeSort.DEFAULT): List<Pair<HomeGroup, List<Chat>>> =
    homeGroupsOf(sessions, { it }, sort = sort)

/** The non-empty groups of [items] by their [session], in group order, each in [sort]'s order. */
internal fun <T> homeGroupsOf(
    items: List<T>,
    session: (T) -> Chat,
    server: (T) -> String? = { null },
    sort: HomeSort = HomeSort.DEFAULT,
): List<Pair<HomeGroup, List<T>>> {
    val order = sort.comparator(session, server)
    val by = items.groupBy { homeGroup(session(it)) }
    return HomeGroup.entries.mapNotNull { g -> by[g]?.takeIf { it.isNotEmpty() }?.let { g to it.sortedWith(order) } }
}

/** The model a card names: the agent's default ([defaultModel], else [word]) or the session's model in short words. */
internal fun cardModel(s: Chat, defaultModel: String?, word: String): String? = when {
    s.modelDefault -> defaultModel ?: word
    s.llm.isNotBlank() -> LlmNames.short(s.llm)
    else -> null
}

/** How much an offline server's cards are dimmed (the list applies it). */
internal const val OFFLINE_ALPHA = 0.5f

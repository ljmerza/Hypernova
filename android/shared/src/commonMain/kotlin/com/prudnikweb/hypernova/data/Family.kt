package com.prudnikweb.hypernova.data

import androidx.compose.runtime.Immutable

// An isolated session under the session that started it (owner, 2026-12-15; docs/DESIGN.md, "A session's children"): who
// started it, and where it sits in a list. Decided here once; each app's list only draws the rows it's given.

/**
 * The session that started [s], an isolated one ([Isolation.startedBy]); null when that isn't said, isn't known here
 * ([find] has no such session) or is [s] itself. A session that went on as another ([replacedBy], after a rewind, or
 * [Chat.movedTo], on the other agent) is the one it went on as.
 */
fun starterOf(s: Chat, find: (String) -> Chat?, replacedBy: (String) -> String? = { null }): Chat? {
    var id = s.isolation?.startedBy ?: return null
    val seen = HashSet<String>()
    while (id != s.ref && seen.add(id)) {
        val here = find(id)
        val next = if (here == null) replacedBy(id) else here.movedTo?.takeIf { find(it) != null }
        id = next ?: return here
    }
    return null
}

/** [starterOf] among this server's sessions: an id means a session only on the server that said it. */
fun Station.starterOf(s: Chat): Chat? = starterOf(s, ::chat, ::replacedBy)

/** The isolated sessions [ref] started, of [chats]: those still open first, each part in the order they were started. */
fun startedFrom(ref: String, chats: List<Chat>, starterOf: (Chat) -> Chat?): List<Chat> =
    chats.filter { starterOf(it)?.ref == ref }.sortedWith(compareBy({ it.stage == ChatStage.Over }, { it.madeTime }, { it.ref }))

/** [startedFrom] among this server's sessions. */
fun Station.startedFrom(ref: String): List<Chat> = startedFrom(ref, chats) { starterOf(it) }

/**
 * A row of a list of sessions. [under]: it sits right below the session that started it, indented and joined to it, and
 * [goesOn] says the line goes on to another child below. Any other row stands by itself; a child that does says who
 * started it ([from]).
 */
@Immutable
data class FamilyRow<T>(val item: T, val starter: Chat? = null, val under: Boolean = false, val goesOn: Boolean = false) {
    /** The name of the session that started it, as a screen reader says it on every child; null when it's no child or has no name. */
    val starterName: String? get() = starter?.name?.takeIf { it.isNotBlank() }

    /** The name its "from" line says: only on a child standing by itself. */
    val from: String? get() = starterName.takeIf { !under }
}

/**
 * [groups], a list's sessions as it already groups and sorts them, as rows: each child moves from its own group to right
 * below the session that started it, several in the list's own [order]. It stays in its own group, standing by itself,
 * while it needs the person (a question is never hidden under another session), and while its starter isn't among the
 * rows to be seen: not in [groups] (ended, filtered out, not found by the search), in a [folded] group, or a child
 * itself, as there's one level only. A group left with no rows goes, and every session is in exactly one row, so a
 * group's count is its rows'.
 *
 * [session] and [server] give an item's session and the server it's on (null where the list shows one server), and
 * [starterOf] who started it, asked of its own server.
 */
fun <G, T> familyRows(
    groups: List<Pair<G, List<T>>>,
    order: Comparator<T>,
    folded: (G) -> Boolean,
    session: (T) -> Chat,
    starterOf: (T) -> Chat?,
    server: (T) -> String? = { null },
): List<Pair<G, List<FamilyRow<T>>>> {
    val rows = groups.map { (g, items) -> g to items.map { FamilyRow(it, starterOf(it)) } }
    /** Whose row it is, or would sit under: ids repeat across servers. */
    fun key(item: T, ref: String) = server(item) to ref
    // The rows a child can sit under: in view, and no child themselves.
    val open = rows.filterNot { folded(it.first) }.flatMap { it.second }
        .filter { it.starter == null }.mapTo(HashSet()) { key(it.item, session(it.item).ref) }
    fun home(row: FamilyRow<T>): Pair<String?, String>? = row.starter
        ?.takeIf { session(row.item).condition != ChatState.YourTurn }
        ?.let { key(row.item, it.ref) }?.takeIf { it in open }
    val children = rows.flatMap { it.second }.filter { home(it) != null }.sortedWith(compareBy(order) { it.item }).groupBy { home(it) }
    return rows.mapNotNull { (g, own) ->
        val placed = own.filter { home(it) == null }.flatMap { row ->
            val below = if (row.starter == null) children[key(row.item, session(row.item).ref)].orEmpty() else emptyList()
            listOf(row) + below.mapIndexed { i, child -> child.copy(under = true, goesOn = i < below.lastIndex) }
        }
        if (placed.isEmpty()) null else g to placed
    }
}

/**
 * The list with each session's [Chat.isolatedWorking] counted from the list itself: the isolated sessions that name it as
 * their starter and are working (starting, busy, or not yet told). The owner (2026-12-20): a session whose isolated
 * sessions still work isn't completed, so it stands in Working. Gives back the same list object when no count changes.
 */
fun List<Chat>.withIsolatedWorking(): List<Chat> {
    val working = HashMap<String, Int>()
    for (c in this) {
        val by = c.isolation?.startedBy ?: continue
        if (c.stage == ChatStage.Launching || c.stage == ChatStage.Busy || c.stage == ChatStage.Unclear) working[by] = (working[by] ?: 0) + 1
    }
    if (none { (working[it.ref] ?: 0) != it.isolatedWorking }) return this
    return map { c -> (working[c.ref] ?: 0).let { n -> if (n == c.isolatedWorking) c else c.copy(isolatedWorking = n) } }
}

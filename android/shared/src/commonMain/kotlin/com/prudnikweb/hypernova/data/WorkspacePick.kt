package com.prudnikweb.hypernova.data

/**
 * The New session sheet's project picker, without the screen: the list before anything is typed,
 * the search by a few typed letters, `~`-shortening, the rule for a new project's folder name, and
 * which project the sheet opens on.
 */
object WorkspacePick {
    /** At most this many projects in the Latest group. */
    const val LATEST = 5

    /** One group of the list: its [category], its heading ([caption], null for Latest) and its [workspaces] in order. */
    data class Band(val category: Sort, val caption: String?, val workspaces: List<Workspace>)

    enum class Sort { Latest, Top, Checkouts, Directory }

    private val HOME = Regex("^/(?:Users|home)/[^/]+(?=/|$)")
    private const val WORKTREES = "/.claude/worktrees/"
    private const val NAME_MAX = 64

    /** [path] with a leading `/Users/<name>` or `/home/<name>` shortened to `~`. */
    fun homeShort(path: String): String {
        val m = HOME.find(path) ?: return path
        return "~" + path.substring(m.range.last + 1)
    }

    /** The folder [path] lives in, `~`-shortened, without a trailing slash; empty when there's none. */
    fun above(path: String): String {
        val t = homeShort(path).trimEnd('/')
        val at = t.lastIndexOf('/')
        return if (at < 0) "" else t.substring(0, at)
    }

    /** The list before anything is typed: Latest, then the Top group, then the other groups. */
    fun bands(projects: List<Workspace>, root: String?): List<Band> {
        val recent = projects.filter { it.recentTime != null }
            .sortedByDescending { it.recentTime!! } // stable: equal times keep input order
            .take(LATEST)
        val recentPaths = recent.mapTo(HashSet()) { it.location }
        val rootLabel = root?.let { homeShort(it).trimEnd('/') }

        // Keyed by (kind, label), in order of the groups' first projects in the input.
        val buckets = LinkedHashMap<Pair<Sort, String>, MutableList<Workspace>>()
        for (p in projects) {
            if (p.location in recentPaths) continue
            buckets.getOrPut(keyOf(p, rootLabel)) { ArrayList() }.add(p)
        }

        val inside = compareBy<Workspace, String>(String.CASE_INSENSITIVE_ORDER) { it.name }.thenBy { it.location }
        val result = ArrayList<Band>()
        if (recent.isNotEmpty()) result.add(Band(Sort.Latest, null, recent))
        buckets.entries.firstOrNull { it.key.first == Sort.Top }?.let {
            result.add(Band(Sort.Top, it.key.second, it.value.sortedWith(inside)))
        }
        val others = buckets.entries.withIndex()
            .filter { it.value.key.first != Sort.Top }
            .sortedWith(
                compareByDescending<IndexedValue<Map.Entry<Pair<Sort, String>, MutableList<Workspace>>>> { e ->
                    e.value.value.maxOf { it.recentTime ?: 0L }
                }.thenBy { it.value.key.second }.thenBy { it.index },
            )
        for (e in others) result.add(Band(e.value.key.first, e.value.key.second, e.value.value.sortedWith(inside)))
        return result
    }

    private fun keyOf(p: Workspace, rootLabel: String?): Pair<Sort, String> {
        val t = homeShort(p.location)
        val w = t.indexOf(WORKTREES)
        if (w >= 0) {
            val owner = t.substring(0, w).trimEnd('/').substringAfterLast('/')
            return Sort.Checkouts to owner.ifEmpty { "/" }
        }
        val parent = above(p.location)
        if (rootLabel != null && parent == rootLabel) return Sort.Top to rootLabel
        return Sort.Directory to parent.ifEmpty { "/" }
    }

    private class Scored(val project: Workspace, val total: Int, val weakest: Int)

    /** The projects matching every word of [query], best first, scattered-letter matches only when nothing better. */
    fun seek(projects: List<Workspace>, query: String): List<Workspace> {
        val words = Loose.split(query)
        if (words.isEmpty()) return emptyList()
        val scored = ArrayList<Scored>()
        for (p in projects) {
            val path = homeShort(p.location)
            var total = 0
            var weakest = Int.MAX_VALUE
            var matched = true
            for (w in words) {
                val n = Loose.termHit(w, p.name)
                val q = Loose.termHit(w, path)
                if (n == null && q == null) { matched = false; break }
                val score = maxOf(n?.plus(150) ?: Int.MIN_VALUE, q ?: Int.MIN_VALUE)
                val plain = maxOf(n ?: Int.MIN_VALUE, q ?: Int.MIN_VALUE)
                total += score
                weakest = minOf(weakest, plain)
            }
            if (matched) scored.add(Scored(p, total, weakest))
        }
        val ordered = scored.sortedWith(
            compareByDescending<Scored> { it.total }
                .thenByDescending { it.project.recentTime ?: 0L }
                .thenBy(String.CASE_INSENSITIVE_ORDER) { it.project.name },
        )
        return Loose.sureOnly(ordered.map { it.project to it.weakest })
    }

    /** Whether [name] (trimmed) may be a new project's folder name. */
    fun nameAllowed(name: String): Boolean {
        val n = name.trim()
        if (n.isEmpty() || n.length > NAME_MAX) return false
        if (!(isAsciiAlnum(n[0]) || n[0] == '_')) return false
        return n.all { nameChar(it) }
    }

    /** What's typed, made into what a folder name could be (not promised valid: check with [nameAllowed]). */
    fun toName(typed: String): String {
        val t = typed.trim()
        val sb = StringBuilder()
        var inSpace = false
        for (c in t) {
            if (c.isWhitespace()) {
                if (!inSpace) sb.append('-')
                inSpace = true
            } else {
                inSpace = false
                if (nameChar(c)) sb.append(c)
            }
        }
        return sb.toString().take(NAME_MAX)
    }

    private fun isAsciiAlnum(c: Char) = c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9'
    private fun nameChar(c: Char) = isAsciiAlnum(c) || c == '.' || c == '_' || c == '-'

    /** The path of the project the sheet opens on, or null when there are no projects. */
    fun firstPick(projects: List<Workspace>, asked: String?, last: String?): String? {
        if (asked != null) {
            val hit = projects.firstOrNull { it.location == asked } ?: projects.firstOrNull { it.name == asked }
            if (hit != null) return hit.location
        }
        if (last != null && projects.any { it.location == last }) return last
        var best: Workspace? = null
        for (p in projects) {
            if (best == null || (p.recentTime ?: Long.MIN_VALUE) > (best.recentTime ?: Long.MIN_VALUE)) best = p
        }
        return best?.location
    }

    /**
     * [projects] with the folders picked lately ([picks]: path → when, in order) among them: a picked project is
     * active at the later of its own time and its pick's, in its place; a picked folder that isn't a project joins
     * after them, in the picks' order, named by its last path part, with no sessions. No picks: [projects] as is.
     */
    fun withPicks(projects: List<Workspace>, picks: Map<String, Long>): List<Workspace> {
        if (picks.isEmpty()) return projects
        val listed = HashSet<String>()
        val out = ArrayList<Workspace>(projects.size + picks.size)
        for (p in projects) {
            listed.add(p.location)
            val pick = picks[p.location]
            out.add(if (pick == null) p else p.copy(recentTime = maxOf(p.recentTime ?: pick, pick)))
        }
        for ((path, at) in picks) {
            if (path in listed) continue
            out.add(Workspace(path, lastPart(path), at, 0))
        }
        return out
    }

    /** The last part of [path], ignoring trailing `/`; the path itself when that leaves nothing. */
    private fun lastPart(path: String): String = path.trimEnd('/').substringAfterLast('/').ifEmpty { path }
}

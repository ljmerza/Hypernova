// Modified by Leonardo Merza, 2026. See NOTICE.
package com.prudnikweb.hypernova.data

/**
 * The New session sheet's project picker, without the screen: the list before anything is typed,
 * the search by a few typed letters, `~`-shortening, the rule for a new project's folder name, and
 * which project the sheet opens on.
 */
object ProjectPick {
    /** At most this many projects in the Recent group. */
    const val RECENT = 5

    /** One group of the list: its [kind], its heading ([label], null for Recent) and its [projects] in order. */
    data class Group(val kind: Kind, val label: String?, val projects: List<Project>)

    enum class Kind { Recent, Root, Worktrees, Folder }

    private val HOME = Regex("^/(?:Users|home)/[^/]+(?=/|$)")
    private const val WORKTREES = "/.claude/worktrees/"
    private const val NAME_MAX = 64

    /** [path] with a leading `/Users/<name>` or `/home/<name>` shortened to `~`. */
    fun tilde(path: String): String {
        val m = HOME.find(path) ?: return path
        return "~" + path.substring(m.range.last + 1)
    }

    /** The folder [path] lives in, `~`-shortened, without a trailing slash; empty when there's none. */
    fun parent(path: String): String {
        val t = tilde(path).trimEnd('/')
        val at = t.lastIndexOf('/')
        return if (at < 0) "" else t.substring(0, at)
    }

    /** The list before anything is typed: Recent, then the Root group, then the other groups. */
    fun groups(projects: List<Project>, root: String?): List<Group> {
        val recent = projects.filter { it.lastActivityAt != null }
            .sortedByDescending { it.lastActivityAt!! } // stable: equal times keep input order
            .take(RECENT)
        val recentPaths = recent.mapTo(HashSet()) { it.path }
        val rootLabel = root?.let { tilde(it).trimEnd('/') }

        // Keyed by (kind, label), in order of the groups' first projects in the input.
        val buckets = LinkedHashMap<Pair<Kind, String>, MutableList<Project>>()
        for (p in projects) {
            if (p.path in recentPaths) continue
            buckets.getOrPut(keyOf(p, rootLabel)) { ArrayList() }.add(p)
        }

        val inside = compareBy<Project, String>(String.CASE_INSENSITIVE_ORDER) { it.name }.thenBy { it.path }
        val result = ArrayList<Group>()
        if (recent.isNotEmpty()) result.add(Group(Kind.Recent, null, recent))
        buckets.entries.firstOrNull { it.key.first == Kind.Root }?.let {
            result.add(Group(Kind.Root, it.key.second, it.value.sortedWith(inside)))
        }
        val others = buckets.entries.withIndex()
            .filter { it.value.key.first != Kind.Root }
            .sortedWith(
                compareByDescending<IndexedValue<Map.Entry<Pair<Kind, String>, MutableList<Project>>>> { e ->
                    e.value.value.maxOf { it.lastActivityAt ?: 0L }
                }.thenBy { it.value.key.second }.thenBy { it.index },
            )
        for (e in others) result.add(Group(e.value.key.first, e.value.key.second, e.value.value.sortedWith(inside)))
        return result
    }

    private fun keyOf(p: Project, rootLabel: String?): Pair<Kind, String> {
        val t = tilde(p.path)
        val w = t.indexOf(WORKTREES)
        if (w >= 0) {
            val owner = t.substring(0, w).trimEnd('/').substringAfterLast('/')
            return Kind.Worktrees to owner.ifEmpty { "/" }
        }
        val parent = parent(p.path)
        if (rootLabel != null && parent == rootLabel) return Kind.Root to rootLabel
        return Kind.Folder to parent.ifEmpty { "/" }
    }

    private class Scored(val project: Project, val total: Int, val weakest: Int)

    /** The projects matching every word of [query], best first, scattered-letter matches only when nothing better. */
    fun search(projects: List<Project>, query: String): List<Project> {
        val words = Fuzzy.words(query)
        if (words.isEmpty()) return emptyList()
        val scored = ArrayList<Scored>()
        for (p in projects) {
            val path = tilde(p.path)
            var total = 0
            var weakest = Int.MAX_VALUE
            var matched = true
            for (w in words) {
                val n = Fuzzy.word(w, p.name)
                val q = Fuzzy.word(w, path)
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
                .thenByDescending { it.project.lastActivityAt ?: 0L }
                .thenBy(String.CASE_INSENSITIVE_ORDER) { it.project.name },
        )
        return Fuzzy.keepStrong(ordered.map { it.project to it.weakest })
    }

    /** Whether [name] (trimmed) may be a new project's folder name. */
    fun validName(name: String): Boolean {
        val n = name.trim()
        if (n.isEmpty() || n.length > NAME_MAX) return false
        if (!(isAsciiAlnum(n[0]) || n[0] == '_')) return false
        return n.all { nameChar(it) }
    }

    /** What's typed, made into what a folder name could be (not promised valid: check with [validName]). */
    fun asName(typed: String): String {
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
    fun initial(projects: List<Project>, asked: String?, last: String?): String? {
        if (asked != null) {
            val hit = projects.firstOrNull { it.path == asked } ?: projects.firstOrNull { it.name == asked }
            if (hit != null) return hit.path
        }
        if (last != null && projects.any { it.path == last }) return last
        var best: Project? = null
        for (p in projects) {
            if (best == null || (p.lastActivityAt ?: Long.MIN_VALUE) > (best.lastActivityAt ?: Long.MIN_VALUE)) best = p
        }
        return best?.path
    }
}

package com.prudnikweb.hypernova.data

/**
 * Which of Home's groups are folded away (owner, 2026-11-10: "if I select on one of the groups headers like working or needs
 * input then it should collapse that section"), kept on this phone for each view of Home: All servers, and each server on
 * its own. A group is named by its key ("group-working"); a view by [ALL] or its server's id. Pure, unit-tested.
 */
object HomeFolds {
    /** The view with every server's sessions together. */
    const val ALL = "all"

    /** A view whose server has no id of its own (a test's hub, the demo). */
    const val ONE = "one"

    private fun key(view: String) = "home_folded:$view"

    /** The groups folded in [view]. */
    fun load(kv: KeyValue, view: String): Set<String> =
        kv.get(key(view))?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }?.toSet().orEmpty()

    /** [group] folded or opened in [view]; the others as they were. Nothing kept when none is folded. */
    fun toggle(kv: KeyValue, view: String, group: String): Set<String> {
        val now = load(kv, view).let { if (group in it) it - group else it + group }
        kv.put(key(view), now.sorted().joinToString(",").ifEmpty { null })
        return now
    }
}

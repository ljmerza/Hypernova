// Modified by Leonardo Merza, 2026. See NOTICE.
package com.prudnikweb.hypernova.data

/** Short facts read as one plain-language list. */
object Sayings {
    /**
     * [parts] as "a", "a and b", "a, b and c": blank parts dropped, the rest kept untrimmed and in order, all but
     * the last joined with ", ", then [and] (spaces included), then the last. No parts left gives "".
     */
    fun joined(parts: List<String>, and: String): String {
        val kept = parts.filter { it.isNotBlank() }
        return when (kept.size) {
            0 -> ""
            1 -> kept[0]
            else -> kept.subList(0, kept.size - 1).joinToString(", ") + and + kept[kept.size - 1]
        }
    }
}

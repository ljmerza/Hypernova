// Modified by Leonardo Merza, 2026. See NOTICE.
package com.prudnikweb.hypernova.data

/**
 * Model ids as the app shows them on a chip, and whether two ids name the same model.
 *
 * Ids come from Claude Code's aliases (`haiku`), its full ids (`claude-haiku-4-5-20251001`), ids with a
 * provider in front (`vendor/claude-opus-4.1`), a `[1m]` mark at the very end, and names a person typed.
 */
object LlmNames {
    private const val MILLION = "[1m]"
    private const val CLAUDE = "claude-"
    private const val FAMILIES = "opus|sonnet|haiku|fable"

    private val DATE = Regex("-[0-9]{8}$")
    private val FAMILY_FIRST = Regex("^($FAMILIES)-([0-9]+)(?:[-.]([0-9]{1,2}))?$", RegexOption.IGNORE_CASE)
    private val VERSION_FIRST = Regex("^([0-9]+)(?:[-.]([0-9]{1,2}))?-($FAMILIES)$", RegexOption.IGNORE_CASE)

    /** What a model label on screen reads: `claude-haiku-4-5-20251001` → `Haiku 4.5`, `CLAUDE-SONNET-4-6[1M]` → `Sonnet 4.6 1M`. */
    fun short(model: String): String {
        val trimmed = model.trim()
        var s = trimmed.substringAfterLast('/')
        val million = s.endsWith(MILLION, ignoreCase = true)
        if (million) s = s.dropLast(MILLION.length)
        if (s.startsWith(CLAUDE, ignoreCase = true) && s.length > CLAUDE.length) s = s.substring(CLAUDE.length)
        s = s.replace(DATE, "")
        if (s.isBlank()) return trimmed
        val shown = claude(s) ?: s
        return if (million) "$shown 1M" else shown
    }

    /** `Family version` when [s] is a Claude id in either order, otherwise null. */
    private fun claude(s: String): String? {
        FAMILY_FIRST.matchEntire(s)?.let { m ->
            val (fam, major, minor) = m.destructured
            return named(fam, major, minor)
        }
        VERSION_FIRST.matchEntire(s)?.let { m ->
            val (major, minor, fam) = m.destructured
            return named(fam, major, minor)
        }
        return null
    }

    private fun named(family: String, major: String, minor: String): String {
        val lower = family.lowercase()
        val name = lower.substring(0, 1).uppercase() + lower.substring(1)
        return if (minor.isEmpty()) "$name $major" else "$name $major.$minor"
    }

    /** Only the model line's name, without its version (`Sonnet`, `devstral`), or null when there is none to cut out. */
    fun line(model: String): String? {
        val c = short(model)
        val space = c.indexOf(' ')
        val cut = if (space >= 0) space else dashBeforeDigit(c)
        if (cut <= 0) return null
        val before = c.substring(0, cut)
        return before.takeIf { it.isNotBlank() }
    }

    private fun dashBeforeDigit(s: String): Int {
        for (i in 0 until s.length - 1) {
            if (s[i] == '-' && s[i + 1] in '0'..'9') return i
        }
        return -1
    }

    /** The form two ids are compared in: `vendor/claude-opus-4.1` → `opus-4-1`. */
    fun rank(model: String): String {
        var s = model.trim().substringAfterLast('/').lowercase()
        if (s.endsWith(MILLION)) s = s.dropLast(MILLION.length)
        if (s.startsWith(CLAUDE)) s = s.substring(CLAUDE.length)
        s = s.replace(DATE, "")
        return s.replace('.', '-')
    }

    /** Whether [a] and [b] name one model: equal keys, or an alias (`haiku`) against a full id of that line. */
    fun alike(a: String?, b: String?): Boolean {
        if (a.isNullOrBlank() || b.isNullOrBlank()) return false
        val ka = rank(a)
        val kb = rank(b)
        if (ka.isEmpty() || kb.isEmpty()) return false
        if (ka == kb) return true
        return aliasOf(ka, kb) || aliasOf(kb, ka)
    }

    private fun aliasOf(alias: String, full: String): Boolean =
        alias.none { it.isDigit() || it == '-' } && full.startsWith("$alias-")
}

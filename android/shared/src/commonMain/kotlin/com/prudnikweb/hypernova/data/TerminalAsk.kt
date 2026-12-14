package com.prudnikweb.hypernova.data

import androidx.compose.runtime.Immutable

/**
 * Fork: Claude Code's own permission dialog on a session's shared terminal ([Dialog.permission]:
 * an ask rule over auto mode, an ask its hook handed back), as an approval. Allow is its first
 * option (Yes), or a plain Yes further down when No comes first (auto mode without its safety
 * check asks so), Deny its last No, and the others ("Yes, and don't ask again for …") stay as they
 * are. Answered through the menu route (arrow keys and Enter in that terminal), never a hook.
 * Null for any other menu, which keeps its menu card. Pure, unit-tested.
 */
@Immutable
data class TerminalAsk(
    val menuId: String,
    /** The dialog's title ("Bash command"); null when it has none. */
    val tool: String?,
    /** What it would run, as the terminal shows it; null when it shows none. */
    val command: String?,
    /** Its other words (what it's for, the rule that brought it), the question last. */
    val lines: List<String>,
    /** The menu's option for Allow and for Deny. */
    val allow: Int,
    val deny: Int,
    /** Options besides Allow and Deny, with their place in the menu. */
    val extras: List<Extra>,
) {
    @Immutable data class Extra(val choice: Int, val label: String, val detail: String?)

    /** A Bash dialog: the command reads with "$ ", as the approval card's does. */
    val isBash: Boolean get() = tool?.startsWith("Bash", ignoreCase = true) == true

    companion object {
        /** [s]'s terminal shows one: only a shared terminal Claude Code runs in (Codex's TUI has none). */
        fun of(s: Chat): TerminalAsk? = if (s.tty == null || s.codex) null else of(s.dialog)

        fun of(menu: Dialog?): TerminalAsk? {
            val p = menu?.permission ?: return null
            // Not first, only a plain "Yes": never one that also allows what comes later.
            val allow = if (menu.alternatives.firstOrNull()?.caption?.startsWith("Yes", ignoreCase = true) == true) 0
            else menu.alternatives.indexOfFirst { it.caption.trim().equals("Yes", ignoreCase = true) }
            val deny = menu.alternatives.indexOfLast { it.caption.startsWith("No", ignoreCase = true) }
            if (allow < 0 || deny < 0) return null
            val extras = menu.alternatives.mapIndexedNotNull { i, o -> if (i == allow || i == deny) null else Extra(i, o.caption, o.subline) }
            return TerminalAsk(menu.ref, p.tool, p.command, menu.mainText, allow, deny, extras)
        }
    }
}

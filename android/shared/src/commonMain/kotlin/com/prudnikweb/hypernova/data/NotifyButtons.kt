package com.prudnikweb.hypernova.data

/**
 * The answers a "needs you" notification carries besides a tool's Deny and Allow (owner,
 * 2026-11-09: "make all of them have them"; docs/DECISIONS.md, "Answers on every needs-you
 * notification"). Pure, so the rule is tested without a phone:
 *
 * - a plan: Keep planning and Approve plan, the plan card's meanings;
 * - a question (AskUserQuestion through the hook) or a terminal's menu with one pick of three
 *   choices or fewer: one button each, in Claude Code's own words, never shortened here (Android
 *   cuts what doesn't fit);
 * - Claude Code's own permission dialog in a terminal: No, and Yes only beside its whole command
 *   ([AllowRule.exactText], as a tool's Allow);
 * - anything else (more than three choices, several questions, a multi-select, a checklist, a menu
 *   that scrolls, choices that can't be told apart): Open, which opens the session at its card.
 *
 * A tool's ask isn't here: the notification keeps its own Deny and Allow, unchanged.
 */
object NotifyButtons {
    /** The most actions Android shows on a notification; Open counts as one. */
    const val MAX = 3

    /**
     * Choices whose first [APART] characters are the same (case aside) may read the same once
     * Android cuts them to fit three to a row, so they get Open instead of buttons. The expanded
     * notification lists them whole either way.
     */
    const val APART = 12

    /** Claude Code's own words on a button at most: longer ones are a paragraph, not a choice. */
    const val LABEL_MAX = 200

    /** What a button does. */
    sealed interface Press {
        /** A plan: Approve plan, or Keep planning. */
        data class Plan(val approve: Boolean) : Press
        /** AskUserQuestion through the hook: [label] for its one [question]. */
        data class Pick(val question: String, val label: String) : Press
        /** Option [choice] of a terminal's menu [menuId], in the showing [shownAt] (null from an older server). */
        data class Menu(val menuId: String, val choice: Int, val shownAt: Long?) : Press
        /** Opens the session at its card. */
        data object Open : Press
    }

    /** The app's own words for a button; Claude Code's are [Button.label]. */
    enum class Word { Yes, No, ApprovePlan, KeepPlanning, Open }

    /** A button: [word] or Claude Code's [label] (exactly one), and what it does. */
    data class Button(val press: Press, val word: Word? = null, val label: String? = null)

    private val OPEN = listOf(Button(Press.Open, Word.Open))

    /** A question's or a plan's buttons; null for a tool's ask, which has its own. */
    fun forApproval(a: PermitRecord): List<Button>? = when (a.category) {
        "proposal" -> listOf(Button(Press.Plan(approve = false), Word.KeepPlanning), Button(Press.Plan(approve = true), Word.ApprovePlan))
        "inquiry" -> picks(a.inquiries) ?: OPEN
        else -> null
    }

    private fun picks(qs: List<Inquiry>): List<Button>? {
        val q = qs.singleOrNull()?.takeIf { !it.pickMany } ?: return null
        val labels = q.alternatives.map { it.caption }
        if (!choosable(labels)) return null
        return labels.map { Button(Press.Pick(q.inquiry, it), label = it) }
    }

    /**
     * The buttons for [m], a terminal's menu or dialog: [max] and [lines] are how much of a
     * permission dialog's command the notification can show whole (its Yes needs all of it).
     */
    fun forMenu(m: Dialog, max: Int, lines: Int): List<Button> {
        if (m.permission != null) {
            val ask = TerminalAsk.of(m) ?: return OPEN
            val cmd = ask.command?.trim()
            val whole = cmd != null && AllowRule.exactText(cmd, max) != null && cmd.lines().size <= lines
            val no = Button(Press.Menu(m.ref, ask.deny, m.shownAt), Word.No)
            return if (whole) listOf(no, Button(Press.Menu(m.ref, ask.allow, m.shownAt), Word.Yes)) else listOf(no)
        }
        if (m.checklist || m.steps != null || m.submit != null || m.beyondShown) return OPEN
        val picks = m.alternatives.withIndex().filterNot { aside(it.value.caption) }
        if (!choosable(picks.map { it.value.caption })) return OPEN
        return picks.map { Button(Press.Menu(m.ref, it.index, m.shownAt), label = it.value.caption) }
    }

    /**
     * AskUserQuestion's rows in the terminal that aren't one of its choices: "Type something." (words
     * typed there) and "Chat about this". Not buttons, and not counted among the three.
     */
    private fun aside(label: String): Boolean = label.trim().let { it.startsWith("Type something", ignoreCase = true) || it.equals("Chat about this", ignoreCase = true) }

    /**
     * One to [MAX] choices that can be buttons as they are: each plain and unmasked on one line
     * ([AllowRule.exactText]), none blank, and no two alike in their first [APART] characters.
     */
    fun choosable(labels: List<String>): Boolean {
        if (labels.isEmpty() || labels.size > MAX) return false
        if (labels.any { it.isBlank() || '\n' in it || AllowRule.exactText(it, LABEL_MAX) != it }) return false
        val heads = labels.map { it.trim().take(APART).lowercase() }
        return heads.toSet().size == heads.size
    }
}

/** How a notification's answer went: taken, refused because what it answered had moved on, or not through. */
enum class NotifySent { Ok, Moved, Failed }

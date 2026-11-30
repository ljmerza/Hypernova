package com.prudnikweb.hypernova.data

/**
 * The short "Needs you" alert for an ask, the same on the in-app banner and on the system notification (owner,
 * 2026-11-17; docs/DECISIONS.md, "Short Needs-you alerts"). Two parts, as a Home card reads: a head, "Needs you ·
 * <session> · <tool>" ([session], [tool] or the [kind]'s word), and [line], what it asks, held to [LINES] lines.
 *
 * [exact] is the whole command, exactly as it will run, short enough to show whole in those lines ([LINE_MAX]
 * characters on at most [LINES] lines) and unchanged by the masker; it's shown whole. Anything else is masked
 * ([Secrets.shown]) and on one line, and shown cut. Since 2026-11-18 a tool's ask offers Allow either way ("Alerts
 * always offer Allow"): [exact] decides only how the line is drawn. Pure, so tested without a screen.
 */
data class NeedsYouSummary(
    /** The session by its name, else its project; null: neither is known. */
    val session: String?,
    val kind: Kind,
    /** A tool's short name ("Bash"; an MCP tool's own name, without `mcp__<server>__`); null for a question or a plan. */
    val tool: String?,
    /** What it asks: [exact] when there is one, else the command, the question or the plan's first line, masked, on one line. */
    val line: String,
    /** The whole command when it fits the two lines and nothing in it is masked: only then is it shown whole. */
    val exact: String?,
) {
    enum class Kind { Tool, Question, Plan }

    /** [line] where nothing else holds it to two lines (a notification): whole when [exact], else [cut]. */
    val shortLine: String get() = exact ?: cut(line)

    companion object {
        /** The most characters of a command that still reads whole in two lines of a banner or a notification. */
        const val LINE_MAX = 80

        /** The lines the summary's [line] may take. */
        const val LINES = 2

        private const val ELLIPSIS = "…"

        /** The summary of [a], asked in [s] (null: not known here); [untitled] is the untitled session's words. */
        fun of(a: PermitRecord, s: Chat?, untitled: String): NeedsYouSummary {
            val kind = kindOf(a.category)
            val exact = if (kind == Kind.Tool) AllowRule.answerable(a, LINE_MAX)?.let { wholeCommand(it) } else null
            val line = exact ?: AllowRule.oneLine(Secrets.shown(AllowRule.detail(a).first, command = kind == Kind.Tool))
            val tool = if (kind == Kind.Tool) shortTool(a.function).takeIf { it.isNotBlank() } else null
            return NeedsYouSummary(sessionName(s, untitled), kind, tool, line, exact)
        }

        /**
         * The summary of Claude Code's own permission dialog in a session's terminal, [menu] (null for any other menu),
         * in the session called [session] (null or blank: not known). Its tool is the dialog's title as the terminal
         * shows it ("Bash command"); [exact] its command under the same rule as an approval's ([wholeCommand]), and only
         * when the dialog has the Yes and No that [TerminalAsk] answers; else [line] is the command, or with none the
         * dialog's question, masked on one line.
         */
        fun of(menu: Dialog, session: String?): NeedsYouSummary? {
            val p = menu.permission ?: return null
            val command = p.command?.trim()?.takeIf { it.isNotEmpty() }
            val exact = if (TerminalAsk.of(menu) != null) wholeCommand(command) else null
            val line = exact ?: AllowRule.oneLine(Secrets.shown(command ?: p.question, command = command != null))
            val tool = p.tool?.trim()?.takeIf { it.isNotEmpty() }
            return NeedsYouSummary(session?.trim()?.takeIf { it.isNotEmpty() }, Kind.Tool, tool, line, exact)
        }

        /**
         * [command], trimmed, when it shows whole in the summary: at most [LINE_MAX] characters on at most [LINES]
         * lines and passing [AllowRule.exactText] (nothing masked, nothing that hides or reorders); else null. The one
         * test for showing a command whole away from its chat: the banner and the notifications.
         */
        fun wholeCommand(command: String?): String? =
            command?.trim()?.let { AllowRule.exactText(it, LINE_MAX) }?.takeIf { it.lines().size <= LINES }

        /**
         * The summary of a banner's [n] when its ask isn't at hand (answered or gone meanwhile): its words masked on one
         * line, no tool, never an [exact] command.
         */
        fun of(n: Alert, s: Chat?, untitled: String): NeedsYouSummary {
            val kind = when (n.category) {
                Alert.Sort.Inquiry -> Kind.Question
                Alert.Sort.Proposal -> Kind.Plan
                else -> Kind.Tool
            }
            val line = AllowRule.oneLine(Secrets.shown(n.content, command = false))
            return NeedsYouSummary(sessionName(s, untitled), kind, null, line, null)
        }

        /** An approval's kind as the wire says it: `inquiry`, `proposal`, anything else a tool's (`call`). */
        fun kindOf(kind: String): Kind = when (kind) {
            "inquiry" -> Kind.Question
            "proposal" -> Kind.Plan
            else -> Kind.Tool
        }

        /** [s]'s name unless blank or the untitled words, else its project unless blank, else null. */
        fun sessionName(s: Chat?, untitled: String): String? =
            s?.name?.trim()?.takeIf { it.isNotEmpty() && it != untitled.trim() } ?: s?.workspace?.trim()?.takeIf { it.isNotEmpty() }

        /** [name] as the alert says it: an MCP tool (`mcp__<server>__<tool>`) by its own part, any other as it is. */
        fun shortTool(name: String): String {
            val t = name.trim()
            if (!t.startsWith("mcp__")) return t
            val rest = t.removePrefix("mcp__")
            val split = rest.indexOf("__")
            return if (split < 0 || split + 2 >= rest.length) rest else rest.substring(split + 2)
        }

        /**
         * [text] held to [max] characters: as it is when it fits, else cut with "…" after its last whole word that fits
         * (within a word only when that word is longer than half the room), never between a surrogate pair.
         */
        fun cut(text: String, max: Int = LINE_MAX): String {
            if (text.length <= max) return text
            val room = (max - ELLIPSIS.length).coerceAtLeast(1)
            val space = text.lastIndexOf(' ', room)
            var end = if (space >= room / 2) space else room
            if (end > 0 && end < text.length && text[end - 1].isHighSurrogate() && text[end].isLowSurrogate()) end -= 1
            return text.substring(0, end).trimEnd() + ELLIPSIS
        }
    }
}

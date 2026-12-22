package io.github.ljmerza.nebrio.data

import androidx.compose.runtime.Immutable

/**
 * What a tool's ask is about, for a card that shows it cut and can show it whole: the text the phone's approval card shows
 * under the tool (a command, a path, a tool's input, as [AllowRule.detail] reads it) and, for an edit or a new file, what
 * changes ([Posts.editLines], the phone's own lines). Everything in it has been through [Secrets], as the phone masks, so
 * nothing here is a secret and nothing is cut by [Secrets.shown]'s 600 characters: [short] is what a card shows first, this
 * is all of it. A character that draws as nothing or reorders what's around it (what [AllowRule.exactText] refuses) is
 * written out, "⟦U+202E⟧", since Allow is offered beside this text.
 */
@Immutable
data class AskDetail(val text: String, val change: List<PatchLine>? = null) {
    /** What a card shows before "Show all": a few lines of the text, a few lines of the change, each cut short. */
    val short: AskDetail by lazy(LazyThreadSafetyMode.NONE) {
        AskDetail(
            if (change != null) text else cutText(text),
            change?.take(SHORT_CHANGE)?.map { if (it.content.length > SHORT_LINE) PatchLine(it.category, it.content.take(SHORT_LINE) + "…") else it },
        )
    }

    /** Whether [short] leaves something out. */
    val isCut: Boolean get() = short != this

    /** What "Show all N lines" counts: the change's lines, else the text's. */
    val lines: Int get() = change?.size ?: text.lines().size

    companion object {
        /** Characters the text shows before "Show all": a command past [AllowRule.DETAIL_MAX] isn't whole, and its card says so by cutting it. */
        const val SHORT_TEXT = AllowRule.DETAIL_MAX

        /** Lines of text, and of a change, shown before "Show all", and the longest line of a change shown whole there. */
        const val SHORT_LINES = 3
        const val SHORT_CHANGE = 8
        const val SHORT_LINE = 200

        private fun cutText(text: String): String {
            val lines = text.lines()
            val few = lines.take(SHORT_LINES).joinToString("\n")
            return if (few.length > SHORT_TEXT) few.take(SHORT_TEXT) + "…" else if (lines.size > SHORT_LINES) "$few…" else few
        }

        /** What the ask [a] is about, masked. */
        fun of(a: PermitRecord): AskDetail {
            val text = written(Secrets.command(AllowRule.detail(a).first.trim()))
            val args = a.toolArgs.mapValues { (_, v) -> Secrets.mask(v) }
            val pairs = a.changePairs.map { (was, now) -> Secrets.mask(was) to Secrets.mask(now) }
            return AskDetail(text, Posts.editLines(a.function, args, pairs)?.map { PatchLine(it.category, written(it.content)) })
        }

        /** What a terminal dialog would run, or its last line, masked. */
        fun ofCommand(text: String): AskDetail = AskDetail(written(Secrets.command(text.trim())))

        /** [text] with every character that can't be seen as itself written out; a line feed and a tab stay. */
        internal fun written(text: String): String {
            if (text.all { it.code in 0x20..0x7E || it == '\n' || it == '\t' }) return text
            val out = StringBuilder(text.length)
            var i = 0
            while (i < text.length) {
                val cp = text.codePointAt(i)
                val end = i + Character.charCount(cp)
                if (cp == '\t'.code || AllowRule.exactText(text.substring(i, end)) != null) out.append(text, i, end)
                else out.append("⟦U+").append(cp.toString(16).uppercase().padStart(4, '0')).append("⟧")
                i = end
            }
            return out.toString()
        }
    }
}

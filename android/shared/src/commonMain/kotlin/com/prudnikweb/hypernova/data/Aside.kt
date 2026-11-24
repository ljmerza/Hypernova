package com.prudnikweb.hypernova.data

import androidx.compose.runtime.Immutable
import org.json.JSONObject

/**
 * A side question (docs/PROTOCOL.md, "Side questions"): Claude Code's `/btw`, asked from the
 * session sheet's Commands tab while Claude goes on with its work. Its answer never reaches the
 * transcript; the Mac reads it off the terminal's screen. [state]: [ASKING] until it's read,
 * [ANSWERED] ([answer]; [clipped]: it went on past what the terminal showed), [FAILED] (Claude
 * Code's own words in [error]) or [UNSEEN] (the Mac couldn't read it: open the terminal).
 */
@Immutable
data class Aside(
    val id: String,
    val question: String,
    val state: String,
    val answer: String?,
    val error: String?,
    val clipped: Boolean,
    val askedAt: Long,
) {
    val asking: Boolean get() = state == ASKING

    companion object {
        const val ASKING = "thinking_it_over"
        const val ANSWERED = "replied"
        const val FAILED = "broke"
        const val UNSEEN = "unseen"
    }
}

object AsideWire {
    /** `{aside: Aside | null}`. */
    fun of(o: JSONObject): Aside? = o.obj("aside")?.let(::aside)

    fun aside(o: JSONObject): Aside? {
        val id = o.str("ref")?.takeIf { it.isNotBlank() } ?: return null
        return Aside(
            id = id,
            question = o.str("inquiry").orEmpty(),
            state = o.str("condition") ?: Aside.UNSEEN,
            answer = o.str("explanation")?.takeIf { it.isNotBlank() },
            error = o.str("trouble")?.takeIf { it.isNotBlank() },
            clipped = o.bool("clipped"),
            askedAt = o.long("posedTime") ?: 0L,
        )
    }
}

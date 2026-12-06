package com.prudnikweb.hypernova.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import com.prudnikweb.hypernova.ui.platform.pluralStringResource
import com.prudnikweb.hypernova.ui.platform.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.data.Plural
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.data.PermitKind
import com.prudnikweb.hypernova.data.Post
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.ui.theme.Prose
import com.prudnikweb.hypernova.ui.theme.Lettering

/**
 * Fork: the asks still waiting for an answer (approvals, questions, plans) are always last in the
 * chat, and several are a stack (owner, 2026-10-29). Pure, unit-tested.
 */
internal object Asks {
    /** An approval, question or plan nobody has answered yet. */
    fun waiting(item: Post): Boolean = item is Post.Permit && item.settled == null

    /**
     * [items] without the asks still waiting, and those asks: the one the Mac auto-denies first
     * first (one still arriving, with no deadline yet, after those), else in the chat's order.
     */
    fun split(items: List<Post>): Pair<List<Post>, List<Post.Permit>> {
        if (items.none(::waiting)) return items to emptyList()
        val (asks, rest) = items.partition(::waiting)
        return rest to asks.map { it as Post.Permit }.sortedBy { it.lapseTime ?: Long.MAX_VALUE }
    }

    /**
     * The ask the chat scrolls to the start of: none. Every ask (a tool's approval, a question or a
     * plan) is followed to its end, where its buttons are (owner, 2026-11-25: "the accept card is too
     * big and doesn't scroll all the way down"; 2026-11-26: questions and plans too), so the chat
     * just follows its end.
     */
    @Suppress("UNUSED_PARAMETER")
    fun toShow(last: Post?, shown: String?): String? = null

    /** The ask in front: the one brought forward ([chosen]) while it still waits, else the first. */
    fun front(asks: List<Post.Permit>, chosen: String?): Post.Permit =
        asks.firstOrNull { it.rowId == chosen } ?: asks.first()
}

/** How much of each ask behind the front one shows above it, and how much narrower each step back is. */
private val PEEK = 9.dp
private val INSET = 12.dp

/** Asks drawn behind the front one; more are only counted. */
private const val SHOWN_BEHIND = 2

/**
 * Fork: the asks still waiting, as one stack at the end of the chat. The one in front is whole and
 * answerable ([card] draws it, as the chat would); the others peek out above it, each a little
 * narrower and dimmer, under "3 WAITING", so several read as several at a glance. A tap on one
 * behind brings it forward; answering the front one brings the next. One alone is just its card.
 */
@Composable
internal fun AskStack(asks: List<Post.Permit>, modifier: Modifier = Modifier, card: @Composable (Post.Permit, Modifier) -> Unit) {
    // The one brought forward (its key), until it's answered.
    var chosen by rememberSaveable { mutableStateOf<String?>(null) }
    val front = Asks.front(asks, chosen)
    if (asks.size == 1) {
        key(front.rowId) { card(front, modifier) }
        return
    }
    val behind = asks.filter { it.rowId != front.rowId }.take(SHOWN_BEHIND)
    val shape = RoundedCornerShape(16.dp)
    val bring = stringResource(Str.asks_bring_forward)
    // TalkBack hears which one is in front and how many wait ("1 of 3 waiting for you").
    val said = stringResource(Str.asks_front_said, asks.indexOf(front) + 1, asks.size)
    Column(modifier) {
        Prose(
            pluralStringResource(Plural.asks_waiting, asks.size, asks.size).uppercase(), style = Lettering.caption, color = Hue.caution, maxLines = 1,
            modifier = Modifier.padding(start = 4.dp, bottom = 6.dp).semantics { contentDescription = said },
        )
        Box {
            // The farthest first, so each nearer one is drawn over it, and the front card over them all.
            for (depth in behind.size downTo 1) key(behind[depth - 1].rowId) {
                val a = behind[depth - 1]
                val what = when (a.category) {
                    PermitKind.Call -> a.function.substringAfterLast("__")
                    PermitKind.Inquiry -> stringResource(Str.inquiry)
                    PermitKind.Proposal -> stringResource(Str.blueprint)
                }
                val behindSaid = stringResource(Str.asks_behind_said, what, a.subline.lineSequence().firstOrNull().orEmpty().take(80), asks.indexOf(a) + 1, asks.size)
                Box(
                    Modifier
                        .padding(top = PEEK * (behind.size - depth), start = INSET * depth, end = INSET * depth)
                        .fillMaxWidth()
                        // Its lower part goes under the nearer one, so no gap shows at the corners.
                        .height(PEEK + 16.dp)
                        .clip(shape)
                        .background(Hue.ground950.copy(alpha = 0.96f))
                        .background(Hue.caution.copy(alpha = 0.05f / depth))
                        .border(1.dp, Hue.caution.copy(alpha = 0.45f - 0.13f * depth), shape),
                ) {
                    // Only the part that shows takes a tap.
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(PEEK)
                            .clickable(remember { MutableInteractionSource() }, indication = null, role = Role.Button, onClickLabel = bring) { chosen = a.rowId }
                            .semantics { contentDescription = behindSaid },
                    )
                }
            }
            key(front.rowId) { card(front, Modifier.padding(top = PEEK * behind.size)) }
        }
    }
}

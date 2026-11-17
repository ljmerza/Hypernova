package com.prudnikweb.hypernova.ui.home

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.Attention
import com.prudnikweb.hypernova.ui.LocalOpener
import com.prudnikweb.hypernova.ui.components.AttentionAction
import com.prudnikweb.hypernova.ui.components.AttentionCard
import com.prudnikweb.hypernova.ui.components.AttentionStore
import com.prudnikweb.hypernova.ui.components.Glyph
import com.prudnikweb.hypernova.ui.theme.HN
import com.prudnikweb.hypernova.ui.tips.TipsSeen
import com.prudnikweb.hypernova.ui.tips.tipsNoteState

/*
 * Home's note about Settings › Hidden gestures (docs/DECISIONS.md, "Hidden gestures, a tips page"), which HomeScreen places
 * among its notices (home-screen CHANGE-4). What's seen is ui/tips/TipsSeen.kt's.
 */

/** Home's note about the tips: its key in Home's list and for its dismissal. */
internal const val TIPS_CARD = "tips:new"

/**
 * Whether Home shows its note about the tips: some aren't seen yet, and it hasn't been swiped away for them. Once its
 * Undo has run out, the tips it named count as seen for good.
 */
@Composable
internal fun tipsNoteShown(): Boolean {
    val context = LocalContext.current
    val unseen = TipsSeen.unseen(context)
    if (unseen.isEmpty()) return false
    val state = tipsNoteState(unseen)
    if (AttentionStore.show(TIPS_CARD, state) == Attention.Show.Nothing) {
        LaunchedEffect(state) { TipsSeen.see(context, unseen) }
        return false
    }
    return true
}

/**
 * Home's note in its notice style ([AttentionCard]): how many tips are new, and Show the tips, which opens Settings ›
 * Hidden gestures. Swiped right it goes, with an Undo, as Home's other notices do.
 */
@Composable
internal fun TipsNoteCard(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val opener = LocalOpener.current
    val unseen = TipsSeen.unseen(context)
    if (unseen.isEmpty()) return
    val open = { opener.tips() }
    AttentionCard(
        id = TIPS_CARD,
        state = tipsNoteState(unseen),
        tone = HN.accentDim,
        glyph = Glyph.Note,
        title = stringResource(R.string.tips_note_title),
        line = pluralStringResource(R.plurals.tips_note_line, unseen.size, unseen.size),
        action = AttentionAction(stringResource(R.string.tips_note_open), open),
        onClick = open,
        modifier = modifier,
    )
}

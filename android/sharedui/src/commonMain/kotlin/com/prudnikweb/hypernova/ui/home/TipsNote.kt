package com.prudnikweb.hypernova.ui.home

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import com.prudnikweb.hypernova.data.Callout
import com.prudnikweb.hypernova.data.Plural
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.data.tipsNoteState
import com.prudnikweb.hypernova.ui.LocalLauncher
import com.prudnikweb.hypernova.ui.components.CalloutAction
import com.prudnikweb.hypernova.ui.components.CalloutCard
import com.prudnikweb.hypernova.ui.components.CalloutStore
import com.prudnikweb.hypernova.ui.components.Mark
import com.prudnikweb.hypernova.ui.platform.SharedUi
import com.prudnikweb.hypernova.ui.platform.pluralStringResource
import com.prudnikweb.hypernova.ui.platform.stringResource
import com.prudnikweb.hypernova.ui.theme.Hue

/*
 * Home's note about Settings › Hidden gestures, which HomeScreen places
 * among its notices (home-screen CHANGE-4). What's seen is the device's ([com.prudnikweb.hypernova.ui.platform.UiDevice.tipsLedger]).
 */

/** Home's note about the tips: its key in Home's list and for its dismissal. */
internal const val TIPS_CARD = "tips:new"

/**
 * Whether Home shows its note about the tips: some aren't seen yet, and it hasn't been swiped away for them. Once its
 * Undo has run out, the tips it named count as seen for good.
 */
@Composable
internal fun tipsNoteShown(): Boolean {
    val ledger = SharedUi.platform.device.tipsLedger()
    val unseen = ledger.unseen()
    if (unseen.isEmpty()) return false
    val state = tipsNoteState(unseen)
    if (CalloutStore.display(TIPS_CARD, state) == Callout.Display.Blank) {
        LaunchedEffect(state) { ledger.see(unseen) }
        return false
    }
    return true
}

/**
 * Home's note in its notice style ([AttentionCard]): how many tips are new, and Show the tips, which opens Settings ›
 * Hidden gestures ([com.prudnikweb.hypernova.ui.Launcher.tips]) or, where [onShow] is given, what a system without that page does
 * instead. Swiped right it goes, with an Undo, as Home's other notices do.
 */
@Composable
internal fun TipsNoteCard(modifier: Modifier = Modifier, onShow: (() -> Unit)? = null) {
    val opener = LocalLauncher.current
    val unseen = SharedUi.platform.device.tipsLedger().unseen()
    if (unseen.isEmpty()) return
    val open = onShow ?: { opener.tips() }
    CalloutCard(
        id = TIPS_CARD,
        state = tipsNoteState(unseen),
        tone = Hue.highlightDim,
        glyph = Mark.Memo,
        title = stringResource(Str.tips_note_title),
        line = pluralStringResource(Plural.tips_note_line, unseen.size, unseen.size),
        action = CalloutAction(stringResource(Str.tips_note_open), open),
        onClick = open,
        modifier = modifier,
    )
}

package io.github.ljmerza.nebrio.ui.home

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import io.github.ljmerza.nebrio.data.Callout
import io.github.ljmerza.nebrio.data.Plural
import io.github.ljmerza.nebrio.data.Str
import io.github.ljmerza.nebrio.data.tipsNoteState
import io.github.ljmerza.nebrio.ui.LocalLauncher
import io.github.ljmerza.nebrio.ui.components.CalloutAction
import io.github.ljmerza.nebrio.ui.components.CalloutCard
import io.github.ljmerza.nebrio.ui.components.CalloutStore
import io.github.ljmerza.nebrio.ui.components.Mark
import io.github.ljmerza.nebrio.ui.platform.SharedUi
import io.github.ljmerza.nebrio.ui.platform.pluralStringResource
import io.github.ljmerza.nebrio.ui.platform.stringResource
import io.github.ljmerza.nebrio.ui.theme.Hue

/*
 * Home's note about Settings › Hidden gestures, which HomeScreen places
 * among its notices (home-screen CHANGE-4). What's seen is the device's ([io.github.ljmerza.nebrio.ui.platform.UiDevice.tipsLedger]).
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
 * Hidden gestures ([io.github.ljmerza.nebrio.ui.Launcher.tips]) or, where [onShow] is given, what a system without that page does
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

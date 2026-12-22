package io.github.ljmerza.nebrio.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import io.github.ljmerza.nebrio.R
import io.github.ljmerza.nebrio.ui.components.ListRow
import io.github.ljmerza.nebrio.ui.components.PopupSheet
import io.github.ljmerza.nebrio.ui.components.RadioRow
import io.github.ljmerza.nebrio.ui.components.Section
import io.github.ljmerza.nebrio.ui.components.kitLook
import io.github.ljmerza.nebrio.ui.console.body
import io.github.ljmerza.nebrio.ui.home.CardSwipePref
import io.github.ljmerza.nebrio.ui.home.SwipeChoice
import io.github.ljmerza.nebrio.ui.theme.Prose

/**
 * Settings → Card swipes, its own page (owner, 2026-10-31): what a swipe left and a swipe right on a Home card do
 * (ui/home/CardSwipe.kt), a row each with the pick and what it does; a tap opens the choices in a
 * sheet. Kept on this phone and applied to Home at once. By default left is Smart and right Nothing.
 * Under them, the one setting of the Home list that isn't a swipe: "Show agents in the session list" (data/AgentFold.kt). It is
 * here because the page above is the list's own, and Display (OptionsTab.kt) is sealed to this piece of work.
 */
@Composable
internal fun CardSwipeSection() {
    val context = LocalContext.current
    val swipes by remember { CardSwipePref.state(context) }
    // The way whose choices are open: true left, false right.
    var picking by rememberSaveable { mutableStateOf<Boolean?>(null) }
    val look = kitLook()
    Prose(stringResource(R.string.st_card_swipes_desc), style = look.body, color = look.muted)
    ListRow(stringResource(R.string.st_swipe_left), detail = stringResource(choiceBody(swipes.left)), value = stringResource(choiceName(swipes.left)), onClick = { picking = true })
    ListRow(stringResource(R.string.st_swipe_right), detail = stringResource(choiceBody(swipes.right)), value = stringResource(choiceName(swipes.right)), onClick = { picking = false })
    picking?.let { left ->
        val title = stringResource(if (left) R.string.st_swipe_left else R.string.st_swipe_right)
        val now = if (left) swipes.left else swipes.right
        PopupSheet(title, { picking = null }) {
            Section(title, note = stringResource(R.string.st_card_swipes_desc)) {
                // One choice a row: its name and what it does; a tap picks it and closes the sheet.
                for (c in SwipeChoice.entries) {
                    RadioRow(stringResource(choiceName(c)), c == now, {
                        CardSwipePref.set(context, if (left) swipes.copy(left = c) else swipes.copy(right = c))
                        picking = null
                    }, detail = stringResource(choiceBody(c)))
                }
            }
        }
    }
}

private fun choiceName(c: SwipeChoice): Int = when (c) {
    SwipeChoice.Smart -> R.string.st_swipe_smart
    SwipeChoice.Open -> R.string.st_swipe_open
    SwipeChoice.Stop -> R.string.st_swipe_stop
    SwipeChoice.Delete -> R.string.st_swipe_delete
    SwipeChoice.Rename -> R.string.st_swipe_rename
    SwipeChoice.Restart -> R.string.st_swipe_restart
    SwipeChoice.MarkRead -> R.string.st_swipe_mark_read
    SwipeChoice.Nothing -> R.string.st_swipe_nothing
}

private fun choiceBody(c: SwipeChoice): Int = when (c) {
    SwipeChoice.Smart -> R.string.st_swipe_smart_desc
    SwipeChoice.Open -> R.string.st_swipe_open_desc
    SwipeChoice.Stop -> R.string.st_swipe_stop_desc
    SwipeChoice.Delete -> R.string.st_swipe_delete_desc
    SwipeChoice.Rename -> R.string.st_swipe_rename_desc
    SwipeChoice.Restart -> R.string.st_swipe_restart_desc
    SwipeChoice.MarkRead -> R.string.st_swipe_mark_read_desc
    SwipeChoice.Nothing -> R.string.st_swipe_nothing_desc
}

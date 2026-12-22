package io.github.ljmerza.nebrio.desktop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.ljmerza.nebrio.ui.components.Capsule
import io.github.ljmerza.nebrio.ui.components.CapsuleKind
import io.github.ljmerza.nebrio.data.Chat
import io.github.ljmerza.nebrio.ui.components.FrostedCard
import io.github.ljmerza.nebrio.ui.home.MenuPage
import io.github.ljmerza.nebrio.ui.session.ReopenButton
import io.github.ljmerza.nebrio.ui.session.ReopenWords
import io.github.ljmerza.nebrio.data.Reopen
import io.github.ljmerza.nebrio.ui.home.SessionMenuState
import io.github.ljmerza.nebrio.desktop.Shell
import io.github.ljmerza.nebrio.data.Station
import io.github.ljmerza.nebrio.data.Str
import io.github.ljmerza.nebrio.desktop.Ui
import io.github.ljmerza.nebrio.ui.session.rememberReopen
import io.github.ljmerza.nebrio.ui.platform.wordsNow

/** The test tag of the session pane's own actions card (the status bar has another Stop). */
const val ACTIONS_TAG = "session-actions"

/**
 * The phone's session menu as buttons in the desktop's session pane, for session [s] on [hub]: Resume first for an
 * ended one, then Rename, Stop and Remove from list as the window's one session [menu] offers them. Rename and Remove
 * open [menu] at their pages and Stop ends the session through it, so this card asks and sends nothing itself but
 * Resume, whose words go to [shell]. Draws nothing at all when nothing is offered.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SessionActions(hub: Station, s: Chat, shell: Shell, menu: SessionMenuState, modifier: Modifier = Modifier) {
    val offer = menu.offer(s)
    val rename = offer?.rename == true
    val stop = offer?.stop == true
    val remove = offer?.delete == true
    val resume = Reopen.offered(s)
    if (!rename && !stop && !remove && !resume) return

    FrostedCard(modifier.testTag(ACTIONS_TAG)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp)) {
            if (resume) {
                val run = rememberReopen(hub, s.ref)
                val words = wordsNow()
                val name = s.name
                // The callback is given the id the session runs as once it's back, not words: say the session's own name.
                ReopenButton(run, onResumed = { _ -> shell.say(words.getString(Str.reopen_done, name)) })
                ReopenWords(run, Modifier.padding(top = 6.dp, bottom = 8.dp))
            }
            if (rename || stop || remove) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (rename) {
                        Capsule(
                            Ui.session_rename.text(),
                            onClick = { menu.open(s, MenuPage.Rename) },
                            kind = CapsuleKind.Neutral,
                            height = 36.dp,
                        )
                    }
                    if (stop) {
                        Capsule(Ui.session_stop.text(), onClick = { menu.end(s) }, kind = CapsuleKind.Neutral, height = 36.dp)
                    }
                    if (remove) {
                        Capsule(
                            Ui.session_remove.text(),
                            onClick = { menu.open(s, MenuPage.Delete) },
                            kind = CapsuleKind.Risky,
                            height = 36.dp,
                        )
                    }
                }
            }
        }
    }
}

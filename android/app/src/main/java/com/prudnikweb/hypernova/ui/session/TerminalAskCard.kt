package com.prudnikweb.hypernova.ui.session

import com.prudnikweb.hypernova.ui.components.Card
import com.prudnikweb.hypernova.ui.components.KitScreen
import com.prudnikweb.hypernova.ui.components.Button
import com.prudnikweb.hypernova.ui.components.ButtonKind
import com.prudnikweb.hypernova.ui.components.Panel
import com.prudnikweb.hypernova.ui.components.StateLine
import com.prudnikweb.hypernova.ui.components.kitLook
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import android.os.Build
import android.view.HapticFeedbackConstants
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.TerminalAsk
import com.prudnikweb.hypernova.ui.components.Mark
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.ui.theme.Prose
import com.prudnikweb.hypernova.ui.theme.Lettering

/**
 * Claude Code's own sign-in in the session's terminal (typed there, or in a job): its menus lead to an
 * address and a code prompt, which aren't a menu, so cards can't finish it. Where to go instead.
 */
@Composable
internal fun TerminalLoginCard(onSignIn: () -> Unit, onOpen: () -> Unit, modifier: Modifier = Modifier) {
    KitScreen { Card(modifier.fillMaxWidth(), edge = Hue.caution) {
        Column {
            Prose(stringResource(R.string.signin_terminal_title), style = Lettering.headline, color = Hue.text)
            Spacer(Modifier.height(4.dp))
            Prose(stringResource(R.string.signin_terminal_body), style = Lettering.fine, color = Hue.textMuted)
            Spacer(Modifier.height(12.dp))
            Button(stringResource(R.string.signin_here), onSignIn, Modifier.fillMaxWidth(), kind = ButtonKind.Main)
            Spacer(Modifier.height(8.dp))
            Button(stringResource(R.string.open_terminal), onOpen, Modifier.fillMaxWidth(), glyph = Mark.Tty)
        }
    } }
}

/**
 * Fork: Claude Code's own permission dialog in the session's terminal ([TerminalAsk]), drawn as the
 * chat's approval card is: the amber band, the dialog's words, the command whole (scrolling when
 * tall), then Deny and Allow, and below them any other option the dialog has. [onPick] gets the
 * menu option to press there; the card holds still while it goes, until the dialog changes.
 */
@Composable
internal fun TerminalAskCard(ask: TerminalAsk, onPick: (Int) -> Unit, onOpen: () -> Unit, modifier: Modifier = Modifier) {
    val view = LocalView.current
    // The option on its way to the terminal (by its place): the buttons wait, 4 s at most.
    var sent by remember(ask.menuId) { mutableStateOf<Int?>(null) }
    LaunchedEffect(sent) {
        if (sent != null) {
            kotlinx.coroutines.delay(4000)
            sent = null
        }
    }
    fun pick(i: Int) {
        if (sent != null) return
        sent = i
        onPick(i)
    }
    // The kit's panel, outlined in the ask's colour, as the chat's approval card (docs/DESIGN.md, "The kit").
    KitScreen {
      val look = kitLook()
      Panel(modifier.fillMaxWidth(), edge = look.ask) {
        // The first line: ASK, needs you, and in the terminal, the tool.
        StateLine(
            stringResource(R.string.console_tag_ask), look.ask,
            "${stringResource(R.string.state_needs_you)} · ${ask.tool ?: stringResource(R.string.menu_in_terminal)}",
        )
        Column {
            if (ask.lines.isNotEmpty()) {
                Prose(ask.lines.joinToString("\n"), style = Lettering.fine, color = Hue.textMuted)
                Spacer(Modifier.height(10.dp))
            }
            val command = ask.command
            if (command != null) {
                // Never cut: what Allow lets run, all of it, scrolling past a tall one.
                Box(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(max = 280.dp)
                        .background(look.ground)
                        .border(1.dp, look.line)
                        .verticalScroll(rememberScrollState()),
                ) {
                    SelectionContainer {
                        Prose(
                            buildAnnotatedString {
                                withStyle(SpanStyle(color = Hue.caution)) { append(if (ask.isBash) "$ " else "› ") }
                                append(command)
                            },
                            style = Lettering.codeSmall, color = Hue.text,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        )
                    }
                }
                Spacer(Modifier.height(14.dp))
            }
            // Deny and Allow under the whole command ("Rules that stand"), Allow 1.5 times as wide.
            Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(stringResource(R.string.deny), { pick(ask.deny) }, Modifier.weight(1f).fillMaxHeight(), kind = ButtonKind.Danger, enabled = sent == null || sent == ask.deny)
                Button(
                    stringResource(R.string.allow),
                    {
                        view.performHapticFeedback(if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.VIRTUAL_KEY)
                        pick(ask.allow)
                    },
                    Modifier.weight(1.5f).fillMaxHeight(), kind = ButtonKind.Main, enabled = sent == null || sent == ask.allow,
                )
            }
            // The dialog's other answers ("Yes, and don't ask again for …"), as it words them.
            for (e in ask.extras) {
                Spacer(Modifier.height(8.dp))
                Button(
                    listOfNotNull(e.label, e.detail).joinToString(" · "), { pick(e.choice) }, Modifier.fillMaxWidth(),
                    kind = ButtonKind.Quiet, enabled = sent == null || sent == e.choice,
                )
            }
            Spacer(Modifier.height(8.dp))
            Button(stringResource(R.string.menu_open_terminal), onOpen, Modifier.fillMaxWidth(), glyph = Mark.Tty)
        }
      }
    }
}

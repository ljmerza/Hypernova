package com.prudnikweb.hypernova.ui.session

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import android.os.Build
import com.prudnikweb.hypernova.ui.components.Button
import com.prudnikweb.hypernova.ui.components.ButtonKind
import com.prudnikweb.hypernova.ui.components.Card
import android.view.HapticFeedbackConstants
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.ui.components.KitScreen
import com.prudnikweb.hypernova.ui.theme.Lettering
import androidx.compose.ui.platform.LocalView
import com.prudnikweb.hypernova.ui.components.Mark
import com.prudnikweb.hypernova.ui.components.Panel
import com.prudnikweb.hypernova.ui.theme.Prose
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.ui.components.StateLine
import com.prudnikweb.hypernova.data.TerminalAsk
import com.prudnikweb.hypernova.ui.components.kitLook
import androidx.compose.ui.res.stringResource

// How long one press holds the other answers back when the terminal doesn't show a new dialog.
private const val PRESS_HOLD_MS = 4_000L

// The tallest the command's box grows before it scrolls inside.
private val commandMaxHeight = 240.dp

// The sign-in card's own spacing: the host's Card leaves none between its parts.
private val titleToLine = 4.dp
private val lineToButtons = 12.dp
private val betweenButtons = 8.dp

@Composable
internal fun TerminalLoginCard(onSignIn: () -> Unit, onOpen: () -> Unit, modifier: Modifier = Modifier) {
    KitScreen {
        Card(modifier.fillMaxWidth(), edge = Hue.caution) {
            Prose(
                stringResource(R.string.signin_terminal_title),
                style = Lettering.headline, color = Hue.text, overflow = TextOverflow.Clip,
            )
            Spacer(Modifier.height(titleToLine))
            Prose(
                stringResource(R.string.signin_terminal_body),
                style = Lettering.fine, color = Hue.textMuted, overflow = TextOverflow.Clip,
            )
            Spacer(Modifier.height(lineToButtons))
            Button(stringResource(R.string.signin_here), onSignIn, Modifier.fillMaxWidth(), kind = ButtonKind.Main)
            Spacer(Modifier.height(betweenButtons))
            Button(stringResource(R.string.open_terminal), onOpen, Modifier.fillMaxWidth(), glyph = Mark.Tty)
        }
    }
}

@Composable
internal fun TerminalAskCard(ask: TerminalAsk, onPick: (Int) -> Unit, onOpen: () -> Unit, modifier: Modifier = Modifier) {
    // The option pressed for this dialog, while it holds the others back.
    var pressed by remember(ask.menuId) { mutableStateOf<Int?>(null) }
    LaunchedEffect(ask.menuId, pressed) {
        if (pressed != null) {
            delay(PRESS_HOLD_MS)
            pressed = null
        }
    }
    val press: (Int) -> Unit = { choice ->
        if (pressed == null) {
            pressed = choice
            onPick(choice)
        }
    }
    val free = pressed == null
    val view = LocalView.current

    KitScreen {
        val look = kitLook()
        Panel(modifier.fillMaxWidth(), edge = look.ask) {
            val about = ask.tool ?: stringResource(R.string.menu_in_terminal)
            StateLine(
                tag = stringResource(R.string.console_tag_ask),
                tone = look.ask,
                words = stringResource(R.string.state_needs_you) + " · " + about,
            )
            for (line in ask.lines) {
                Prose(line, style = Lettering.fine, color = Hue.textMuted, overflow = TextOverflow.Clip)
            }
            ask.command?.let { command ->
                val shown = buildAnnotatedString {
                    withStyle(SpanStyle(color = Hue.caution)) { append(if (ask.isBash) "$ " else "› ") }
                    append(command)
                }
                Box(
                    Modifier
                        .fillMaxWidth()
                        .background(look.ground)
                        .border(1.dp, look.line)
                        .heightIn(max = commandMaxHeight)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                ) {
                    SelectionContainer {
                        Prose(shown, style = Lettering.codeSmall, color = Hue.text, overflow = TextOverflow.Clip)
                    }
                }
            }
            Row(
                Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    stringResource(R.string.deny),
                    { press(ask.deny) },
                    Modifier.weight(1f).fillMaxHeight(),
                    kind = ButtonKind.Danger,
                    enabled = free || pressed == ask.deny,
                )
                Button(
                    stringResource(R.string.allow),
                    {
                        if (pressed == null) {
                            view.performHapticFeedback(
                                if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM
                                else HapticFeedbackConstants.VIRTUAL_KEY,
                            )
                        }
                        press(ask.allow)
                    },
                    Modifier.weight(1.6f).fillMaxHeight(),
                    kind = ButtonKind.Main,
                    enabled = free || pressed == ask.allow,
                )
            }
            for (extra in ask.extras) {
                val label = extra.detail?.takeIf { it.isNotBlank() }?.let { extra.label + " · " + it } ?: extra.label
                Button(
                    label,
                    { press(extra.choice) },
                    Modifier.fillMaxWidth(),
                    kind = ButtonKind.Quiet,
                    enabled = free || pressed == extra.choice,
                )
            }
            Button(stringResource(R.string.menu_open_terminal), onOpen, Modifier.fillMaxWidth(), glyph = Mark.Tty)
        }
    }
}

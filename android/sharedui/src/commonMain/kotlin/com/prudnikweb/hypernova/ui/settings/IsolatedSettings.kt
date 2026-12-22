package com.prudnikweb.hypernova.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.data.AgentSettingsTooOld
import com.prudnikweb.hypernova.data.IsolatedCalls
import com.prudnikweb.hypernova.data.IsolatedConfirmAsked
import com.prudnikweb.hypernova.data.IsolatedSetup
import com.prudnikweb.hypernova.data.IsolatedState
import com.prudnikweb.hypernova.data.SetupField
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.ui.LocalLifeScope
import com.prudnikweb.hypernova.ui.components.Banner
import com.prudnikweb.hypernova.ui.components.BannerKind
import com.prudnikweb.hypernova.ui.components.BusyLine
import com.prudnikweb.hypernova.ui.components.Button
import com.prudnikweb.hypernova.ui.components.CapsuleKind
import com.prudnikweb.hypernova.ui.components.DetailRow
import com.prudnikweb.hypernova.ui.components.ListRow
import com.prudnikweb.hypernova.ui.components.Mark
import com.prudnikweb.hypernova.ui.components.Panel
import com.prudnikweb.hypernova.ui.components.PopupDialog
import com.prudnikweb.hypernova.ui.components.RadioRow
import com.prudnikweb.hypernova.ui.components.SheetButton
import com.prudnikweb.hypernova.ui.components.StopSliderRow
import com.prudnikweb.hypernova.ui.components.StateLine
import com.prudnikweb.hypernova.ui.components.SwitchRow
import com.prudnikweb.hypernova.ui.components.kitLook
import com.prudnikweb.hypernova.ui.console.body
import com.prudnikweb.hypernova.ui.home.IsolatedReadiness
import com.prudnikweb.hypernova.ui.platform.stringResource
import com.prudnikweb.hypernova.ui.theme.Hue
import kotlinx.coroutines.launch

/** What the part shows: the setup once read, what went wrong, and whether the server has none. */
private data class SetupView(val setup: IsolatedSetup? = null, val failure: String? = null, val tooOld: Boolean = false, val busy: Boolean = false)

/** A change waiting for the person's yes, with the server's own words for it. */
private class Pending(val words: String, val go: suspend () -> Result<IsolatedSetup>)

/**
 * Isolated sessions' settings, the body of their own page in a server's settings (owner, 2026-12-08; a page of its own
 * since 2026-12-09, titled by the host, so no heading here): the server's fields drawn from
 * their description (docs/PROTOCOL.md, "Isolated sessions", "From the apps"): a toggle, a state with the server command
 * that changes it (the token's value is never shown, only whether it's set), the image with Build when the server can build
 * it from here, "Allow local network", "Allow starting from the server" and "Tell agents about it" (three choices, or a
 * switch on an older server). Turning a switch on, and
 * building, ask the server's confirm.
 */
@Composable
fun IsolatedSettings(hub: Station, modifier: Modifier = Modifier) {
    val scope = LocalLifeScope.current
    val calls = remember(hub) { IsolatedCalls(hub) }
    var view by remember(hub) { mutableStateOf(SetupView()) }
    var pending by remember(hub) { mutableStateOf<Pending?>(null) }
    var failure by remember(hub) { mutableStateOf<String?>(null) }
    // The stop the slider was last moved to, while the server takes it: what it shows until the answer, and then what the server says.
    var limitTo by remember(hub) { mutableStateOf<String?>(null) }
    var limitAsking by remember(hub) { mutableStateOf(false) }
    LaunchedEffect(hub) {
        view = calls.setup().fold({ SetupView(setup = it) }, { e -> SetupView(failure = e.message, tooOld = e is AgentSettingsTooOld) })
    }
    fun run(first: suspend () -> Result<IsolatedSetup>, sure: suspend () -> Result<IsolatedSetup>) {
        scope.launch {
            view = view.copy(busy = true)
            val r = first()
            val e = r.exceptionOrNull()
            view = view.copy(busy = false)
            when {
                e is IsolatedConfirmAsked -> pending = Pending(e.words, sure)
                e != null -> failure = e.message
                else -> {
                    failure = null
                    view = SetupView(setup = r.getOrThrow())
                }
            }
        }
    }
    /**
     * Asks the server for [stop]. Moved again while it's asking, the slider shows the newest and that one is asked for when the
     * answer is in, so keys held down aren't lost; an answer that's a refusal leaves the server's stop, so it goes back, with why.
     */
    fun setLimit(stop: String) {
        limitTo = stop
        if (limitAsking) return
        limitAsking = true
        scope.launch {
            while (true) {
                val want = limitTo ?: break
                val r = calls.setCommandLimit(want)
                val e = r.exceptionOrNull()
                if (e != null) failure = e.message else {
                    failure = null
                    view = SetupView(setup = r.getOrThrow())
                }
                if (limitTo == want) {
                    limitTo = null
                    break
                }
            }
            limitAsking = false
        }
    }
    if (view.tooOld) {
        Banner(BannerKind.Info, stringResource(Str.iso_too_old), modifier = modifier)
        return
    }
    if (view.setup == null && view.failure == null) {
        BusyLine(stringResource(Str.iso_checking), modifier)
        return
    }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val s = view.setup
        when {
            s == null -> Banner(BannerKind.Error, stringResource(Str.iso_settings_failed), body = view.failure)
            else -> {
                if (!s.isReady) s.guidance?.let { Banner(BannerKind.Info, stringResource(Str.iso_not_ready), body = it) }
                else Panel { StateLine(stringResource(Str.iso_tag), kitLook().live, stringResource(Str.iso_ready)) }
                for (f in s.fields) {
                    // How many may run at once: a slider, and only where the server has it and says a stop it has.
                    if (f.field == SetupField.LIMIT) {
                        if (f == s.commandLimit) LimitPart(f, limitTo, ::setLimit)
                    } else if (f.field == SetupField.NOTE_MODE) {
                        if (f == s.noteChoice) ChoicePart(f, view.busy) { to -> run({ calls.chooseNote(to) }, { calls.chooseNote(to, sure = true) }) }
                    } else if (f.field != SetupField.NOTE || s.noteChoice == null) {
                        // The switch for telling agents is only for a server from before its three choices.
                        FieldPart(f, view.busy, ::run, calls)
                    }
                }
            }
        }
        failure?.let { Banner(BannerKind.Error, stringResource(Str.iso_settings_failed), body = it, onDismiss = { failure = null }) }
    }
    pending?.let { p ->
        PopupDialog(
            onDismiss = { pending = null },
            title = stringResource(Str.iso_settings_confirm_title),
            eyebrow = stringResource(Str.iso_eyebrow),
            primary = SheetButton(stringResource(Str.iso_settings_confirm_yes), { pending = null; run(p.go, p.go) }, CapsuleKind.Risky),
            secondary = SheetButton(stringResource(Str.iso_confirm_no), { pending = null }),
            tint = Hue.caution,
        ) {
            BasicText(AnnotatedString(p.words), Modifier.fillMaxWidth(), style = kitLook().body.copy(color = kitLook().ink), softWrap = true)
        }
    }
}

/** Their state in a few words, as a server's settings row says it: Off, On · its network, Needs set-up. */
@Composable
fun isolatedStateWords(s: IsolatedSetup): String = when (s.state) {
    IsolatedState.OFF -> stringResource(Str.iso_sum_off)
    IsolatedState.NEEDS_SETUP -> stringResource(Str.iso_sum_setup)
    IsolatedState.ON_INTERNET -> stringResource(Str.iso_sum_on, stringResource(Str.iso_net_internet_short))
    IsolatedState.ON_LAN -> stringResource(Str.iso_sum_on, stringResource(Str.iso_net_lan_short))
}

/**
 * The row on a server's settings that opens Isolated sessions' own page ([onOpen]; owner, 2026-12-09): their title and,
 * under it, their state ([isolatedStateWords]), or that they couldn't be read. The host shows it where the server offers
 * them ([IsolatedReadiness.offered]), beside Claude Code.
 */
@Composable
fun IsolatedSettingsRow(readiness: IsolatedReadiness, onOpen: () -> Unit, modifier: Modifier = Modifier) {
    val s = readiness.setup
    ListRow(
        stringResource(Str.iso_settings_title), modifier,
        detail = if (s != null) isolatedStateWords(s) else stringResource(Str.iso_settings_failed),
        onClick = onOpen,
    )
}

/**
 * "Isolated sessions at once" ([SetupField.LIMIT]): a slider with a stop for each the server names, which are 1, 3, 5, 10 and
 * Unlimited. It shows [moved], the stop just asked for, until the server has answered, then the one the server says; a refusal
 * leaves the server's, so it goes back. Its value is said beside it, and to a screen reader, as "3 at once" or "Unlimited".
 */
@Composable
private fun LimitPart(f: SetupField, moved: String?, pick: (String) -> Unit) {
    val unlimited = stringResource(Str.iso_limit_unlimited)
    val shown = moved ?: f.stop
    val value = if (shown == SetupField.UNLIMITED) unlimited else stringResource(Str.iso_limit_at_once, shown ?: "")
    StopSliderRow(
        f.heading, f.stops.map { if (it == SetupField.UNLIMITED) unlimited else it }, f.stops.indexOf(shown).coerceAtLeast(0),
        { pick(f.stops[it]) }, Modifier.fillMaxWidth(), detail = f.about, value = value,
    )
}

/**
 * What agents are told ([SetupField.NOTE_MODE]): the heading, what it's about, and a row for each choice with one chosen. A
 * row that needs something turned on first says what, and can't be picked; the server asks before the ones that want a yes.
 */
@Composable
private fun ChoicePart(f: SetupField, busy: Boolean, pick: (String) -> Unit) {
    val look = kitLook()
    Column(Modifier.fillMaxWidth()) {
        Panel {
            BasicText(AnnotatedString(f.heading), Modifier.fillMaxWidth().semantics { heading() }, style = look.body.copy(color = look.ink), softWrap = true)
            BasicText(AnnotatedString(f.about), Modifier.fillMaxWidth(), style = look.body.copy(color = look.muted), softWrap = true)
        }
        for (c in f.choices) {
            val chosen = c.value == f.stop
            RadioRow(
                c.heading, chosen, { if (!chosen) pick(c.value) }, Modifier.fillMaxWidth(),
                detail = listOfNotNull(c.about, c.needs).joinToString(" "), enabled = !busy && (chosen || c.needs == null),
            )
        }
    }
}

/** The switches this app can change; another server's toggle is shown as it is. */
private val SWITCHES = setOf(SetupField.ISOLATED, SetupField.LOCAL_NETWORK, SetupField.COMMAND, SetupField.NOTE)

@Composable
private fun FieldPart(
    f: SetupField,
    busy: Boolean,
    run: (suspend () -> Result<IsolatedSetup>, suspend () -> Result<IsolatedSetup>) -> Unit,
    calls: IsolatedCalls,
) {
    val look = kitLook()
    when (f.widget) {
        SetupField.TOGGLE -> SwitchRow(
            f.heading, f.isOn,
            { want ->
                when (f.field) {
                    SetupField.ISOLATED -> run({ calls.turnOn(want) }, { calls.turnOn(want, sure = true) })
                    SetupField.LOCAL_NETWORK -> run({ calls.allowLocalNetwork(want) }, { calls.allowLocalNetwork(want, sure = true) })
                    SetupField.COMMAND -> run({ calls.allowCommand(want) }, { calls.allowCommand(want, sure = true) })
                    SetupField.NOTE -> run({ calls.tellAgents(want) }, { calls.tellAgents(want, sure = true) })
                }
            },
            Modifier.fillMaxWidth(), detail = f.about, enabled = !busy && f.field in SWITCHES,
        )
        else -> Panel {
            val (tag, tone) = conditionLook(f.condition)
            StateLine(tag, tone, f.heading)
            BasicText(AnnotatedString(f.about), Modifier.fillMaxWidth(), style = look.body.copy(color = look.muted), softWrap = true)
            // The token: while there's none, the one command that signs in and stores it, to copy; once stored, nothing.
            if (f.field == SetupField.TOKEN) f.invocation?.takeIf { f.condition != "stored" }?.let { IsolatedTokenCommand(it) }
            else f.invocation?.let { DetailRow(stringResource(Str.iso_on_server), it) }
            val canBuild = f.field == SetupField.IMAGE && f.canBuild && f.condition != "building" && f.condition != "built"
            if (canBuild) Button(stringResource(Str.iso_build_image), { run({ calls.buildImage() }, { calls.buildImage(sure = true) }) }, enabled = !busy, glyph = Mark.Wrench)
        }
    }
}

@Composable
private fun conditionLook(c: String?): Pair<String, androidx.compose.ui.graphics.Color> {
    val look = kitLook()
    return when (c) {
        "stored" -> stringResource(Str.iso_cond_stored) to look.live
        "built" -> stringResource(Str.iso_cond_built) to look.live
        "building" -> stringResource(Str.iso_cond_building) to look.ink
        "build_failed" -> stringResource(Str.iso_cond_failed) to look.stop
        else -> stringResource(Str.iso_cond_absent) to look.ask
    }
}

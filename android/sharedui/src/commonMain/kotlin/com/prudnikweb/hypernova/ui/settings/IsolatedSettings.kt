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
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.data.AgentSettingsTooOld
import com.prudnikweb.hypernova.data.IsolatedCalls
import com.prudnikweb.hypernova.data.IsolatedConfirmAsked
import com.prudnikweb.hypernova.data.IsolatedSetup
import com.prudnikweb.hypernova.data.SetupField
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.ui.LocalLifeScope
import com.prudnikweb.hypernova.ui.components.TextInput
import com.prudnikweb.hypernova.ui.components.Banner
import com.prudnikweb.hypernova.ui.components.BannerKind
import com.prudnikweb.hypernova.ui.components.Button
import com.prudnikweb.hypernova.ui.components.CapsuleKind
import com.prudnikweb.hypernova.ui.components.DetailRow
import com.prudnikweb.hypernova.ui.components.Mark
import com.prudnikweb.hypernova.ui.components.Panel
import com.prudnikweb.hypernova.ui.components.PopupDialog
import com.prudnikweb.hypernova.ui.components.Section
import com.prudnikweb.hypernova.ui.components.SheetButton
import com.prudnikweb.hypernova.ui.components.StateLine
import com.prudnikweb.hypernova.ui.components.SwitchRow
import com.prudnikweb.hypernova.ui.components.kitLook
import com.prudnikweb.hypernova.ui.console.body
import com.prudnikweb.hypernova.ui.platform.stringResource
import com.prudnikweb.hypernova.ui.theme.Hue
import kotlinx.coroutines.launch

/** What the part shows: the setup once read, what went wrong, and whether the server has none. */
private data class SetupView(val setup: IsolatedSetup? = null, val failure: String? = null, val tooOld: Boolean = false, val busy: Boolean = false)

/** A change waiting for the person's yes, with the server's own words for it. */
private class Pending(val words: String, val go: suspend () -> Result<IsolatedSetup>)

/** Ports as typed ("8123, 1883") to numbers; null when one isn't a port. */
fun parsePorts(text: String): List<Int>? {
    val parts = text.split(',', ' ', ';').map { it.trim() }.filter { it.isNotEmpty() }
    val out = parts.map { it.toIntOrNull()?.takeIf { p -> p in 1..65535 } ?: return null }
    return out.distinct()
}

/**
 * Isolated sessions' settings on a server's page, under Claude Code (owner, 2026-12-08): the server's fields drawn from
 * their description (docs/PROTOCOL.md, "Isolated sessions", "From the apps"): a toggle, a state with the server command
 * that changes it (the token's value is never shown, only whether it's set), the image with Build when the server can build
 * it from here, and the ports "Allow my network" reaches. Turning on, adding a port and building ask the server's confirm.
 */
@Composable
fun IsolatedSettings(hub: Station, modifier: Modifier = Modifier) {
    val scope = LocalLifeScope.current
    val calls = remember(hub) { IsolatedCalls(hub) }
    var view by remember(hub) { mutableStateOf(SetupView()) }
    var pending by remember(hub) { mutableStateOf<Pending?>(null) }
    var failure by remember(hub) { mutableStateOf<String?>(null) }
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
    // Nothing until the server answers, and nothing from one without isolated sessions.
    if (view.tooOld || (view.setup == null && view.failure == null)) return
    Section(stringResource(Str.iso_settings_title), modifier) {
        val s = view.setup
        when {
            s == null -> Banner(BannerKind.Error, stringResource(Str.iso_settings_failed), body = view.failure)
            else -> {
                if (!s.isReady) s.guidance?.let { Banner(BannerKind.Info, stringResource(Str.iso_not_ready), body = it) }
                else Panel { StateLine(stringResource(Str.iso_tag), kitLook().live, stringResource(Str.iso_ready)) }
                for (f in s.fields) FieldPart(f, view.busy, ::run, calls)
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
                if (f.field == SetupField.ISOLATED) run({ calls.turnOn(want) }, { calls.turnOn(want, sure = true) })
            },
            Modifier.fillMaxWidth(), detail = f.about, enabled = !busy && f.field == SetupField.ISOLATED,
        )
        SetupField.PORTS -> PortsPart(f, busy) { ports -> run({ calls.setPorts(ports) }, { calls.setPorts(ports, sure = true) }) }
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

@Composable
private fun PortsPart(f: SetupField, busy: Boolean, onSave: (List<Int>) -> Unit) {
    val shown = f.ports.joinToString(", ")
    var text by remember(shown) { mutableStateOf(shown) }
    val parsed = parsePorts(text)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        TextInput(
            text, { text = it }, Modifier.fillMaxWidth(), label = f.heading, help = f.about, code = true,
            error = if (parsed == null) stringResource(Str.iso_ports_wrong) else null,
        )
        Button(stringResource(Str.iso_ports_save), { parsed?.let(onSave) }, enabled = !busy && parsed != null && text != shown)
    }
}

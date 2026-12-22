package io.github.ljmerza.nebrio.ui.settings

import android.Manifest
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.ljmerza.nebrio.R
import io.github.ljmerza.nebrio.data.Kernel
import io.github.ljmerza.nebrio.data.Station
import io.github.ljmerza.nebrio.data.storage
import io.github.ljmerza.nebrio.data.voice.AndroidSpeech
import io.github.ljmerza.nebrio.data.voice.Hearing
import io.github.ljmerza.nebrio.data.voice.HearingPhase
import io.github.ljmerza.nebrio.data.voice.SpeechChoice
import io.github.ljmerza.nebrio.data.voice.SpeechModel.Condition
import io.github.ljmerza.nebrio.data.voice.SpeechServer
import io.github.ljmerza.nebrio.data.voice.SpeechSettings
import io.github.ljmerza.nebrio.data.voice.TrialResult
import io.github.ljmerza.nebrio.data.voice.VoiceEngines
import io.github.ljmerza.nebrio.data.voice.VoiceTrial
import io.github.ljmerza.nebrio.data.voice.fetchSpeechModel
import io.github.ljmerza.nebrio.data.voice.removeSpeechModel
import io.github.ljmerza.nebrio.data.voice.speechServer
import io.github.ljmerza.nebrio.ui.components.Button
import io.github.ljmerza.nebrio.ui.components.Panel
import io.github.ljmerza.nebrio.ui.components.Section
import io.github.ljmerza.nebrio.ui.components.Segments
import io.github.ljmerza.nebrio.ui.components.kitLook
import io.github.ljmerza.nebrio.ui.console.body
import io.github.ljmerza.nebrio.ui.console.strong
import io.github.ljmerza.nebrio.ui.theme.Prose
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The three ways as Settings shows them: the server, or one of the phone's own ([SpeechChoice]). */
private enum class Engine { Phone, OnDevice, Server }

/**
 * Settings → Voice: which recognizer voice typing uses, kept on this phone ([SpeechSettings]) and used from the next one
 * on. The line says where the audio goes for each; with the server chosen, another for each of [servers] says whether it can. Under it,
 * the test that times them.
 */
@Composable
fun VoiceRecognitionSection(hub: Station? = Kernel.running, servers: List<Station> = Kernel.allHubs) {
    val context = LocalContext.current
    val settings = remember { SpeechSettings.of(context.storage) }
    val engine = when {
        settings.viaServer -> Engine.Server
        settings.choice == SpeechChoice.LocalOnly -> Engine.OnDevice
        else -> Engine.Phone
    }
    val server = stringResource(R.string.voice_engine_server)
    Section(stringResource(R.string.voice_settings), Modifier.padding(top = 12.dp)) {
        Panel {
            ChoiceWords(stringResource(R.string.voice_engine), stringResource(R.string.voice_engine_desc))
            Segments(
                listOf(
                    Engine.Phone to stringResource(R.string.voice_engine_phone),
                    Engine.OnDevice to stringResource(R.string.voice_engine_on_device),
                    Engine.Server to server,
                ),
                engine,
                {
                    settings.chooseServer(it == Engine.Server)
                    if (it != Engine.Server) settings.choose(if (it == Engine.OnDevice) SpeechChoice.LocalOnly else SpeechChoice.Standard)
                },
            )
            // Each session's own server listens to it, so each says whether it can.
            if (settings.viaServer) for (s in servers.ifEmpty { listOfNotNull(hub) }) key(s) { ServerLine(s) }
        }
        Panel { VoiceTest(hub) }
    }
}

/** Whether [hub]'s server can listen, for the sessions on it; and its own recognizer, for one that has none: fetched here, and taken away. */
@Composable
private fun ServerLine(hub: Station) {
    val scope = rememberCoroutineScope()
    var answer by remember(hub) { mutableStateOf<Result<SpeechServer>?>(null) }
    var trouble by remember(hub) { mutableStateOf<String?>(null) }
    fun take(r: Result<SpeechServer>) {
        answer = r
        VoiceEngines.note(hub, r)
    }
    fun ask(call: suspend () -> Result<SpeechServer>) {
        scope.launch {
            trouble = null
            call().onSuccess { take(Result.success(it)) }.onFailure { trouble = it.message }
        }
    }
    LaunchedEffect(hub) { take(hub.speechServer()) }
    val at = answer?.getOrNull()
    val model = at?.model
    // While it comes, how far it is; a look that fails (the phone was out of reach) is only tried again.
    if (model?.condition == Condition.Fetching) LaunchedEffect(hub) {
        while (true) {
            delay(LOOK_MS)
            hub.speechServer().onSuccess { take(Result.success(it)) }
        }
    }
    val look = kitLook()
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Prose(serverWords(hub.computer.name, answer), Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = look.body, color = look.muted)
        trouble?.let { Prose(it, style = look.body, color = look.muted) }
        when {
            model == null -> Unit
            model.condition == Condition.Fetching -> Button(stringResource(R.string.voice_model_stop), { ask { hub.removeSpeechModel() } })
            model.condition == Condition.Ready -> Button(stringResource(R.string.voice_model_remove), { ask { hub.removeSpeechModel() } })
            at.isReady || model.cannot != null -> Unit
            else -> Button(stringResource(if (model.trouble != null) R.string.voice_model_again else R.string.voice_model_fetch), { ask { hub.fetchSpeechModel() } })
        }
    }
}

private const val LOOK_MS = 1_500L

/** What [name]'s [answer] comes to; null until it's in. */
@Composable
private fun serverWords(name: String, answer: Result<SpeechServer>?): String {
    val at = answer?.getOrNull()
    val model = at?.model
    val trouble = model?.trouble
    val cannot = model?.cannot
    return when {
        answer == null -> stringResource(R.string.voice_server_looking, name)
        at == null -> stringResource(R.string.voice_server_failed, name)
        model?.condition == Condition.Fetching && model.percent == 100 -> stringResource(R.string.voice_model_placing, name)
        model?.condition == Condition.Fetching -> stringResource(R.string.voice_model_fetching, name, model.percent)
        at.isReady -> stringResource(R.string.voice_server_ready, name)
        model == null -> stringResource(R.string.voice_server_none, name, at.at)
        cannot != null -> stringResource(R.string.voice_model_cannot, name, cannot)
        trouble != null -> stringResource(R.string.voice_model_trouble, name, trouble)
        else -> stringResource(R.string.voice_model_absent, name, (model.bytes / 1_000_000).toInt())
    }
}

/** Reads one sentence through a recognizer of the owner's choosing and says how fast and how right it was. The words go nowhere. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VoiceTest(hub: Station?) {
    val context = LocalContext.current
    val look = kitLook()
    val sentence = stringResource(R.string.voice_test_sentence)
    val server = stringResource(R.string.voice_engine_server)
    val phone = stringResource(R.string.voice_engine_phone)
    val local = stringResource(R.string.voice_engine_on_device)
    var running by remember { mutableStateOf<Pair<Hearing, VoiceTrial>?>(null) }
    var heard by remember { mutableStateOf("") }
    var noMic by remember { mutableStateOf(false) }
    val results = remember { mutableStateListOf<Pair<String, TrialResult?>>() }

    fun start(name: String, open: () -> Hearing?) {
        if (running != null) return
        val hearing = open() ?: run { results.add(0, name to null); return }
        val trial = VoiceTrial(sentence) { SystemClock.elapsedRealtime() }
        heard = ""
        running = hearing to trial
        hearing.watch { p ->
            val r = trial.phase(p)
            when (p) {
                is HearingPhase.Capturing -> heard = listOf(p.firm, p.tentative).filter { it.isNotBlank() }.joinToString(" ")
                is HearingPhase.WrappingUp -> heard = p.allText
                is HearingPhase.Finished -> {
                    heard = p.allText
                    results.add(0, name to r)
                    running = null
                }
                else -> Unit
            }
        }
    }

    var wanted by remember { mutableStateOf<(() -> Unit)?>(null) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        noMic = !granted
        if (granted) wanted?.invoke()
        wanted = null
    }
    fun ask(name: String, open: () -> Hearing?) {
        val go = { start(name, open) }
        if (AndroidSpeech.micGranted(context)) go() else {
            wanted = go
            permission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    running?.let { (hearing, trial) ->
        LaunchedEffect(hearing) {
            while (true) {
                trial.level(hearing.loudness())
                delay(30)
            }
        }
        DisposableEffect(hearing) {
            onDispose {
                hearing.watch(null)
                hearing.discard()
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ChoiceWords(stringResource(R.string.voice_test), stringResource(R.string.voice_test_desc))
        Prose(sentence, style = look.strong, color = look.ink)
        val now = running
        if (now != null) {
            Button(stringResource(R.string.voice_test_stop), {
                now.second.stopped()
                now.first.wrapUp()
            })
        } else {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (hub != null) Button(stringResource(R.string.voice_test_server), { ask(server) { VoiceEngines.onServerOnly(hub) } })
                Button(stringResource(R.string.voice_test_phone), { ask(phone) { AndroidSpeech.startHearing(context, SpeechChoice.Standard) } })
                Button(stringResource(R.string.voice_test_on_device), { ask(local) { AndroidSpeech.startHearing(context, SpeechChoice.LocalOnly) } })
            }
        }
        if (heard.isNotEmpty()) Prose(heard, style = look.body, color = look.ink)
        if (noMic) Prose(stringResource(R.string.voice_test_no_mic), style = look.body, color = look.muted)
        for ((name, r) in results) {
            Prose(resultLine(name, r), Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = look.body, color = look.muted)
        }
    }
}

@Composable
private fun resultLine(name: String, r: TrialResult?): String {
    fun s(ms: Long) = String.format(Locale.getDefault(), "%.1f", ms / 1000.0)
    val first = r?.firstWordsMs
    return when {
        r == null -> stringResource(R.string.voice_test_nothing, name)
        first == null -> stringResource(R.string.voice_test_result_short, name, s(r.lastWordsMs), r.wrong, r.of)
        else -> stringResource(R.string.voice_test_result, name, s(first), s(r.lastWordsMs), r.wrong, r.of)
    }
}

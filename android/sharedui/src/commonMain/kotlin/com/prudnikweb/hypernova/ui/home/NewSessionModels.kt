package com.prudnikweb.hypernova.ui.home

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.data.LastChoices
import com.prudnikweb.hypernova.data.CodexLlm
import com.prudnikweb.hypernova.data.LlmCatalog
import com.prudnikweb.hypernova.data.LlmChoice
import com.prudnikweb.hypernova.data.LlmList
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.data.byValue
import com.prudnikweb.hypernova.data.sparePick
import com.prudnikweb.hypernova.ui.platform.wordsNow

/**
 * The model side of a new session, as New session lets a person set it up: for Claude Code the provider, the model and
 * the effort, for Codex the model and the effort, together with the lists each is chosen from. The phone's sheet and the
 * desktop both read and change it; it holds no words or looks of either.
 */
@Stable
class ModelPicks internal constructor(
    private val hub: Station,
    private val providerState: MutableState<String?>,
    private val modelState: MutableState<String?>,
    private val effortState: MutableState<String?>,
    private val listsState: MutableState<List<LlmList>?>,
    private val loadingState: MutableState<Boolean>,
    private val codexModelsState: MutableState<List<CodexLlm>?>,
    private val codexNoteState: MutableState<String?>,
    private val codexModelState: MutableState<String?>,
    private val codexEffortState: MutableState<String?>,
) {
    /** Which of the hub's `backends` Claude Code runs on; null when the hub has no provider to name. */
    val providerId: String? get() = providerState.value

    /** What New session lets Claude Code run on with that provider (the subscription's own list where none is known). */
    val options: List<LlmChoice>
        get() = hub.backends.firstOrNull { it.ref == providerId }?.let { LlmCatalog.forNewSession(it, lists) } ?: LlmCatalog.STOCK

    /**
     * The option a start sends: the picked model when it's offered; while the lists are still unknown, a picked model
     * that isn't among them yet; otherwise the first offered (null with none offered).
     */
    val choice: LlmChoice?
        get() {
            val all = options
            val model = modelState.value
            return all.firstOrNull { it.setTo == model }
                ?: model?.takeIf { lists == null }?.let { LlmChoice(it, it, it) }
                ?: all.firstOrNull()
        }

    /** The server's model lists for Claude Code, untouched (null until they come, or when asking failed), for the model picker. */
    val lists: List<LlmList>? get() = listsState.value

    /** True until the server has answered (or failed to answer) for Claude Code's lists. */
    val loading: Boolean get() = loadingState.value

    /** How hard Claude Code thinks; null leaves it to Claude Code's own default. */
    var effort: String?
        get() = effortState.value
        set(value) { effortState.value = value }

    /** Codex's model list (null when there isn't one), and, in words, why not ([codexNote]; null with nothing to say). */
    val codexModels: List<CodexLlm>? get() = codexModelsState.value

    /** Why there is no Codex list: Codex is off for the app, or asking for it failed. */
    val codexNote: String? get() = codexNoteState.value

    /** Codex's model; null lets Codex use its own. */
    var codexModel: String?
        get() = codexModelState.value
        set(value) { codexModelState.value = value }

    /** Codex's reasoning effort; null lets the model use its own. */
    var codexEffort: String?
        get() = codexEffortState.value
        set(value) { codexEffortState.value = value }

    /** Sets Claude Code's provider and its model in one go, the way the model picker hands back a pick. */
    fun pick(providerId: String?, model: String?) {
        providerState.value = providerId
        modelState.value = model
    }
}

/**
 * Builds and keeps the choices for a session about to start on [hub]. They begin from [remembered], the choices of the
 * last start on this device, and [opened] (epoch ms) is when New session opened, the moment the account's state is read
 * at. The picked values survive a configuration change; the lists are asked for again.
 */
@Composable
fun rememberModelPicks(hub: Station, remembered: LastChoices, opened: Long): ModelPicks {
    val providers = hub.backends
    val account = hub.identity
    val stops = remember(account) { account.stopsNewChats(opened) }

    // What was picked (kept across a configuration change).
    val providerId = rememberSaveable {
        mutableStateOf(
            (if (stops) providers.sparePick(account, null, opened)?.ref else null)
                ?: remembered.backend?.takeIf { id -> providers.any { it.ref == id } }
                ?: providers.firstOrNull()?.ref,
        )
    }
    val model = rememberSaveable { mutableStateOf(remembered.llm(providerId.value)) }
    val effort = rememberSaveable { mutableStateOf(remembered.effort) }
    val codexModel = rememberSaveable { mutableStateOf(remembered.codexLlm) }
    val codexEffort = rememberSaveable { mutableStateOf(remembered.codexDepth) }

    // Claude Code's lists, asked for once per hub.
    val lists = remember(hub) { mutableStateOf<List<LlmList>?>(null) }
    val loading = remember(hub) { mutableStateOf(true) }
    LaunchedEffect(hub) {
        lists.value = hub.llms(fresh = true).getOrNull()
        loading.value = false
    }

    // Codex's models, while it's installed: asked for while it's on, else the note why there are none.
    val codex = hub.codex
    val codexInstalled = codex?.present == true
    val codexOn = codex?.isOn == true
    val codexModels = remember { mutableStateOf<List<CodexLlm>?>(null) }
    val codexNote = remember { mutableStateOf<String?>(null) }
    val strings = wordsNow()
    LaunchedEffect(hub, codexInstalled, codexOn) {
        when {
            !codexInstalled -> { codexModels.value = null; codexNote.value = null }
            !codexOn -> { codexModels.value = null; codexNote.value = strings.getString(Str.engine_llms_when_on) }
            else -> hub.codexLlms(fresh = true).fold(
                onSuccess = { list ->
                    codexModels.value = list
                    codexNote.value = null
                    // A kept model the list no longer has goes back to Codex's own; so does an effort it doesn't offer.
                    if (codexModel.value != null && list.none { it.setTo == codexModel.value }) codexModel.value = null
                    val m = list.byValue(codexModel.value)
                    if (codexEffort.value != null && (m == null || codexEffort.value !in m.thinkingLevels)) codexEffort.value = null
                },
                onFailure = { e -> codexModels.value = null; codexNote.value = e.message ?: e.toString() },
            )
        }
    }

    return remember(hub, lists, loading) {
        ModelPicks(hub, providerId, model, effort, lists, loading, codexModels, codexNote, codexModel, codexEffort)
    }
}

package com.prudnikweb.hypernova.ui.providers

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import com.prudnikweb.hypernova.data.providers.Backend
import com.prudnikweb.hypernova.data.providers.BackendDraft
import com.prudnikweb.hypernova.data.providers.BackendKind
import com.prudnikweb.hypernova.data.providers.BackendWords
import com.prudnikweb.hypernova.data.providers.EditorPart
import com.prudnikweb.hypernova.data.providers.KeyCheck
import com.prudnikweb.hypernova.data.providers.KeyCheckState
import com.prudnikweb.hypernova.data.providers.ModelChoice
import com.prudnikweb.hypernova.data.providers.ModelOffer
import com.prudnikweb.hypernova.data.providers.ModelPicks
import com.prudnikweb.hypernova.data.providers.ModelRole
import com.prudnikweb.hypernova.data.providers.Reply
import com.prudnikweb.hypernova.data.providers.SavedBackend
import com.prudnikweb.hypernova.data.providers.addressLooksRight
import com.prudnikweb.hypernova.data.providers.choicesFor
import com.prudnikweb.hypernova.data.providers.editorPartFor
import com.prudnikweb.hypernova.data.providers.keepsEditorOpen
import com.prudnikweb.hypernova.data.providers.pickFor
import com.prudnikweb.hypernova.data.providers.sendsKeyInTheClear
import com.prudnikweb.hypernova.data.providers.with

/** What the editor asks of its host. */
class EditorHost(
    val loadOffers: suspend () -> List<ModelOffer>?,
    val check: suspend (kind: BackendKind, address: String, key: String, backendId: String?) -> Reply<KeyCheck>,
    val save: suspend (backendId: String?, draft: BackendDraft) -> Reply<SavedBackend>,
    val remove: suspend (backendId: String) -> Reply<Unit>,
    val sessionsUsing: (backendId: String) -> Int,
    val openPage: (url: String) -> Boolean,
    val finish: (note: String) -> Unit,
)

/** A server refusal, shown under the part of the form it names. A blank message shows nothing. */
internal data class Refusal(val part: EditorPart, val message: String)

private const val NAME_LIMIT = 40

/**
 * The editor's state. Name, address, models and the backend's id survive a restored screen; the key lives only
 * in plain memory here and is never saved, logged or put in a string other than the draft handed to the host.
 */
@Stable
class BackendEditorState internal constructor(
    val kind: BackendKind,
    private val idState: MutableState<String?>,
    private val nameState: MutableState<String>,
    private val addressState: MutableState<String>,
    private val picksStates: Map<ModelRole, MutableState<String>>,
    backends: List<Backend>,
    host: EditorHost,
    private val scope: CoroutineScope,
) {
    internal var backends by mutableStateOf(backends)
    internal var host: EditorHost = host

    /** The id being edited: null until a new provider is first saved. */
    val backendId: String? get() = idState.value

    /** The backend being edited, looked up in the live list. */
    val existing: Backend? get() = idState.value?.let { id -> backends.firstOrNull { it.id == id } }

    /** The page's title, kept current. */
    val title: String get() = BackendWords.editorTitle(existing?.name, kind)

    val name: String get() = nameState.value
    val address: String get() = addressState.value
    val picks: ModelPicks
        get() = ModelPicks(
            main = picksStates.getValue(ModelRole.Main).value,
            opus = picksStates.getValue(ModelRole.Opus).value,
            sonnet = picksStates.getValue(ModelRole.Sonnet).value,
            haiku = picksStates.getValue(ModelRole.Haiku).value,
        )

    // The key: plain state only.
    private var keyText by mutableStateOf("")
    internal val key: String get() = keyText
    val hasKeyTyped: Boolean get() = keyText.isNotBlank()

    var verdict: KeyCheck? by mutableStateOf(null)
        private set
    internal var refusal: Refusal? by mutableStateOf(null)
        private set
    var savePressed by mutableStateOf(false)
        private set
    var saving by mutableStateOf(false)
        private set
    var checking by mutableStateOf(false)
        private set
    /** The removed-key state: its words and the key field's error marking. Ends on any edit of the key. */
    var keyRemoved by mutableStateOf(false)
        private set
    /** The last save removed the stored key. Unlike [keyRemoved], typing doesn't end it, so `Key stored` stays hidden. */
    private var storedKeyGone by mutableStateOf(false)
    internal var offers: List<ModelOffer>? by mutableStateOf(null)
        private set
    var loadingOffers by mutableStateOf(true)
        private set

    /** The slot whose list is open, or null. */
    var pickingFor: ModelRole? by mutableStateOf(null)
        private set
    var search by mutableStateOf("")
        private set

    var confirmingDelete by mutableStateOf(false)
        private set
    var removing by mutableStateOf(false)
        private set

    /** Bumped whenever the key field should take focus. */
    internal var keyFocusRequests by mutableIntStateOf(0)
        private set

    /** Bumped on every edit of the address or key, so a check answer for older values can be told apart. */
    private var credentialEdits = 0

    // ---- Editing ----

    fun editName(value: String) {
        nameState.value = withoutLineBreaks(value).take(NAME_LIMIT)
    }

    fun editAddress(value: String) {
        val v = withoutLineBreaks(value)
        if (v == addressState.value) return
        addressState.value = v
        credentialEdits++
        verdict = null
        if (refusal?.part == EditorPart.Address) refusal = null
    }

    fun editKey(value: String) {
        val v = withoutLineBreaks(value)
        if (v == keyText) return
        keyText = v
        credentialEdits++
        verdict = null
        keyRemoved = false
        if (refusal?.part == EditorPart.Key) refusal = null
    }

    fun editPick(role: ModelRole, value: String) {
        picksStates.getValue(role).value = withoutLineBreaks(value)
    }

    // ---- Derived ----

    val keyIsStored: Boolean get() = existing?.keyStored == true && !storedKeyGone
    val keyNeeded: Boolean get() = kind == BackendKind.OpenRouter && existing?.keyStored != true

    /** The first form problem, or null. */
    val formProblem: String?
        get() = when {
            name.isBlank() -> BackendWords.nameMissing
            !addressLooksRight(address) -> BackendWords.addressWrong
            keyNeeded && keyText.isBlank() -> BackendWords.keyMissing
            else -> null
        }

    val canTest: Boolean
        get() = addressLooksRight(address) && (keyText.isNotBlank() || existing?.keyStored == true) && !checking

    val canSave: Boolean get() = !saving && !(savePressed && formProblem != null)

    val choices: List<ModelChoice> get() = choicesFor(offers, backends, backendId, kind, verdict)

    internal fun refusalOn(part: EditorPart): Refusal? = refusal?.takeIf { it.part == part }

    internal val nameError: String?
        get() = refusalOn(EditorPart.Name)?.message ?: if (savePressed && name.isBlank()) BackendWords.nameMissing else null

    internal val addressError: String?
        get() = refusalOn(EditorPart.Address)?.message
            ?: if (savePressed && !addressLooksRight(address)) BackendWords.addressWrong else null

    internal val keyError: String?
        get() = refusalOn(EditorPart.Key)?.message
            ?: if (savePressed && keyNeeded && keyText.isBlank()) BackendWords.keyMissing
            else if (keyRemoved) BackendWords.removedKey else null

    /** The line above Save: a refusal on Elsewhere, otherwise once pressed the first form problem. */
    internal val generalProblem: String?
        get() {
            val r = refusalOn(EditorPart.Elsewhere)
            if (r != null) return r.message
            return if (savePressed) formProblem else null
        }

    /** The heading of the model list. */
    val pickerHeading: String
        get() = BackendWords.modelsOf(existing?.name ?: name.takeIf { it.isNotBlank() } ?: BackendWords.kindWord(kind))

    val shownChoices: List<ModelChoice>
        get() {
            val q = search.trim()
            val all = choices
            if (q.isEmpty()) return all
            return all.filter { it.id.contains(q, ignoreCase = true) || it.name?.contains(q, ignoreCase = true) == true }
        }

    // ---- Model list ----

    fun openPicker(role: ModelRole) {
        search = ""
        pickingFor = role
    }

    fun closePicker() {
        pickingFor = null
    }

    fun editSearch(value: String) {
        search = withoutLineBreaks(value)
    }

    fun pick(id: String) {
        val role = pickingFor ?: return
        picksStates.getValue(role).value = id
        closePicker()
    }

    internal suspend fun loadOffers() {
        val loaded = try {
            host.loadOffers()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            null
        }
        offers = loaded
        loadingOffers = false
    }

    // ---- Key check ----

    fun testKey() {
        if (!canTest) return
        refusal = null
        checking = true
        val askedAt = credentialEdits
        val kindNow = kind
        val addressNow = address
        val keyNow = keyText
        val idNow = backendId
        scope.launch {
            val reply = try {
                host.check(kindNow, addressNow, keyNow, idNow)
            } catch (e: CancellationException) {
                checking = false
                throw e
            } catch (_: Throwable) {
                Reply.Declined(null, BackendWords.didNotGoThrough)
            }
            checking = false
            if (askedAt != credentialEdits) return@launch
            when (reply) {
                is Reply.Done -> verdict = reply.value
                is Reply.Declined -> refusal = Refusal(editorPartFor(reply.code), reply.message)
            }
        }
    }

    // ---- Save ----

    fun save() {
        savePressed = true
        if (formProblem != null || saving) return
        refusal = null
        saving = true
        val typedKey = keyText
        val draft = BackendDraft(name, kind, address, typedKey.takeIf { it.isNotBlank() }, picks)
        val idNow = backendId
        scope.launch {
            val reply = try {
                host.save(idNow, draft)
            } catch (e: CancellationException) {
                saving = false
                throw e
            } catch (_: Throwable) {
                Reply.Declined(null, BackendWords.didNotGoThrough)
            }
            saving = false
            when (reply) {
                is Reply.Done -> saved(reply.value, typedKey.isNotBlank())
                is Reply.Declined -> refusal = Refusal(editorPartFor(reply.code), reply.message)
            }
        }
    }

    private fun saved(saved: SavedBackend, keyWasTyped: Boolean) {
        idState.value = saved.backend.id
        keyText = ""
        credentialEdits++
        keyRemoved = saved.keyRemoved
        storedKeyGone = saved.keyRemoved
        if (keepsEditorOpen(saved)) {
            verdict = saved.verdict
            if (saved.keyRemoved) keyFocusRequests++
        } else {
            val words = saved.verdict?.let { BackendWords.verdictWords(it) }
                ?: if (keyWasTyped) BackendWords.freshKeyWords(saved.backend) else null
            host.finish(BackendWords.doneNote(words))
        }
    }

    // ---- Delete ----

    fun askToDelete() {
        if (existing != null) confirmingDelete = true
    }

    fun keepIt() {
        confirmingDelete = false
    }

    fun remove() {
        val id = backendId ?: return
        if (removing) return
        removing = true
        scope.launch {
            val reply = try {
                host.remove(id)
            } catch (e: CancellationException) {
                removing = false
                throw e
            } catch (_: Throwable) {
                Reply.Declined(null, BackendWords.didNotGoThrough)
            }
            removing = false
            when (reply) {
                is Reply.Done -> host.finish(BackendWords.removed)
                is Reply.Declined -> {
                    confirmingDelete = false
                    refusal = Refusal(EditorPart.Elsewhere, reply.message)
                }
            }
        }
    }

    override fun toString(): String =
        "BackendEditorState(id=$backendId, kind=$kind, name=$name, address=$address, key=${if (keyText.isEmpty()) "absent" else "present"})"
}

@Composable
fun rememberBackendEditor(backendId: String?, kind: BackendKind, backends: List<Backend>, host: EditorHost): BackendEditorState {
    val start = remember { backends.firstOrNull { it.id == backendId } }
    val idState = rememberSaveable { mutableStateOf(start?.id ?: backendId) }
    val nameState = rememberSaveable {
        mutableStateOf(start?.name ?: if (kind == BackendKind.OpenRouter) BackendWords.defaultOpenRouterName else "")
    }
    val addressState = rememberSaveable {
        mutableStateOf(start?.address ?: if (kind == BackendKind.OpenRouter) BackendWords.defaultOpenRouterAddress else "")
    }
    val startPicks = start?.picks ?: ModelPicks()
    val main = rememberSaveable { mutableStateOf(startPicks.main) }
    val opus = rememberSaveable { mutableStateOf(startPicks.opus) }
    val sonnet = rememberSaveable { mutableStateOf(startPicks.sonnet) }
    val haiku = rememberSaveable { mutableStateOf(startPicks.haiku) }
    val scope = rememberCoroutineScope()
    val state = remember {
        BackendEditorState(
            kind = kind,
            idState = idState,
            nameState = nameState,
            addressState = addressState,
            picksStates = mapOf(ModelRole.Main to main, ModelRole.Opus to opus, ModelRole.Sonnet to sonnet, ModelRole.Haiku to haiku),
            backends = backends,
            host = host,
            scope = scope,
        )
    }
    SideEffect {
        state.backends = backends
        state.host = host
    }
    LaunchedEffect(state) { state.loadOffers() }
    return state
}

/** The add-or-change page. Scrolls by itself, fills the space, draws no background. */
@Composable
fun BackendEditorPage(
    state: BackendEditorState,
    look: ProvidersLook,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(),
) {
    val formScroll = rememberScrollState()
    val keyFocus = remember { FocusRequester() }
    val role = state.pickingFor
    if (role != null) {
        ModelList(state, role, look, modifier, contentPadding)
    } else {
        Form(state, look, formScroll, keyFocus, modifier, contentPadding)
    }
    val requests = state.keyFocusRequests
    LaunchedEffect(requests) {
        if (requests > 0 && state.pickingFor == null) {
            try {
                keyFocus.requestFocus()
            } catch (_: IllegalStateException) {
                // The field isn't on screen.
            }
        }
    }
}

@Composable
private fun Form(
    state: BackendEditorState,
    look: ProvidersLook,
    scroll: ScrollState,
    keyFocus: FocusRequester,
    modifier: Modifier,
    contentPadding: PaddingValues,
) {
    val openPage: (String) -> Unit = { url -> state.host.openPage(url) }
    Column(modifier.fillMaxSize().verticalScroll(scroll).padding(contentPadding)) {
        if (state.kind == BackendKind.Compatible) {
            PageLine(BackendWords.compatibleHelp, look.small, look.muted, look.side, Modifier.padding(top = 8.dp))
        }
        Field(
            label = BackendWords.nameLabel,
            value = state.name,
            onValueChange = state::editName,
            look = look,
            kind = FieldKind.Plain,
            errorText = state.nameError,
            maxLength = NAME_LIMIT,
        )
        RefusalLine(state.refusalOn(EditorPart.Name), look)

        Field(
            label = BackendWords.addressLabel,
            value = state.address,
            onValueChange = state::editAddress,
            look = look,
            kind = FieldKind.Address,
            placeholder = BackendWords.addressPlaceholder,
            errorText = state.addressError,
        )
        RefusalLine(state.refusalOn(EditorPart.Address), look)
        if (sendsKeyInTheClear(state.address) && state.refusalOn(EditorPart.Address) == null) {
            PageLine(BackendWords.clearTextWarning, look.small, look.warning, look.side)
        }

        Field(
            label = BackendWords.keyLabel,
            value = state.key,
            onValueChange = state::editKey,
            look = look,
            kind = FieldKind.Key,
            placeholder = if (state.keyIsStored) BackendWords.keyPlaceholderKeep else BackendWords.keyPlaceholderNew,
            errorText = state.keyError,
            labelExtra = if (state.keyIsStored) BackendWords.keyStored else null,
            focusRequester = keyFocus,
        )
        RefusalLine(state.refusalOn(EditorPart.Key), look)
        if (state.keyRemoved) PageLine(BackendWords.removedKey, look.small, look.warning, look.side)

        QuietButton(
            if (state.checking) BackendWords.testing else BackendWords.testKey,
            look,
            onClick = state::testKey,
            enabled = state.canTest,
        )

        val verdict = state.verdict
        if (verdict != null) {
            val words = BackendWords.verdictWords(verdict)
            val color = when (verdict.state) {
                KeyCheckState.Works -> look.accent
                KeyCheckState.KeyRejected -> look.danger
                else -> look.warning
            }
            val description = BackendWords.keyCheckDescription(words)
            PageLine(
                words,
                look.small,
                color,
                look.side,
                Modifier.semantics {
                    liveRegion = LiveRegionMode.Polite
                    contentDescription = description
                },
            )
            if (verdict.state == KeyCheckState.NoCredit && state.kind == BackendKind.OpenRouter) {
                QuietButton(BackendWords.topUp, look, onClick = { openPage(BackendWords.topUpUrl) })
            }
        }

        SectionHeading(BackendWords.modelsHeading, look)
        PageLine(BackendWords.modelsHelp, look.small, look.muted, look.side)
        val hasChoices = state.choices.isNotEmpty()
        ModelRole.entries.forEach { r ->
            val label = BackendWords.roleLabel(r)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
                Field(
                    label = label,
                    value = state.picks.pickFor(r),
                    onValueChange = { state.editPick(r, it) },
                    look = look,
                    kind = FieldKind.Model,
                    modifier = Modifier.weight(1f),
                    placeholder = BackendWords.rolePlaceholder(r),
                    imeAction = if (r == ModelRole.Haiku) ImeAction.Done else ImeAction.Next,
                    // With `Choose` beside it, the field ends a gap before the button, which ends at the side.
                    end = if (hasChoices) Gap else look.side,
                )
                if (hasChoices) {
                    QuietButton(
                        BackendWords.choose,
                        look,
                        onClick = { state.openPicker(r) },
                        description = BackendWords.chooseDescription(label),
                        start = Gap,
                        end = look.side,
                    )
                }
            }
        }

        val problem = state.generalProblem
        if (!problem.isNullOrBlank()) {
            PageLine(problem, look.small, look.danger, look.side, Modifier.padding(top = 8.dp))
        }
        QuietButton(
            if (state.saving) BackendWords.saving else BackendWords.save,
            look,
            onClick = state::save,
            enabled = state.canSave,
        )

        val existing = state.existing
        if (existing != null && !existing.included) {
            Rule(look, Modifier.padding(top = 8.dp))
            if (!state.confirmingDelete) {
                QuietButton(BackendWords.deleteProvider, look, onClick = state::askToDelete, color = look.danger)
            } else {
                val n = remember(existing.id) { state.host.sessionsUsing(existing.id) }
                Column(Modifier.fillMaxWidth().padding(vertical = RowVertical)) {
                    PageLine(BackendWords.removeQuestion(existing.name), look.body, look.ink, look.side)
                    PageLine(BackendWords.sessionsUsing(n), look.small, look.muted, look.side)
                    SideFlowRow(look) {
                        QuietButton(
                            if (state.removing) BackendWords.removing else BackendWords.remove,
                            look,
                            onClick = state::remove,
                            enabled = !state.removing,
                            color = look.danger,
                            start = 0.dp,
                            end = 0.dp,
                        )
                        QuietButton(BackendWords.keepIt, look, onClick = state::keepIt, color = look.muted, start = 0.dp, end = 0.dp)
                    }
                }
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun RefusalLine(refusal: Refusal?, look: ProvidersLook) {
    if (refusal != null && refusal.message.isNotBlank()) {
        PageLine(refusal.message, look.small, look.danger, look.side)
    }
}

@Composable
private fun ModelList(
    state: BackendEditorState,
    role: ModelRole,
    look: ProvidersLook,
    modifier: Modifier,
    contentPadding: PaddingValues,
) {
    val shown = state.shownChoices
    LazyColumn(modifier.fillMaxSize(), contentPadding = contentPadding) {
        item(key = "back") { QuietButton(BackendWords.backToForm, look, onClick = state::closePicker) }
        item(key = "heading") { SectionHeading(state.pickerHeading, look) }
        item(key = "help") { PageLine(BackendWords.notListed, look.small, look.muted, look.side) }
        item(key = "search") {
            Field(
                label = "",
                value = state.search,
                onValueChange = state::editSearch,
                look = look,
                kind = FieldKind.Plain,
                placeholder = BackendWords.filterPlaceholder,
                imeAction = ImeAction.Done,
            )
        }
        if (shown.isEmpty()) {
            if (state.loadingOffers) {
                item(key = "loading") { PageLine(BackendWords.loadingList, look.small, look.faint, look.side) }
            } else if (state.search.isNotBlank()) {
                item(key = "none") { PageLine(BackendWords.nothingMatches(state.search), look.small, look.faint, look.side) }
            }
        }
        itemsIndexed(shown, key = { _, c -> "model-${c.id}" }) { i, c ->
            Column {
                if (i > 0) Rule(look)
                Column(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = MinTouch)
                        .clickable(role = Role.Button) { state.pick(c.id) }
                        .padding(horizontal = look.side, vertical = RowVertical),
                ) {
                    if (c.name != null) {
                        PageWords(c.name, look.body, look.ink)
                        PageWords(c.id, look.code, look.faint)
                    } else {
                        PageWords(c.id, look.code, look.ink)
                    }
                }
            }
        }
    }
}

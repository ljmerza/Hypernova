// Modified by Leonardo Merza, 2026. See NOTICE.
@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.prudnikweb.hypernova.ui.home

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.content.ReceiveContentListener
import androidx.compose.foundation.content.contentReceiver
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.exclude
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.foundation.text.input.TextFieldDecorator
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DelegatingNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.prudnikweb.hypernova.data.Account
import com.prudnikweb.hypernova.data.AccountWords
import com.prudnikweb.hypernova.data.AgentKind
import com.prudnikweb.hypernova.data.AgentLead
import com.prudnikweb.hypernova.data.AgentReady
import com.prudnikweb.hypernova.data.AttachDrafts
import com.prudnikweb.hypernova.ui.session.AttachState
import com.prudnikweb.hypernova.ui.components.Button
import com.prudnikweb.hypernova.ui.components.ButtonKind
import com.prudnikweb.hypernova.data.ClaudeEffort
import com.prudnikweb.hypernova.data.CodexModel
import com.prudnikweb.hypernova.ui.session.CommandHint
import com.prudnikweb.hypernova.ui.session.CommandSuggestions
import com.prudnikweb.hypernova.ui.session.ComposerLook
import android.content.Context
import com.prudnikweb.hypernova.data.DraftFile
import com.prudnikweb.hypernova.ui.session.DraftStrip
import com.prudnikweb.hypernova.ui.session.EnterGuard
import com.prudnikweb.hypernova.data.EnterKey
import com.prudnikweb.hypernova.ui.components.EnterKeyPref
import com.prudnikweb.hypernova.data.FolderPick
import com.prudnikweb.hypernova.ui.components.Glyph
import com.prudnikweb.hypernova.ui.components.GlyphButton
import com.prudnikweb.hypernova.ui.theme.HN
import com.prudnikweb.hypernova.ui.theme.HText
import com.prudnikweb.hypernova.data.Hub
import com.prudnikweb.hypernova.ui.components.Icon
import com.prudnikweb.hypernova.data.later.LaterWords
import com.prudnikweb.hypernova.ui.LocalAppScope
import com.prudnikweb.hypernova.ui.theme.LocalConsole
import androidx.compose.ui.platform.LocalContext
import com.prudnikweb.hypernova.ui.LocalOpener
import com.prudnikweb.hypernova.ui.LocalToast
import com.prudnikweb.hypernova.data.ModelCatalog
import com.prudnikweb.hypernova.data.ModelList
import com.prudnikweb.hypernova.data.ModelOption
import com.prudnikweb.hypernova.ui.theme.Motion
import com.prudnikweb.hypernova.data.NewSessionMemory
import com.prudnikweb.hypernova.data.NewSessionRequest
import com.prudnikweb.hypernova.ui.theme.PopupGround
import com.prudnikweb.hypernova.data.Project
import com.prudnikweb.hypernova.data.ProjectPick
import com.prudnikweb.hypernova.data.Provider
import com.prudnikweb.hypernova.data.ProviderWords
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.ui.components.Seam
import com.prudnikweb.hypernova.ui.share.ShareLaunch
import com.prudnikweb.hypernova.ui.later.StartLaterSheet
import com.prudnikweb.hypernova.ui.components.TargetInset
import com.prudnikweb.hypernova.ui.theme.Type
import com.prudnikweb.hypernova.ui.voice.VoiceBox
import com.prudnikweb.hypernova.ui.voice.VoiceKey
import com.prudnikweb.hypernova.ui.voice.VoiceNote
import com.prudnikweb.hypernova.ui.voice.VoicePanelOver
import com.prudnikweb.hypernova.ui.components.barSides
import com.prudnikweb.hypernova.ui.session.commandQuery
import com.prudnikweb.hypernova.ui.components.consoleCase
import com.prudnikweb.hypernova.ui.platform.enterKey
import com.prudnikweb.hypernova.data.healthyOther
import com.prudnikweb.hypernova.ui.session.macAway
import com.prudnikweb.hypernova.ui.components.modeGlyph
import com.prudnikweb.hypernova.data.pick
import com.prudnikweb.hypernova.ui.session.picked
import com.prudnikweb.hypernova.ui.theme.popupConsoleLook
import com.prudnikweb.hypernova.ui.session.rememberAttach
import com.prudnikweb.hypernova.ui.session.rememberCommands
import com.prudnikweb.hypernova.ui.session.rememberComposerField
import com.prudnikweb.hypernova.ui.session.rememberPasteReceiver
import com.prudnikweb.hypernova.ui.voice.rememberVoiceBox
import com.prudnikweb.hypernova.ui.theme.restyle
import com.prudnikweb.hypernova.ui.components.screenSides
import com.prudnikweb.hypernova.data.storage
import androidx.compose.ui.res.stringResource
import com.prudnikweb.hypernova.data.strings

/** The project choice that names a new folder instead of a path. */
internal const val NEW_PROJECT = "\u0000new"

/** The sheet's attachments, as a composer draft's key. */
internal const val DRAFT = "\u0000new-session"

/** A path with the home folder as `~` (`ProjectPick.tilde`). */
fun tilde(path: String): String = ProjectPick.tilde(path)

/** The dim behind the sheet: a tap anywhere closes it. */
@Composable
fun SheetScrim(onDismiss: () -> Unit) {
    val close = stringResource(R.string.close)
    Box(
        Modifier
            .fillMaxSize()
            .background(HN.bg.copy(alpha = 0.55f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                role = Role.Button,
                onClickLabel = close,
                onClick = onDismiss,
            )
            .semantics { contentDescription = close },
    )
}

// The pickers the sheet opens (one at a time).
private const val PICK_NONE = 0
private const val PICK_PROJECT = 1
private const val PICK_MODEL = 2
private const val PICK_MODE = 3
private const val PICK_EFFORT = 4
private const val PICK_LATER = 5

private const val SLASH = "/"
private const val TILDE = "~"
private const val NEW_LINE = "\n"

/** The sheet's voice, hung on the sheet for whoever reads its semantics closely (not drawn, not spoken). */
private val NsxVoiceKey = SemanticsPropertyKey<VoiceBox>(DRAFT)

/** Whether the sheet is still on screen, read by work that outlives it. */
private class NsxLife {
    @Volatile var open = true
    /** The words sent with a start not answered yet. */
    @Volatile var onTheirWay: String? = null
    /** Whether the box had the keyboard when a picker opened. */
    var hadFocus = false
    /** Whether the box had the focus as the last finger went down on the sheet. */
    var focusedAtPress = false
}

/** The New session sheet: what the agent should do, the choices as chips, and Start. */
@Composable
fun NewSessionSheet(hub: Hub, initialProject: String?, onStarted: (String) -> Unit, launch: Long = 0L, onScheduled: () -> Unit = {}) {
    val context = LocalContext.current
    val storage = context.storage
    val appScope = LocalAppScope.current
    val toast = LocalToast.current
    val opener = LocalOpener.current
    val keyboard = LocalSoftwareKeyboardController.current
    val remembered = remember { NewSessionMemory.load(storage) }
    val opened = remember { System.currentTimeMillis() }
    val life = remember { NsxLife() }
    val currentOnStarted by rememberUpdatedState(onStarted)

    // ── What it keeps ──
    val projects = hub.projects
    val root = hub.projectsRoot
    var project by rememberSaveable { mutableStateOf(ProjectPick.initial(projects, initialProject, remembered.project) ?: NEW_PROJECT) }
    var newName by rememberSaveable { mutableStateOf("") }
    var browsed by rememberSaveable { mutableStateOf<String?>(null) }

    val account = hub.account
    val providers = hub.providers
    val stops = remember(account) { account.stopsNewSessions(opened) }
    var providerId by rememberSaveable {
        mutableStateOf(
            (if (stops) providers.healthyOther(account, null, opened)?.id else null)
                ?: remembered.provider?.takeIf { id -> providers.any { it.id == id } }
                ?: providers.firstOrNull()?.id,
        )
    }
    var model by rememberSaveable { mutableStateOf(remembered.model(providerId)) }
    var claudeModePicked by rememberSaveable(hub) { mutableStateOf<String?>(null) }
    var effort by rememberSaveable { mutableStateOf(remembered.effort) }
    var words by rememberSaveable { mutableStateOf(NewSessionMemory.draft) }
    val claude = hub.claude
    val codex = hub.codex
    var agentPicked by rememberSaveable {
        mutableStateOf(remembered.agent(AgentLead.leading(claude, codex), AgentLead.claudeAvailable(claude), codex?.available == true))
    }
    var codexModel by rememberSaveable { mutableStateOf(remembered.codexModel) }
    var codexEffort by rememberSaveable { mutableStateOf(remembered.codexEffort) }
    var codexModePicked by rememberSaveable(hub) { mutableStateOf<String?>(null) }
    var picker by rememberSaveable { mutableIntStateOf(PICK_NONE) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var filesSeen by remember { mutableIntStateOf(0) }

    // ── What follows from it ──
    val ready = AgentReady.of(claude, codex, account, providers, opened)
    val agent = ready.on(agentPicked).let { if (it == AgentKind.CODEX && codex == null) AgentKind.CLAUDE else it }
    val onCodex = agent == AgentKind.CODEX
    val provider: Provider? = providers.firstOrNull { it.id == providerId }
    val claudeMode = claudeModePicked ?: NewSessionMemory.startsIn(AgentKind.CLAUDE, hub, remembered)
    val codexMode = codexModePicked ?: NewSessionMemory.startsIn(AgentKind.CODEX, hub, remembered)
    val mode = if (onCodex) codexMode else claudeMode
    val away = macAway(hub)

    // A project that went away.
    LaunchedEffect(projects, project, browsed) {
        if (project != NEW_PROJECT && project != browsed && projects.none { it.path == project }) {
            project = ProjectPick.initial(projects, null, null) ?: NEW_PROJECT
        }
    }

    // Launched again; shared text.
    val seenLaunch = remember { arrayOfNulls<Long>(1) }
    LaunchedEffect(launch) {
        val before = seenLaunch[0]
        seenLaunch[0] = launch
        if (before != null && before != launch && initialProject != null) {
            val asked = projects.firstOrNull { it.path == initialProject } ?: projects.firstOrNull { it.name == initialProject }
            if (asked != null) project = asked.path
        }
        ShareLaunch.takeText()?.let { shared -> words = if (words.isBlank()) shared else shared + NEW_LINE + words }
    }

    // Models.
    var lists by remember(hub) { mutableStateOf<List<ModelList>?>(null) }
    var loading by remember(hub) { mutableStateOf(true) }
    LaunchedEffect(hub) {
        lists = hub.models(fresh = true).getOrNull()
        loading = false
    }
    val options: List<ModelOption> = provider?.let { ModelCatalog.forNewSession(it, lists) } ?: ModelCatalog.CLAUDE
    val choice: ModelOption? = options.firstOrNull { it.value == model }
        ?: model?.takeIf { lists == null }?.let { ModelOption(it, it, it) }
        ?: options.firstOrNull()

    // Codex's models.
    val codexInstalled = codex?.available == true
    val codexOn = codex?.enabled == true
    var codexModels by remember { mutableStateOf<List<CodexModel>?>(null) }
    var codexNote by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(hub, codexInstalled, codexOn) {
        when {
            !codexInstalled -> { codexModels = null; codexNote = null }
            !codexOn -> { codexModels = null; codexNote = context.getString(R.string.cx_models_when_on) }
            else -> hub.codexModels(fresh = true).fold(
                onSuccess = { list ->
                    codexModels = list
                    codexNote = null
                    if (codexModel != null && list.none { it.value == codexModel }) codexModel = null
                    val m = list.pick(codexModel)
                    if (codexEffort != null && (m == null || codexEffort !in m.efforts)) codexEffort = null
                },
                onFailure = { e -> codexModels = null; codexNote = e.message ?: e.toString() },
            )
        }
    }

    // ── The box, its files, its voice ──
    val (attach, attachPickers) = rememberAttach(DRAFT, hub)
    // The files aren't observed: [filesSeen] is read so a change made here draws them again.
    val files: List<DraftFile> = filesSeen.let { attach.files }
    val field = rememberComposerField(words) { words = it }
    val voiceBox = rememberVoiceBox(hub, text = { words }, setText = { words = it; error = null })
    val voice = voiceBox.voice
    val focus = remember { FocusRequester() }
    val boxFocusedNow = remember { mutableStateOf(false) }
    var boxFocused by boxFocusedNow

    val nameValid = ProjectPick.validName(newName)
    fun canStartNow(): Boolean =
        !busy && ready.any && (words.isNotBlank() || attach.files.isNotEmpty()) && attach.ready &&
            (if (project == NEW_PROJECT) ProjectPick.validName(newName) else true)
    val canStart = canStartNow()
    val readyNow by rememberUpdatedState(ready)
    val state by rememberUpdatedState(
        NsxStart(agent, provider, choice?.value, claudeMode, codexMode, effort, codexModel, codexEffort, project, newName, root),
    )

    val start: () -> Unit = start@{
        if (!canStartNow() || busy || voice.fingerDown || !readyNow.any) return@start
        busy = true
        error = null
        voice.finishThen {
            val text = words
            if (text.isBlank() && attach.files.isEmpty()) {
                busy = false
                return@finishThen
            }
            val s = state
            val taken = AttachDrafts.take(DRAFT)
            filesSeen++
            life.onTheirWay = text
            val isNew = s.project == NEW_PROJECT
            val name = s.newName.trim()
            val codexRun = s.agent == AgentKind.CODEX
            val req = NewSessionRequest(
                projectPath = if (isNew) null else s.project,
                newProject = if (isNew) name else null,
                prompt = text,
                providerId = if (codexRun) null else s.provider?.id,
                model = if (codexRun) s.codexModel else s.model,
                permissionMode = if (codexRun) s.codexMode else s.claudeMode,
                files = taken.mapNotNull { it.attachment },
                agent = if (codexRun) AgentKind.CODEX else AgentKind.CLAUDE,
                effort = if (codexRun) s.codexEffort else s.effort?.takeIf { ClaudeEffort.offered(s.provider) },
            )
            appScope.launch {
                val result = hub.start(req)
                result.fold(
                    onSuccess = { id ->
                        val where = if (isNew) (s.root ?: TILDE).trimEnd('/') + SLASH + name else s.project
                        if (codexRun) NewSessionMemory.saveCodex(storage, where, s.codexModel, s.codexEffort, s.codexMode)
                        else NewSessionMemory.save(storage, where, s.provider?.id, s.model, s.effort)
                        words = ""
                        newName = ""
                        NewSessionMemory.draft = ""
                        if (life.open) currentOnStarted(id)
                    },
                    onFailure = { e ->
                        val said = e.message ?: e.toString()
                        error = said
                        if (!life.open) toast(said)
                    },
                )
                life.onTheirWay = null
                if (result.isFailure) {
                    AttachDrafts.restore(DRAFT, taken)
                    filesSeen++
                }
                busy = false
            }
        }
    }

    // Closing: the words on their way, else the box's.
    val latestWords by rememberUpdatedState(words)
    DisposableEffect(Unit) {
        onDispose {
            life.open = false
            NewSessionMemory.draft = life.onTheirWay ?: latestWords
        }
    }

    // Prompt first: the box takes the focus and the keyboard as the sheet arrives, and again after a picker.
    LaunchedEffect(Unit) {
        delay(Motion.REVEAL.toLong())
        focus.requestFocus()
        keyboard?.show()
    }
    LaunchedEffect(picker) {
        if (picker == PICK_NONE && life.hadFocus) {
            life.hadFocus = false
            delay(120)
            focus.requestFocus()
            keyboard?.show()
        }
    }
    val openPicker: (Int) -> Unit = { p ->
        // A press can move the focus before its tap lands: the box's focus as the finger went down counts too.
        life.hadFocus = boxFocused || life.focusedAtPress
        picker = p
    }
    val closePicker = { picker = PICK_NONE }

    val canLater = canStart && !away && !busy && !voice.fingerDown
    val later: () -> Unit = { voice.finishThen { picker = PICK_LATER } }

    val why = remember(account) { nsxWhy(context, account, hub.mac.name, opened) }
    val look = popupConsoleLook()
    CompositionLocalProvider(LocalConsole provides look) {
        Box(
            Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.ime.exclude(WindowInsets.navigationBars))
                .windowInsetsPadding(WindowInsets.statusBars)
                .padding(top = 8.dp),
        ) {
            Column(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .background(PopupGround)
                    .border(1.dp, look.line)
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                            life.focusedAtPress = boxFocusedNow.value
                        }
                    }
                    .pointerInput(Unit) { detectTapGestures { } }
                    .semantics { paneTitle = context.getString(R.string.new_session); this[NsxVoiceKey] = voiceBox }
                    .navigationBarsPadding(),
            ) {
                Box(
                    Modifier
                        .padding(top = 8.dp, bottom = 6.dp)
                        .size(width = 32.dp, height = 4.dp)
                        .background(HN.line)
                        .align(Alignment.CenterHorizontally),
                )
                Seam(stringResource(R.string.new_session), Modifier.screenSides())
                Spacer(Modifier.height(6.dp))

                // The prompt part.
                val commandWords = if (onCodex) null else commandQuery(words)
                val commands = rememberCommands(hub, project.takeIf { it != NEW_PROJECT }, commandWords != null)
                val suggestionsInView = remember { BringIntoViewRequester() }
                LaunchedEffect(commandWords != null, commands.list?.size) {
                    if (commandWords != null) {
                        delay(80)
                        suggestionsInView.bringIntoView()
                    }
                }
                Column(
                    Modifier
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState())
                        .screenSides(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    VoiceNote(voiceBox)
                    NsxBoxAndVoice(
                        voiceBox = voiceBox,
                        field = field,
                        attach = attach,
                        focus = focus,
                        onCodex = onCodex,
                        onFocus = { boxFocused = it },
                        canStart = { canStartNow() && !voice.fingerDown },
                        start = start,
                    )
                    if (commandWords != null) {
                        CommandSuggestions(
                            commands, commandWords,
                            onPick = { c -> words = SLASH + c.name + " " },
                            modifier = Modifier.bringIntoViewRequester(suggestionsInView),
                        )
                    }
                    commands.picked(words)?.takeIf { it.argumentHint.isNotBlank() }?.let { CommandHint(it) }
                    if (files.isNotEmpty()) DraftStrip(files, { attach.remove(it); filesSeen++ }, side = 0.dp)
                }

                // The choices.
                Column(
                    Modifier.screenSides().padding(top = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (ready.choice) {
                        AgentChoice(
                            if (onCodex) AgentKind.CODEX else AgentKind.CLAUDE,
                            onChange = { agentPicked = it; error = null },
                            enabled = ready::ready,
                        )
                    }
                    for (r in ready.reasons(subscriptionSays = stops && !onCodex)) {
                        HText(ready.words(context.strings, r, hub.mac.name), style = Type.small, color = HN.inkMuted)
                    }
                    if (!ready.any) HText(stringResource(R.string.ns_no_agent_ready, hub.mac.name), style = Type.small, color = HN.amber)

                    NsxChips(
                        projects = projects, project = project, browsed = browsed, newName = newName, root = root,
                        onCodex = onCodex, provider = provider, options = options, choice = choice,
                        codexModels = codexModels, codexModel = codexModel, codexEffort = codexEffort,
                        effort = effort, mode = mode, open = openPicker,
                    )

                    if (project == NEW_PROJECT && newName.isNotBlank()) {
                        HText(
                            stringResource(R.string.new_project_creates, (root?.let(::tilde) ?: TILDE).trimEnd('/') + SLASH + newName.trim()),
                            style = Type.monoSmall.copy(fontFamily = look.mono), color = HN.inkDim,
                        )
                    }
                    if (stops && !onCodex) {
                        val other = providers.healthyOther(account, null, opened)
                        val onSubscription = provider == null || provider.builtIn
                        val line = when {
                            other == null -> stringResource(R.string.new_session_add_provider, why)
                            provider == null -> stringResource(R.string.new_session_runs_on, why, other.name)
                            !provider.builtIn -> stringResource(R.string.new_session_runs_on, why, provider.name)
                            else -> stringResource(R.string.new_session_why, why)
                        }
                        HText(line, style = Type.small, color = if (onSubscription) HN.amber else HN.inkMuted)
                        if (other == null) {
                            Button(stringResource(R.string.account_add_provider), { opener.providers() }, glyph = Glyph.Plus)
                        }
                    }
                    if (away) HText(stringResource(R.string.start_mac_away), style = Type.small, color = HN.inkMuted)
                    error?.let { HText(it, style = Type.small, color = HN.danger) }
                }

                // The foot.
                Row(
                    Modifier.fillMaxWidth().barSides(startInset = TargetInset).padding(top = 8.dp, bottom = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    GlyphButton(Glyph.Image, stringResource(R.string.attach_photos), attachPickers.photos, color = HN.inkMuted)
                    GlyphButton(Glyph.Camera, stringResource(R.string.attach_camera), attachPickers.camera, color = HN.inkMuted)
                    GlyphButton(Glyph.File, stringResource(R.string.attach_files), attachPickers.files, color = HN.inkMuted)
                    Spacer(Modifier.weight(1f))
                    if (voice.speechAvailable || voice.micOpen) {
                        VoiceKey(voiceBox, send = false, canSend = false, square = true)
                        Spacer(Modifier.width(8.dp))
                    }
                    val laterLabel = LaterWords.startLater()
                    Button(
                        text = stringResource(if (busy) R.string.starting else R.string.start),
                        onClick = start,
                        modifier = if (canLater) Modifier.semantics { onLongClick(laterLabel) { later(); true } } else Modifier,
                        kind = ButtonKind.Main,
                        enabled = (canStart && !away && !voice.fingerDown) || busy,
                        glyph = Glyph.Send,
                        onLongClick = if (canLater) later else null,
                        longClickLabel = laterLabel,
                    )
                }
            }

            // The pickers.
            when (picker) {
                PICK_PROJECT -> ProjectPicker(
                    projects = projects, root = root, selected = project, newName = newName, now = opened,
                    onPick = { project = it; browsed = it; closePicker() },
                    onNew = { newName = it; project = NEW_PROJECT; closePicker() },
                    onDismiss = closePicker,
                    folders = { p, h -> hub.folders(p, h) },
                )
                PICK_MODEL -> if (onCodex) {
                    CodexModelSheet(
                        codexModels, codexNote, codexModel, codexEffort, withEffort = true,
                        onDone = { m, e -> codexModel = m; codexEffort = e; closePicker() },
                        onDismiss = closePicker,
                    )
                } else {
                    ModelPicker(
                        providers = providers, lists = lists, loading = loading, providerId = provider?.id, model = choice?.value,
                        weeks = hub.usage.models, now = opened,
                        providerTrail = { p ->
                            if (p.builtIn) (if (stops) why to true else null) else ProviderWords.trail(context.strings, p, opened)
                        },
                        onPick = { pid, v -> providerId = pid; model = v; closePicker() },
                        onDismiss = closePicker,
                        forNewSession = true,
                    )
                }
                PICK_MODE -> if (onCodex) {
                    ModeSheet(codexMode, { codexModePicked = it; closePicker() }, closePicker, modes = AgentKind.CODEX_MODES)
                } else {
                    ModeSheet(claudeMode, { claudeModePicked = it; closePicker() }, closePicker)
                }
                PICK_EFFORT -> EffortSheet(effort, { effort = it; closePicker() }, closePicker)
                PICK_LATER -> StartLaterSheet(
                    hub,
                    post = { whenJson ->
                        val s = state
                        val codexRun = s.agent == AgentKind.CODEX
                        val folder = if (s.project == NEW_PROJECT) {
                            hub.createProject(s.newName.trim()).getOrElse { return@StartLaterSheet Result.failure(it) }
                        } else s.project
                        hub.addDeferredNewSession(
                            folder,
                            if (codexRun) AgentKind.CODEX else AgentKind.CLAUDE,
                            if (codexRun) s.codexMode else s.claudeMode,
                            words,
                            whenJson,
                            attach.files.mapNotNull { it.attachment?.path },
                            confirmRun = !codexRun && modeGlyph(s.claudeMode) == Glyph.ShieldOff,
                        )
                    },
                    onSent = {
                        picker = PICK_NONE
                        AttachDrafts.take(DRAFT)
                        filesSeen++
                        words = ""
                        newName = ""
                        NewSessionMemory.draft = ""
                        onScheduled()
                    },
                    onDismiss = closePicker,
                )
                else -> {}
            }
        }
    }
}

/** Everything a start reads, as it is at the moment of the key. */
private data class NsxStart(
    val agent: String,
    val provider: Provider?,
    val model: String?,
    val claudeMode: String,
    val codexMode: String,
    val effort: String?,
    val codexModel: String?,
    val codexEffort: String?,
    val project: String,
    val newName: String,
    val root: String?,
)

/** Why the subscription can't start a session now, in words. */
private fun nsxWhy(context: Context, account: Account, server: String, now: Long): String = when (account.state) {
    Account.LOGGED_OUT -> context.getString(R.string.why_signed_out, server)
    Account.NO_SUBSCRIPTION -> context.getString(R.string.why_no_plan)
    Account.ON_HOLD -> context.getString(R.string.why_on_hold)
    Account.NO_CREDIT -> context.getString(R.string.why_credits)
    else -> {
        val limit = account.resting(now) ?: account.limit
        val at = limit?.resetsAt
        when {
            at == null -> AccountWords.label(context.strings, limit)
            limit.window == WEEK -> context.getString(R.string.why_week, AccountWords.clock(context.strings, at, now))
            else -> context.getString(R.string.why_limit, AccountWords.clock(context.strings, at, now))
        }
    }
}

/** The server's name for a seven-day limit window. */
private const val WEEK = "weekly_window"

/** The prompt box with, while the microphone is open, the voice panel over it. */
@Composable
private fun NsxBoxAndVoice(
    voiceBox: VoiceBox,
    field: TextFieldState,
    attach: AttachState,
    focus: FocusRequester,
    onCodex: Boolean,
    onFocus: (Boolean) -> Unit,
    canStart: () -> Boolean,
    start: () -> Unit,
) {
    val voice = voiceBox.voice
    val handsFree = voice.openMic
    val boxAlpha by animateFloatAsState(if (voice.micOpen) 0f else 1f, tween(Motion.DIALOG))
    Box(Modifier.fillMaxWidth()) {
        NsxPromptBox(field, attach, voiceBox, focus, onCodex, onFocus, canStart, start, Modifier.alpha(boxAlpha))
        if (voice.micOpen) {
            VoicePanelOver(
                voiceBox,
                (if (handsFree) Modifier.fillMaxWidth() else Modifier.matchParentSize()).alpha(1f - boxAlpha),
                maxLines = 4,
                tight = !handsFree,
                solid = handsFree,
            )
        }
    }
}

/** The box for what the agent should do: a text field on the composer's state. */
@Composable
private fun NsxPromptBox(
    field: TextFieldState,
    attach: AttachState,
    voiceBox: VoiceBox,
    focus: FocusRequester,
    onCodex: Boolean,
    onFocus: (Boolean) -> Unit,
    canStart: () -> Boolean,
    start: () -> Unit,
    modifier: Modifier,
) {
    val look = LocalConsole.current ?: popupConsoleLook()
    val context = LocalContext.current
    val enter by EnterKeyPref.state(context)
    val send = enter == EnterKey.Send
    val shift = remember { BooleanArray(1) }
    val latestCan by rememberUpdatedState(canStart)
    val latestStart by rememberUpdatedState(start)
    val sendNow = { if (latestCan()) latestStart() }
    val guard = remember(send) { if (send) EnterGuard(shift) { sendNow() } else null }
    val placeholder = stringResource(if (onCodex) R.string.cx_prompt_new_hint else R.string.prompt_new_hint)
    val said = stringResource(R.string.prompt)
    val style = look.restyle(Type.body).copy(color = HN.ink)
    BasicTextField(
        state = field,
        modifier = modifier
            .fillMaxWidth()
            .focusRequester(focus)
            .focusRequester(voiceBox.focus)
            .onFocusChanged { onFocus(it.isFocused) }
            .enterKey(enter, canSend = { latestCan() }, onSend = { latestStart() }, shiftEnter = { shift[0] = it })
            .then(nsxReceiving(rememberPasteReceiver(attach, field)))
            .semantics { contentDescription = said },
        inputTransformation = guard,
        textStyle = style,
        keyboardOptions = KeyboardOptions(imeAction = if (send) ImeAction.Send else ImeAction.Default),
        onKeyboardAction = KeyboardActionHandler { byDefault -> if (send) sendNow() else byDefault() },
        lineLimits = TextFieldLineLimits.MultiLine(minHeightInLines = 3, maxHeightInLines = 8),
        cursorBrush = SolidColor(HN.accent),
        outputTransformation = ComposerLook(null, commands = true),
        decorator = TextFieldDecorator { inner ->
            Box(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .background(look.panel)
                    .border(1.dp, look.line)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            ) {
                if (field.text.isEmpty()) HText(placeholder, style = style, color = HN.inkGhost)
                inner()
            }
        },
    )
}

/** The chips: the project, the model, Claude Code's effort, the mode. */
@Composable
private fun NsxChips(
    projects: List<Project>,
    project: String,
    browsed: String?,
    newName: String,
    root: String?,
    onCodex: Boolean,
    provider: Provider?,
    options: List<ModelOption>,
    choice: ModelOption?,
    codexModels: List<CodexModel>?,
    codexModel: String?,
    codexEffort: String?,
    effort: String?,
    mode: String,
    open: (Int) -> Unit,
) {
    // The project.
    val proj = projects.firstOrNull { it.path == project }
    val isNew = project == NEW_PROJECT
    val named = isNew && newName.isNotBlank()
    val isBrowsed = !isNew && proj == null && project == browsed
    val projectName = when {
        proj != null -> proj.name
        named -> newName.trim()
        isNew -> stringResource(R.string.new_project)
        isBrowsed -> FolderPick.name(project)
        else -> stringResource(R.string.ns_no_project)
    }
    val projectSaid = when {
        proj != null -> stringResource(R.string.ns_project_said, proj.name, ProjectPick.parent(proj.path))
        isBrowsed -> stringResource(R.string.ns_project_said, projectName, ProjectPick.parent(project).ifEmpty { SLASH })
        named -> stringResource(R.string.ns_new_project_said, projectName, root?.let(::tilde) ?: TILDE)
        else -> stringResource(R.string.ns_new_project_unnamed_said)
    }
    val projectChip: @Composable () -> Unit = {
        PickChip(projectSaid, { open(PICK_PROJECT) }) {
            if (isNew) Icon(Glyph.Plus, size = 14.dp, color = HN.accent) else Icon(Glyph.Folder, size = 14.dp, color = HN.inkMuted)
            ChipText(projectName, modifier = Modifier.weight(1f, fill = false))
        }
    }

    // The model.
    val other = !onCodex && provider != null && !provider.builtIn
    val defaultWords = stringResource(R.string.model_label_default)
    val codexEffortShown = if (onCodex) codexEffort ?: codexModels?.pick(codexModel)?.defaultEffort else null
    val effortWords = codexEffortShown?.let { effortTitle(it) }
    val modelName = if (onCodex) codexModelName(codexModels, codexModel, defaultWords)
    else choice?.let { ModelCatalog.shown(it, options) } ?: defaultWords
    val modelSaid = when {
        effortWords != null -> stringResource(R.string.cx_model_effort_said, modelName, effortWords)
        other -> stringResource(R.string.ns_model_on_said, modelName, provider.name)
        else -> stringResource(R.string.ns_model_said, modelName)
    }
    val effortLabel = effortWords?.let { consoleCase(it) }
    val modelChip: @Composable (Boolean) -> Unit = { extras ->
        PickChip(modelSaid, { open(PICK_MODEL) }) {
            if (extras && other) ChipText(provider.name, HN.inkDim, Modifier.weight(1f, fill = false))
            ChipText(modelName, modifier = Modifier.weight(1f, fill = false))
            if (extras && effortLabel != null) ChipText(effortLabel, HN.inkDim, Modifier.weight(1f, fill = false))
        }
    }
    val modelVariants: List<@Composable () -> Unit> =
        if (other || effortWords != null) listOf({ modelChip(true) }, { modelChip(false) }) else listOf { modelChip(false) }

    // Claude Code's effort.
    val effortVariants: List<@Composable () -> Unit> = if (!onCodex && ClaudeEffort.offered(provider)) {
        val title = claudeEffortTitle(effort)
        val effortSaid = stringResource(R.string.ns_effort_said, title)
        val word = stringResource(R.string.effort)
        val label = consoleCase(word)
        val chip: @Composable (Boolean) -> Unit = { withLabel ->
            PickChip(effortSaid, { open(PICK_EFFORT) }) {
                if (withLabel) ChipText(label, HN.inkDim, Modifier.weight(1f, fill = false))
                ChipText(if (!withLabel && effort == null) word else title, modifier = Modifier.weight(1f, fill = false))
            }
        }
        listOf({ chip(true) }, { chip(false) })
    } else emptyList()

    // The mode.
    val tone: Color? = modeTone(mode)
    val modeSaid = stringResource(R.string.ns_mode_said, modeLabel(mode))
    val modeWords = modeTitle(mode)
    val modeChip: @Composable (Boolean) -> Unit = { withWords ->
        PickChip(modeSaid, { open(PICK_MODE) }, tint = tone) {
            Icon(modeGlyph(mode), size = 14.dp, color = tone ?: HN.inkMuted)
            if (withWords) ChipText(modeWords, tone ?: HN.ink, Modifier.weight(1f, fill = false))
        }
    }

    ChipRow(
        project = projectChip,
        model = modelVariants,
        mode = listOf({ modeChip(true) }, { modeChip(false) }),
        modifier = Modifier.fillMaxWidth(),
        effort = effortVariants,
    )
}

/**
 * `Modifier.contentReceiver(listener)` (pasted pictures and a keyboard's images join the files), built so that a
 * platform with no way to receive content (Compose for desktop, where the tests run, has none yet: its node is a
 * `TODO()`) gets a box without it instead of failing. On the phone it is exactly `contentReceiver`.
 */
private fun nsxReceiving(listener: ReceiveContentListener): Modifier {
    val real = Modifier.contentReceiver(listener)
    return if (real is ModifierNodeElement<*>) NsxReceiving(real) else real
}

private data class NsxReceiving(val real: ModifierNodeElement<*>) : ModifierNodeElement<NsxReceivingNode>() {
    override fun create(): NsxReceivingNode = NsxReceivingNode(real)
    override fun update(node: NsxReceivingNode) = node.use(real)
}

private class NsxReceivingNode(real: ModifierNodeElement<*>) : DelegatingNode() {
    private var inner: DelegatableNode? = null

    init { use(real) }

    fun use(real: ModifierNodeElement<*>) {
        inner?.let { undelegate(it) }
        inner = try {
            delegate(real.create())
        } catch (_: NotImplementedError) {
            null
        }
    }
}

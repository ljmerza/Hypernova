@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.prudnikweb.hypernova.ui.home

import com.prudnikweb.hypernova.data.ReadState
import com.prudnikweb.hypernova.data.Servers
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
import com.prudnikweb.hypernova.data.Identity
import com.prudnikweb.hypernova.data.IdentityText
import com.prudnikweb.hypernova.data.EngineKind
import com.prudnikweb.hypernova.data.EngineLead
import com.prudnikweb.hypernova.data.AgentReady
import com.prudnikweb.hypernova.data.EncloseDrafts
import com.prudnikweb.hypernova.ui.session.EncloseState
import com.prudnikweb.hypernova.ui.components.Button
import com.prudnikweb.hypernova.ui.components.ButtonKind
import com.prudnikweb.hypernova.data.ClaudeEffort
import com.prudnikweb.hypernova.data.CodexLlm
import com.prudnikweb.hypernova.ui.session.ShortcutHint
import com.prudnikweb.hypernova.ui.session.ShortcutSuggestions
import com.prudnikweb.hypernova.ui.session.ComposerLook
import android.content.Context
import com.prudnikweb.hypernova.data.DraftDocument
import com.prudnikweb.hypernova.ui.session.StagedStrip
import com.prudnikweb.hypernova.ui.session.EnterGuard
import com.prudnikweb.hypernova.data.EnterKey
import com.prudnikweb.hypernova.ui.components.EnterKeyPref
import com.prudnikweb.hypernova.data.FolderPick
import com.prudnikweb.hypernova.ui.components.Mark
import com.prudnikweb.hypernova.ui.components.MarkButton
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.ui.theme.Prose
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.ui.components.Emblem
import com.prudnikweb.hypernova.data.later.LaterWords
import com.prudnikweb.hypernova.ui.LocalLifeScope
import com.prudnikweb.hypernova.ui.theme.LocalConsole
import androidx.compose.ui.platform.LocalContext
import com.prudnikweb.hypernova.ui.LocalLauncher
import com.prudnikweb.hypernova.ui.LocalFlash
import com.prudnikweb.hypernova.data.LlmCatalog
import com.prudnikweb.hypernova.data.LlmList
import com.prudnikweb.hypernova.data.LlmChoice
import com.prudnikweb.hypernova.ui.theme.Easing
import com.prudnikweb.hypernova.data.ChatDefaults
import com.prudnikweb.hypernova.data.ChatOrder
import com.prudnikweb.hypernova.ui.theme.PopupGround
import com.prudnikweb.hypernova.data.Workspace
import com.prudnikweb.hypernova.data.WorkspacePick
import com.prudnikweb.hypernova.data.BackendInfo
import com.prudnikweb.hypernova.data.BackendText
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.ui.components.Ribbon
import com.prudnikweb.hypernova.ui.share.ShareStart
import com.prudnikweb.hypernova.ui.later.StartLaterSheet
import com.prudnikweb.hypernova.ui.components.TargetInset
import com.prudnikweb.hypernova.ui.theme.Lettering
import com.prudnikweb.hypernova.ui.voice.VoiceBox
import com.prudnikweb.hypernova.ui.voice.VoiceKey
import com.prudnikweb.hypernova.ui.voice.VoiceNote
import com.prudnikweb.hypernova.ui.voice.VoicePanelOver
import com.prudnikweb.hypernova.ui.components.barSides
import com.prudnikweb.hypernova.ui.session.shortcutQuery
import com.prudnikweb.hypernova.ui.components.consoleCase
import com.prudnikweb.hypernova.ui.platform.enterKey
import com.prudnikweb.hypernova.data.sparePick
import com.prudnikweb.hypernova.ui.session.computerAway
import com.prudnikweb.hypernova.ui.components.modeMark
import com.prudnikweb.hypernova.data.byValue
import com.prudnikweb.hypernova.ui.session.picked
import com.prudnikweb.hypernova.ui.theme.popupConsoleLook
import com.prudnikweb.hypernova.ui.session.rememberEnclose
import com.prudnikweb.hypernova.ui.session.rememberShortcuts
import com.prudnikweb.hypernova.ui.session.rememberComposerField
import com.prudnikweb.hypernova.ui.session.rememberPasteReceiver
import com.prudnikweb.hypernova.ui.voice.rememberVoiceBox
import com.prudnikweb.hypernova.ui.theme.restyle
import com.prudnikweb.hypernova.ui.components.screenSides
import com.prudnikweb.hypernova.data.storage
import androidx.compose.ui.res.stringResource
import com.prudnikweb.hypernova.data.strings
import com.prudnikweb.hypernova.data.FolderTrustAsked
import com.prudnikweb.hypernova.data.IsolatedAsk
import com.prudnikweb.hypernova.ui.home.IsolatedConfirm
import com.prudnikweb.hypernova.ui.home.IsolatedStartPart
import com.prudnikweb.hypernova.ui.home.rememberIsolatedReadiness

/** What the project choice holds, in place of a path, when a new folder is to be named rather than an existing one picked. */
internal const val NEW_WORKSPACE = "\u0000new"

/** The sheet's attachments, as a composer draft's key. */
internal const val UNSENT_TEXT = "\u0000new-session"

/** A path with the home folder as `~` (`WorkspacePick.homeShort`). */
fun shortHome(path: String): String = WorkspacePick.homeShort(path)

/** The dim behind the sheet: a tap anywhere closes it. */
@Composable
fun DrawerShade(onDismiss: () -> Unit) {
    val close = stringResource(R.string.dismiss)
    Box(
        Modifier
            .fillMaxSize()
            .background(Hue.ground.copy(alpha = 0.55f))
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
private const val PICK_EXTRA_FOLDER = 6

private const val SLASH = "/"
private const val TILDE = "~"
private const val NEW_LINE = "\n"

/** The sheet's voice, hung on the sheet for whoever reads its semantics closely (not drawn, not spoken). */
private val NsxVoiceKey = SemanticsPropertyKey<VoiceBox>(UNSENT_TEXT)

/** Whether the sheet is still on screen, read by work that outlives it. */
private class NsxLife {
    @Volatile var open = true
    /** The words sent with a start not answered yet. */
    @Volatile var onTheirWay: String? = null
    /** The folder that start was for (null: a new project). */
    @Volatile var onTheirWayIn: String? = null
    /** Whether the box had the keyboard when a picker opened. */
    var hadFocus = false
    /** Whether the box had the focus as the last finger went down on the sheet. */
    var focusedAtPress = false
}

/** The New session sheet: what the agent should do, the choices as chips, and Start. */
@Composable
fun NewChatSheet(hub: Station, initialProject: String?, onStarted: (String) -> Unit, launch: Long = 0L, onScheduled: () -> Unit = {}) {
    val context = LocalContext.current
    val storage = context.storage
    val appScope = LocalLifeScope.current
    val toast = LocalFlash.current
    val opener = LocalLauncher.current
    val keyboard = LocalSoftwareKeyboardController.current
    val remembered = remember { ChatDefaults.recall(storage) }
    val opened = remember { System.currentTimeMillis() }
    val life = remember { NsxLife() }
    val currentOnStarted by rememberUpdatedState(onStarted)

    // ── What it keeps ──
    // The folders picked here count as projects, under this hub's server; the server's own list still shows at once.
    val server = ReadState.server(hub) ?: Servers.LEGACY_ID
    var picks by remember(hub) { mutableStateOf(ChatDefaults.picks(storage, server)) }
    val serverProjects = hub.workspaces
    val projects = remember(serverProjects, picks) { WorkspacePick.withPicks(serverProjects, picks) }
    val root = hub.workspacesRoot
    var project by rememberSaveable {
        // Asked for first; then the folder a draft was left in; then the one last started in.
        val draftIn = ChatDefaults.typedIn?.takeIf { d -> projects.any { it.location == d } }
        mutableStateOf(WorkspacePick.firstPick(projects, initialProject, draftIn ?: remembered.workspace) ?: NEW_WORKSPACE)
    }
    var newName by rememberSaveable { mutableStateOf("") }
    var browsed by rememberSaveable { mutableStateOf<String?>(null) }

    val account = hub.identity
    val providers = hub.backends
    val stops = remember(account) { account.stopsNewChats(opened) }
    var providerId by rememberSaveable {
        mutableStateOf(
            (if (stops) providers.sparePick(account, null, opened)?.ref else null)
                ?: remembered.backend?.takeIf { id -> providers.any { it.ref == id } }
                ?: providers.firstOrNull()?.ref,
        )
    }
    var model by rememberSaveable { mutableStateOf(remembered.llm(providerId)) }
    var claudeModePicked by rememberSaveable(hub) { mutableStateOf<String?>(null) }
    var effort by rememberSaveable { mutableStateOf(remembered.effort) }
    var words by rememberSaveable { mutableStateOf(ChatDefaults.typed) }
    val claude = hub.claude
    val codex = hub.codex
    var agentPicked by rememberSaveable {
        mutableStateOf(remembered.engine(EngineLead.first(claude, codex), EngineLead.hasClaude(claude), codex?.present == true))
    }
    var codexModel by rememberSaveable { mutableStateOf(remembered.codexLlm) }
    var codexEffort by rememberSaveable { mutableStateOf(remembered.codexDepth) }
    var codexModePicked by rememberSaveable(hub) { mutableStateOf<String?>(null) }
    var picker by rememberSaveable { mutableIntStateOf(PICK_NONE) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var filesSeen by remember { mutableIntStateOf(0) }
    // The isolated ask (null while off), kept while the sheet is open, and whether the server can start one.
    var isolatedAsk by remember { mutableStateOf<IsolatedAsk?>(null) }
    val isolatedReadiness = rememberIsolatedReadiness(hub)
    var confirmingIsolated by remember { mutableStateOf(false) }

    // ── What follows from it ──
    val ready = AgentReady.of(claude, codex, account, providers, opened)
    val agent = ready.on(agentPicked).let { if (it == EngineKind.CODEX && codex == null) EngineKind.CLAUDE else it }
    val onCodex = agent == EngineKind.CODEX
    val provider: BackendInfo? = providers.firstOrNull { it.ref == providerId }
    val claudeMode = claudeModePicked ?: ChatDefaults.startsIn(EngineKind.CLAUDE, hub, remembered)
    val codexMode = codexModePicked ?: ChatDefaults.startsIn(EngineKind.CODEX, hub, remembered)
    val mode = if (onCodex) codexMode else claudeMode
    val away = computerAway(hub)
    // On Codex the ask counts as off (it's kept for Claude Code).
    val ask = if (onCodex) null else isolatedAsk

    // A project that went away.
    LaunchedEffect(projects, project, browsed) {
        if (project != NEW_WORKSPACE && project != browsed && projects.none { it.location == project }) {
            project = WorkspacePick.firstPick(projects, null, null) ?: NEW_WORKSPACE
        }
    }

    // Launched again; shared text.
    val seenLaunch = remember { arrayOfNulls<Long>(1) }
    LaunchedEffect(launch) {
        val before = seenLaunch[0]
        seenLaunch[0] = launch
        if (before != null && before != launch && initialProject != null) {
            val asked = projects.firstOrNull { it.location == initialProject } ?: projects.firstOrNull { it.name == initialProject }
            if (asked != null) project = asked.location
        }
        ShareStart.pullText()?.let { shared -> words = if (words.isBlank()) shared else shared + NEW_LINE + words }
    }

    // Models.
    var lists by remember(hub) { mutableStateOf<List<LlmList>?>(null) }
    var loading by remember(hub) { mutableStateOf(true) }
    LaunchedEffect(hub) {
        lists = hub.llms(fresh = true).getOrNull()
        loading = false
    }
    val options: List<LlmChoice> = provider?.let { LlmCatalog.forNewSession(it, lists) } ?: LlmCatalog.STOCK
    val choice: LlmChoice? = options.firstOrNull { it.setTo == model }
        ?: model?.takeIf { lists == null }?.let { LlmChoice(it, it, it) }
        ?: options.firstOrNull()

    // Codex's models.
    val codexInstalled = codex?.present == true
    val codexOn = codex?.isOn == true
    var codexModels by remember { mutableStateOf<List<CodexLlm>?>(null) }
    var codexNote by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(hub, codexInstalled, codexOn) {
        when {
            !codexInstalled -> { codexModels = null; codexNote = null }
            !codexOn -> { codexModels = null; codexNote = context.getString(R.string.engine_llms_when_on) }
            else -> hub.codexLlms(fresh = true).fold(
                onSuccess = { list ->
                    codexModels = list
                    codexNote = null
                    if (codexModel != null && list.none { it.setTo == codexModel }) codexModel = null
                    val m = list.byValue(codexModel)
                    if (codexEffort != null && (m == null || codexEffort !in m.thinkingLevels)) codexEffort = null
                },
                onFailure = { e -> codexModels = null; codexNote = e.message ?: e.toString() },
            )
        }
    }

    // ── The box, its files, its voice ──
    val (attach, attachPickers) = rememberEnclose(UNSENT_TEXT, hub)
    // The files aren't observed: [filesSeen] is read so a change made here draws them again.
    val files: List<DraftDocument> = filesSeen.let { attach.documents }
    val field = rememberComposerField(words) { words = it }
    val voiceBox = rememberVoiceBox(hub, text = { words }, setText = { words = it; error = null })
    val voice = voiceBox.voice
    val focus = remember { FocusRequester() }
    val boxFocusedNow = remember { mutableStateOf(false) }
    var boxFocused by boxFocusedNow

    val nameValid = WorkspacePick.nameAllowed(newName)
    // An open microphone counts as words: what it hears reaches the box only when it stops.
    // With the isolated ask on, a draft it can't take (files, a new project) can't start: it waits, kept as it is.
    fun canStartNow(): Boolean =
        !busy && ready.any && (words.isNotBlank() || attach.documents.isNotEmpty() || voice.micOpen) && attach.allSet &&
            (if (project == NEW_WORKSPACE) WorkspacePick.nameAllowed(newName) else true) &&
            (ask?.takes(hasFiles = attach.documents.isNotEmpty(), isNewProject = project == NEW_WORKSPACE) ?: true)
    val canStart = canStartNow()
    val readyNow by rememberUpdatedState(ready)
    val state by rememberUpdatedState(
        NsxStart(agent, provider, choice?.setTo, claudeMode, codexMode, effort, codexModel, codexEffort, project, newName, root, ask),
    )

    // Claude Code's trust question, as a refused start asked it, with the request that start sent.
    var trust by remember { mutableStateOf<NsxTrust?>(null) }

    // Sends a start in the app's scope; what a success and a failure do, for Start and for Yes alike.
    fun send(req: ChatOrder, s: NsxStart, taken: List<DraftDocument>) {
        life.onTheirWay = req.firstWords
        life.onTheirWayIn = req.workspacePath
        appScope.launch {
            val result = hub.begin(req)
            result.fold(
                onSuccess = { id ->
                    val where = nsxWhere(s.project, s.newName, s.root)
                    if (s.agent == EngineKind.CODEX) ChatDefaults.storeCodex(storage, where, s.codexModel, s.codexEffort, s.codexMode)
                    else ChatDefaults.store(storage, where, s.provider?.ref, s.model, s.effort)
                    words = ""
                    newName = ""
                    ChatDefaults.typed = ""
                    ChatDefaults.typedIn = null
                    if (life.open) currentOnStarted(id)
                },
                onFailure = { e ->
                    if (e is FolderTrustAsked && life.open) {
                        // Asked as a card, not said as an error line.
                        trust = NsxTrust(e, req, s)
                    } else {
                        val said = e.message ?: e.toString()
                        error = said
                        if (!life.open) toast(said)
                    }
                },
            )
            life.onTheirWay = null
            life.onTheirWayIn = null
            if (result.isFailure) {
                EncloseDrafts.putBack(UNSENT_TEXT, taken)
                filesSeen++
            }
            busy = false
        }
    }

    val begin: () -> Unit = start@{
        if (!canStartNow() || busy || !readyNow.any) return@start
        busy = true
        error = null
        // The microphone stops (held or hands-free) and what it heard lands in the box first.
        voice.finishThen {
            val text = words
            if (text.isBlank() && attach.documents.isEmpty()) {
                busy = false
                return@finishThen
            }
            val s = state
            val taken = EncloseDrafts.claim(UNSENT_TEXT)
            filesSeen++
            val isNew = s.project == NEW_WORKSPACE
            val name = s.newName.trim()
            val codexRun = s.agent == EngineKind.CODEX
            val req = ChatOrder(
                workspacePath = if (isNew) null else s.project,
                createWorkspace = if (isNew) name else null,
                firstWords = text,
                backendRef = if (codexRun) null else s.provider?.ref,
                llm = if (codexRun) s.codexModel else s.model,
                askMode = if (codexRun) s.codexMode else s.claudeMode,
                documents = taken.mapNotNull { it.upload },
                engine = if (codexRun) EngineKind.CODEX else EngineKind.CLAUDE,
                depth = if (codexRun) s.codexEffort else s.effort?.takeIf { ClaudeEffort.offered(s.provider) },
                isolated = if (codexRun) null else s.isolated,
            )
            send(req, s, taken)
        }
    }

    // Start (and the Enter key): with the isolated ask on, the confirm first; its Yes goes on as Start does.
    val start: () -> Unit = start@{
        if (!canStartNow() || busy || !readyNow.any) return@start
        if (state.isolated != null) {
            confirmingIsolated = true
            return@start
        }
        begin()
    }

    // Yes to Claude Code's trust question: the refused request again, trusting its folder, with the box's files claimed anew.
    val trustYes: () -> Unit = yes@{
        val asked = trust ?: return@yes
        trust = null
        if (busy) return@yes
        busy = true
        error = null
        val taken = EncloseDrafts.claim(UNSENT_TEXT)
        filesSeen++
        send(asked.question.yes(asked.req).copy(documents = taken.mapNotNull { it.upload }), asked.s, taken)
    }

    // Closing: the words on their way, else the box's; and, while that's a draft, the folder it was meant for.
    val latestWords by rememberUpdatedState(words)
    val latestProject by rememberUpdatedState(project)
    DisposableEffect(Unit) {
        onDispose {
            life.open = false
            val sending = life.onTheirWay
            val left = sending ?: latestWords
            ChatDefaults.typed = left
            // A start still on its way is a draft until it's answered (its files come back if it fails).
            val draft = left.isNotBlank() || attach.documents.isNotEmpty() || sending != null
            val folder = if (sending != null) life.onTheirWayIn else latestProject.takeIf { it != NEW_WORKSPACE }
            ChatDefaults.typedIn = if (draft) folder else null
        }
    }

    // Prompt first, on a tap: nothing focuses the box or shows the keyboard by itself as the sheet arrives
    // (a tap on the box does, as for any text field). After a picker, the box takes them back only if it had them.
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

    val canLater = canStart && !away && !busy && ask == null
    val later: () -> Unit = {
        voice.finishThen { if (words.isNotBlank() || attach.documents.isNotEmpty()) picker = PICK_LATER }
    }

    val why = remember(account) { nsxWhy(context, account, hub.computer.name, opened) }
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
                    .semantics { paneTitle = context.getString(R.string.fresh_chat); this[NsxVoiceKey] = voiceBox }
                    .navigationBarsPadding(),
            ) {
                Box(
                    Modifier
                        .padding(top = 8.dp, bottom = 6.dp)
                        .size(width = 32.dp, height = 4.dp)
                        .background(Hue.rule)
                        .align(Alignment.CenterHorizontally),
                )
                Ribbon(stringResource(R.string.fresh_chat), Modifier.screenSides())
                Spacer(Modifier.height(6.dp))

                // The prompt part.
                val commandWords = if (onCodex) null else shortcutQuery(words)
                val commands = rememberShortcuts(hub, project.takeIf { it != NEW_WORKSPACE }, commandWords != null)
                val suggestionsInView = remember { BringIntoViewRequester() }
                LaunchedEffect(commandWords != null, commands.entries?.size) {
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
                        canStart = { canStartNow() },
                        start = start,
                    )
                    if (commandWords != null) {
                        ShortcutSuggestions(
                            commands, commandWords,
                            onPick = { c -> words = SLASH + c.name + " " },
                            modifier = Modifier.bringIntoViewRequester(suggestionsInView),
                        )
                    }
                    commands.picked(words)?.takeIf { it.argsHint.isNotBlank() }?.let { ShortcutHint(it) }
                    if (files.isNotEmpty()) StagedStrip(files, { attach.drop(it); filesSeen++ }, side = 0.dp)
                }

                // The choices.
                Column(
                    Modifier.screenSides().padding(top = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (ready.choice) {
                        EngineChoice(
                            if (onCodex) EngineKind.CODEX else EngineKind.CLAUDE,
                            onChange = { agentPicked = it; error = null },
                            enabled = ready::ready,
                        )
                    }
                    for (r in ready.reasons(subscriptionSays = stops && !onCodex)) {
                        Prose(ready.words(context.strings, r, hub.computer.name), style = Lettering.fine, color = Hue.textMuted)
                    }
                    if (!ready.any) Prose(stringResource(R.string.ns_no_agent_ready, hub.computer.name), style = Lettering.fine, color = Hue.caution)

                    NsxChips(
                        projects = projects, project = project, browsed = browsed, newName = newName, root = root,
                        listed = serverProjects.any { it.location == project },
                        onCodex = onCodex, provider = provider, options = options, choice = choice,
                        codexModels = codexModels, codexModel = codexModel, codexEffort = codexEffort,
                        effort = effort, mode = mode, isolated = ask != null, open = openPicker,
                    )

                    if (!onCodex) {
                        IsolatedStartPart(
                            ask = isolatedAsk,
                            readiness = isolatedReadiness,
                            onAsk = { isolatedAsk = it; error = null },
                            onAddFolder = { openPicker(PICK_EXTRA_FOLDER) },
                            hasFiles = files.isNotEmpty(),
                            isNewProject = project == NEW_WORKSPACE,
                        )
                    }

                    if (project == NEW_WORKSPACE && newName.isNotBlank()) {
                        Prose(
                            stringResource(R.string.fresh_workspace_creates, (root?.let(::shortHome) ?: TILDE).trimEnd('/') + SLASH + newName.trim()),
                            style = Lettering.codeSmall.copy(fontFamily = look.mono), color = Hue.textDim,
                        )
                    }
                    if (stops && !onCodex) {
                        val other = providers.sparePick(account, null, opened)
                        val onSubscription = provider == null || provider.shipped
                        val line = when {
                            other == null -> stringResource(R.string.fresh_chat_put_backend, why)
                            provider == null -> stringResource(R.string.fresh_chat_runs_on, why, other.name)
                            !provider.shipped -> stringResource(R.string.fresh_chat_runs_on, why, provider.name)
                            else -> stringResource(R.string.fresh_chat_reason, why)
                        }
                        Prose(line, style = Lettering.fine, color = if (onSubscription) Hue.caution else Hue.textMuted)
                        if (other == null) {
                            Button(stringResource(R.string.identity_put_backend), { opener.providers() }, glyph = Mark.Add)
                        }
                    }
                    if (away) Prose(stringResource(R.string.begin_computer_absent), style = Lettering.fine, color = Hue.textMuted)
                    error?.let { Prose(it, style = Lettering.fine, color = Hue.alarm) }
                }

                // The foot.
                Row(
                    Modifier.fillMaxWidth().barSides(startInset = TargetInset).padding(top = 8.dp, bottom = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // An isolated start takes no files: while the ask is on, nothing offers to attach one.
                    if (ask == null) {
                        MarkButton(Mark.Picture, stringResource(R.string.enclose_images), attachPickers.gallery, color = Hue.textMuted)
                        MarkButton(Mark.Photo, stringResource(R.string.enclose_lens), attachPickers.photo, color = Hue.textMuted)
                        MarkButton(Mark.Document, stringResource(R.string.enclose_documents), attachPickers.documents, color = Hue.textMuted)
                    }
                    Spacer(Modifier.weight(1f))
                    if (voice.speechAvailable || voice.micOpen) {
                        VoiceKey(voiceBox, send = false, canSend = false, square = true)
                        Spacer(Modifier.width(8.dp))
                    }
                    val laterLabel = LaterWords.startLater()
                    Button(
                        text = stringResource(if (busy) R.string.booting else R.string.begin),
                        onClick = start,
                        modifier = if (canLater) Modifier.semantics { onLongClick(laterLabel) { later(); true } } else Modifier,
                        kind = ButtonKind.Main,
                        enabled = (canStart && !away) || busy,
                        glyph = Mark.Deliver,
                        onLongClick = if (canLater) later else null,
                        longClickLabel = laterLabel,
                    )
                }
            }

            // The pickers.
            when (picker) {
                PICK_PROJECT -> WorkspacePicker(
                    projects = projects, root = root, selected = project, newName = newName, now = opened,
                    onPick = {
                        project = it
                        browsed = it
                        // Kept as picked on this server, at the time of the pick: it counts as a project from now on.
                        picks = ChatDefaults.notePick(storage, server, it, System.currentTimeMillis())
                        closePicker()
                    },
                    onNew = { newName = it; project = NEW_WORKSPACE; closePicker() },
                    onDismiss = closePicker,
                    folders = { p, h -> hub.folders(p, h) },
                    // An isolated start can't make a new project: not offered while the ask is on.
                    offerNew = ask == null,
                )
                PICK_EXTRA_FOLDER -> WorkspacePicker(
                    projects = projects, root = root, selected = null, newName = "", now = opened,
                    onPick = { folder -> isolatedAsk = isolatedAsk?.withFolder(folder); closePicker() },
                    onNew = { closePicker() },
                    onDismiss = closePicker,
                    folders = { p, h -> hub.folders(p, h) },
                    offerNew = false,
                )
                PICK_MODEL -> if (onCodex) {
                    CodexLlmSheet(
                        codexModels, codexNote, codexModel, codexEffort, withEffort = true,
                        onDone = { m, e -> codexModel = m; codexEffort = e; closePicker() },
                        onDismiss = closePicker,
                    )
                } else {
                    LlmPicker(
                        providers = providers, lists = lists, loading = loading, providerId = provider?.ref, model = choice?.setTo,
                        weeks = hub.allowance.perLlm, now = opened,
                        providerTrail = { p ->
                            if (p.shipped) (if (stops) why to true else null) else BackendText.tail(context.strings, p, opened)
                        },
                        onPick = { pid, v -> providerId = pid; model = v; closePicker() },
                        onDismiss = closePicker,
                        forNewSession = true,
                    )
                }
                PICK_MODE -> if (onCodex) {
                    ModeDrawer(codexMode, { codexModePicked = it; closePicker() }, closePicker, modes = EngineKind.CODEX_SANDBOXES)
                } else {
                    ModeDrawer(claudeMode, { claudeModePicked = it; closePicker() }, closePicker)
                }
                PICK_EFFORT -> EffortSheet(effort, { effort = it; closePicker() }, closePicker)
                PICK_LATER -> StartLaterSheet(
                    hub,
                    post = { whenJson ->
                        val s = state
                        val codexRun = s.agent == EngineKind.CODEX
                        val folder = if (s.project == NEW_WORKSPACE) {
                            hub.createProject(s.newName.trim()).getOrElse { return@StartLaterSheet Result.failure(it) }
                        } else s.project
                        hub.addDeferredNewSession(
                            folder,
                            if (codexRun) EngineKind.CODEX else EngineKind.CLAUDE,
                            if (codexRun) s.codexMode else s.claudeMode,
                            words,
                            whenJson,
                            attach.documents.mapNotNull { it.upload?.location },
                            confirmRun = !codexRun && modeMark(s.claudeMode) == Mark.GuardOff,
                        )
                    },
                    onSent = {
                        picker = PICK_NONE
                        EncloseDrafts.claim(UNSENT_TEXT)
                        filesSeen++
                        words = ""
                        newName = ""
                        ChatDefaults.typed = ""
                        ChatDefaults.typedIn = null
                        onScheduled()
                    },
                    onDismiss = closePicker,
                )
                else -> {}
            }

            // The isolated start's confirm, which the server requires.
            LaunchedEffect(ask == null) { if (ask == null) confirmingIsolated = false }
            if (confirmingIsolated && ask != null) {
                IsolatedConfirm(
                    folder = nsxWhere(project, newName, root),
                    ask = ask,
                    onYes = { confirmingIsolated = false; begin() },
                    onNo = { confirmingIsolated = false },
                )
            }

            // Claude Code's trust question, asked by a refused start.
            trust?.let { asked ->
                FolderTrustCard(asked.question.folder, asked.question.words, onYes = trustYes, onNo = { trust = null })
            }
        }
    }
}

/** Claude Code's question about a folder it hasn't trusted, with the request that was refused and what that start read. */
private class NsxTrust(val question: FolderTrustAsked, val req: ChatOrder, val s: NsxStart)

/** Everything a start reads, as it is at the moment of the key. */
private data class NsxStart(
    val agent: String,
    val provider: BackendInfo?,
    val model: String?,
    val claudeMode: String,
    val codexMode: String,
    val effort: String?,
    val codexModel: String?,
    val codexEffort: String?,
    val project: String,
    val newName: String,
    val root: String?,
    /** The isolated ask while it's on (Claude Code only), else null. */
    val isolated: IsolatedAsk?,
)

/** Where a start runs and is remembered: the project's path, or for a new one the projects folder, `/` and its name. */
private fun nsxWhere(project: String, newName: String, root: String?): String =
    if (project == NEW_WORKSPACE) (root ?: TILDE).trimEnd('/') + SLASH + newName.trim() else project

/** Why the subscription can't start a session now, in words. */
private fun nsxWhy(context: Context, account: Identity, server: String, now: Long): String = when (account.condition) {
    Identity.SIGNED_OUT -> context.getString(R.string.reason_logged_out, server)
    Identity.PLAN_ABSENT -> context.getString(R.string.reason_no_plan)
    Identity.PAUSED_NOW -> context.getString(R.string.reason_on_freeze)
    Identity.CREDIT_OUT -> context.getString(R.string.reason_funds)
    else -> {
        val limit = account.capNow(now) ?: account.cap
        val at = limit?.refillTime
        when {
            at == null -> IdentityText.caption(context.strings, limit)
            limit.bucket == WEEK -> context.getString(R.string.reason_sevenday, IdentityText.timeText(context.strings, at, now))
            else -> context.getString(R.string.reason_cap, IdentityText.timeText(context.strings, at, now))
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
    attach: EncloseState,
    focus: FocusRequester,
    onCodex: Boolean,
    onFocus: (Boolean) -> Unit,
    canStart: () -> Boolean,
    start: () -> Unit,
) {
    val voice = voiceBox.voice
    val handsFree = voice.openMic
    val boxAlpha by animateFloatAsState(if (voice.micOpen) 0f else 1f, tween(Easing.POPUP))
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
    attach: EncloseState,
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
    val placeholder = stringResource(if (onCodex) R.string.engine_request_fresh_cue else R.string.request_fresh_cue)
    val said = stringResource(R.string.request)
    val style = look.restyle(Lettering.main).copy(color = Hue.text)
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
        cursorBrush = SolidColor(Hue.highlight),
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
                if (field.text.isEmpty()) Prose(placeholder, style = style, color = Hue.textFaint)
                inner()
            }
        },
    )
}

/** The chips: the project, the model, Claude Code's effort, the mode. */
@Composable
private fun NsxChips(
    projects: List<Workspace>,
    project: String,
    browsed: String?,
    newName: String,
    root: String?,
    listed: Boolean,
    onCodex: Boolean,
    provider: BackendInfo?,
    options: List<LlmChoice>,
    choice: LlmChoice?,
    codexModels: List<CodexLlm>?,
    codexModel: String?,
    codexEffort: String?,
    effort: String?,
    mode: String,
    isolated: Boolean,
    open: (Int) -> Unit,
) {
    // The project.
    val proj = projects.firstOrNull { it.location == project }
    val isNew = project == NEW_WORKSPACE
    val named = isNew && newName.isNotBlank()
    val isBrowsed = !isNew && proj == null && project == browsed
    val projectName = when {
        proj != null -> proj.name
        named -> newName.trim()
        isNew -> stringResource(R.string.fresh_workspace)
        isBrowsed -> FolderPick.name(project)
        else -> stringResource(R.string.starter_no_workspace)
    }
    val projectSaid = when {
        // A folder only picked here (not one of the server's) is said as a folder from the browser.
        proj != null && !listed -> stringResource(R.string.starter_workspace_spoken, proj.name, WorkspacePick.above(proj.location).ifEmpty { SLASH })
        proj != null -> stringResource(R.string.starter_workspace_spoken, proj.name, WorkspacePick.above(proj.location))
        isBrowsed -> stringResource(R.string.starter_workspace_spoken, projectName, WorkspacePick.above(project).ifEmpty { SLASH })
        named -> stringResource(R.string.starter_fresh_workspace_spoken, projectName, root?.let(::shortHome) ?: TILDE)
        else -> stringResource(R.string.starter_fresh_workspace_nameless_spoken)
    }
    val projectChip: @Composable () -> Unit = {
        ChooseTag(projectSaid, { open(PICK_PROJECT) }) {
            if (isNew) Emblem(Mark.Add, size = 14.dp, color = Hue.highlight) else Emblem(Mark.Directory, size = 14.dp, color = Hue.textMuted)
            TagText(projectName, modifier = Modifier.weight(1f, fill = false))
        }
    }

    // The model.
    val other = !onCodex && provider != null && !provider.shipped
    val defaultWords = stringResource(R.string.llm_caption_standard)
    val codexEffortShown = if (onCodex) codexEffort ?: codexModels?.byValue(codexModel)?.usualEffort else null
    val effortWords = codexEffortShown?.let { effortName(it) }
    val modelName = if (onCodex) codexLlmName(codexModels, codexModel, defaultWords)
    else choice?.let { LlmCatalog.caption(it, options) } ?: defaultWords
    val modelSaid = when {
        effortWords != null -> stringResource(R.string.engine_llm_reasoning_spoken, modelName, effortWords)
        other -> stringResource(R.string.starter_llm_on_spoken, modelName, provider.name)
        else -> stringResource(R.string.starter_llm_spoken, modelName)
    }
    val effortLabel = effortWords?.let { consoleCase(it) }
    val modelChip: @Composable (Boolean) -> Unit = { extras ->
        ChooseTag(modelSaid, { open(PICK_MODEL) }) {
            if (extras && other) TagText(provider.name, Hue.textDim, Modifier.weight(1f, fill = false))
            TagText(modelName, modifier = Modifier.weight(1f, fill = false))
            if (extras && effortLabel != null) TagText(effortLabel, Hue.textDim, Modifier.weight(1f, fill = false))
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
            ChooseTag(effortSaid, { open(PICK_EFFORT) }) {
                if (withLabel) TagText(label, Hue.textDim, Modifier.weight(1f, fill = false))
                TagText(if (!withLabel && effort == null) word else title, modifier = Modifier.weight(1f, fill = false))
            }
        }
        listOf({ chip(true) }, { chip(false) })
    } else emptyList()

    // The mode.
    val tone: Color? = modeColour(mode)
    val modeSaid = stringResource(R.string.starter_level_spoken, modeWording(mode))
    val modeWords = modeName(mode)
    val modeChip: @Composable (Boolean) -> Unit = { withWords ->
        ChooseTag(modeSaid, { open(PICK_MODE) }, tint = tone) {
            Emblem(modeMark(mode), size = 14.dp, color = tone ?: Hue.textMuted)
            if (withWords) TagText(modeWords, tone ?: Hue.text, Modifier.weight(1f, fill = false))
        }
    }

    TagLine(
        project = projectChip,
        model = modelVariants,
        // An isolated session runs in Bypass inside its container, and nothing else: no mode to choose.
        mode = if (isolated) emptyList() else listOf({ modeChip(true) }, { modeChip(false) }),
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

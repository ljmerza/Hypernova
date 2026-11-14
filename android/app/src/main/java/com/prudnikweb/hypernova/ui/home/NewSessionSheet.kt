// Modified by Leonardo Merza, 2026. See NOTICE.
@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.prudnikweb.hypernova.ui.home

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.content.contentReceiver
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.exclude
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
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
import com.prudnikweb.hypernova.data.ProjectPick
import com.prudnikweb.hypernova.data.Provider
import com.prudnikweb.hypernova.data.ProviderWords
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.ui.components.Seam
import com.prudnikweb.hypernova.ui.share.ShareLaunch
import com.prudnikweb.hypernova.ui.later.StartLaterSheet
import com.prudnikweb.hypernova.data.Strings
import com.prudnikweb.hypernova.ui.components.TargetInset
import com.prudnikweb.hypernova.ui.theme.Type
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

/** `/home/me/Programming/x` → `~/Programming/x`, as `ProjectPick.tilde` does. */
fun tilde(path: String): String = ProjectPick.tilde(path)

/** The dim behind the sheet; a tap anywhere closes it. */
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
                onClickLabel = close,
                role = Role.Button,
                onClick = onDismiss,
            )
            .semantics { contentDescription = close },
    )
}

/** The pickers the sheet opens over itself. */
private enum class Picker { Project, Model, Effort, Mode, Later }

/** Whether the sheet is still on the screen, for work that outlives it. */
private class Alive {
    @Volatile var open: Boolean = true
}

/** Claude Code's mode that never asks (the last of the modes Shift+Tab cycles). */
private val BYPASS: String get() = MODES.last()

/** Why the subscription can't start a session, at [now]. */
private fun subscriptionWhy(context: Context, s: Strings, account: Account, server: String, now: Long): String =
    when (account.state) {
        Account.LOGGED_OUT -> context.getString(R.string.why_signed_out, server)
        Account.NO_SUBSCRIPTION -> context.getString(R.string.why_no_plan)
        Account.ON_HOLD -> context.getString(R.string.why_on_hold)
        Account.NO_CREDIT -> context.getString(R.string.why_credits)
        else -> {
            val limit = account.resting(now)
            val at = limit?.resetsAt
            when {
                at == null -> AccountWords.label(s, limit)
                limit.window == WEEK -> context.getString(R.string.why_week, AccountWords.clock(s, at, now))
                else -> context.getString(R.string.why_limit, AccountWords.clock(s, at, now))
            }
        }
    }

/** The weekly limit's window. */
private const val WEEK = "seven_day"

@Composable
fun NewSessionSheet(hub: Hub, initialProject: String?, onStarted: (String) -> Unit, launch: Long = 0L, onScheduled: () -> Unit = {}) {
    val context = LocalContext.current
    val storage = context.storage
    val words = context.strings
    val appScope = LocalAppScope.current
    val toast = LocalToast.current
    val opener = LocalOpener.current
    val keyboard = LocalSoftwareKeyboardController.current
    val remembered = remember { NewSessionMemory.load(storage) }
    val projects = hub.projects
    val providers = hub.providers
    val account = hub.account
    val server = hub.mac.name

    // ─── What it keeps ───
    var project by rememberSaveable { mutableStateOf(ProjectPick.initial(projects, initialProject, remembered.project) ?: NEW_PROJECT) }
    var newName by rememberSaveable { mutableStateOf("") }
    var browsed by rememberSaveable { mutableStateOf<String?>(null) }
    val opened = remember { System.currentTimeMillis() }
    val stops = remember(account) { account.stopsNewSessions(opened) }
    var providerId by rememberSaveable {
        mutableStateOf(
            (if (account.stopsNewSessions(opened)) providers.healthyOther(account, null, opened) else null)?.id
                ?: remembered.provider?.takeIf { id -> providers.any { it.id == id } }
                ?: providers.firstOrNull()?.id,
        )
    }
    var model by rememberSaveable { mutableStateOf(remembered.model(providerId)) }
    var claudeModePicked by rememberSaveable(hub) { mutableStateOf<String?>(null) }
    var effort by rememberSaveable { mutableStateOf(remembered.effort) }
    var text by rememberSaveable { mutableStateOf(NewSessionMemory.draft) }
    var agentPicked by rememberSaveable {
        mutableStateOf(remembered.agent(AgentLead.leading(hub.claude, hub.codex), AgentLead.claudeAvailable(hub.claude), hub.codex?.available == true))
    }
    var codexModel by rememberSaveable { mutableStateOf(remembered.codexModel) }
    var codexEffort by rememberSaveable { mutableStateOf(remembered.codexEffort) }
    var codexModePicked by rememberSaveable(hub) { mutableStateOf<String?>(null) }
    var picker by rememberSaveable { mutableStateOf<Picker?>(null) }

    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var onTheWay by remember { mutableStateOf<String?>(null) }
    var boxFocused by remember { mutableStateOf(false) }
    var refocus by remember { mutableStateOf(false) }
    val alive = remember { Alive() }

    val ready = AgentReady.of(hub.claude, hub.codex, account, providers, opened)
    val agent = ready.on(agentPicked).let { if (it == AgentKind.CODEX && hub.codex == null) AgentKind.CLAUDE else it }
    val codex = agent == AgentKind.CODEX
    val provider: Provider? = providers.firstOrNull { it.id == providerId } ?: providers.firstOrNull()
    val claudeMode = claudeModePicked ?: NewSessionMemory.startsIn(AgentKind.CLAUDE, hub, remembered)
    val codexMode = codexModePicked ?: NewSessionMemory.startsIn(AgentKind.CODEX, hub, remembered)
    val away = macAway(hub)
    val (attach, pickers) = rememberAttach(DRAFT, hub)
    val why = remember(account) { if (stops) subscriptionWhy(context, words, account, server, opened) else "" }
    val rootT = hub.projectsRoot?.let { ProjectPick.tilde(it) } ?: TILDE

    // ─── A project that went away ───
    LaunchedEffect(projects, project, browsed) {
        if (project != NEW_PROJECT && project != browsed && projects.none { it.path == project }) {
            project = ProjectPick.initial(projects, null, null) ?: NEW_PROJECT
        }
    }

    // ─── Launched again, and shared text ───
    var seenLaunch by rememberSaveable { mutableStateOf<Long?>(null) }
    LaunchedEffect(launch) {
        val before = seenLaunch
        if (before != null && before != launch && initialProject != null) {
            (projects.firstOrNull { it.path == initialProject } ?: projects.firstOrNull { it.name == initialProject })?.let { project = it.path }
        }
        seenLaunch = launch
        ShareLaunch.takeText()?.let { shared -> text = if (text.isBlank()) shared else shared + NEW_LINE + text }
    }

    // ─── Models ───
    var lists by remember(hub) { mutableStateOf<List<ModelList>?>(null) }
    var loading by remember(hub) { mutableStateOf(true) }
    LaunchedEffect(hub) {
        lists = null
        loading = true
        val answer = runCatching { hub.models(fresh = true) }.getOrElse { Result.failure(it) }
        lists = answer.getOrNull()
        loading = false
    }
    val options = provider?.let { ModelCatalog.forNewSession(it, lists) } ?: ModelCatalog.CLAUDE
    val choice: ModelOption? = options.firstOrNull { it.value == model }
        ?: model?.takeIf { lists == null }?.let { ModelOption(it, it, it) }
        ?: options.firstOrNull()

    // ─── Codex's models ───
    val codexInstalled = hub.codex?.available == true
    val codexOn = hub.codex?.enabled == true
    var codexModels by remember { mutableStateOf<List<CodexModel>?>(null) }
    var codexNote by remember { mutableStateOf<String?>(null) }
    val whenOn = stringResource(R.string.cx_models_when_on)
    LaunchedEffect(hub, codexInstalled, codexOn) {
        if (!codexInstalled) {
            codexModels = null
            codexNote = null
            return@LaunchedEffect
        }
        if (!codexOn) {
            codexModels = emptyList()
            codexNote = whenOn
            return@LaunchedEffect
        }
        codexModels = null
        codexNote = null
        val answer = runCatching { hub.codexModels(fresh = true) }.getOrElse { Result.failure(it) }
        answer.fold(
            onSuccess = { list ->
                codexModels = list
                codexNote = null
                if (codexModel != null && list.none { it.value == codexModel }) codexModel = null
                val m = list.pick(codexModel)
                if (codexEffort != null && (m == null || codexEffort !in m.efforts)) codexEffort = null
            },
            onFailure = {
                codexModels = emptyList()
                codexNote = it.message ?: it.toString()
            },
        )
    }
    val defaultWord = stringResource(R.string.model_label_default)
    val codexName = codexModelName(codexModels, codexModel, defaultWord)
    val codexEffortShown = (codexEffort ?: codexModels?.pick(codexModel)?.defaultEffort)?.let { effortTitle(it) }

    // ─── Voice ───
    val voiceBox = rememberVoiceBox(hub, text = { text }, setText = { text = it; error = null })
    val voice = voiceBox.voice
    val sheetFocus = remember { FocusRequester() }

    // ─── Can start, and starting ───
    val files = attach.files
    val canStart = !busy && ready.any && (text.isNotBlank() || files.isNotEmpty()) && attach.ready &&
        (if (project == NEW_PROJECT) ProjectPick.validName(newName) else true)

    val canStartNow: () -> Boolean = {
        !busy && ready.any && (text.isNotBlank() || attach.files.isNotEmpty()) && attach.ready &&
            (if (project == NEW_PROJECT) ProjectPick.validName(newName) else true)
    }
    val start: () -> Unit = start@{
        if (!canStartNow() || busy || voice.fingerDown) return@start
        busy = true
        error = null
        voice.finishThen {
            val prompt = text
            if (prompt.isBlank() && attach.files.isEmpty()) {
                busy = false
                return@finishThen
            }
            val taken = AttachDrafts.take(DRAFT)
            onTheWay = prompt
            val isNew = project == NEW_PROJECT
            val name = newName.trim()
            val path = project.takeIf { !isNew }
            val req = if (codex) {
                NewSessionRequest(
                    projectPath = path,
                    newProject = name.takeIf { isNew },
                    prompt = prompt,
                    providerId = null,
                    model = codexModel,
                    permissionMode = codexMode,
                    files = taken.mapNotNull { it.attachment },
                    agent = AgentKind.CODEX,
                    effort = codexEffort,
                )
            } else {
                NewSessionRequest(
                    projectPath = path,
                    newProject = name.takeIf { isNew },
                    prompt = prompt,
                    providerId = provider?.id,
                    model = choice?.value,
                    permissionMode = claudeMode,
                    files = taken.mapNotNull { it.attachment },
                    effort = effort.takeIf { ClaudeEffort.offered(provider) },
                )
            }
            val where = path ?: ((hub.projectsRoot?.trimEnd('/') ?: TILDE) + SLASH + name)
            val keepCodex = codex
            val keptModel = if (codex) codexModel else choice?.value
            val keptEffort = if (codex) codexEffort else effort
            val keptMode = codexMode
            val keptProvider = provider?.id
            appScope.launch {
                val answer = runCatching { hub.start(req) }.getOrElse { Result.failure(it) }
                answer.fold(
                    onSuccess = { id ->
                        if (keepCodex) NewSessionMemory.saveCodex(storage, where, keptModel, keptEffort, keptMode)
                        else NewSessionMemory.save(storage, where, keptProvider, keptModel, keptEffort)
                        text = ""
                        newName = ""
                        NewSessionMemory.draft = ""
                        onTheWay = null
                        busy = false
                        if (alive.open) onStarted(id)
                    },
                    onFailure = {
                        val said = it.message ?: it.toString()
                        error = said
                        if (!alive.open) toast(said)
                        onTheWay = null
                        AttachDrafts.restore(DRAFT, taken)
                        busy = false
                    },
                )
            }
        }
    }
    val startRef = rememberUpdatedState(start)
    val canStartRef = rememberUpdatedState(canStartNow)

    val laterOk = canStart && !away && !busy && !voice.fingerDown
    val openLater = { voice.finishThen { picker = Picker.Later } }
    val openPicker: (Picker) -> Unit = {
        refocus = boxFocused
        picker = it
    }

    // ─── Focus: first, and after a picker ───
    LaunchedEffect(Unit) {
        delay(Motion.REVEAL.toLong())
        runCatching { sheetFocus.requestFocus() }
        keyboard?.show()
    }
    LaunchedEffect(picker) {
        if (picker == null && refocus) {
            refocus = false
            delay(120)
            runCatching { sheetFocus.requestFocus() }
            keyboard?.show()
        }
    }

    // ─── Closing ───
    DisposableEffect(Unit) {
        onDispose {
            alive.open = false
            NewSessionMemory.draft = onTheWay ?: text
        }
    }

    val boxAlpha by animateFloatAsState(if (voice.micOpen) 0f else 1f, tween(Motion.DIALOG))
    val look = popupConsoleLook()
    val title = stringResource(R.string.new_session)
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    Box(
        Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.ime.exclude(WindowInsets.navigationBars).only(WindowInsetsSides.Bottom))
            .padding(top = statusTop + 16.dp),
    ) {
        CompositionLocalProvider(LocalConsole provides look) {
            Column(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .background(PopupGround)
                    .border(1.dp, look.line, RectangleShape)
                    .pointerInput(Unit) { detectTapGestures { } }
                    .semantics { paneTitle = title }
                    .padding(top = 12.dp, bottom = navBottom + 12.dp),
            ) {
                Box(
                    Modifier
                        .align(Alignment.CenterHorizontally)
                        .size(36.dp, 4.dp)
                        .background(HN.ink.copy(alpha = 0.22f)),
                )
                Spacer(Modifier.height(14.dp))
                Seam(title, Modifier.screenSides())
                Spacer(Modifier.height(12.dp))

                // ─── The prompt part ───
                val query = if (codex) null else commandQuery(text)
                val commands = rememberCommands(hub, project.takeIf { it != NEW_PROJECT }, query != null)
                val bring = remember { BringIntoViewRequester() }
                LaunchedEffect(query != null, commands.list?.size) {
                    if (query != null) {
                        delay(60)
                        bring.bringIntoView()
                    }
                }
                Column(
                    Modifier
                        .weight(1f, fill = false)
                        .screenSides()
                        .verticalScroll(rememberScrollState()),
                ) {
                    VoiceNote(voiceBox)
                    Box(Modifier.fillMaxWidth()) {
                        SheetPromptField(
                            text = text,
                            onText = { text = it },
                            codex = codex,
                            attach = attach,
                            focus = sheetFocus,
                            voiceFocus = voiceBox.focus,
                            onFocused = { boxFocused = it },
                            canStart = { canStartRef.value() },
                            start = { startRef.value() },
                            modifier = Modifier.alpha(boxAlpha),
                        )
                        if (voice.micOpen) {
                            val handsFree = voice.openMic
                            VoicePanelOver(
                                voiceBox,
                                (if (handsFree) Modifier.fillMaxWidth() else Modifier.matchParentSize()).alpha(1f - boxAlpha),
                                maxLines = 4,
                                tight = !handsFree,
                                solid = handsFree,
                            )
                        }
                    }
                    if (query != null) {
                        Spacer(Modifier.height(10.dp))
                        CommandSuggestions(
                            commands,
                            query,
                            onPick = { c -> text = SLASH + c.name + SPACE },
                            modifier = Modifier.bringIntoViewRequester(bring),
                        )
                    }
                    commands.picked(text)?.takeIf { it.argumentHint.isNotBlank() }?.let { c ->
                        CommandHint(c, Modifier.padding(start = 4.dp, top = 8.dp))
                    }
                    if (files.isNotEmpty()) {
                        Spacer(Modifier.height(12.dp))
                        DraftStrip(files, { attach.remove(it) }, side = 0.dp)
                    }
                }

                // ─── The choices ───
                Spacer(Modifier.height(6.dp))
                Column(Modifier.screenSides()) {
                    if (ready.choice) {
                        Spacer(Modifier.height(4.dp))
                        AgentChoice(
                            if (codex) AgentKind.CODEX else AgentKind.CLAUDE,
                            { agentPicked = it; error = null },
                            Modifier.padding(horizontal = 4.dp),
                            enabled = { ready.ready(it) },
                        )
                        Spacer(Modifier.height(2.dp))
                    }
                    ready.reasons(subscriptionSays = stops && !codex).forEach { r ->
                        HText(
                            ready.words(words, r, server),
                            Modifier.padding(start = 4.dp, top = 2.dp, bottom = 2.dp),
                            style = Type.small,
                            color = HN.inkMuted,
                        )
                    }
                    if (!ready.any) {
                        HText(
                            stringResource(R.string.ns_no_agent_ready, server),
                            Modifier.padding(start = 4.dp, top = 2.dp, bottom = 4.dp),
                            style = Type.small,
                            color = HN.amber,
                        )
                    }
                    Chips(
                        hub = hub,
                        project = project,
                        browsed = browsed,
                        newName = newName,
                        rootT = rootT,
                        codex = codex,
                        provider = provider,
                        modelName = if (codex) codexName else choice?.let { ModelCatalog.shown(it, options) } ?: defaultWord,
                        codexEffort = codexEffortShown,
                        effort = effort,
                        mode = if (codex) codexMode else claudeMode,
                        open = openPicker,
                    )
                    if (project == NEW_PROJECT && newName.isNotBlank()) {
                        HText(
                            stringResource(R.string.new_project_creates, rootT + SLASH + newName.trim()),
                            Modifier.padding(start = 4.dp, bottom = 4.dp),
                            style = Type.monoSmall,
                            color = HN.inkDim,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (stops && !codex) {
                        val healthy = providers.healthyOther(account, null, opened)
                        val onSubscription = provider == null || provider.builtIn
                        val line = when {
                            healthy == null -> stringResource(R.string.new_session_add_provider, why)
                            provider != null && !provider.builtIn -> stringResource(R.string.new_session_runs_on, why, provider.name)
                            provider == null -> stringResource(R.string.new_session_runs_on, why, healthy.name)
                            else -> stringResource(R.string.new_session_why, why)
                        }
                        HText(
                            line,
                            Modifier.padding(start = 4.dp, top = 2.dp, bottom = 4.dp),
                            style = Type.small,
                            color = if (onSubscription) HN.amber else HN.inkMuted,
                        )
                        if (healthy == null) {
                            Button(stringResource(R.string.account_add_provider), { opener.providers() }, glyph = Glyph.Plus)
                        }
                    }
                    if (away) {
                        HText(
                            stringResource(R.string.start_mac_away),
                            Modifier.padding(start = 4.dp, top = 2.dp, bottom = 4.dp),
                            style = Type.small,
                            color = HN.inkMuted,
                        )
                    }
                    error?.let {
                        HText(
                            it,
                            Modifier.padding(start = 4.dp, top = 2.dp, bottom = 4.dp),
                            style = Type.small,
                            color = HN.danger,
                        )
                    }
                }

                // ─── The foot ───
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(top = 2.dp)
                        .barSides(startInset = TargetInset),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    GlyphButton(Glyph.Image, stringResource(R.string.attach_photos), pickers.photos, color = HN.inkMuted)
                    GlyphButton(Glyph.Camera, stringResource(R.string.attach_camera), pickers.camera, color = HN.inkMuted)
                    GlyphButton(Glyph.File, stringResource(R.string.attach_files), pickers.files, color = HN.inkMuted)
                    Spacer(Modifier.weight(1f))
                    if (voice.speechAvailable || voice.micOpen) {
                        VoiceKey(voiceBox, send = false, canSend = false, square = true)
                        Spacer(Modifier.width(6.dp))
                    }
                    val laterLabel = LaterWords.startLater()
                    Button(
                        stringResource(if (busy) R.string.starting else R.string.start),
                        { startRef.value() },
                        if (laterOk) Modifier.semantics { onLongClick(laterLabel) { openLater(); true } } else Modifier,
                        kind = ButtonKind.Main,
                        enabled = (canStart && !away && !voice.fingerDown) || busy,
                        glyph = Glyph.Send,
                        onLongClick = if (laterOk) openLater else null,
                        longClickLabel = laterLabel,
                    )
                }
            }
        }

        // ─── The pickers ───
        val close = { picker = null }
        when (picker) {
            Picker.Project -> ProjectPicker(
                projects = projects,
                root = hub.projectsRoot,
                selected = project,
                newName = newName,
                now = opened,
                onPick = { project = it; browsed = it; picker = null },
                onNew = { newName = it; project = NEW_PROJECT; picker = null },
                onDismiss = close,
                folders = { path, hidden -> hub.folders(path, hidden) },
            )
            Picker.Model -> if (codex) {
                CodexModelSheet(
                    codexModels,
                    codexNote,
                    codexModel,
                    codexEffort,
                    withEffort = true,
                    onDone = { m, e -> codexModel = m; codexEffort = e; picker = null },
                    onDismiss = close,
                )
            } else {
                ModelPicker(
                    providers = providers,
                    lists = lists,
                    loading = loading,
                    providerId = provider?.id,
                    model = choice?.value,
                    weeks = hub.usage.models,
                    now = opened,
                    providerTrail = { p ->
                        if (p.builtIn) (if (stops) why to true else null) else ProviderWords.trail(words, p, opened)
                    },
                    onPick = { p, m -> providerId = p; model = m; picker = null },
                    onDismiss = close,
                    forNewSession = true,
                )
            }
            Picker.Mode -> if (codex) {
                ModeSheet(codexMode, { codexModePicked = it; picker = null }, close, modes = AgentKind.CODEX_MODES)
            } else {
                ModeSheet(claudeMode, { claudeModePicked = it; picker = null }, close)
            }
            Picker.Effort -> EffortSheet(effort, { effort = it; picker = null }, close)
            Picker.Later -> StartLaterSheet(
                hub,
                post = { whenJson ->
                    val folder = if (project == NEW_PROJECT) {
                        hub.createProject(newName.trim()).getOrElse { return@StartLaterSheet Result.failure(it) }
                    } else {
                        project
                    }
                    hub.addDeferredNewSession(
                        folder,
                        if (codex) AgentKind.CODEX else AgentKind.CLAUDE,
                        if (codex) codexMode else claudeMode,
                        text,
                        whenJson,
                        attach.files.mapNotNull { it.attachment?.path },
                        confirmRun = !codex && claudeMode == BYPASS,
                    )
                },
                onSent = {
                    picker = null
                    AttachDrafts.take(DRAFT)
                    text = ""
                    newName = ""
                    NewSessionMemory.draft = ""
                    onScheduled()
                },
                onDismiss = close,
            )
            null -> Unit
        }
    }
}

private const val TILDE = "~"
private const val SLASH = "/"
private const val SPACE = " "
private const val NEW_LINE = "\n"

/** The chips: the project, the model, Claude Code's effort, the mode. */
@Composable
private fun Chips(
    hub: Hub,
    project: String,
    browsed: String?,
    newName: String,
    rootT: String,
    codex: Boolean,
    provider: Provider?,
    modelName: String,
    codexEffort: String?,
    effort: String?,
    mode: String,
    open: (Picker) -> Unit,
) {
    // The project.
    val isNew = project == NEW_PROJECT
    val known = hub.projects.firstOrNull { it.path == project }
    val named = newName.trim()
    val projectName = when {
        known != null -> known.name
        isNew && named.isNotEmpty() -> named
        isNew -> stringResource(R.string.new_project)
        project == browsed -> FolderPick.name(project)
        else -> stringResource(R.string.ns_no_project)
    }
    val projectSaid = when {
        known != null -> stringResource(R.string.ns_project_said, known.name, ProjectPick.parent(known.path))
        !isNew && project == browsed ->
            stringResource(R.string.ns_project_said, FolderPick.name(project), ProjectPick.parent(project).ifEmpty { SLASH })
        isNew && named.isNotEmpty() -> stringResource(R.string.ns_new_project_said, named, rootT)
        else -> stringResource(R.string.ns_new_project_unnamed_said)
    }
    val projectChip: @Composable () -> Unit = {
        PickChip(projectSaid, { open(Picker.Project) }) {
            if (isNew) Icon(Glyph.Plus, size = 14.dp, color = HN.accent, stroke = 1.3.dp)
            else Icon(Glyph.Folder, size = 14.dp, color = HN.inkMuted, stroke = 1.3.dp)
            Spacer(Modifier.width(6.dp))
            ChipText(projectName, modifier = Modifier.weight(1f, fill = false))
        }
    }

    // The model.
    val other = !codex && provider != null && !provider.builtIn
    val codexEffortKnown = codex && codexEffort != null
    val modelSaid = when {
        codexEffortKnown -> stringResource(R.string.cx_model_effort_said, modelName, codexEffort)
        other -> stringResource(R.string.ns_model_on_said, modelName, provider.name)
        else -> stringResource(R.string.ns_model_said, modelName)
    }
    val modelChip: @Composable (Boolean) -> Unit = { extras ->
        PickChip(modelSaid, { open(Picker.Model) }) {
            if (extras && other) {
                HText(provider.name.uppercase(), style = Type.label, color = HN.inkDim, maxLines = 1)
                Spacer(Modifier.width(6.dp))
            }
            ChipText(modelName)
            if (extras && codexEffortKnown) {
                Spacer(Modifier.width(6.dp))
                HText(consoleCase(codexEffort), style = Type.label, color = HN.inkDim, maxLines = 1)
            }
        }
    }
    val modelVariants: List<@Composable () -> Unit> =
        if (other || codexEffortKnown) listOf({ modelChip(true) }, { modelChip(false) }) else listOf({ modelChip(false) })

    // Claude Code's effort.
    val effortVariants: List<@Composable () -> Unit> = if (!codex && ClaudeEffort.offered(provider)) {
        val effortChip: @Composable (Boolean) -> Unit = { labelled ->
            val title = claudeEffortTitle(effort)
            PickChip(stringResource(R.string.ns_effort_said, title), { open(Picker.Effort) }) {
                if (labelled) {
                    HText(consoleCase(stringResource(R.string.effort)), style = Type.label, color = HN.inkDim, maxLines = 1)
                    Spacer(Modifier.width(6.dp))
                }
                ChipText(if (!labelled && effort == null) stringResource(R.string.effort) else title)
            }
        }
        listOf({ effortChip(true) }, { effortChip(false) })
    } else {
        emptyList()
    }

    // The mode.
    val tone = modeTone(mode)
    val modeChip: @Composable (Boolean) -> Unit = { withWords ->
        PickChip(stringResource(R.string.ns_mode_said, modeLabel(mode)), { open(Picker.Mode) }, tint = tone) {
            Icon(modeGlyph(mode), size = 14.dp, color = tone ?: HN.inkMuted, stroke = 1.3.dp)
            if (withWords) {
                Spacer(Modifier.width(6.dp))
                ChipText(modeTitle(mode), color = tone ?: HN.ink)
            }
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

/** The prompt box: the one text field the sheet draws itself. */
@Composable
private fun SheetPromptField(
    text: String,
    onText: (String) -> Unit,
    codex: Boolean,
    attach: AttachState,
    focus: FocusRequester,
    voiceFocus: FocusRequester,
    onFocused: (Boolean) -> Unit,
    canStart: () -> Boolean,
    start: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val field = rememberComposerField(text, onText)
    val look = LocalConsole.current
    val style = (look?.restyle(Type.body) ?: Type.body).copy(color = HN.ink)
    val context = LocalContext.current
    val enter by EnterKeyPref.state(context)
    // Pictures pasted or given by the keyboard. Android's Context is abstract, so on the phone this is always on; only a
    // bare Context (the desktop stand-in, whose content receiving isn't built) goes without it.
    val takesContent = context::class != Context::class
    val send = enter == EnterKey.Send
    val canNow by rememberUpdatedState(canStart)
    val startNow by rememberUpdatedState(start)
    val shift = remember { BooleanArray(1) }
    val guard = remember(shift) { EnterGuard(shift) { if (canNow()) startNow() } }
    val receiver = rememberPasteReceiver(attach, field)
    val said = stringResource(R.string.prompt)
    val hint = stringResource(if (codex) R.string.cx_prompt_new_hint else R.string.prompt_new_hint)
    val shape = if (look != null) RectangleShape else RoundedCornerShape(14.dp)
    BasicTextField(
        state = field,
        modifier = modifier
            .fillMaxWidth()
            .onFocusChanged { onFocused(it.isFocused) }
            .focusRequester(focus)
            .focusRequester(voiceFocus)
            .then(if (takesContent) Modifier.contentReceiver(receiver) else Modifier)
            .enterKey(enter, canSend = { canNow() }, onSend = { startNow() }, shiftEnter = { shift[0] = it })
            .semantics { contentDescription = said },
        inputTransformation = if (send) guard else null,
        textStyle = style,
        keyboardOptions = KeyboardOptions(imeAction = if (send) ImeAction.Send else ImeAction.Default),
        onKeyboardAction = if (send) KeyboardActionHandler { if (canNow()) startNow() } else null,
        lineLimits = TextFieldLineLimits.MultiLine(minHeightInLines = 3, maxHeightInLines = 8),
        cursorBrush = SolidColor(HN.accent),
        outputTransformation = ComposerLook(null, commands = true),
        decorator = { inner ->
            Box(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .background(look?.panel ?: HN.bg800.copy(alpha = 0.6f), shape)
                    .border(1.dp, look?.line ?: HN.ink.copy(alpha = 0.1f), shape)
                    .padding(horizontal = if (look != null) 12.dp else 14.dp, vertical = 13.dp),
                contentAlignment = Alignment.TopStart,
            ) {
                if (field.text.isEmpty()) HText(hint, style = style, color = HN.inkGhost, maxLines = 8)
                inner()
            }
        },
    )
}

package io.github.ljmerza.nebrio.desktop.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import io.github.ljmerza.nebrio.data.EngineKind
import io.github.ljmerza.nebrio.data.EngineLead
import io.github.ljmerza.nebrio.data.AgentReady
import io.github.ljmerza.nebrio.data.Kernel
import io.github.ljmerza.nebrio.desktop.DeskIncidents
import io.github.ljmerza.nebrio.desktop.DesktopStrings
import io.github.ljmerza.nebrio.data.EnterDoes
import io.github.ljmerza.nebrio.data.EnterKey
import io.github.ljmerza.nebrio.data.EnterKeys
import io.github.ljmerza.nebrio.data.FolderPick
import io.github.ljmerza.nebrio.data.Folders
import io.github.ljmerza.nebrio.data.FolderTrustAsked
import io.github.ljmerza.nebrio.ui.home.FolderTrustCard
import io.github.ljmerza.nebrio.ui.components.FrostedCard
import io.github.ljmerza.nebrio.data.IsolatedAsk
import io.github.ljmerza.nebrio.ui.home.IsolatedConfirm
import io.github.ljmerza.nebrio.ui.home.IsolatedStartPart
import io.github.ljmerza.nebrio.ui.theme.Hue
import io.github.ljmerza.nebrio.ui.theme.Prose
import io.github.ljmerza.nebrio.data.Station
import io.github.ljmerza.nebrio.data.later.LaterWords
import io.github.ljmerza.nebrio.data.ReachState
import io.github.ljmerza.nebrio.data.ChatDefaults
import io.github.ljmerza.nebrio.data.ChatOrder
import io.github.ljmerza.nebrio.ui.components.Capsule
import io.github.ljmerza.nebrio.ui.components.CapsuleKind
import io.github.ljmerza.nebrio.data.Workspace
import io.github.ljmerza.nebrio.data.WorkspacePick
import io.github.ljmerza.nebrio.data.BackendInfo
import io.github.ljmerza.nebrio.data.ClaudeEffort
import io.github.ljmerza.nebrio.ui.home.CodexLlmSheet
import io.github.ljmerza.nebrio.ui.home.codexLlmName
import io.github.ljmerza.nebrio.ui.home.EffortSheet
import io.github.ljmerza.nebrio.data.LlmCatalog
import io.github.ljmerza.nebrio.ui.home.LlmPicker
import io.github.ljmerza.nebrio.ui.components.MenuAnchor
import io.github.ljmerza.nebrio.data.Str
import io.github.ljmerza.nebrio.ui.home.claudeEffortTitle
import io.github.ljmerza.nebrio.ui.home.effortName
import io.github.ljmerza.nebrio.ui.home.rememberModelPicks
import io.github.ljmerza.nebrio.ui.components.Ribbon
import io.github.ljmerza.nebrio.ui.platform.SharedUi
import io.github.ljmerza.nebrio.desktop.Shell
import io.github.ljmerza.nebrio.ui.later.StartLaterSheet
import io.github.ljmerza.nebrio.ui.theme.Lettering
import io.github.ljmerza.nebrio.desktop.Ui
import io.github.ljmerza.nebrio.data.sparePick
import io.github.ljmerza.nebrio.desktop.paneModeLine
import io.github.ljmerza.nebrio.desktop.paneModeTitle
import io.github.ljmerza.nebrio.ui.home.rememberIsolatedReadiness
import io.github.ljmerza.nebrio.desktop.whyWords

/** The marker for a new project (no path yet). */
private const val NEW = "\u0000new"
private const val AUTO = "auto"
private const val BYPASS = "bypassPermissions"

/**
 * Claude Code's trust question for a refused start: [question] the server's, [sent] the request it refused, and [where]
 * the folder that start would have stored the remembered choices under.
 */
private class TrustAsk(val question: FolderTrustAsked, val sent: ChatOrder, val where: String)

/** What lives outside composition for one showing of the form. */
private class FormLife {
    var open = true
    var onTheirWay: String? = null
}

/** Which of the model pickers is open. */
private enum class PickerOpen { Model, Effort, Codex }

/** What the folder page was opened for: the project, or an extra folder for the isolated ask. */
private enum class PageFor { Project, ExtraFolder }

private fun isEnter(e: KeyEvent): Boolean = e.key == Key.Enter || e.key == Key.NumPadEnter

private fun rootShort(root: String?): String = (root?.let { WorkspacePick.homeShort(it) } ?: "~").trimEnd('/')

@Composable
internal fun NewSessionPane(hub: Station, shell: Shell, server: String, onBack: (() -> Unit)?, modifier: Modifier = Modifier) {
    val storage = Kernel.platform.storage
    val remembered = remember { ChatDefaults.recall(Kernel.platform.storage) }
    val opened = remember { System.currentTimeMillis() }
    val life = remember { FormLife() }

    var chosenProject by remember { mutableStateOf(WorkspacePick.firstPick(hub.workspaces, null, remembered.workspace) ?: NEW) }
    var newName by remember { mutableStateOf("") }
    var browserFolder by remember { mutableStateOf<String?>(null) }

    // The model and effort choices, and Claude Code's provider with them (the host's rule picks it).
    val picks = rememberModelPicks(hub, remembered, opened)
    var pickerOpen by remember { mutableStateOf<PickerOpen?>(null) }
    var focusBackTo by remember { mutableStateOf<PickerOpen?>(null) }
    val modelFocus = remember { FocusRequester() }
    val effortFocus = remember { FocusRequester() }
    val codexFocus = remember { FocusRequester() }
    // Each picker's button's bounds in the window (null until it's placed, and once it's gone): its picker opens under it.
    var modelBounds by remember { mutableStateOf<Rect?>(null) }
    var effortBounds by remember { mutableStateOf<Rect?>(null) }
    var codexBounds by remember { mutableStateOf<Rect?>(null) }
    var claudePicked by remember(hub) { mutableStateOf<String?>(null) }
    var codexPicked by remember(hub) { mutableStateOf<String?>(null) }
    var box by remember { mutableStateOf(ChatDefaults.typed.let { TextFieldValue(it, TextRange(it.length)) }) }
    var agent by remember {
        mutableStateOf(remembered.engine(EngineLead.first(hub.claude, hub.codex), EngineLead.hasClaude(hub.claude), hub.codex?.present == true))
    }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var pageFor by remember { mutableStateOf<PageFor?>(null) }
    var asked by remember { mutableStateOf<DeskIncidents.Asked?>(null) }
    var laterWords by remember { mutableStateOf<String?>(null) }
    var trustAsk by remember { mutableStateOf<TrustAsk?>(null) }
    var isolatedAsk by remember { mutableStateOf<IsolatedAsk?>(null) }
    var confirmingIsolated by remember { mutableStateOf(false) }
    val isolatedReadiness = rememberIsolatedReadiness(hub)
    // The box's files: the app's one set, so they stay when the form goes.
    val files = rememberStartFiles(shell, hub)

    // Everything below reads the states at the moment it's called.
    fun provider(): BackendInfo? = hub.backends.firstOrNull { it.ref == picks.providerId } ?: hub.backends.firstOrNull()
    fun ready(): AgentReady = AgentReady.of(hub.claude, hub.codex, hub.identity, hub.backends, opened)
    fun onCodex(): Boolean = hub.codex != null && ready().on(agent) == EngineKind.CODEX
    fun claudeMode(): String = claudePicked ?: ChatDefaults.startsIn(EngineKind.CLAUDE, hub, remembered)
    fun codexMode(): String = codexPicked ?: ChatDefaults.startsIn(EngineKind.CODEX, hub, remembered)
    fun modeNow(): String = if (onCodex()) codexMode() else claudeMode()
    /** The isolated ask that counts now: the person's, on Claude Code only. */
    fun isolatedNow(): IsolatedAsk? = if (onCodex()) null else isolatedAsk
    fun away(): Boolean = hub.reach.condition.let { it != ReachState.Open && it != ReachState.Unenrolled }
    fun project(): String {
        val p = chosenProject
        if (p == NEW || p == browserFolder || hub.workspaces.any { it.location == p }) return p
        return WorkspacePick.firstPick(hub.workspaces, null, null) ?: NEW
    }
    /** Whether the isolated ask that counts (if any) can take the start as it stands: no files and no new project with it. */
    fun isolatedTakes(): Boolean = isolatedNow()?.takes(hasFiles = files.any, isNewProject = project() == NEW) != false
    fun canStart(): Boolean = !busy && ready().any && (box.text.isNotBlank() || files.any) && files.allSet &&
        (project() != NEW || WorkspacePick.nameAllowed(newName)) && !away() && isolatedTakes()

    /**
     * Sends [asked] as a start: busy, the words on their way, and what success and failure do. On success the choices
     * are stored under [where]. A refusal with Claude Code's trust question, while the form is open, keeps the question.
     * The box's files are claimed and go with it (none with an isolated ask); any failure puts them back at once.
     */
    fun send(asked: ChatOrder, where: String) {
        val claimed: StartFiles.Claimed? = if (asked.isolated == null) files.claim() else null
        val req = asked.copy(documents = claimed?.uploads.orEmpty())
        busy = true
        error = null
        life.onTheirWay = req.firstWords
        Kernel.jobs.launch {
            val result = try {
                hub.begin(req)
            } catch (e: CancellationException) {
                claimed?.let(files::putBack)
                throw e
            } catch (e: Throwable) {
                Result.failure(e)
            }
            result.onSuccess { id ->
                if (req.engine == EngineKind.CODEX) ChatDefaults.storeCodex(storage, where, req.llm, req.depth, req.askMode)
                else ChatDefaults.store(storage, where, req.backendRef, req.llm, req.depth)
                box = TextFieldValue("")
                newName = ""
                ChatDefaults.typed = ""
                if (life.open) shell.started(server, id)
            }.onFailure { e ->
                claimed?.let(files::putBack)
                if (e is FolderTrustAsked && life.open) {
                    trustAsk = TrustAsk(e, req, where)
                } else {
                    error = e.message ?: ""
                    if (!life.open) shell.say(e.message ?: "")
                }
            }
            life.onTheirWay = null
            busy = false
        }
    }

    /** Where the start's folder is or would be: the project's path, or for a new one the path it would get. */
    fun whereNow(): String {
        val proj = project()
        return if (proj == NEW) (hub.workspacesRoot ?: "~").trimEnd('/') + "/" + newName.trim() else proj
    }

    /** Sends the start as the form stands, with [isolated] as the order's isolated ask. */
    fun sendNow(isolated: IsolatedAsk?) {
        if (!canStart() || busy) return
        val codex = onCodex()
        val proj = project()
        val name = newName.trim()
        val req = ChatOrder(
            workspacePath = if (proj == NEW) null else proj,
            createWorkspace = if (proj == NEW) name else null,
            firstWords = box.text,
            backendRef = if (codex) null else provider()?.ref,
            llm = if (codex) picks.codexModel else picks.choice?.setTo,
            askMode = if (codex) codexMode() else claudeMode(),
            engine = if (codex) EngineKind.CODEX else EngineKind.CLAUDE,
            depth = if (codex) picks.codexEffort else picks.effort.takeIf { ClaudeEffort.offered(provider()) },
            isolated = if (codex) null else isolated,
        )
        send(req, whereNow())
    }

    /** Start and Enter: with the isolated ask on, the confirm first; else the start as today. */
    fun start() {
        if (!canStart() || busy) return
        if (isolatedNow() != null) confirmingIsolated = true else sendNow(null)
    }

    /** Yes on the isolated confirm: the start as Start sends it, with the ask. */
    fun startIsolated() {
        confirmingIsolated = false
        val ask = isolatedNow() ?: return
        sendNow(ask)
    }

    /** Yes to the trust question: the asked request again, trusting the folder first. */
    fun trustAndStart() {
        val t = trustAsk ?: return
        trustAsk = null
        if (busy) return
        send(t.question.yes(t.sent), t.where)
    }

    fun pickMode(m: String) {
        if (onCodex()) {
            codexPicked = m
            return
        }
        if (m == claudeMode()) return
        if (m == AUTO || m == BYPASS) {
            val incident = DeskIncidents.next()
            if (incident != null) asked = DeskIncidents.Asked(m, incident)
            else if (m == AUTO) claudePicked = m
            return
        }
        claudePicked = m
    }

    /** Puts the open picker away; the focus goes back to its control. */
    fun closePicker() {
        focusBackTo = pickerOpen
        pickerOpen = null
    }

    LaunchedEffect(focusBackTo) {
        val back = focusBackTo ?: return@LaunchedEffect
        runCatching {
            when (back) {
                PickerOpen.Model -> modelFocus
                PickerOpen.Effort -> effortFocus
                PickerOpen.Codex -> codexFocus
            }.requestFocus()
        }
        focusBackTo = null
    }

    DisposableEffect(Unit) {
        onDispose {
            life.open = false
            ChatDefaults.typed = life.onTheirWay ?: box.text
        }
    }

    val boxFocus = remember { FocusRequester() }
    val slash = rememberStartSlash(hub, project().takeIf { it != NEW }, box.text, offered = !onCodex()) { words ->
        box = TextFieldValue(words, TextRange(words.length))
        // A pick with the pointer mustn't take the keyboard out of the box.
        runCatching { boxFocus.requestFocus() }
    }
    LaunchedEffect(pageFor) {
        if (pageFor == null) {
            delay(50)
            runCatching { boxFocus.requestFocus() }
        }
    }

    Box(modifier.testTag(PANE_TAG)) {
        val page = pageFor
        if (page != null) {
            FolderPage(
                hub = hub,
                project = project(),
                newName = newName,
                offersNew = page == PageFor.Project && isolatedNow() == null,
                onPick = { path ->
                    if (page == PageFor.ExtraFolder) {
                        isolatedAsk = isolatedAsk?.withFolder(path)
                    } else {
                        chosenProject = path
                        browserFolder = path
                    }
                    pageFor = null
                },
                onName = { name ->
                    if (page == PageFor.Project) {
                        newName = name
                        chosenProject = NEW
                    }
                    pageFor = null
                },
                onBack = { pageFor = null },
            )
        } else {
            val ready = ready()
            val codex = onCodex()
            val account = hub.identity
            val subscriptionStops = account.stopsNewChats(opened) && !codex
            val project = project()
            val can = canStart()
            val mode = modeNow()
            val isolatedOn = isolatedNow() != null
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (onBack != null) Capsule(Ui.go_previous.text(), onBack, kind = CapsuleKind.Faint, height = 32.dp)
                FrostedCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Ribbon(Ui.fresh_chat.text(), Modifier.semantics { heading() })
                        // One child of the card, so a list or strip that draws nothing adds no gap.
                        Column {
                            StartSlashList(slash)
                            AskArea(
                                value = box,
                                onChange = { box = it },
                                placeholder = (if (codex) Ui.engine_request_fresh_cue else Ui.request_fresh_cue).text(),
                                focus = boxFocus,
                                onKeyFirst = { e ->
                                    slash.key(e) || (e.type == KeyEventType.KeyDown && e.key == Key.V && e.isCtrlPressed &&
                                        isolatedNow() == null && files.pastePicture())
                                },
                                onEnter = { shift ->
                                    when (EnterKeys.decide(EnterKey.DEFAULT, shift, canStart())) {
                                        EnterDoes.Send -> start()
                                        EnterDoes.NewLine -> {
                                            val v = box
                                            val s = v.selection.min
                                            val e = v.selection.max
                                            box = TextFieldValue(v.text.substring(0, s) + "\n" + v.text.substring(e), TextRange(s + 1))
                                        }
                                        EnterDoes.Nothing -> Unit
                                    }
                                },
                            )
                            if (files.any) Spacer(Modifier.height(8.dp))
                            StartFilesStrip(files)
                        }
                        if (ready.choice) {
                            Titled(Ui.session_sheet_agent.text()) {
                                Flow {
                                    WordPill(Ui.anthropic_agent.text(), chosen = !codex, enabled = ready.claudeReady) {
                                        agent = EngineKind.CLAUDE
                                        error = null
                                    }
                                    WordPill(Ui.engine_worker_codex.text(), chosen = codex, enabled = ready.codexReady) {
                                        agent = EngineKind.CODEX
                                        error = null
                                    }
                                }
                            }
                        }
                        for (reason in ready.reasons(subscriptionSays = subscriptionStops)) {
                            Prose(ready.words(DesktopStrings, reason, hub.computer.name), style = Lettering.fine, color = Hue.textMuted)
                        }
                        if (!ready.any) {
                            Prose(Ui.ns_no_agent_ready.format(hub.computer.name), style = Lettering.fine, color = Hue.caution)
                        }
                        Titled(Ui.workspace.text()) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                val shown = when {
                                    project != NEW -> WorkspacePick.homeShort(project)
                                    newName.isNotBlank() -> newName
                                    else -> Ui.starter_no_workspace.text()
                                }
                                Prose(shown, Modifier.weight(1f), style = Lettering.codeSmall, color = Hue.text, maxLines = 2)
                                Spacer(Modifier.width(8.dp))
                                Capsule(Ui.starter_alter.text(), { pageFor = PageFor.Project }, kind = CapsuleKind.Faint, height = 30.dp)
                            }
                            if (project == NEW && newName.isNotBlank()) {
                                Spacer(Modifier.height(4.dp))
                                Prose(
                                    Ui.fresh_workspace_creates.format(rootShort(hub.workspacesRoot) + "/" + newName.trim()),
                                    style = Lettering.codeSmall, color = Hue.textDim, maxLines = 2,
                                )
                            }
                        }
                        if (!codex) {
                            IsolatedStartPart(
                                ask = isolatedAsk,
                                readiness = isolatedReadiness,
                                onAsk = {
                                    isolatedAsk = it
                                    error = null
                                },
                                onAddFolder = { pageFor = PageFor.ExtraFolder },
                                hasFiles = files.any,
                                isNewProject = project == NEW,
                            )
                        }
                        Flow {
                            val modelWord = DesktopStrings.text(Str.llm)
                            if (codex) {
                                val shown = codexLlmName(picks.codexModels, picks.codexModel, DesktopStrings.text(Str.effort_default)) +
                                    (picks.codexEffort?.let { " " + effortName(it) } ?: "")
                                ChoiceOpener(modelWord, shown, codexFocus, onBounds = { codexBounds = it }) { pickerOpen = PickerOpen.Codex }
                            } else {
                                val shown = picks.choice?.let { LlmCatalog.caption(it, picks.options) } ?: DesktopStrings.text(Str.effort_default)
                                ChoiceOpener(modelWord, shown, modelFocus, onBounds = { modelBounds = it }) { pickerOpen = PickerOpen.Model }
                                if (ClaudeEffort.offered(provider())) {
                                    ChoiceOpener(
                                        DesktopStrings.text(Str.effort), claudeEffortTitle(picks.effort), effortFocus,
                                        onBounds = { effortBounds = it },
                                    ) {
                                        pickerOpen = PickerOpen.Effort
                                    }
                                }
                            }
                        }
                        if (!isolatedOn) Titled(Ui.level.text()) {
                            val modes = if (codex) EngineKind.CODEX_SANDBOXES else ChatDefaults.START_MODES + BYPASS
                            Flow {
                                for (m in modes) WordPill(paneModeTitle(m), chosen = m == mode, enabled = true) { pickMode(m) }
                            }
                            Spacer(Modifier.height(6.dp))
                            Prose(
                                paneModeLine(mode), style = Lettering.fine,
                                color = when (mode) {
                                    BYPASS -> Hue.alarm
                                    AUTO -> Hue.caution
                                    else -> Hue.textMuted
                                },
                            )
                        }
                        if (subscriptionStops) {
                            val inUse = provider()
                            val why = whyWords(account, hub.computer.name, opened)
                            val healthy = hub.backends.sparePick(account, null, opened)
                            val onSubscription = inUse == null || inUse.shipped
                            val words = when {
                                healthy == null -> Ui.fresh_chat_put_backend.format(why)
                                !onSubscription -> Ui.fresh_chat_runs_on.format(why, inUse?.name ?: healthy.name)
                                else -> Ui.fresh_chat_reason.format(why)
                            }
                            Prose(words, style = Lettering.fine, color = if (onSubscription) Hue.caution else Hue.textMuted)
                        }
                        if (away()) Prose(Ui.begin_computer_absent.text(), style = Lettering.fine, color = Hue.textMuted)
                        error?.takeIf { it.isNotEmpty() }?.let {
                            Prose(it, Modifier.semantics { liveRegion = LiveRegionMode.Assertive }, style = Lettering.fine, color = Hue.alarm)
                        }
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (!isolatedOn) {
                                StartFilesButton(files)
                                Spacer(Modifier.weight(1f))
                            }
                            Capsule(Ui.abort.text(), { shell.newSession = false }, kind = CapsuleKind.Faint)
                            Capsule(
                                (if (busy) Ui.booting else Ui.begin).text(),
                                { start() },
                                modifier = if (can && !isolatedOn && box.text.isNotBlank()) SharedUi.platform.input.messageMenu(Modifier, LaterWords.startLater(), {}, { laterWords = box.text })
                                else Modifier,
                                kind = CapsuleKind.Main,
                                enabled = can || busy,
                            )
                        }
                    }
                }
            }
        }

        pickerOpen?.let { open ->
            PickerLayer(onClose = ::closePicker) {
                when (open) {
                    PickerOpen.Model -> LlmPicker(
                        providers = hub.backends,
                        lists = picks.lists,
                        loading = picks.loading,
                        providerId = picks.providerId,
                        model = picks.choice?.setTo,
                        weeks = hub.allowance.perLlm,
                        now = opened,
                        providerTrail = { null },
                        onPick = { providerId, model ->
                            picks.pick(providerId, model)
                            closePicker()
                        },
                        onDismiss = ::closePicker,
                        forNewSession = true,
                        under = modelBounds?.let { MenuAnchor.Under(it) },
                    )
                    PickerOpen.Effort -> EffortSheet(
                        picks.effort,
                        onPick = {
                            picks.effort = it
                            closePicker()
                        },
                        onDismiss = ::closePicker,
                        under = effortBounds?.let { MenuAnchor.Under(it) },
                    )
                    PickerOpen.Codex -> CodexLlmSheet(
                        picks.codexModels, picks.codexNote, picks.codexModel, picks.codexEffort, withEffort = true,
                        onDone = { model, effort ->
                            picks.codexModel = model
                            picks.codexEffort = effort
                            closePicker()
                        },
                        onDismiss = ::closePicker,
                        under = codexBounds?.let { MenuAnchor.Under(it) },
                    )
                }
            }
        }

        asked?.let { a ->
            ThinkTwice(
                a,
                onUse = {
                    claudePicked = a.mode
                    asked = null
                },
                onKeep = { asked = null },
            )
        }

        if (confirmingIsolated) {
            isolatedNow()?.let { ask ->
                IsolatedConfirm(whereNow(), ask, onYes = { startIsolated() }, onNo = { confirmingIsolated = false })
            }
        }

        trustAsk?.let { t ->
            FolderTrustCard(t.question.folder, t.question.words, onYes = { trustAndStart() }, onNo = { trustAsk = null })
        }

        laterWords?.let { words ->
            StartLaterSheet(
                hub,
                post = { whenJson ->
                    val proj = project()
                    val codex = onCodex()
                    val folder = if (proj == NEW) {
                        hub.createProject(newName.trim()).getOrElse { return@StartLaterSheet Result.failure(it) }
                    } else proj
                    val m = if (codex) codexMode() else claudeMode()
                    hub.addDeferredNewSession(
                        folder, if (codex) EngineKind.CODEX else EngineKind.CLAUDE, m, words, whenJson,
                        attachments = files.locations, confirmRun = !codex && m == BYPASS,
                    )
                },
                onSent = {
                    laterWords = null
                    files.claim()
                    box = TextFieldValue("")
                    newName = ""
                    ChatDefaults.typed = ""
                    shell.newSession = false
                },
                onDismiss = { laterWords = null },
            )
        }
    }
}

// ─── Pieces of the form ─────────────────────────────────────────────────────

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Flow(content: @Composable () -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { content() }
}

@Composable
private fun Titled(label: String, content: @Composable ColumnScope.() -> Unit) {
    Column {
        Prose(label.uppercase(), style = Lettering.caption, color = Hue.textDim, maxLines = 1)
        Spacer(Modifier.height(6.dp))
        content()
    }
}

@Composable
private fun WordPill(word: String, chosen: Boolean, enabled: Boolean, onClick: () -> Unit) {
    Capsule(
        word, onClick, Modifier.semantics { selected = chosen },
        kind = if (chosen) CapsuleKind.Main else CapsuleKind.Faint, height = 32.dp, enabled = enabled,
    )
}

/**
 * A control that opens a picker: [heading] above it and [value] on it, in the form's pills; a reader hears both.
 * [focus] lets the focus come back to it when its picker goes. [onBounds] gets the button's bounds in the window each
 * time it's placed, and null once it's gone, so its picker can open under it.
 */
@Composable
private fun ChoiceOpener(heading: String, value: String, focus: FocusRequester, onBounds: (Rect?) -> Unit, onClick: () -> Unit) {
    val reportBounds by rememberUpdatedState(onBounds)
    DisposableEffect(Unit) { onDispose { reportBounds(null) } }
    Titled(heading) {
        Capsule(
            value, onClick,
            Modifier
                .onGloballyPositioned { reportBounds(it.boundsInWindow()) }
                .focusRequester(focus)
                .semantics { contentDescription = "$heading, $value" },
            kind = CapsuleKind.Faint, height = 32.dp,
        )
    }
}

/** Holds one open picker over the form: Escape, or a click outside, puts it away. */
@Composable
private fun PickerLayer(onClose: () -> Unit, content: @Composable () -> Unit) {
    val keys = remember { FocusRequester() }
    Modal(onClose) {
        Box(
            Modifier
                .onPreviewKeyEvent { e ->
                    if (e.key != Key.Escape) return@onPreviewKeyEvent false
                    if (e.type == KeyEventType.KeyDown) onClose()
                    true
                }
                .focusRequester(keys)
                .focusable(),
        ) { content() }
    }
    LaunchedEffect(Unit) { runCatching { keys.requestFocus() } }
}

/** The prompt box. [onKeyFirst] gets each key on its way in (true: used up), before Enter is taken by [onEnter]. */
@Composable
private fun AskArea(
    value: TextFieldValue, onChange: (TextFieldValue) -> Unit, placeholder: String, focus: FocusRequester,
    onKeyFirst: (KeyEvent) -> Boolean, onEnter: (Boolean) -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(14.dp)
    val description = Ui.request.text()
    BasicTextField(
        value = value,
        onValueChange = onChange,
        modifier = Modifier.fillMaxWidth()
            .focusRequester(focus)
            .onFocusChanged { focused = it.isFocused }
            .onPreviewKeyEvent { e ->
                if (onKeyFirst(e)) return@onPreviewKeyEvent true
                if (!isEnter(e)) return@onPreviewKeyEvent false
                if (e.type == KeyEventType.KeyDown) onEnter(e.isShiftPressed)
                true
            }
            .semantics { contentDescription = description },
        textStyle = Lettering.main.copy(color = Hue.text),
        cursorBrush = SolidColor(Hue.highlight),
        minLines = 3,
        maxLines = 8,
        decorationBox = { inner ->
            Box(
                Modifier.fillMaxWidth().clip(shape).background(Hue.ground800.copy(alpha = 0.6f))
                    .border(1.dp, if (focused) Hue.highlightDim else Hue.text.copy(alpha = 0.1f), shape)
                    .padding(horizontal = 14.dp, vertical = 12.dp),
            ) {
                if (value.text.isEmpty()) Prose(placeholder, style = Lettering.main, color = Hue.textDim, maxLines = 2)
                inner()
            }
        },
    )
}

@Composable
private fun ThinkTwice(a: DeskIncidents.Asked, onUse: () -> Unit, onKeep: () -> Unit) {
    val keep = remember { FocusRequester() }
    val bypass = a.mode == BYPASS
    Modal(onKeep) {
        Prose(
            (if (bypass) Ui.caution_kicker_bypass else Ui.caution_kicker_auto).text().uppercase(),
            style = Lettering.caption, color = if (bypass) Hue.alarm else Hue.caution,
        )
        Spacer(Modifier.height(8.dp))
        Prose(a.incident.heading, Modifier.semantics { heading() }, style = Lettering.banner)
        Spacer(Modifier.height(8.dp))
        Prose(a.incident.happened, style = Lettering.fine, color = Hue.textMuted)
        Spacer(Modifier.height(8.dp))
        Prose(Ui.caution_ai_mistakes.text(), style = Lettering.fine, color = Hue.text)
        Spacer(Modifier.height(18.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End)) {
            Capsule((if (bypass) Ui.caution_employ_bypass else Ui.caution_employ_auto).text(), onUse, kind = CapsuleKind.Faint)
            Capsule(Ui.caution_retain.text(), onKeep, Modifier.focusRequester(keep), kind = CapsuleKind.Main)
        }
    }
    LaunchedEffect(a) { runCatching { keep.requestFocus() } }
}

// ─── The folder page ────────────────────────────────────────────────────────

@Composable
private fun FolderPage(hub: Station, project: String, newName: String, offersNew: Boolean, onPick: (String) -> Unit, onName: (String) -> Unit, onBack: () -> Unit) {
    var browserAt by remember { mutableStateOf<String?>(null) }
    var naming by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 16.dp)) {
        val at = browserAt
        when {
            at != null -> FolderBrowser(hub, at, project, onPick, onBack = { browserAt = null })
            naming -> NewWorkspaceForm(hub.workspacesRoot, newName, onName, onBack = { naming = false })
            else -> ProjectList(
                hub, project, offersNew, onPick, onName,
                onNaming = { naming = true },
                onBrowse = { browserAt = it },
                onBack = onBack,
            )
        }
    }
}

@Composable
private fun PageTop(title: String, onBack: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Capsule(Ui.go_previous.text(), onBack, kind = CapsuleKind.Faint, height = 32.dp)
        Spacer(Modifier.width(10.dp))
        Prose(title, Modifier.semantics { heading() }, style = Lettering.banner, maxLines = 1)
    }
    Spacer(Modifier.height(10.dp))
}

/** A row the project list can put before the projects. */
private sealed class Leading(val key: String) {
    /** New project, [under] drawn beneath it; a click picks [name] when there is one, else starts naming. */
    class Fresh(val under: String, val name: String?) : Leading("lead:new")

    /** Choose a folder, [under] drawn beneath it; a click opens the browser at [startAt]. */
    class Browse(val under: String, val startAt: String) : Leading("lead:browse")
}

/**
 * The rows before the projects for the search words [query], given what the search [hits].
 * [current] is the form's project (or [NEW]); [root] the projects folder. Without [offersNew] there's no New project row.
 */
private fun leadingRows(
    query: String, hits: List<Workspace>, projects: List<Workspace>, root: String?, current: String, offersNew: Boolean,
): List<Leading> {
    val asked = query.trim()
    val nothingAsked = asked.isEmpty()
    val pathLike = asked.startsWith("/") || asked.startsWith("~")
    val out = ArrayList<Leading>(2)

    if (offersNew && (nothingAsked || hits.isEmpty())) {
        val shownRoot = rootShort(root)
        val asFolder = WorkspacePick.toName(query)
        val free = asFolder.isNotEmpty() && WorkspacePick.nameAllowed(asFolder) &&
            projects.none { it.name.equals(asFolder, ignoreCase = true) }
        out += if (free) Leading.Fresh("$shownRoot/$asFolder", asFolder)
        else Leading.Fresh(Ui.starter_fresh_workspace_in.format(shownRoot), null)
    }
    if (nothingAsked || pathLike) {
        out += when {
            pathLike -> Leading.Browse(asked, asked)
            current != NEW -> Leading.Browse(Ui.ns_browse_sub.text(), "$current/")
            else -> Leading.Browse(Ui.ns_browse_sub.text(), "~/")
        }
    }
    return out
}

@Composable
private fun ColumnScope.ProjectList(
    hub: Station, project: String, offersNew: Boolean, onPick: (String) -> Unit, onName: (String) -> Unit,
    onNaming: () -> Unit, onBrowse: (String) -> Unit, onBack: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    PageTop(Ui.workspace.text(), onBack)
    SearchBox(query, { query = it }, Ui.starter_find_workspaces.text(), { false })
    Spacer(Modifier.height(6.dp))

    val projects = hub.workspaces
    val searching = query.isNotBlank()
    val hits = if (searching) WorkspacePick.seek(projects, query) else emptyList()
    val leading = leadingRows(query, hits, projects, hub.workspacesRoot, project, offersNew)

    LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(bottom = 8.dp)) {
        for (row in leading) {
            item(key = row.key) {
                when (row) {
                    is Leading.Fresh -> ListEntry(Ui.fresh_workspace.text(), row.under, chosen = false) {
                        val name = row.name
                        if (name != null) onName(name) else onNaming()
                    }
                    is Leading.Browse -> ListEntry(Ui.ns_browse.text(), row.under, chosen = false) { onBrowse(row.startAt) }
                }
            }
        }
        if (!searching) {
            WorkspacePick.bands(projects, hub.workspacesRoot).forEachIndexed { gi, g ->
                item(key = "g:$gi:${g.category}:${g.caption}") {
                    val label = when (g.category) {
                        WorkspacePick.Sort.Latest -> Ui.starter_lately.text()
                        WorkspacePick.Sort.Checkouts -> Ui.starter_worktrees.format(g.caption ?: "")
                        else -> g.caption ?: ""
                    }
                    Prose(
                        label.uppercase(),
                        Modifier.padding(start = 10.dp, top = 14.dp, bottom = 4.dp).semantics { heading() },
                        style = Lettering.caption, color = Hue.textMuted, maxLines = 1,
                    )
                }
                for (p in g.workspaces) {
                    item(key = "p:$gi:${p.location}") {
                        ListEntry(p.name, WorkspacePick.homeShort(p.location), chosen = p.location == project) { onPick(p.location) }
                    }
                }
            }
        } else {
            if (hits.isEmpty()) {
                item(key = "nomatch") {
                    Prose(
                        Ui.starter_no_match.format(query.trim()),
                        Modifier.padding(horizontal = 10.dp, vertical = 14.dp),
                        style = Lettering.fine, color = Hue.textDim,
                    )
                }
            }
            for (p in hits) {
                item(key = "f:${p.location}") {
                    ListEntry(p.name, WorkspacePick.homeShort(p.location), chosen = p.location == project) { onPick(p.location) }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ListEntry(name: String, sub: String?, chosen: Boolean, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(12.dp)
    val click by rememberUpdatedState(onClick)
    Column(
        Modifier.fillMaxWidth()
            .heightIn(min = 44.dp)
            .clip(shape)
            .background(
                when {
                    chosen -> Hue.highlight.copy(alpha = 0.1f)
                    hovered -> Hue.text.copy(alpha = 0.05f)
                    else -> Color.Transparent
                },
            )
            .then(if (focused) Modifier.border(1.dp, Hue.text, shape) else Modifier)
            .pointerHoverIcon(PointerIcon.Hand)
            .semantics { selected = chosen }
            .onFocusChanged { focused = it.isFocused }
            .onPreviewKeyEvent { e ->
                if (!isEnter(e)) return@onPreviewKeyEvent false
                if (e.type == KeyEventType.KeyDown) click()
                true
            }
            .hoverable(interaction)
            .clickable(interactionSource = interaction, indication = null, role = Role.Button) { click() }
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Prose(name, style = Lettering.main, color = if (chosen) Hue.highlight else Hue.text, maxLines = 1)
        if (sub != null) Prose(sub, style = Lettering.codeSmall, color = Hue.textDim, maxLines = 1)
    }
}

@Composable
private fun ShortBox(
    value: String, onChange: (String) -> Unit, label: String, error: Boolean, onEnter: () -> Unit, modifier: Modifier = Modifier,
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(10.dp)
    BasicTextField(
        value = value,
        onValueChange = onChange,
        modifier = modifier.fillMaxWidth()
            .onFocusChanged { focused = it.isFocused }
            .onPreviewKeyEvent { e ->
                if (isEnter(e) && e.type == KeyEventType.KeyDown) {
                    onEnter()
                    true
                } else false
            }
            .semantics { contentDescription = label },
        singleLine = true,
        textStyle = Lettering.code.copy(color = Hue.text),
        cursorBrush = SolidColor(Hue.highlight),
        decorationBox = { inner ->
            Box(
                Modifier.fillMaxWidth().clip(shape).background(Hue.ground900.copy(alpha = 0.9f))
                    .border(1.dp, if (error) Hue.alarm else if (focused) Hue.highlightDim else Hue.rule, shape)
                    .padding(horizontal = 12.dp, vertical = 11.dp),
            ) {
                if (value.isEmpty()) Prose(label, style = Lettering.code, color = Hue.textDim, maxLines = 1)
                inner()
            }
        },
    )
}

@Composable
private fun NewWorkspaceForm(root: String?, earlierName: String, onName: (String) -> Unit, onBack: () -> Unit) {
    var name by remember { mutableStateOf(earlierName) }
    val focus = remember { FocusRequester() }
    val valid = WorkspacePick.nameAllowed(name)
    val inError = name.isNotEmpty() && !valid
    PageTop(Ui.fresh_workspace.text(), onBack)
    Prose(Ui.starter_naming_it.text(), style = Lettering.fine, color = Hue.textMuted)
    Spacer(Modifier.height(8.dp))
    ShortBox(
        name, { name = it.replace(' ', '-') }, Ui.fresh_workspace_cue.text(), inError,
        onEnter = { if (WorkspacePick.nameAllowed(name)) onName(name.trim()) },
        modifier = Modifier.focusRequester(focus),
    )
    Spacer(Modifier.height(8.dp))
    if (inError) {
        Prose(Ui.fresh_workspace_malformed.text(), style = Lettering.codeSmall, color = Hue.alarm)
    } else {
        val shown = name.trim().ifEmpty { Ui.fresh_workspace_cue.text() }
        Prose(Ui.fresh_workspace_creates.format(rootShort(root) + "/" + shown), style = Lettering.codeSmall, color = Hue.textDim)
    }
    Spacer(Modifier.height(14.dp))
    Capsule(Ui.starter_employ_naming.text(), { if (WorkspacePick.nameAllowed(name)) onName(name.trim()) }, kind = CapsuleKind.Main, enabled = valid)
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
}

/**
 * One request the browser wants answered: list [dir] (hidden folders when [withHidden]). [waitFirst]: it came from
 * typing, so it waits 250 ms before going out. A new instance replaces the one before it, even if equal.
 */
private class FolderAsk(val dir: String, val withHidden: Boolean, val waitFirst: Boolean)

/** What came back last: a listing with the folder it was asked for, or a failure's words. */
private sealed class FolderReply {
    class Listed(val dir: String, val folders: Folders) : FolderReply()
    class Failed(val words: String) : FolderReply()
}

@Composable
private fun ColumnScope.FolderBrowser(hub: Station, openedAt: String, project: String, onPick: (String) -> Unit, onBack: () -> Unit) {
    var pathWords by remember { mutableStateOf(openedAt) }
    var ask by remember { mutableStateOf(FolderAsk(FolderPick.split(openedAt).first, withHidden = false, waitFirst = false)) }
    var reply by remember { mutableStateOf<FolderReply?>(null) }

    // Each new ask cancels the one before it, so an older answer is never kept.
    LaunchedEffect(ask) {
        val asking = ask
        if (asking.waitFirst) delay(250)
        val result = try {
            hub.folders(asking.dir, asking.withHidden)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Result.failure(e)
        }
        reply = result.fold({ FolderReply.Listed(asking.dir, it) }, { FolderReply.Failed(it.message ?: "") })
    }

    val (dir, nameStart) = FolderPick.split(pathWords)
    val failure = (reply as? FolderReply.Failed)?.words
    val current = (reply as? FolderReply.Listed)?.takeIf { it.dir == dir }?.folders
    // The listing's own user folder (its third part), for drawing paths with `~`.
    val userDir = current?.let { (_, _, mine) -> mine }
    val shown = current?.let { FolderPick.matching(it.folders, nameStart) }.orEmpty()
    val use = current?.let { FolderPick.chosen(it, nameStart) }

    fun typeInto(words: String) {
        pathWords = words
        val wanted = FolderPick.split(words).first
        if (wanted != ask.dir) ask = FolderAsk(wanted, ask.withHidden, waitFirst = true)
    }
    fun goInto(path: String) {
        val words = FolderPick.field(path, userDir)
        pathWords = words
        ask = FolderAsk(FolderPick.split(words).first, ask.withHidden, waitFirst = false)
    }
    fun flipHidden() {
        ask = FolderAsk(FolderPick.split(pathWords).first, !ask.withHidden, waitFirst = false)
    }

    PageTop(Ui.ns_folder_title.text(), onBack)
    ShortBox(pathWords, ::typeInto, Ui.ns_folder_path.text(), error = false, onEnter = { use?.let(onPick) })
    failure?.let {
        Spacer(Modifier.height(6.dp))
        Prose(it, style = Lettering.fine, color = Hue.alarm)
    }
    Spacer(Modifier.height(6.dp))
    WordPill(Ui.ns_folder_hidden.text(), chosen = ask.withHidden, enabled = true, onClick = ::flipHidden)
    Spacer(Modifier.height(6.dp))
    LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
        if (current == null) {
            if (failure == null) item(key = "loading") { DimNote(Ui.pulling.text()) }
        } else {
            val parent = current.parent
            if (parent != null && nameStart.isEmpty()) {
                item(key = "up") { ListEntry(Ui.parent_folder.text(), FolderPick.tilde(parent, userDir), chosen = false) { goInto(parent) } }
            }
            for (f in shown) {
                item(key = "d:${f.path}") { ListEntry(f.name, null, chosen = f.path == project) { goInto(f.path) } }
            }
            if (shown.isEmpty()) {
                item(key = "empty") { DimNote(if (nameStart.isEmpty()) Ui.ns_folder_empty.text() else Ui.starter_no_match.format(nameStart)) }
            }
            if (current.truncated) {
                item(key = "truncated") { DimNote(Ui.ns_folder_truncated.format(current.folders.size, current.total)) }
            }
        }
    }
    Spacer(Modifier.height(6.dp))
    Prose(use?.let { FolderPick.tilde(it, userDir) } ?: " ", style = Lettering.codeSmall, color = Hue.textDim, maxLines = 1)
    Spacer(Modifier.height(6.dp))
    Capsule(
        use?.let { Ui.ns_use_folder.format(FolderPick.name(it)) } ?: Ui.ns_use_this_folder.text(),
        { use?.let(onPick) },
        kind = CapsuleKind.Main,
        enabled = use != null,
    )
}

@Composable
private fun DimNote(words: String) {
    Prose(words, Modifier.padding(10.dp), style = Lettering.fine, color = Hue.textDim)
}


package com.prudnikweb.hypernova.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.selectable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import com.prudnikweb.hypernova.data.AgentSettingRefused
import com.prudnikweb.hypernova.data.AgentSettingsFile
import com.prudnikweb.hypernova.data.AgentSettingsReply
import com.prudnikweb.hypernova.data.AgentSettingsTooOld
import com.prudnikweb.hypernova.data.providers.BackendWords
import com.prudnikweb.hypernova.ui.components.Button
import com.prudnikweb.hypernova.ui.components.Card
import com.prudnikweb.hypernova.data.ClaudeSettingsSummary
import com.prudnikweb.hypernova.data.CodexSettingsSummary
import com.prudnikweb.hypernova.data.AreYouSure
import com.prudnikweb.hypernova.data.EffortTable
import com.prudnikweb.hypernova.ui.components.Mark
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.ui.theme.Prose
import com.prudnikweb.hypernova.ui.components.ThinRule
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.ui.components.Emblem
import com.prudnikweb.hypernova.ui.components.KitScreen
import com.prudnikweb.hypernova.ui.components.ListRow
import com.prudnikweb.hypernova.ui.components.BusyLine
import com.prudnikweb.hypernova.ui.LocalAffirm
import androidx.compose.ui.platform.LocalContext
import com.prudnikweb.hypernova.ui.LocalFlash
import com.prudnikweb.hypernova.data.LoginExpiry
import com.prudnikweb.hypernova.ui.home.LoginExpiryClock
import com.prudnikweb.hypernova.ui.components.NavigatorRow
import com.prudnikweb.hypernova.ui.components.PopupSheet
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.ui.components.ScreenFrame
import com.prudnikweb.hypernova.ui.components.Ribbon
import com.prudnikweb.hypernova.data.SettingChoice
import com.prudnikweb.hypernova.data.SettingUndo
import com.prudnikweb.hypernova.data.ShownSetting
import androidx.annotation.StringRes
import com.prudnikweb.hypernova.ui.theme.Lettering
import com.prudnikweb.hypernova.ui.home.loginExpiryLine
import androidx.compose.ui.res.pluralStringResource
import com.prudnikweb.hypernova.ui.components.screenBottom
import com.prudnikweb.hypernova.ui.components.screenPadding
import androidx.compose.ui.res.stringResource

// ─── The contract's words ───────────────────────────────────────────────────

/** The key of an agent's default model in either agent's file. */
internal const val MODEL = "model"

private const val EFFORT = "effortLevel"
private const val EFFORT_PREFIX = "modelSettings."
private const val EFFORT_SUFFIX = ".effortLevel"
private const val MODE = "permissions.defaultMode"
private const val APPROVAL = "approval_policy"

/** A key's label and its line (two string ids), or null for a key with no words of its own. */
internal fun settingWords(key: String): Pair<Int, Int>? = when (key) {
    EFFORT -> R.string.as_k_effort to R.string.as_k_effort_body
    MODE -> R.string.as_k_mode to R.string.as_k_mode_body
    "showThinkingSummaries" -> R.string.as_k_thinking to R.string.as_k_thinking_body
    "autoDreamEnabled" -> R.string.as_k_dream to R.string.as_k_dream_body
    "includeCoAuthoredBy" -> R.string.as_k_coauthor to R.string.as_k_coauthor_body
    "autoUpdatesChannel" -> R.string.as_k_channel to R.string.as_k_channel_body
    "inputNeededNotifEnabled" -> R.string.as_k_input to R.string.as_k_input_body
    "agentPushNotifEnabled" -> R.string.as_k_agent_push to R.string.as_k_agent_push_body
    MODEL -> R.string.as_k_model to R.string.as_k_model_body
    "model_reasoning_effort" -> R.string.as_k_reasoning to R.string.as_k_reasoning_body
    APPROVAL -> R.string.as_k_approval to R.string.as_k_approval_body
    "sandbox_mode" -> R.string.as_k_sandbox to R.string.as_k_sandbox_body
    "web_search" -> R.string.as_k_web to R.string.as_k_web_body
    "personality" -> R.string.as_k_personality to R.string.as_k_personality_body
    else -> null
}

/** The model of a per-model effort key (`modelSettings.<model>.effortLevel`), else null. */
internal fun effortModelOf(key: String): String? {
    if (!key.startsWith(EFFORT_PREFIX) || !key.endsWith(EFFORT_SUFFIX)) return null
    if (key.length <= EFFORT_PREFIX.length + EFFORT_SUFFIX.length) return null
    return key.substring(EFFORT_PREFIX.length, key.length - EFFORT_SUFFIX.length)
}

/** A value in words, or null (shown as it is in the file). A per-model effort key counts as `effortLevel`. */
@StringRes
internal fun valueWord(key: String, value: String): Int? = when (if (effortModelOf(key) != null) EFFORT else key) {
    EFFORT, "model_reasoning_effort" -> when (value) {
        "none" -> R.string.as_v_none
        "minimal" -> R.string.as_v_minimal
        "low" -> R.string.as_v_low
        "medium" -> R.string.as_v_medium
        "high" -> R.string.as_v_high
        "xhigh" -> R.string.as_v_xhigh
        "max" -> R.string.as_v_max
        "ultra" -> R.string.as_v_ultra
        else -> null
    }
    MODE -> when (value) {
        "default", "manual" -> R.string.level_heading_standard
        "acceptEdits" -> R.string.level_heading_take
        "plan" -> R.string.level_heading_plan
        "auto" -> R.string.level_heading_auto
        "dontAsk" -> R.string.as_v_dont_ask
        "bypassPermissions" -> R.string.level_heading_bypass
        else -> null
    }
    "autoUpdatesChannel" -> when (value) {
        "latest" -> R.string.as_v_latest
        "stable" -> R.string.as_v_stable
        "rc" -> R.string.as_v_rc
        else -> null
    }
    APPROVAL -> when (value) {
        "untrusted" -> R.string.as_v_untrusted
        "on-failure" -> R.string.as_v_on_failure
        "on-request" -> R.string.as_v_on_request
        "never" -> R.string.as_v_never
        else -> null
    }
    "sandbox_mode" -> when (value) {
        "read-only" -> R.string.as_v_read_only
        "workspace-write" -> R.string.as_v_workspace_write
        "danger-full-access" -> R.string.as_v_full_access
        else -> null
    }
    "web_search" -> when (value) {
        "disabled" -> R.string.as_v_disabled
        "cached" -> R.string.as_v_cached
        "indexed" -> R.string.as_v_indexed
        "live" -> R.string.as_v_live
        else -> null
    }
    "personality" -> when (value) {
        "none" -> R.string.as_v_none
        "friendly" -> R.string.as_v_friendly
        "pragmatic" -> R.string.as_v_pragmatic
        else -> null
    }
    else -> null
}

/** When a change to [key] reaches the agent, or null. */
@StringRes
internal fun whenWords(key: String): Int? = when {
    effortModelOf(key) != null -> R.string.as_when_effort
    key == MODE -> R.string.as_when_new_sessions
    key == "showThinkingSummaries" -> R.string.as_when_maybe_new_session
    key == "autoUpdatesChannel" -> R.string.as_when_next_update
    key == MODEL || key == "model_reasoning_effort" || key == "web_search" -> R.string.as_when_new_threads
    key == APPROVAL -> R.string.as_when_new_threads_unchosen
    key == "sandbox_mode" -> R.string.as_when_new_threads_everywhere
    else -> null
}

/** What a value does, in a line, or null. */
@StringRes
internal fun valueLine(key: String, value: String): Int? = when (key) {
    MODE -> when (value) {
        "plan" -> R.string.as_l_plan
        "default", "manual" -> R.string.as_l_default
        "dontAsk" -> R.string.as_l_dont_ask
        "acceptEdits" -> R.string.as_l_accept
        "auto" -> R.string.as_l_auto
        else -> null
    }
    "autoUpdatesChannel" -> when (value) {
        "latest" -> R.string.as_l_latest
        "stable" -> R.string.as_l_stable
        else -> null
    }
    APPROVAL -> if (value == "on-request") R.string.as_l_on_request else null
    "sandbox_mode" -> when (value) {
        "read-only" -> R.string.as_l_read_only
        "workspace-write" -> R.string.as_l_workspace_write
        else -> null
    }
    else -> null
}

/** The default model when the file doesn't say. */
@StringRes
internal fun agentDefault(codex: Boolean): Int = if (codex) R.string.as_dm_codex_default else R.string.as_dm_claude_default

/** When a change to the default model reaches the agent. */
@StringRes
internal fun modelWhenWords(codex: Boolean): Int = if (codex) R.string.as_when_new_threads else R.string.as_when_new_sessions

// ─── Words of a shown value and a key ───────────────────────────────────────

/** A shown value in words. */
@Composable
private fun asShown(v: ShownSetting): String = when {
    v.state == ShownSetting.UNSET -> stringResource(R.string.as_not_set)
    v.state == ShownSetting.UNRECOGNISED -> stringResource(R.string.as_unrecognised)
    v.on != null -> stringResource(if (v.on == true) R.string.as_on else R.string.as_off)
    else -> v.text?.let { t -> valueWord(v.key, t)?.let { stringResource(it) } ?: t } ?: ""
}

/** A value's colour. */
private fun shownColor(v: ShownSetting): Color = when (v.state) {
    ShownSetting.UNRECOGNISED -> Hue.caution
    ShownSetting.UNSET -> Hue.textDim
    else -> Hue.text
}

/** A key's label: its own words; else for a per-model effort key, the effort of [name] (or the key's model); else the key. */
@Composable
private fun asLabel(key: String, name: String? = null): String {
    settingWords(key)?.let { return stringResource(it.first) }
    val model = effortModelOf(key) ?: return key
    return stringResource(R.string.as_effort_of, name ?: model)
}

/** A key's line, or null. */
@Composable
private fun asLine(key: String): String? = settingWords(key)?.let { stringResource(it.second) }

/** What can be changed, by key, in order: the file's own, then each changeable effort row's key with the effort choices. */
private fun editableOf(file: AgentSettingsFile?, tooOld: Boolean): Map<String, List<SettingChoice>> {
    if (file == null || tooOld) return emptyMap()
    val out = LinkedHashMap<String, List<SettingChoice>>()
    for (e in file.editable) out[e.key] = e.choices
    file.effort?.let { table -> for (row in table.rows) if (row.editable) out[row.shown.key] = table.choices }
    return out
}

private fun notSet(key: String) = ShownSetting(key, ShownSetting.UNSET, null, null)

// ─── The screen ─────────────────────────────────────────────────────────────

@Composable
fun AgentSettingsScreen(
    hub: Station,
    agent: String,
    onBack: () -> Unit,
    onMcp: () -> Unit = {},
    onPlugins: () -> Unit = {},
    onSkills: () -> Unit = {},
    onEnv: () -> Unit = {},
    onJson: () -> Unit = {},
    onRules: () -> Unit = {},
    onAll: () -> Unit = {},
) {
    val codex = agent == AgentSettingsReply.CODEX
    val server = hub.computer.name
    val context = LocalContext.current
    val toast = LocalFlash.current
    val confirm = LocalAffirm.current
    val scope = rememberCoroutineScope()

    var attempt by remember { mutableIntStateOf(0) }
    var answer by remember { mutableStateOf<Result<AgentSettingsReply>?>(null) }
    var openKey by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf<String?>(null) }
    var trouble by remember { mutableStateOf<Pair<String, String>?>(null) }
    var tooOld by remember { mutableStateOf(false) }

    val version = hub.agentSettingsVersion
    LaunchedEffect(hub, attempt, version) {
        // An answer already shown stays while the new one comes; only a missing or failed one turns into Loading.
        if (answer?.isSuccess != true) answer = null
        answer = hub.agentSettings()
    }

    val file: AgentSettingsFile? = answer?.getOrNull()?.of(agent)
    val failure: Throwable? = answer?.exceptionOrNull()
    val editable = editableOf(file, tooOld)
    val model: ShownSetting? = file?.let { f ->
        f.values.firstOrNull { it.key == MODEL } ?: if (f.state == AgentSettingsFile.MISSING && MODEL in editable) notSet(MODEL) else null
    }
    val effortKeys = file?.effort?.rows.orEmpty().map { it.shown.key }.toSet()
    val listed: List<ShownSetting> = when (file?.state) {
        AgentSettingsFile.OK -> file.values
        AgentSettingsFile.MISSING -> editable.keys.filter { it !in effortKeys }.map { notSet(it) }
        else -> emptyList()
    }
    val rows = listOfNotNull(model) + listed.filter { it.key != MODEL }
    val viewOnly = tooOld || (file != null && editable.isEmpty())

    fun readAgain() { attempt++ }

    fun askFirst(loosens: Boolean, what: String, line: String?, go: () -> Unit) {
        if (!loosens) {
            go()
            return
        }
        confirm(
            AreYouSure(
                heading = context.getString(R.string.as_loosen_title, server),
                mainText = if (line != null) context.getString(R.string.as_loosen_body, what, line) else context.getString(R.string.as_loosen_generic),
                intent = context.getString(R.string.as_loosen_action),
                risky = true,
                onYes = go,
            ),
        )
    }

    fun failedOn(key: String, e: Throwable) {
        if (e is AgentSettingsTooOld) tooOld = true
        val message = e.message
        trouble = key to (if (!message.isNullOrBlank()) message else context.getString(R.string.as_edit_err))
        if (e is AgentSettingRefused) readAgain()
    }

    fun save(key: String, choice: SettingChoice, expected: String?) {
        saving = key
        trouble = null
        scope.launch {
            hub.changeAgentSetting(agent, key, choice.wire, expected).fold(
                onSuccess = { change ->
                    if (change.changed) toast(context.getString(R.string.as_saved, server))
                    readAgain()
                },
                onFailure = { failedOn(key, it) },
            )
            saving = null
        }
    }

    fun undo(key: String, expected: String) {
        saving = key
        trouble = null
        scope.launch {
            hub.undoAgentSetting(agent, expected).fold(
                onSuccess = {
                    toast(context.getString(R.string.as_undone, server))
                    readAgain()
                },
                onFailure = { failedOn(key, it) },
            )
            saving = null
        }
    }

    fun openPicker(key: String) {
        trouble = null
        // The Default model reads the file again first, so a model a session saved since is the one ticked.
        if (key == MODEL) readAgain()
        openKey = key
    }

    KitScreen {
        ScreenFrame(
            sourceKey = "agent-settings:" + agent,
            title = stringResource(if (codex) R.string.as_title_codex else R.string.as_title_claude),
            subtitle = server,
            onBack = onBack,
        ) { top, source ->
            LazyColumn(
                Modifier.fillMaxSize().then(source),
                contentPadding = screenPadding(top = top, bottom = screenBottom() + 32.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (!codex) item(key = "mode") { SettingsModeSwitch(json = false, onSettings = {}, onJson = onJson) }

                item(key = "account-seam") { AsHeading(stringResource(R.string.as_account)) }
                item(key = "account") { AsAccountBox(hub, codex, server) }

                item(key = "version-seam") { AsHeading(stringResource(R.string.av_section)) }
                item(key = "version") { AgentVersionSection(hub, agent) }

                item(key = "extensions-seam") { AsHeading(stringResource(R.string.as_extensions)) }
                item(key = "extensions") {
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        ListRow(stringResource(R.string.as_mcp), Modifier.fillMaxWidth(), detail = stringResource(R.string.as_mcp_manage), onClick = onMcp)
                        ListRow(stringResource(R.string.as_plugins), Modifier.fillMaxWidth(), detail = stringResource(R.string.as_plugins_manage), onClick = onPlugins)
                        ListRow(stringResource(R.string.as_skills), Modifier.fillMaxWidth(), detail = stringResource(R.string.as_skills_manage), onClick = onSkills)
                        ListRow(stringResource(R.string.env_title), Modifier.fillMaxWidth(), detail = stringResource(R.string.env_row), onClick = onEnv)
                    }
                }

                item(key = "intro") {
                    val id = when {
                        codex && viewOnly -> R.string.as_intro_codex_view
                        codex -> R.string.as_intro_codex
                        viewOnly -> R.string.as_intro_claude_view
                        else -> R.string.as_intro_claude
                    }
                    Prose(stringResource(id, server), Modifier.padding(top = 12.dp, bottom = 4.dp), Lettering.fine, Hue.textMuted)
                }

                if (answer == null) {
                    item(key = "loading") { BusyLine(stringResource(R.string.pulling)) }
                } else if (failure != null) {
                    item(key = "failure") {
                        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            val message = failure.message
                            Prose(if (!message.isNullOrBlank()) message else stringResource(R.string.as_err), style = Lettering.fine, color = Hue.caution)
                            // Trying again can't make a server newer.
                            if (failure !is AgentSettingsTooOld) Button(stringResource(R.string.redo_attempt), onClick = { readAgain() })
                        }
                    }
                }

                if (file != null) {
                    val why = when (file.whyNot) {
                        AgentSettingsFile.LINK -> R.string.as_why_link
                        AgentSettingsFile.READ_ONLY -> R.string.as_why_read_only
                        AgentSettingsFile.NO_FOLDER -> R.string.as_why_no_folder
                        else -> null
                    }
                    if (why != null) item(key = "why-not") { Prose(stringResource(why, server), style = Lettering.fine, color = Hue.caution) }

                    if (file.state != AgentSettingsFile.OK) item(key = "state") {
                        val (id, troubled) = when (file.state) {
                            AgentSettingsFile.MISSING -> (if (codex) R.string.as_missing_codex else R.string.as_missing_claude) to false
                            AgentSettingsFile.MALFORMED -> (if (codex) R.string.as_malformed_codex else R.string.as_malformed_claude) to true
                            else -> (if (codex) R.string.as_unreadable_codex else R.string.as_unreadable_claude) to true
                        }
                        Card(Modifier.fillMaxWidth()) {
                            Prose(stringResource(id, server), style = Lettering.fine, color = if (troubled) Hue.caution else Hue.textMuted)
                        }
                    }

                    if (rows.isNotEmpty()) {
                        item(key = "values-seam") { AsHeading(stringResource(R.string.as_values)) }
                        item(key = "values") {
                            AsValuesBox(rows, codex, editable, saving, trouble, onOpen = { openPicker(it) })
                        }
                    }

                    val effort = file.effort
                    if (effort != null && effort.rows.isNotEmpty()) {
                        item(key = "effort-seam") { AsHeading(stringResource(R.string.as_effort)) }
                        item(key = "effort") { AsEffortBox(effort, editable, saving, trouble, onOpen = { openPicker(it) }) }
                    }

                    val offer = file.undo
                    val hash = file.hash
                    if (!tooOld && offer != null && hash != null) item(key = "undo") {
                        AsUndoRow(offer, codex, saving) { what, line -> askFirst(offer.loosens, what, line) { undo(offer.key, hash) } }
                    }

                    if (file.state == AgentSettingsFile.OK) {
                        item(key = "summary-seam") { AsHeading(stringResource(R.string.as_summary)) }
                        item(key = "summary") {
                            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                file.claude?.let { AsClaudeSummaryBox(it, onRules) }
                                file.codex?.let { AsCodexSummaryBox(it, onRules) }
                            }
                        }
                    } else {
                        // With no file, adding a rule is how it gets made.
                        item(key = "rules") {
                            ListRow(
                                stringResource(R.string.as_rules), Modifier.fillMaxWidth(),
                                detail = if (codex) stringResource(R.string.pr_row_codex) else null,
                                onClick = onRules,
                            )
                        }
                    }
                }

                item(key = "all-settings") { Column(Modifier.padding(top = 8.dp)) { AllSettingsRow(onAll) } }
            }
        }
    }

    val open = openKey
    val choices = open?.let { editable[it] }
    if (open != null && choices != null && file != null) {
        val effortRow = file.effort?.rows?.firstOrNull { it.shown.key == open }
        val now: ShownSetting? = when {
            open == MODEL -> model
            effortRow != null -> effortRow.shown
            else -> file.values.firstOrNull { it.key == open }
        }
        val expected = file.hash
        AsPickerSheet(
            key = open, choices = choices, now = now, effortName = effortRow?.name, codex = codex,
            onClose = { openKey = null },
            onPick = { choice, words, line ->
                // Close first: the sheet's window would hide a confirm.
                openKey = null
                askFirst(choice.loosens, words, line) { save(open, choice, expected) }
            },
        )
    }
}

/** A section's heading, with a little more room above it than between the items. */
@Composable
private fun AsHeading(words: String) {
    Ribbon(words, Modifier.padding(top = 12.dp))
}

// ─── The account box ────────────────────────────────────────────────────────

@Composable
private fun AsAccountBox(hub: Station, codex: Boolean, server: String) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth()) {
            if (!codex) {
                val account = hub.identity
                val summary = claudeAccountSummary(account, server)
                Prose(summary.text, Modifier.padding(bottom = 6.dp), Lettering.fine, if (summary.needsOwner) Hue.caution else Hue.textMuted)
                val now = LoginExpiryClock.now()
                LoginExpiry.line(account, now)?.let { ends ->
                    val amber = LoginExpiry.notice(account, now) == LoginExpiry.Tone.Amber
                    Prose(loginExpiryLine(LocalContext.current, ends), Modifier.padding(bottom = 6.dp), Lettering.fine, if (amber) Hue.caution else Hue.textMuted)
                }
                val usage = hub.allowance
                if (usage.heard) {
                    if (usage.fiveHourReported) AsUsedRow(R.string.as_account_five, (usage.shortWindow * 100).toInt())
                    AsUsedRow(R.string.as_account_week, (usage.weeklyWindow * 100).toInt())
                }
            } else {
                val state = hub.codex?.takeIf { it.present }
                val account = state?.identity
                val line = when {
                    state == null -> BackendWords.notOnServer(server)
                    account?.loggedIn == true -> BackendWords.codexAccountWords(codexSignIn(account))
                    account != null -> BackendWords.codexSignedOut(server)
                    else -> stringResource(R.string.as_account_unknown)
                }
                val signedOut = account != null && !account.loggedIn
                Prose(line, Modifier.padding(bottom = 6.dp), Lettering.fine, if (signedOut) Hue.caution else Hue.textMuted)
                state?.allowance?.shortWindow?.let { AsUsedRow(R.string.as_account_five, it.percentUsed.toInt()) }
                state?.allowance?.weeklyWindow?.let { AsUsedRow(R.string.as_account_week, it.percentUsed.toInt()) }
            }
        }
    }
}

@Composable
private fun AsUsedRow(@StringRes label: Int, percent: Int) {
    ThinRule(Modifier.fillMaxWidth())
    ReadOnlyRow(stringResource(label), stringResource(R.string.as_account_used, percent), Hue.text, null)
}

// ─── The values box and the effort box ──────────────────────────────────────

@Composable
private fun AsValuesBox(
    rows: List<ShownSetting>,
    codex: Boolean,
    editable: Map<String, List<SettingChoice>>,
    saving: String?,
    trouble: Pair<String, String>?,
    onOpen: (String) -> Unit,
) {
    val savingWords = stringResource(R.string.as_saving)
    val enabled = saving == null
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth()) {
            rows.forEachIndexed { i, v ->
                if (i > 0) ThinRule(Modifier.fillMaxWidth())
                val key = v.key
                val color = shownColor(v)
                when {
                    key == MODEL -> {
                        val value = when {
                            saving == MODEL -> savingWords
                            v.state == ShownSetting.UNSET -> stringResource(agentDefault(codex))
                            else -> editable[MODEL]?.firstOrNull { !it.clears && it.isCurrent(v) }?.label ?: asShown(v)
                        }
                        val title = stringResource(R.string.as_dm_title)
                        val line = stringResource(if (codex) R.string.as_dm_codex_short else R.string.as_dm_claude_short)
                        if (MODEL in editable) {
                            AsEditRow(title, value, color, line, stringResource(modelWhenWords(codex)), enabled) { onOpen(MODEL) }
                        } else {
                            ReadOnlyRow(title, value, color, line)
                        }
                    }
                    key in editable -> AsEditRow(
                        asLabel(key), if (saving == key) savingWords else asShown(v), color, asLine(key),
                        whenWords(key)?.let { stringResource(it) }, enabled,
                    ) { onOpen(key) }
                    else -> ReadOnlyRow(asLabel(key), asShown(v), color, asLine(key))
                }
                if (trouble != null && trouble.first == key) AsTroubleLine(trouble.second)
            }
        }
    }
}

@Composable
private fun AsEffortBox(
    table: EffortTable,
    editable: Map<String, List<SettingChoice>>,
    saving: String?,
    trouble: Pair<String, String>?,
    onOpen: (String) -> Unit,
) {
    val savingWords = stringResource(R.string.as_saving)
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth()) {
            table.rows.forEachIndexed { i, row ->
                if (i > 0) ThinRule(Modifier.fillMaxWidth())
                val v = row.shown
                val key = v.key
                val value = when {
                    saving == key -> savingWords
                    v.state == ShownSetting.UNSET -> stringResource(R.string.as_effort_default)
                    else -> asShown(v)
                }
                if (key in editable) {
                    AsEditRow(row.name, value, shownColor(v), null, null, saving == null) { onOpen(key) }
                } else {
                    ReadOnlyRow(row.name, value, shownColor(v), null)
                }
                if (trouble != null && trouble.first == key) AsTroubleLine(trouble.second)
            }
            ThinRule(Modifier.fillMaxWidth())
            Prose(stringResource(R.string.as_effort_body), Modifier.padding(top = 8.dp, bottom = 4.dp), Lettering.fine, Hue.textDim)
        }
    }
}

@Composable
private fun AsTroubleLine(words: String) {
    Prose(words, Modifier.fillMaxWidth().padding(bottom = 8.dp), Lettering.fine, Hue.caution)
}

// ─── Rows ───────────────────────────────────────────────────────────────────

/** A label and its value on one line, a body under them; one node for a screen reader; nothing taps. */
@Composable
internal fun ReadOnlyRow(label: String, value: String, valueColor: Color, body: String?) {
    Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.padding(vertical = 8.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Prose(label, Modifier.weight(1f), Lettering.main, Hue.text)
            Prose(
                value, Modifier.padding(start = 12.dp).widthIn(max = VALUE_ROOM), Lettering.codeSmall, valueColor,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        if (body != null) Prose(body, Modifier.padding(top = 4.dp), Lettering.fine, Hue.textDim)
    }
}

/** The most room a row's value takes, so its label always keeps the rest. */
private val VALUE_ROOM = 160.dp

/** A row that opens a picker: as a read-only row, with a chevron, its line and its when-words; the whole row taps. */
@Composable
private fun AsEditRow(
    label: String,
    value: String,
    color: Color,
    line: String?,
    whenSaid: String?,
    enabled: Boolean,
    onTap: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onTap,
            )
            .padding(vertical = 8.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Prose(label, Modifier.weight(1f), Lettering.main, Hue.text)
            Prose(
                value, Modifier.padding(start = 12.dp).widthIn(max = VALUE_ROOM), Lettering.codeSmall, color,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Emblem(Mark.Caret, Modifier.padding(start = 6.dp), color = Hue.textDim)
        }
        if (line != null) Prose(line, Modifier.padding(top = 4.dp), Lettering.fine, Hue.textDim)
        if (whenSaid != null) Prose(whenSaid, Modifier.padding(top = 4.dp), Lettering.fine, Hue.textMuted)
    }
}

/** The Undo row: what the last change would be put back to; [onUndo] gets what to ask about (its words and line). */
@Composable
private fun AsUndoRow(offer: SettingUndo, codex: Boolean, saving: String?, onUndo: (what: String, line: String?) -> Unit) {
    val key = offer.key
    // A per-model effort key is named by the model in the key, never the effort table's display name.
    val label = if (key == MODEL) stringResource(R.string.as_dm_title) else asLabel(key)
    val unset = offer.toText == null && offer.toOn == null
    val valueWords = if (unset) null else asShown(ShownSetting(key, ShownSetting.SET, offer.toText, offer.toOn))
    val line = offer.toText?.let { valueLine(key, it) }?.let { stringResource(it) }
    val detail = when {
        valueWords != null -> stringResource(R.string.as_undo_to, label, valueWords)
        key == MODEL -> stringResource(R.string.as_undo_to, label, stringResource(agentDefault(codex)))
        else -> stringResource(R.string.as_undo_to_unset, label)
    }
    val isSaving = saving == key
    ListRow(
        stringResource(R.string.as_undo_row),
        Modifier.fillMaxWidth(),
        detail = if (isSaving) stringResource(R.string.as_saving) else detail,
        onClick = { if (!isSaving) onUndo(valueWords ?: label, line) },
    )
}

// ─── The picker sheet ───────────────────────────────────────────────────────

@Composable
private fun AsPickerSheet(
    key: String,
    choices: List<SettingChoice>,
    now: ShownSetting?,
    effortName: String?,
    codex: Boolean,
    onClose: () -> Unit,
    onPick: (choice: SettingChoice, words: String, line: String?) -> Unit,
) {
    val label = if (key == MODEL) stringResource(R.string.as_dm_title) else asLabel(key, effortName)
    val whenId = if (key == MODEL) modelWhenWords(codex) else whenWords(key)
    PopupSheet(label, onClose) {
        Prose(label, Modifier.padding(bottom = 6.dp), Lettering.banner, Hue.text)
        if (whenId != null) Prose(stringResource(whenId), Modifier.padding(bottom = 6.dp), Lettering.fine, Hue.textMuted)
        // A permissive value in the file that isn't offered: it can only be moved off.
        if (now != null && now.state == ShownSetting.SET && key != MODEL && choices.none { it.isCurrent(now) }) {
            Prose(stringResource(R.string.as_now_off_list, asShown(now)), Modifier.padding(bottom = 6.dp), Lettering.fine, Hue.caution)
        }
        if (key == APPROVAL) Prose(stringResource(R.string.as_approval_note), Modifier.padding(bottom = 6.dp), Lettering.fine, Hue.textDim)
        for (choice in choices) {
            val words = asChoiceWords(key, choice, codex)
            val line = asChoiceLine(key, choice, words, codex)
            val current = choice.isCurrent(now)
            AsChoiceRow(words, line, current) { if (current) onClose() else onPick(choice, words, line) }
        }
    }
}

@Composable
private fun asChoiceWords(key: String, choice: SettingChoice, codex: Boolean): String = when {
    choice.label != null -> choice.label!!
    choice.clears -> stringResource(if (key == MODEL) agentDefault(codex) else R.string.as_effort_default)
    else -> asShown(ShownSetting(key, ShownSetting.SET, choice.text, choice.on))
}

@Composable
private fun asChoiceLine(key: String, choice: SettingChoice, words: String, codex: Boolean): String? = when {
    key == MODEL && choice.clears -> stringResource(if (codex) R.string.as_dm_codex_clear else R.string.as_dm_claude_clear)
    // Two names can share a model, and two models a name: the id tells them apart.
    key == MODEL -> choice.text?.takeIf { it != words }
    else -> choice.text?.let { valueLine(key, it) }?.let { stringResource(it) }
}

@Composable
private fun AsChoiceRow(words: String, line: String?, current: Boolean, onTap: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .selectable(
                selected = current,
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                role = Role.RadioButton,
                onClick = onTap,
            )
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Prose(words, style = Lettering.main, color = if (current) Hue.text else Hue.textMuted)
            if (line != null) Prose(line, Modifier.padding(top = 2.dp), Lettering.fine, Hue.textDim)
        }
        if (current) Emblem(Mark.Tick, Modifier.padding(start = 12.dp), color = Hue.highlight)
    }
}

// ─── The summaries ──────────────────────────────────────────────────────────

@Composable
private fun AsClaudeSummaryBox(summary: ClaudeSettingsSummary, onRules: () -> Unit) {
    fun count(n: Int?): String = n?.toString() ?: "?"
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth()) {
            NavigatorRow(
                stringResource(R.string.as_rules),
                stringResource(R.string.as_rules_value, count(summary.allow), count(summary.ask), count(summary.deny)),
                onRules,
            )
            ThinRule(Modifier.fillMaxWidth())
            AsNamesRow(stringResource(R.string.as_hooks), summary.hookEvents, stringResource(R.string.as_hooks_body))
            if (summary.hiddenHooks > 0) {
                ThinRule(Modifier.fillMaxWidth())
                Prose(
                    pluralStringResource(R.plurals.as_hidden, summary.hiddenHooks, summary.hiddenHooks),
                    Modifier.padding(top = 8.dp, bottom = 4.dp), Lettering.fine, Hue.textDim,
                )
            }
        }
    }
}

@Composable
private fun AsCodexSummaryBox(summary: CodexSettingsSummary, onRules: () -> Unit) {
    val projects = summary.projects
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth()) {
            ReadOnlyRow(
                stringResource(R.string.as_projects),
                projects?.toString() ?: stringResource(R.string.as_unrecognised),
                if (projects == null) Hue.caution else Hue.text,
                stringResource(R.string.as_projects_body),
            )
            ThinRule(Modifier.fillMaxWidth())
            NavigatorRow(stringResource(R.string.as_rules), stringResource(R.string.pr_row_codex), onRules)
        }
    }
}

/** A label and how many names (or that they're unknown, or none), its line, then the names one per line; one node. */
@Composable
private fun AsNamesRow(label: String, names: List<String>?, line: String) {
    Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.padding(vertical = 8.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Prose(label, Modifier.weight(1f), Lettering.main, Hue.text)
            val (count, color) = when {
                names == null -> stringResource(R.string.as_unrecognised) to Hue.caution
                names.isEmpty() -> stringResource(R.string.as_none) to Hue.textDim
                else -> names.size.toString() to Hue.text
            }
            Prose(count, Modifier.padding(start = 12.dp), Lettering.codeSmall, color)
        }
        Prose(line, Modifier.padding(top = 4.dp), Lettering.fine, Hue.textDim)
        if (!names.isNullOrEmpty()) {
            Column(Modifier.padding(top = 4.dp)) {
                for (name in names) Prose(name, style = Lettering.codeSmall, color = Hue.textMuted)
            }
        }
    }
}

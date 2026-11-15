package com.prudnikweb.hypernova.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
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
import com.prudnikweb.hypernova.data.Confirm
import android.content.Context
import com.prudnikweb.hypernova.data.EffortTable
import com.prudnikweb.hypernova.ui.components.Glyph
import com.prudnikweb.hypernova.ui.theme.HN
import com.prudnikweb.hypernova.ui.theme.HText
import com.prudnikweb.hypernova.ui.components.Hairline
import com.prudnikweb.hypernova.data.Hub
import com.prudnikweb.hypernova.ui.components.Icon
import com.prudnikweb.hypernova.ui.components.KitScreen
import com.prudnikweb.hypernova.ui.components.ListRow
import com.prudnikweb.hypernova.ui.components.LoadingLine
import com.prudnikweb.hypernova.ui.LocalConfirm
import androidx.compose.ui.platform.LocalContext
import com.prudnikweb.hypernova.ui.LocalToast
import com.prudnikweb.hypernova.data.LoginExpiry
import com.prudnikweb.hypernova.ui.home.LoginExpiryClock
import com.prudnikweb.hypernova.ui.components.NavRow
import com.prudnikweb.hypernova.ui.components.PopupSheet
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.ui.components.ScreenScaffold
import com.prudnikweb.hypernova.ui.components.Seam
import com.prudnikweb.hypernova.data.SettingChoice
import com.prudnikweb.hypernova.data.SettingUndo
import com.prudnikweb.hypernova.data.ShownSetting
import androidx.annotation.StringRes
import com.prudnikweb.hypernova.ui.theme.Type
import com.prudnikweb.hypernova.ui.home.loginExpiryLine
import androidx.compose.ui.res.pluralStringResource
import com.prudnikweb.hypernova.ui.components.screenBottom
import com.prudnikweb.hypernova.ui.components.screenPadding
import androidx.compose.ui.res.stringResource

// ─── Contract: words of keys and values ─────────────────────────────────────

internal const val MODEL = "model"

private const val EFFORT_LEVEL = "effortLevel"
private const val EFFORT_PREFIX = "modelSettings."
private const val EFFORT_SUFFIX = ".effortLevel"

internal fun settingWords(key: String): Pair<Int, Int>? = when (key) {
    "effortLevel" -> R.string.as_k_effort to R.string.as_k_effort_body
    "permissions.defaultMode" -> R.string.as_k_mode to R.string.as_k_mode_body
    "showThinkingSummaries" -> R.string.as_k_thinking to R.string.as_k_thinking_body
    "autoDreamEnabled" -> R.string.as_k_dream to R.string.as_k_dream_body
    "includeCoAuthoredBy" -> R.string.as_k_coauthor to R.string.as_k_coauthor_body
    "autoUpdatesChannel" -> R.string.as_k_channel to R.string.as_k_channel_body
    "inputNeededNotifEnabled" -> R.string.as_k_input to R.string.as_k_input_body
    "agentPushNotifEnabled" -> R.string.as_k_agent_push to R.string.as_k_agent_push_body
    "model" -> R.string.as_k_model to R.string.as_k_model_body
    "model_reasoning_effort" -> R.string.as_k_reasoning to R.string.as_k_reasoning_body
    "approval_policy" -> R.string.as_k_approval to R.string.as_k_approval_body
    "sandbox_mode" -> R.string.as_k_sandbox to R.string.as_k_sandbox_body
    "web_search" -> R.string.as_k_web to R.string.as_k_web_body
    "personality" -> R.string.as_k_personality to R.string.as_k_personality_body
    else -> null
}

internal fun effortModelOf(key: String): String? {
    if (!key.startsWith(EFFORT_PREFIX) || !key.endsWith(EFFORT_SUFFIX)) return null
    if (key.length <= EFFORT_PREFIX.length + EFFORT_SUFFIX.length) return null
    return key.substring(EFFORT_PREFIX.length, key.length - EFFORT_SUFFIX.length).takeIf { it.isNotEmpty() }
}

@StringRes
internal fun valueWord(key: String, value: String): Int? {
    val k = if (effortModelOf(key) != null) EFFORT_LEVEL else key
    return when (k) {
        "effortLevel", "model_reasoning_effort" -> when (value) {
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
        "permissions.defaultMode" -> when (value) {
            "default", "manual" -> R.string.mode_title_default
            "acceptEdits" -> R.string.mode_title_accept
            "plan" -> R.string.mode_title_plan
            "auto" -> R.string.mode_title_auto
            "dontAsk" -> R.string.as_v_dont_ask
            "bypassPermissions" -> R.string.mode_title_bypass
            else -> null
        }
        "autoUpdatesChannel" -> when (value) {
            "latest" -> R.string.as_v_latest
            "stable" -> R.string.as_v_stable
            "rc" -> R.string.as_v_rc
            else -> null
        }
        "approval_policy" -> when (value) {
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
}

@StringRes
internal fun whenWords(key: String): Int? {
    if (effortModelOf(key) != null) return R.string.as_when_effort
    return when (key) {
        "permissions.defaultMode" -> R.string.as_when_new_sessions
        "showThinkingSummaries" -> R.string.as_when_maybe_new_session
        "autoUpdatesChannel" -> R.string.as_when_next_update
        "model", "model_reasoning_effort", "web_search" -> R.string.as_when_new_threads
        "approval_policy" -> R.string.as_when_new_threads_unchosen
        "sandbox_mode" -> R.string.as_when_new_threads_everywhere
        else -> null
    }
}

@StringRes
internal fun valueLine(key: String, value: String): Int? = when (key) {
    "permissions.defaultMode" -> when (value) {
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
    "approval_policy" -> if (value == "on-request") R.string.as_l_on_request else null
    "sandbox_mode" -> when (value) {
        "read-only" -> R.string.as_l_read_only
        "workspace-write" -> R.string.as_l_workspace_write
        else -> null
    }
    else -> null
}

@StringRes
internal fun agentDefault(codex: Boolean): Int = if (codex) R.string.as_dm_codex_default else R.string.as_dm_claude_default

@StringRes
internal fun modelWhenWords(codex: Boolean): Int = if (codex) R.string.as_when_new_threads else R.string.as_when_new_sessions

// ─── Private word helpers (plain, with a Context) ───────────────────────────

private fun shownWords(context: Context, v: ShownSetting): String = when {
    v.state == ShownSetting.UNSET -> context.getString(R.string.as_not_set)
    v.state == ShownSetting.UNRECOGNISED -> context.getString(R.string.as_unrecognised)
    v.on != null -> context.getString(if (v.on == true) R.string.as_on else R.string.as_off)
    else -> v.text?.let { t -> valueWord(v.key, t)?.let { context.getString(it) } ?: t } ?: ""
}

private fun valueColor(v: ShownSetting): Color = when (v.state) {
    ShownSetting.UNRECOGNISED -> HN.amber
    ShownSetting.UNSET -> HN.inkDim
    else -> HN.ink
}

private fun keyLabel(context: Context, key: String, effortName: String? = null): String {
    if (key == MODEL) return context.getString(R.string.as_dm_title)
    settingWords(key)?.let { return context.getString(it.first) }
    effortModelOf(key)?.let { return context.getString(R.string.as_effort_of, effortName ?: it) }
    return key
}

private fun lineOf(context: Context, key: String): String? = settingWords(key)?.let { context.getString(it.second) }

private fun whenOf(context: Context, key: String): String? = whenWords(key)?.let { context.getString(it) }

private fun unset(key: String) = ShownSetting(key, ShownSetting.UNSET, null, null)

private fun setValueOf(key: String, text: String?, on: Boolean?) = ShownSetting(key, ShownSetting.SET, text, on)

private fun choiceWords(context: Context, key: String, c: SettingChoice, codex: Boolean): String = when {
    c.label != null -> c.label!!
    c.clears -> context.getString(if (key == MODEL) agentDefault(codex) else R.string.as_effort_default)
    else -> shownWords(context, setValueOf(key, c.text, c.on))
}

private fun choiceLine(context: Context, key: String, c: SettingChoice, codex: Boolean, words: String): String? {
    if (key == MODEL) {
        return when {
            c.clears -> context.getString(if (codex) R.string.as_dm_codex_clear else R.string.as_dm_claude_clear)
            c.text != null && c.text != words -> c.text
            else -> null
        }
    }
    return c.text?.let { t -> valueLine(key, t)?.let { context.getString(it) } }
}

private data class Trouble(val key: String, val words: String)

// ─── The screen ─────────────────────────────────────────────────────────────

@Composable
fun AgentSettingsScreen(
    hub: Hub,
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
    val server = hub.mac.name
    val context = LocalContext.current
    val toast = LocalToast.current
    val confirm = LocalConfirm.current
    val scope = rememberCoroutineScope()

    var attempt by remember { mutableIntStateOf(0) }
    var answer by remember { mutableStateOf<Result<AgentSettingsReply>?>(null) }
    var pickerKey by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf<String?>(null) }
    var trouble by remember { mutableStateOf<Trouble?>(null) }
    var tooOld by remember { mutableStateOf(false) }

    val version = hub.agentSettingsVersion
    LaunchedEffect(attempt, version) {
        if (answer?.isSuccess != true) answer = null
        answer = hub.agentSettings()
    }
    val readAgain = { attempt += 1 }

    val file: AgentSettingsFile? = answer?.getOrNull()?.of(agent)

    val editable: Map<String, List<SettingChoice>> = if (tooOld || file == null) emptyMap() else {
        val m = LinkedHashMap<String, List<SettingChoice>>()
        file.editable.forEach { m[it.key] = it.choices }
        file.effort?.let { t -> t.rows.filter { it.editable }.forEach { m[it.shown.key] = t.choices } }
        m
    }
    val effortKeys = file?.effort?.rows?.map { it.shown.key }?.toSet() ?: emptySet()

    val modelValue: ShownSetting? = file?.let { f ->
        f.values.firstOrNull { it.key == MODEL }
            ?: if (f.state == AgentSettingsFile.MISSING && MODEL in editable) unset(MODEL) else null
    }

    fun askFirst(loosens: Boolean, what: String, line: String?, go: () -> Unit) {
        if (!loosens) { go(); return }
        confirm(
            Confirm(
                title = context.getString(R.string.as_loosen_title, server),
                body = if (line != null) context.getString(R.string.as_loosen_body, what, line) else context.getString(R.string.as_loosen_generic),
                action = context.getString(R.string.as_loosen_action),
                danger = true,
                onConfirm = go,
            ),
        )
    }

    fun failure(key: String, e: Throwable) {
        if (e is AgentSettingsTooOld) tooOld = true
        val msg = e.message
        trouble = Trouble(key, if (!msg.isNullOrBlank()) msg else context.getString(R.string.as_edit_err))
        if (e is AgentSettingRefused) readAgain()
    }

    fun save(key: String, choice: SettingChoice, expected: String?) {
        saving = key
        trouble = null
        scope.launch {
            hub.changeAgentSetting(agent, key, choice.wire, expected)
                .onSuccess {
                    if (it.changed) toast(context.getString(R.string.as_saved, server))
                    readAgain()
                }
                .onFailure { failure(key, it) }
            saving = null
        }
    }

    fun undo(key: String, expected: String) {
        saving = key
        trouble = null
        scope.launch {
            hub.undoAgentSetting(agent, expected)
                .onSuccess {
                    toast(context.getString(R.string.as_undone, server))
                    readAgain()
                }
                .onFailure { failure(key, it) }
            saving = null
        }
    }

    KitScreen {
        ScreenScaffold(
            sourceKey = "agent-settings:$agent",
            title = stringResource(if (codex) R.string.as_title_codex else R.string.as_title_claude),
            subtitle = server,
            onBack = onBack,
        ) { top, source ->
            LazyColumn(
                modifier = Modifier.fillMaxSize().then(source),
                contentPadding = screenPadding(top = top, bottom = screenBottom() + 32.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (!codex) {
                    item(key = "mode") { SettingsModeSwitch(json = false, onSettings = {}, onJson = onJson) }
                }
                item(key = "account-seam") { Seam(stringResource(R.string.as_account), modifier = Modifier.padding(bottom = 2.dp)) }
                item(key = "account") { AccountBox(hub, codex, server) }
                item(key = "version-seam") { SettingsListHeading(stringResource(R.string.av_section)) }
                item(key = "version") { AgentVersionSection(hub, agent) }
                item(key = "extensions-seam") { SettingsListHeading(stringResource(R.string.as_extensions)) }
                item(key = "extensions") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        ListRow(stringResource(R.string.as_mcp), detail = stringResource(R.string.as_mcp_manage), onClick = onMcp)
                        ListRow(stringResource(R.string.as_plugins), detail = stringResource(R.string.as_plugins_manage), onClick = onPlugins)
                        ListRow(stringResource(R.string.as_skills), detail = stringResource(R.string.as_skills_manage), onClick = onSkills)
                        ListRow(stringResource(R.string.env_title), detail = stringResource(R.string.env_row), onClick = onEnv)
                    }
                }
                val viewOnly = tooOld || (file != null && editable.isEmpty())
                item(key = "intro") {
                    val id = if (codex) {
                        if (viewOnly) R.string.as_intro_codex_view else R.string.as_intro_codex
                    } else {
                        if (viewOnly) R.string.as_intro_claude_view else R.string.as_intro_claude
                    }
                    HText(stringResource(id, server), Modifier.padding(vertical = 4.dp), style = Type.small, color = HN.inkMuted)
                }
                val current = answer
                if (current == null) {
                    item(key = "loading") { LoadingLine(stringResource(R.string.loading), Modifier.padding(vertical = 8.dp)) }
                } else if (current.isFailure) {
                    val e = current.exceptionOrNull()
                    item(key = "failure") {
                        Column {
                            val msg = e?.message?.takeIf { it.isNotBlank() }
                            HText(msg ?: stringResource(R.string.as_err), style = Type.small, color = HN.amber)
                            if (e !is AgentSettingsTooOld) {
                                Spacer(Modifier.height(10.dp))
                                Button(stringResource(R.string.try_again), onClick = readAgain)
                            }
                        }
                    }
                }
                if (file != null) {
                    val whyId = when (file.whyNot) {
                        AgentSettingsFile.LINK -> R.string.as_why_link
                        AgentSettingsFile.READ_ONLY -> R.string.as_why_read_only
                        AgentSettingsFile.NO_FOLDER -> R.string.as_why_no_folder
                        else -> null
                    }
                    if (whyId != null) {
                        item(key = "why-not") { HText(stringResource(whyId, server), style = Type.small, color = HN.amber) }
                    }
                    if (file.state != AgentSettingsFile.OK) {
                        item(key = "state") {
                            val (id, bad) = when (file.state) {
                                AgentSettingsFile.MISSING -> (if (codex) R.string.as_missing_codex else R.string.as_missing_claude) to false
                                AgentSettingsFile.MALFORMED -> (if (codex) R.string.as_malformed_codex else R.string.as_malformed_claude) to true
                                else -> (if (codex) R.string.as_unreadable_codex else R.string.as_unreadable_claude) to true
                            }
                            Card(Modifier.fillMaxWidth()) {
                                HText(stringResource(id, server), style = Type.small, color = if (bad) HN.amber else HN.inkMuted)
                            }
                        }
                    }
                    val baseRows: List<ShownSetting> = when (file.state) {
                        AgentSettingsFile.OK -> file.values
                        AgentSettingsFile.MISSING -> editable.keys.filter { it !in effortKeys }.map { unset(it) }
                        else -> emptyList()
                    }
                    val rows = listOfNotNull(modelValue) + baseRows.filter { it.key != MODEL }
                    if (rows.isNotEmpty()) {
                        item(key = "values-seam") { SettingsListHeading(stringResource(R.string.as_values)) }
                        item(key = "values") {
                            ValuesBox(
                                rows = rows,
                                codex = codex,
                                editable = editable,
                                saving = saving,
                                trouble = trouble,
                                onOpen = { key ->
                                    trouble = null
                                    if (key == MODEL) readAgain()
                                    pickerKey = key
                                },
                            )
                        }
                    }
                    val effort = file.effort
                    if (effort != null && effort.rows.isNotEmpty()) {
                        item(key = "effort-seam") { SettingsListHeading(stringResource(R.string.as_effort)) }
                        item(key = "effort") {
                            EffortBox(effort, editable, saving, trouble) { key ->
                                trouble = null
                                pickerKey = key
                            }
                        }
                    }
                    val offer = file.undo
                    val hash = file.hash
                    if (!tooOld && offer != null && hash != null) {
                        item(key = "undo") {
                            SettingUndoRow(offer, codex, saving == offer.key) { what, line ->
                                askFirst(offer.loosens, what, line) { undo(offer.key, hash) }
                            }
                        }
                    }
                    if (file.state == AgentSettingsFile.OK) {
                        item(key = "summary-seam") {
                            Seam(stringResource(R.string.as_summary), modifier = Modifier.padding(top = 14.dp, bottom = 2.dp))
                        }
                        item(key = "summary") {
                            file.claude?.let { ClaudeSummary(it, onRules) }
                            file.codex?.let { CodexSummary(it, onRules) }
                        }
                    } else {
                        item(key = "rules") {
                            ListRow(
                                stringResource(R.string.as_rules),
                                detail = if (codex) stringResource(R.string.pr_row_codex) else null,
                                onClick = onRules,
                            )
                        }
                    }
                }
                item(key = "all-settings") { AllSettingsRow(onAll) }
            }
        }
    }

    val openKey = pickerKey
    if (openKey != null && file != null && openKey in editable) {
        val choices = editable.getValue(openKey)
        val effortRow = file.effort?.rows?.firstOrNull { it.shown.key == openKey }
        val now: ShownSetting? = when {
            openKey == MODEL -> modelValue
            effortRow != null -> effortRow.shown
            else -> file.values.firstOrNull { it.key == openKey }
        }
        PickerSheet(
            key = openKey,
            choices = choices,
            now = now,
            effortName = effortRow?.name,
            codex = codex,
            close = { pickerKey = null },
            onPick = { choice, words, line ->
                pickerKey = null
                val expected = file.hash
                askFirst(choice.loosens, words, line) { save(openKey, choice, expected) }
            },
        )
    }
}

@Composable
private fun SettingsListHeading(words: String) {
    Seam(words, modifier = Modifier.padding(top = 4.dp, bottom = 2.dp))
}

// ─── The account box ────────────────────────────────────────────────────────

@Composable
private fun UsedRow(@StringRes label: Int, percent: Int) {
    Hairline(Modifier.fillMaxWidth())
    ReadOnlyRow(stringResource(label), stringResource(R.string.as_account_used, percent), HN.ink, null)
}

@Composable
private fun AccountBox(hub: Hub, codex: Boolean, server: String) {
    val context = LocalContext.current
    Card(Modifier.fillMaxWidth()) {
        Column {
            if (!codex) {
                val summary = claudeAccountSummary(hub.account, server)
                HText(
                    summary.text,
                    Modifier.padding(vertical = 4.dp),
                    style = Type.small,
                    color = if (summary.needsOwner) HN.amber else HN.inkMuted,
                )
                val now = LoginExpiryClock.now()
                val ends = LoginExpiry.line(hub.account, now)
                if (ends != null) {
                    val amber = LoginExpiry.notice(hub.account, now) == LoginExpiry.Tone.Amber
                    HText(
                        loginExpiryLine(context, ends),
                        Modifier.padding(bottom = 4.dp),
                        style = Type.small,
                        color = if (amber) HN.amber else HN.inkMuted,
                    )
                }
                val usage = hub.usage
                if (usage.known) {
                    if (usage.fiveHourReported) UsedRow(R.string.as_account_five, (usage.fiveHour * 100).toInt())
                    UsedRow(R.string.as_account_week, (usage.sevenDay * 100).toInt())
                }
            } else {
                val state = hub.codex
                val account = state?.account
                val line = when {
                    state == null -> BackendWords.notOnServer(server)
                    account != null && account.signedIn -> BackendWords.codexAccountWords(codexSignIn(account))
                    account != null -> BackendWords.codexSignedOut(server)
                    else -> stringResource(R.string.as_account_unknown)
                }
                val amber = account != null && !account.signedIn
                HText(line, Modifier.padding(vertical = 4.dp), style = Type.small, color = if (amber) HN.amber else HN.inkMuted)
                state?.usage?.fiveHour?.let { UsedRow(R.string.as_account_five, it.pct.toInt()) }
                state?.usage?.sevenDay?.let { UsedRow(R.string.as_account_week, it.pct.toInt()) }
            }
        }
    }
}

// ─── The values box ─────────────────────────────────────────────────────────

@Composable
private fun TroubleWords(trouble: Trouble?, key: String) {
    if (trouble != null && trouble.key == key) {
        HText(trouble.words, Modifier.padding(bottom = 10.dp), style = Type.small, color = HN.amber)
    }
}

@Composable
private fun ValuesBox(
    rows: List<ShownSetting>,
    codex: Boolean,
    editable: Map<String, List<SettingChoice>>,
    saving: String?,
    trouble: Trouble?,
    onOpen: (String) -> Unit,
) {
    val context = LocalContext.current
    Card(Modifier.fillMaxWidth()) {
        Column {
            rows.forEachIndexed { i, v ->
                if (i > 0) Hairline(Modifier.fillMaxWidth())
                val key = v.key
                val enabled = saving == null
                if (key == MODEL) {
                    val value = when {
                        saving == MODEL -> stringResource(R.string.as_saving)
                        v.state == ShownSetting.UNSET -> stringResource(agentDefault(codex))
                        else -> editable[MODEL]?.firstOrNull { !it.clears && it.isCurrent(v) }?.label ?: shownWords(context, v)
                    }
                    val title = stringResource(R.string.as_dm_title)
                    val line = stringResource(if (codex) R.string.as_dm_codex_short else R.string.as_dm_claude_short)
                    if (MODEL in editable) {
                        EditableRow(title, value, valueColor(v), line, stringResource(modelWhenWords(codex)), enabled) { onOpen(MODEL) }
                    } else {
                        ReadOnlyRow(title, value, valueColor(v), line)
                    }
                } else if (key in editable) {
                    EditableRow(
                        keyLabel(context, key),
                        if (saving == key) stringResource(R.string.as_saving) else shownWords(context, v),
                        valueColor(v),
                        lineOf(context, key),
                        whenOf(context, key),
                        enabled,
                    ) { onOpen(key) }
                } else {
                    ReadOnlyRow(keyLabel(context, key), shownWords(context, v), valueColor(v), lineOf(context, key))
                }
                TroubleWords(trouble, key)
            }
        }
    }
}

// ─── The effort box ─────────────────────────────────────────────────────────

@Composable
private fun EffortBox(
    effort: EffortTable,
    editable: Map<String, List<SettingChoice>>,
    saving: String?,
    trouble: Trouble?,
    onOpen: (String) -> Unit,
) {
    val context = LocalContext.current
    Card(Modifier.fillMaxWidth()) {
        Column {
            effort.rows.forEachIndexed { i, row ->
                if (i > 0) Hairline(Modifier.fillMaxWidth())
                val v = row.shown
                val key = v.key
                val value = when {
                    saving == key -> stringResource(R.string.as_saving)
                    v.state == ShownSetting.UNSET -> stringResource(R.string.as_effort_default)
                    else -> shownWords(context, v)
                }
                if (key in editable) {
                    EditableRow(row.name, value, valueColor(v), null, null, saving == null) { onOpen(key) }
                } else {
                    ReadOnlyRow(row.name, value, valueColor(v), null)
                }
                TroubleWords(trouble, key)
            }
            Hairline(Modifier.fillMaxWidth())
            HText(stringResource(R.string.as_effort_body), Modifier.padding(vertical = 10.dp), style = Type.small, color = HN.inkDim)
        }
    }
}

// ─── The Undo row ───────────────────────────────────────────────────────────

@Composable
private fun SettingUndoRow(offer: SettingUndo, codex: Boolean, savingIt: Boolean, onUndo: (what: String, line: String?) -> Unit) {
    val context = LocalContext.current
    val key = offer.key
    val label = keyLabel(context, key)
    val isUnset = offer.toText == null && offer.toOn == null
    val valueWords = if (isUnset) null else shownWords(context, setValueOf(key, offer.toText, offer.toOn))
    val line = offer.toText?.let { t -> valueLine(key, t)?.let { context.getString(it) } }
    val detail = when {
        isUnset && key == MODEL -> stringResource(R.string.as_undo_to, label, stringResource(agentDefault(codex)))
        isUnset -> stringResource(R.string.as_undo_to_unset, label)
        else -> stringResource(R.string.as_undo_to, label, valueWords ?: "")
    }
    ListRow(
        stringResource(R.string.as_undo_row),
        detail = if (savingIt) stringResource(R.string.as_saving) else detail,
        onClick = {
            if (!savingIt) onUndo(if (isUnset) label else valueWords ?: label, line)
        },
    )
}

// ─── Rows ───────────────────────────────────────────────────────────────────

@Composable
internal fun ReadOnlyRow(label: String, value: String, valueColor: Color, body: String?) {
    Column(
        Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.padding(vertical = 10.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            HText(label, Modifier.weight(1f), style = Type.body, color = HN.ink)
            Spacer(Modifier.width(12.dp))
            HText(value, Modifier.widthIn(max = 170.dp), style = Type.monoSmall, color = valueColor, maxLines = 1)
        }
        if (body != null) {
            Spacer(Modifier.height(2.dp))
            HText(body, style = Type.small, color = HN.inkDim)
        }
    }
}

@Composable
private fun EditableRow(
    label: String,
    value: String,
    valueColor: Color,
    line: String?,
    whenWords: String?,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    Column(
        Modifier.fillMaxWidth()
            .clickable(interactionSource = source, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(vertical = 10.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            HText(label, Modifier.weight(1f), style = Type.body, color = HN.ink)
            Spacer(Modifier.width(12.dp))
            HText(value, Modifier.widthIn(max = 170.dp), style = Type.monoSmall, color = valueColor, maxLines = 1)
            Spacer(Modifier.width(8.dp))
            Icon(Glyph.Chevron, size = 12.dp, color = HN.inkDim)
        }
        if (line != null) {
            Spacer(Modifier.height(2.dp))
            HText(line, style = Type.small, color = HN.inkDim)
        }
        if (whenWords != null) {
            Spacer(Modifier.height(2.dp))
            HText(whenWords, style = Type.small, color = HN.inkMuted)
        }
    }
}

// ─── The picker sheet ───────────────────────────────────────────────────────

@Composable
private fun PickerSheet(
    key: String,
    choices: List<SettingChoice>,
    now: ShownSetting?,
    effortName: String?,
    codex: Boolean,
    close: () -> Unit,
    onPick: (SettingChoice, String, String?) -> Unit,
) {
    val context = LocalContext.current
    val label = keyLabel(context, key, effortName)
    PopupSheet(label, close) {
        HText(label, style = Type.title, color = HN.ink)
        val whenText = if (key == MODEL) stringResource(modelWhenWords(codex)) else whenOf(context, key)
        if (whenText != null) {
            Spacer(Modifier.height(4.dp))
            HText(whenText, style = Type.small, color = HN.inkMuted)
        }
        if (now != null && now.state == ShownSetting.SET && key != MODEL && choices.none { it.isCurrent(now) }) {
            Spacer(Modifier.height(6.dp))
            HText(stringResource(R.string.as_now_off_list, shownWords(context, now)), style = Type.small, color = HN.amber)
        }
        if (key == "approval_policy") {
            Spacer(Modifier.height(6.dp))
            HText(stringResource(R.string.as_approval_note), style = Type.small, color = HN.inkDim)
        }
        Spacer(Modifier.height(8.dp))
        choices.forEach { c ->
            val current = c.isCurrent(now)
            val words = choiceWords(context, key, c, codex)
            val line = choiceLine(context, key, c, codex, words)
            val source = remember(c) { MutableInteractionSource() }
            Row(
                Modifier.fillMaxWidth()
                    .heightIn(min = 52.dp)
                    .selectable(selected = current, interactionSource = source, indication = null, role = Role.RadioButton) {
                        if (current) close() else onPick(c, words, line)
                    }
                    .padding(vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    HText(words, style = Type.body, color = if (current) HN.ink else HN.inkMuted)
                    if (line != null) HText(line, style = Type.small, color = HN.inkDim)
                }
                Spacer(Modifier.width(12.dp))
                if (current) Icon(Glyph.Check, size = 14.dp, color = HN.accent)
            }
        }
    }
}

// ─── The summaries ──────────────────────────────────────────────────────────

@Composable
private fun ClaudeSummary(s: ClaudeSettingsSummary, onRules: () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column {
            NavRow(
                stringResource(R.string.as_rules),
                stringResource(
                    R.string.as_rules_value,
                    s.allow?.toString() ?: "?",
                    s.ask?.toString() ?: "?",
                    s.deny?.toString() ?: "?",
                ),
                onRules,
            )
            Hairline(Modifier.fillMaxWidth())
            NamesRow(stringResource(R.string.as_hooks), s.hookEvents, stringResource(R.string.as_hooks_body))
            if (s.hiddenHooks > 0) {
                Hairline(Modifier.fillMaxWidth())
                HText(
                    pluralStringResource(R.plurals.as_hidden, s.hiddenHooks, s.hiddenHooks),
                    Modifier.padding(vertical = 10.dp),
                    style = Type.small,
                    color = HN.inkDim,
                )
            }
        }
    }
}

@Composable
private fun CodexSummary(s: CodexSettingsSummary, onRules: () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column {
            val unknown = s.projects == null
            ReadOnlyRow(
                stringResource(R.string.as_projects),
                s.projects?.toString() ?: stringResource(R.string.as_unrecognised),
                if (unknown) HN.amber else HN.ink,
                stringResource(R.string.as_projects_body),
            )
            Hairline(Modifier.fillMaxWidth())
            NavRow(stringResource(R.string.as_rules), stringResource(R.string.pr_row_codex), onRules)
        }
    }
}

@Composable
private fun NamesRow(label: String, names: List<String>?, line: String) {
    Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.padding(vertical = 10.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            HText(label, Modifier.weight(1f), style = Type.body, color = HN.ink)
            when {
                names == null -> HText(stringResource(R.string.as_unrecognised), style = Type.monoSmall, color = HN.amber, maxLines = 1)
                names.isEmpty() -> HText(stringResource(R.string.as_none), style = Type.monoSmall, color = HN.inkDim, maxLines = 1)
                else -> HText(names.size.toString(), style = Type.monoSmall, color = HN.ink, maxLines = 1)
            }
        }
        Spacer(Modifier.height(2.dp))
        HText(line, style = Type.small, color = HN.inkDim)
        if (!names.isNullOrEmpty()) {
            Spacer(Modifier.height(6.dp))
            HText(names.joinToString("\n"), style = Type.monoSmall, color = HN.inkMuted)
        }
    }
}

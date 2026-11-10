package com.prudnikweb.hypernova.data.providers

import java.util.Locale

/** Every word the two pages show, in one place so it can be replaced. Sentence case throughout. */
object BackendWords {

    // ---- Overview: sections and agents ----

    val codingAgents = "Coding agents"
    val providersForClaudeCode = "Providers for Claude Code"
    val claudeCode = "Claude Code"
    val anthropic = "Anthropic"
    val codex = "Codex"
    val openAi = "OpenAI"

    /** The small line under an agent's name: its maker, then the version when known. */
    fun makerLine(maker: String, version: String?): String =
        if (version.isNullOrBlank()) maker else "$maker, ${version.trim()}"

    fun notOnServer(server: String): String = "Not on $server."

    /** A plan code as a name, or null when there's none. */
    fun planName(code: String?): String? {
        val c = code?.trim()
        if (c.isNullOrEmpty()) return null
        return when (c.lowercase()) {
            "prolite" -> "Pro Lite"
            "pro" -> "Pro"
            "plus" -> "Plus"
            "go" -> "Go"
            "free" -> "Free"
            "team" -> "Team"
            "business" -> "Business"
            "enterprise" -> "Enterprise"
            "edu" -> "Edu"
            "max" -> "Max"
            else -> c.replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.ROOT) else it.toString() }
        }
    }

    /** Whether a Claude account state needs its owner to act. */
    fun claudeAccountNeedsOwner(state: ClaudeAccountState): Boolean = when (state) {
        ClaudeAccountState.SignedOut, ClaudeAccountState.PlanEnded,
        ClaudeAccountState.OnHold, ClaudeAccountState.OutOfCredit -> true
        else -> false
    }

    fun claudeAccountWords(state: ClaudeAccountState, plan: String?, server: String): AccountSummary {
        val text = when (state) {
            ClaudeAccountState.Fine, ClaudeAccountState.Unknown ->
                planName(plan)?.let { "Using Claude $it." } ?: "Signed in to Claude."
            ClaudeAccountState.Resting -> "Waiting at a usage limit until it resets."
            ClaudeAccountState.SignedOut -> "Not signed in on $server. Home has a card for signing back in."
            ClaudeAccountState.PlanEnded -> "Claude plan ended. Renew it at claude.ai and sign in again."
            ClaudeAccountState.OnHold -> "This account has been put on hold."
            ClaudeAccountState.OutOfCredit -> "No usage credits left."
        }
        return AccountSummary(text, claudeAccountNeedsOwner(state))
    }

    val accountOnTheWeb = "Account on the web"
    val claudeWeb = "claude.ai"
    val codexWeb = "chatgpt.com"
    val claudeWebUrl = "https://claude.ai/settings/usage"
    val codexWebUrl = "https://chatgpt.com/#settings"
    val agentSettings = "Agent settings"
    val claudeSettingsDescription = "Model effort, permissions and the rest of settings.json on the server."
    val codexSettingsDescription = "Model, approvals, sandbox and the rest of config.toml on the server."

    val claudeAgentsSwitch = "Run sessions under claude agents"
    fun claudeAgentsSwitchDescription(server: String): String =
        "New sessions start as Claude Code background sessions, so they also appear in claude agents on $server " +
            "and carry on there. Turned off, they run in this app's own terminals."

    fun codexTooOld(version: String?, minimum: String?): String =
        if (!version.isNullOrBlank() && !minimum.isNullOrBlank()) {
            "This is version ${version.trim()}. It needs ${minimum.trim()} or newer to work here."
        } else {
            "This version is too old to work here."
        }

    val codexOff = "Turned off here."
    fun codexSignedOut(server: String): String = "Not signed in. Run codex login on $server."

    fun codexAccountWords(signIn: CodexSignIn): String = when {
        signIn.usesApiKey -> "Signed in with an API key, so each session is billed."
        planName(signIn.plan) != null -> "Using ChatGPT ${planName(signIn.plan)}."
        else -> "Signed in to ChatGPT."
    }

    fun codexReaching(server: String): String = "Connecting to Codex on $server…"

    fun versionAvailable(latest: String): String = "Version $latest is available."
    fun updatingTo(latest: String): String = "Updating to $latest…"
    fun updateTo(latest: String): String = "Update to $latest"
    val cantUpdateHere = "This one can't be updated from here. Agent settings says why."

    val toInstall = "To install"
    val toUpdate = "To update"
    val toSignIn = "To sign in"
    val installCodexCommand = "npm i -g @openai/codex"
    val updateCodexCommand = "codex update"
    val signInCodexCommand = "codex login"
    val copy = "Copy"
    val copied = "Copied."
    fun copyDescription(label: String): String = "Copy: $label"

    val useCodexHere = "Use Codex here"
    fun codexSwitchDescription(withClaudeCode: Boolean): String =
        if (withClaudeCode) {
            "Start Codex sessions from this app alongside Claude Code's, and see Codex usage on Home."
        } else {
            "Start Codex sessions from this app, and see Codex usage on Home."
        }

    val switchFailed = "That change didn't go through."
    val codexOnFailed = "Couldn't start using Codex."
    val codexOffFailed = "Couldn't stop using Codex."
    /** When a call to the server fails without an answer. */
    val didNotGoThrough = "That didn't go through."
    val noBrowser = "No browser here could open that."

    // ---- Overview: providers ----

    val providersIntro = "These route Claude Code sessions through another Anthropic-compatible service. " +
        "Keys are stored on the server and can't be read back from this app."

    fun withoutClaudeCode(server: String): String =
        "Install Claude Code on $server to route its sessions through other providers from here."

    fun kindWord(kind: BackendKind): String = when (kind) {
        BackendKind.Subscription -> "Anthropic"
        BackendKind.OpenRouter -> "OpenRouter"
        BackendKind.Compatible -> "Compatible endpoint"
    }

    /** The kind's word, then the address without a leading https://. */
    fun kindAndAddress(kind: BackendKind, address: String?): String {
        val a = address?.trim().orEmpty()
        if (a.isEmpty()) return kindWord(kind)
        val shown = if (a.startsWith("https://", ignoreCase = true)) a.substring(8) else a
        return if (shown.isEmpty()) kindWord(kind) else "${kindWord(kind)}, $shown"
    }

    val includedDescription = "Claude Code's own sign-in on the server. The usage limits you see follow this one."
    val connectOpenRouter = "Connect OpenRouter"
    val connectAnotherService = "Connect another service"
    val change = "Change"

    fun modelsLine(names: List<String>): String = "Models: " + names.joinToString(", ")
    fun modelsDescription(ids: List<String>): String = "Models: " + ids.joinToString(", ")

    val included = "Included"
    val keyStored = "Key stored"
    val noKeyYet = "No key yet"
    val topUp = "Top up"
    val topUpUrl = "https://openrouter.ai/settings/credits"
    val replaceTheKey = "Replace the key"

    /** The label for a provider's own trouble. */
    fun troubleWords(trouble: BackendTrouble, nowMs: Long, clockWords: (Long) -> String): String = when (trouble.kind) {
        BackendTroubleKind.OutOfCredit -> if (trouble.capReached) "At its spending cap" else "No credit left"
        BackendTroubleKind.KeyRejected -> "Key turned down"
        BackendTroubleKind.Throttled -> {
            val at = trouble.freesAtMs
            if (at != null && at > nowMs) "Throttled until ${clockWords(at)}" else "Throttled"
        }
        BackendTroubleKind.Silent -> "Not responding"
        BackendTroubleKind.Other -> "Can't answer right now"
    }

    /** The label an included provider takes from the Claude account, or null when it's fine. */
    fun accountTroubleWords(state: ClaudeAccountState): String? = when (state) {
        ClaudeAccountState.SignedOut -> "Not signed in"
        ClaudeAccountState.PlanEnded -> "Plan ended"
        ClaudeAccountState.OnHold -> "Account held"
        ClaudeAccountState.OutOfCredit -> "No usage credit"
        ClaudeAccountState.Resting -> "Waiting for a reset"
        ClaudeAccountState.Unknown -> "Needs attention"
        ClaudeAccountState.Fine -> null
    }

    /** A backend's trouble label: its own trouble, or for an included one, the Claude account's. */
    fun troubleLabel(backend: Backend, account: ClaudeAccountState, nowMs: Long, clockWords: (Long) -> String): String? {
        backend.trouble?.let { return troubleWords(it, nowMs, clockWords) }
        return if (backend.included) accountTroubleWords(account) else null
    }

    /** Dollars with two decimals, never negative, in any locale. */
    fun dollars(amount: Double): String {
        val a = if (amount.isNaN() || amount <= 0.0) 0.0 else amount
        val s = String.format(Locale.ROOT, "%.2f", a)
        return "$" + (if (s == "-0.00") "0.00" else s)
    }

    /** What's left to spend, or null when there's nothing to say. */
    fun spendWords(spend: Spend?, trouble: BackendTrouble?): String? {
        if (spend == null) return null
        val creditGoneWithoutCap = trouble?.kind == BackendTroubleKind.OutOfCredit && !trouble.capReached
        val left = spend.leftUsd
        if (left != null && !creditGoneWithoutCap) return "${dollars(left)} remaining"
        val today = spend.spentTodayUsd
        if (today != null && today > 0.0) return "${dollars(today)} spent today"
        val freeLeft = spend.freeLeft
        val freeDaily = spend.freeDaily
        if (freeLeft != null && freeDaily != null && freeDaily > 0) {
            return "${freeLeft.coerceAtLeast(0)} of $freeDaily free requests left today"
        }
        if (today != null) return "${dollars(0.0)} spent today"
        return null
    }

    // ---- Editor ----

    fun changeTitle(name: String): String = "Change $name"
    val connectAService = "Connect a service"
    fun editorTitle(existingName: String?, kind: BackendKind): String = when {
        existingName != null -> changeTitle(existingName)
        kind == BackendKind.OpenRouter -> connectOpenRouter
        else -> connectAService
    }

    val defaultOpenRouterName = "OpenRouter"
    val defaultOpenRouterAddress = "https://openrouter.ai/api"

    val compatibleHelp = "Anything that speaks Anthropic's API works: a LiteLLM proxy, a gateway on your network, " +
        "or another company's compatible endpoint."
    val nameLabel = "Name"
    val addressLabel = "Address"
    val addressPlaceholder = "https://"
    val clearTextWarning = "This would send the key unencrypted. Use https://, or an address on your own network or VPN."
    val keyLabel = "API key"
    val keyPlaceholderKeep = "Already stored. Leave blank to keep it."
    val keyPlaceholderNew = "Paste the key here"
    val removedKey = "The address is on a different host now, so the stored key was removed. Paste one for this address."
    val testKey = "Test key"
    val testing = "Testing…"

    /** The words for a key check: the server's own, or from its state. */
    fun verdictWords(check: KeyCheck): String {
        if (check.words.isNotBlank()) return check.words
        return when (check.state) {
            KeyCheckState.Works -> spendWords(check.spend, null)?.let { "Key accepted, $it." } ?: "Key accepted."
            KeyCheckState.KeyRejected -> "That key was turned down."
            KeyCheckState.NoCredit -> "Key accepted, but there's no credit left."
            KeyCheckState.Throttled -> "Too many requests right now. Try again shortly."
            KeyCheckState.WrongServer -> "A server answers there, but it doesn't speak Anthropic's API."
            KeyCheckState.NoAnswer -> "No answer from that address."
        }
    }

    fun keyCheckDescription(words: String): String = "Key check: $words"

    /** Words about a key just typed and saved without a check, from what the server now says of the provider. */
    fun freshKeyWords(backend: Backend): String? {
        val spend = backend.spend
        if (backend.trouble?.kind == BackendTroubleKind.KeyRejected || spend?.readError == SpendReadError.KeyRejected) {
            return "That key was turned down."
        }
        if (spend != null && spend.readError == null) {
            return spendWords(spend, backend.trouble)?.let { "Key accepted, $it." } ?: "Key accepted."
        }
        return null
    }

    val modelsHeading = "Models"
    val modelsHelp = "Type an id exactly as the provider names it, or choose one from its list. The Opus, Sonnet " +
        "and Haiku entries stand in for those models whenever Claude Code asks for them."

    fun roleLabel(role: ModelRole): String = when (role) {
        ModelRole.Main -> "Main model"
        ModelRole.Opus -> "Opus stand-in"
        ModelRole.Sonnet -> "Sonnet stand-in"
        ModelRole.Haiku -> "Haiku stand-in"
    }

    fun rolePlaceholder(role: ModelRole): String = if (role == ModelRole.Main) "vendor/model-name" else "Optional"
    val choose = "Choose"
    fun chooseDescription(label: String): String = "Choose $label from the list"

    val nameMissing = "Give this a name."
    val addressWrong = "Enter an address starting with https://."
    val keyMissing = "Enter an API key."

    val save = "Save"
    val saving = "Saving…"
    fun doneNote(verdictWords: String?): String = if (verdictWords.isNullOrBlank()) "Done." else "Done. $verdictWords"

    val deleteProvider = "Delete this provider"
    fun removeQuestion(name: String): String = "Remove $name?"
    fun sessionsUsing(n: Int): String = when {
        n == 1 -> "1 session uses this. It will stop until you move it to another provider."
        n > 1 -> "$n sessions use this. They will stop until you move them to another provider."
        else -> "Running sessions keep using it until they end."
    }

    val remove = "Remove"
    val removing = "Removing…"
    val keepIt = "Keep it"
    val removed = "Removed."

    // ---- Model list ----

    val backToForm = "Back to the form"
    fun modelsOf(name: String): String = "$name's models"
    val notListed = "Not listed? Go back and type its id in the field."
    val filterPlaceholder = "Filter by name or id"
    val loadingList = "Loading the list…"
    fun nothingMatches(search: String): String = "Nothing matches \"$search\"."
}

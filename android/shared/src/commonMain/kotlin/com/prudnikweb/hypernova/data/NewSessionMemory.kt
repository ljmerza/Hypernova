// Modified by Leonardo Merza, 2026. See NOTICE.
package com.prudnikweb.hypernova.data

/** What the New session sheet starts with next time. [llms]: provider id → model last used there (null: its default). */
data class LastChoices(
    val workspace: String?,
    val backend: String?,
    val llms: Map<String, String?>,
    val engine: String = EngineKind.CLAUDE,
    val codexLlm: String? = null,
    val codexDepth: String? = null,
    val codexSandbox: String = EngineKind.READ_ONLY,
    val engineSaved: Boolean = false,
    val effort: String? = null,
) {
    /** The model last used on [providerId]; null for no provider, an unknown one, or its default. */
    fun llm(providerId: String?): String? = providerId?.let { llms[it] }

    /** The agent the sheet opens on; an agent never saved isn't taken as a choice. */
    fun engine(lead: String, claudeAvailable: Boolean, codexAvailable: Boolean): String =
        ChatDefaults.keptEngine(if (engineSaved) engine else null, lead, claudeAvailable, codexAvailable)
}

/**
 * What the New session sheet remembers on this device, the words typed but not sent yet, and the
 * permission mode a form opens on. Never stores or yields Bypass, `dontAsk`, `danger-full-access` or `never`.
 */
object ChatDefaults {
    /** The sheet's words not sent yet, for this run of the app only. */
    @Volatile var typed: String = ""

    /** The modes a new Claude Code session may open on (Ask, Accept edits, Plan, Auto). Never Bypass. */
    val START_MODES: List<String> = listOf("default", "acceptEdits", "plan", "auto")

    private const val FILE = "hypernova"
    private const val PROJECT = "newSession.project"
    private const val PROVIDER = "newSession.provider"
    private const val MODEL = "newSession.model."
    private const val AGENT = "newSession.agent"
    private const val CODEX_MODEL = "newSession.codex.model"
    private const val CODEX_EFFORT = "newSession.codex.effort"
    private const val CODEX_MODE = "newSession.codex.mode"
    private const val EFFORT = "newSession.effort"
    private const val OLD_START_MODE = "newSession.startMode"
    private const val OLD_START_MODE_OWED = "newSession.startModeOwed"

    /** Words that must never be stored here, compared trimmed and case aside. */
    private val UNSAFE = setOf("bypasspermissions", "dontask", "danger-full-access", "never")

    /** [value], or null when it is one of the [UNSAFE] words. */
    private fun safe(value: String?): String? = value?.takeUnless { it.trim().lowercase() in UNSAFE }

    /** [saved] when it is one of [START_MODES], else `"default"`. */
    fun startMode(saved: String?): String = if (saved != null && saved in START_MODES) saved else START_MODES[0]

    /** The mode a form opens on for [agent], from what the server says ([served]); only ever one of that agent's own modes. */
    fun startsIn(agent: String, served: String?, memory: LastChoices): String =
        if (agent == EngineKind.CODEX) {
            // memory.codexSandbox goes through keptSandbox too: a hand-built LastChoices can't widen it.
            keptSandbox(served ?: memory.codexSandbox)
        } else {
            startMode(served)
        }

    /** [startsIn] with what [hub] says for [agent]. */
    fun startsIn(agent: String, hub: Station, memory: LastChoices): String =
        startsIn(agent, if (agent == EngineKind.CODEX) hub.codex?.startMode else hub.claude?.startMode, memory)

    /** Removes the phone-wide mode older versions kept, and its list of servers owed it, without moving it anywhere. */
    fun forgetOldStartMode(storage: Storage) {
        val prefs = storage.prefs(FILE)
        if (prefs.contains(OLD_START_MODE) || prefs.contains(OLD_START_MODE_OWED)) {
            prefs.edit().remove(OLD_START_MODE).remove(OLD_START_MODE_OWED).apply()
        }
    }

    /** The agent the sheet opens on: the one last used while it's still there, else the leading one. */
    fun keptEngine(saved: String?, lead: String, claudeAvailable: Boolean, codexAvailable: Boolean): String = when {
        !claudeAvailable && codexAvailable -> EngineKind.CODEX
        saved == EngineKind.CODEX && codexAvailable -> EngineKind.CODEX
        saved == EngineKind.CLAUDE && claudeAvailable -> EngineKind.CLAUDE
        lead == EngineKind.CODEX && codexAvailable -> EngineKind.CODEX
        else -> EngineKind.CLAUDE
    }

    /** `workspace-write` when [mode] is exactly that; anything else is `read-only`. */
    fun keptSandbox(mode: String?): String = if (mode == EngineKind.WORKSPACE_WRITE) EngineKind.WORKSPACE_WRITE else EngineKind.READ_ONLY

    /** What this device remembers. Writes nothing. */
    fun recall(storage: Storage): LastChoices {
        val prefs = storage.prefs(FILE)
        val all = prefs.all
        fun text(key: String): String? = all[key] as? String
        val models = LinkedHashMap<String, String?>()
        for ((key, value) in all) {
            if (key.startsWith(MODEL) && value is String) models[key.substring(MODEL.length)] = value.ifEmpty { null }
        }
        return LastChoices(
            workspace = text(PROJECT),
            backend = text(PROVIDER),
            llms = models,
            engine = if (text(AGENT) == EngineKind.CODEX) EngineKind.CODEX else EngineKind.CLAUDE,
            codexLlm = text(CODEX_MODEL)?.ifEmpty { null },
            codexDepth = text(CODEX_EFFORT)?.ifEmpty { null },
            codexSandbox = keptSandbox(text(CODEX_MODE)),
            engineSaved = prefs.contains(AGENT),
            effort = ClaudeEffort.known(text(EFFORT)),
        )
    }

    /** A Claude Code session was just started with these: one applied edit. The mode isn't stored. */
    fun store(storage: Storage, project: String?, provider: String?, model: String?, effort: String?) {
        val e = storage.prefs(FILE).edit()
        safe(project)?.let { e.putString(PROJECT, it) }
        safe(provider)?.let {
            e.putString(PROVIDER, it)
            e.putString(MODEL + it, safe(model) ?: "")
        }
        e.putString(EFFORT, ClaudeEffort.known(effort) ?: "")
        e.putString(AGENT, EngineKind.CLAUDE)
        e.apply()
    }

    /** A Codex session was just started with these: one applied edit. */
    fun storeCodex(storage: Storage, project: String?, model: String?, effort: String?, mode: String) {
        val e = storage.prefs(FILE).edit()
        safe(project)?.let { e.putString(PROJECT, it) }
        e.putString(AGENT, EngineKind.CODEX)
        e.putString(CODEX_MODEL, safe(model) ?: "")
        e.putString(CODEX_EFFORT, safe(effort) ?: "")
        e.putString(CODEX_MODE, keptSandbox(mode))
        e.apply()
    }
}

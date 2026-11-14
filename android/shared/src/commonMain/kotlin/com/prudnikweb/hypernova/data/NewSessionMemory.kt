// Modified by Leonardo Merza, 2026. See NOTICE.
package com.prudnikweb.hypernova.data

/** What the New session sheet starts with next time. [models]: provider id → model last used there (null: its default). */
data class Remembered(
    val project: String?,
    val provider: String?,
    val models: Map<String, String?>,
    val agent: String = AgentKind.CLAUDE,
    val codexModel: String? = null,
    val codexEffort: String? = null,
    val codexMode: String = AgentKind.READ_ONLY,
    val agentSaved: Boolean = false,
    val effort: String? = null,
) {
    /** The model last used on [providerId]; null for no provider, an unknown one, or its default. */
    fun model(providerId: String?): String? = providerId?.let { models[it] }

    /** The agent the sheet opens on; an agent never saved isn't taken as a choice. */
    fun agent(lead: String, claudeAvailable: Boolean, codexAvailable: Boolean): String =
        NewSessionMemory.keptAgent(if (agentSaved) agent else null, lead, claudeAvailable, codexAvailable)
}

/**
 * What the New session sheet remembers on this device, the words typed but not sent yet, and the
 * permission mode a form opens on. Never stores or yields Bypass, `dontAsk`, `danger-full-access` or `never`.
 */
object NewSessionMemory {
    /** The sheet's words not sent yet, for this run of the app only. */
    @Volatile var draft: String = ""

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
    fun startsIn(agent: String, served: String?, memory: Remembered): String =
        if (agent == AgentKind.CODEX) {
            // memory.codexMode goes through keptCodexMode too: a hand-built Remembered can't widen it.
            keptCodexMode(served ?: memory.codexMode)
        } else {
            startMode(served)
        }

    /** [startsIn] with what [hub] says for [agent]. */
    fun startsIn(agent: String, hub: Hub, memory: Remembered): String =
        startsIn(agent, if (agent == AgentKind.CODEX) hub.codex?.startMode else hub.claude?.startMode, memory)

    /** Removes the phone-wide mode older versions kept, and its list of servers owed it, without moving it anywhere. */
    fun forgetOldStartMode(storage: Storage) {
        val prefs = storage.prefs(FILE)
        if (prefs.contains(OLD_START_MODE) || prefs.contains(OLD_START_MODE_OWED)) {
            prefs.edit().remove(OLD_START_MODE).remove(OLD_START_MODE_OWED).apply()
        }
    }

    /** The agent the sheet opens on: the one last used while it's still there, else the leading one. */
    fun keptAgent(saved: String?, lead: String, claudeAvailable: Boolean, codexAvailable: Boolean): String = when {
        !claudeAvailable && codexAvailable -> AgentKind.CODEX
        saved == AgentKind.CODEX && codexAvailable -> AgentKind.CODEX
        saved == AgentKind.CLAUDE && claudeAvailable -> AgentKind.CLAUDE
        lead == AgentKind.CODEX && codexAvailable -> AgentKind.CODEX
        else -> AgentKind.CLAUDE
    }

    /** `workspace-write` when [mode] is exactly that; anything else is `read-only`. */
    fun keptCodexMode(mode: String?): String = if (mode == AgentKind.CAN_EDIT) AgentKind.CAN_EDIT else AgentKind.READ_ONLY

    /** What this device remembers. Writes nothing. */
    fun load(storage: Storage): Remembered {
        val prefs = storage.prefs(FILE)
        val all = prefs.all
        fun text(key: String): String? = all[key] as? String
        val models = LinkedHashMap<String, String?>()
        for ((key, value) in all) {
            if (key.startsWith(MODEL) && value is String) models[key.substring(MODEL.length)] = value.ifEmpty { null }
        }
        return Remembered(
            project = text(PROJECT),
            provider = text(PROVIDER),
            models = models,
            agent = if (text(AGENT) == AgentKind.CODEX) AgentKind.CODEX else AgentKind.CLAUDE,
            codexModel = text(CODEX_MODEL)?.ifEmpty { null },
            codexEffort = text(CODEX_EFFORT)?.ifEmpty { null },
            codexMode = keptCodexMode(text(CODEX_MODE)),
            agentSaved = prefs.contains(AGENT),
            effort = ClaudeEffort.known(text(EFFORT)),
        )
    }

    /** A Claude Code session was just started with these: one applied edit. The mode isn't stored. */
    fun save(storage: Storage, project: String?, provider: String?, model: String?, effort: String?) {
        val e = storage.prefs(FILE).edit()
        safe(project)?.let { e.putString(PROJECT, it) }
        safe(provider)?.let {
            e.putString(PROVIDER, it)
            e.putString(MODEL + it, safe(model) ?: "")
        }
        e.putString(EFFORT, ClaudeEffort.known(effort) ?: "")
        e.putString(AGENT, AgentKind.CLAUDE)
        e.apply()
    }

    /** A Codex session was just started with these: one applied edit. */
    fun saveCodex(storage: Storage, project: String?, model: String?, effort: String?, mode: String) {
        val e = storage.prefs(FILE).edit()
        safe(project)?.let { e.putString(PROJECT, it) }
        e.putString(AGENT, AgentKind.CODEX)
        e.putString(CODEX_MODEL, safe(model) ?: "")
        e.putString(CODEX_EFFORT, safe(effort) ?: "")
        e.putString(CODEX_MODE, keptCodexMode(mode))
        e.apply()
    }
}

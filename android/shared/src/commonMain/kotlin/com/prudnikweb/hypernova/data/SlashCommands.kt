package com.prudnikweb.hypernova.data

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.mutableStateMapOf

// Recognising typed commands: what a typed message will be taken as, which part of a half-typed
// message is the command, and the per-folder store of the commands the agent offers.
//
// Layout: the two data classes of the contract, then the four top-level functions, then the private
// helpers (own-command set, name grammar, whitespace tests) and the private snapshot-state store.

/**
 * One entry of the list of commands the agent offers in a project. [name] and [otherNames] have no slash.
 * [connector] is the name of the MCP server the command is a skill or a prompt of, as the person named
 * the server (for example `issue tracker`, with [name] then starting with a form of it such as
 * `issue_tracker:`, or `team notes` for a prompt named `mcp__team_notes__outline`), or null for every
 * other command.
 * [connectorPrompt] is, for a command that is an MCP server's prompt and has a [connector], the prompt's
 * own name (`outline`), or null for every other command, skills included. [name] stays the full name that
 * is sent (`mcp__team_notes__outline`); the command is never found by its [connectorPrompt].
 * Neither changes any behaviour: such a command is found, compared, checked and stored like any other.
 */
@Immutable
data class Shortcut(
    val name: String,
    val about: String,
    val argsHint: String,
    val otherNames: List<String>,
    val stock: Boolean,
    val terminal: Boolean = false,
    val connector: String? = null,
    val connectorPrompt: String? = null,
)

/**
 * A command someone ran. [name] keeps its slash (`/deploy`) or is `!` for a shell line; [arguments] is the rest;
 * [category] is the server's word (`local`, `ability`, `words_sent`, `shell_command`, or one not known yet);
 * [assumed] is true when this device made it from typed text before the server confirmed it.
 */
@Immutable
data class ShortcutCall(val name: String, val arguments: String, val category: String, val assumed: Boolean = false) {
    /** True for a shell line: category `shell_command`, or name `!` whatever the category. */
    val shell: Boolean
        get() = category == KIND_BASH || name == BANG

    /** How the chat draws it. Unknown kinds are drawn as prompts. */
    val variety: ShortcutKind
        get() = when {
            shell -> ShortcutKind.ShellCommand
            category == KIND_LOCAL -> ShortcutKind.Native
            category == KIND_SKILL -> ShortcutKind.Ability
            else -> ShortcutKind.WordsSent
        }

    /** [name] with one leading slash taken off, if it has one. */
    val plainName: String
        get() = name.removePrefix(SLASH)

    /**
     * This guess corrected with the project's list [known] (null when not fetched yet). Returns this very
     * instance whenever nothing would change.
     */
    fun checked(known: List<Shortcut>?): ShortcutCall {
        if (!assumed || shell || known == null) return this
        val entry = known.named(name) ?: return this
        val wanted = if (entry.runsItself()) KIND_LOCAL else KIND_PROMPT
        return if (wanted == category) this else copy(category = wanted)
    }

    companion object {
        /** What a message about to be sent will be taken as, or null when it is plain words. */
        fun fromText(text: String): ShortcutCall? {
            val message = text.trim()
            if (message.startsWith(BANG)) {
                val line = message.substring(1).trim()
                return if (line.isEmpty()) null else ShortcutCall(BANG, line, KIND_BASH, assumed = true)
            }
            if (!message.startsWith(SLASH)) return null
            var end = 0
            while (end < message.length && !message[end].isAsciiSpace()) end++
            val word = message.substring(0, end)
            if (!isCommandName(word)) return null
            val args = message.substring(end).trim()
            val kind = if (word.substring(1).lowercase() in OWN_COMMANDS) KIND_LOCAL else KIND_PROMPT
            return ShortcutCall(word, args, kind, assumed = true)
        }

        /** The range of a half-typed [text] the input box colours as the command, or null. */
        fun nameRange(text: String): IntRange? {
            val start = text.indexOfFirst { !it.isWhitespace() }
            if (start < 0) return null
            return when (text[start]) {
                '!' -> start..start
                '/' -> {
                    var end = start
                    while (end < text.length && !text[end].isWhitespace()) end++
                    when {
                        isCommandName(text.substring(start, end)) -> start until end
                        end == start + 1 && end == text.length -> start..start
                        else -> null
                    }
                }
                else -> null
            }
        }
    }
}

/**
 * The entry for [name] (one leading slash ignored): the first whose name matches, else the first whose
 * [Shortcut.otherNames] contain it, else null.
 */
fun List<Shortcut>.named(name: String): Shortcut? {
    val word = name.removePrefix(SLASH)
    return firstOrNull { it.name == word } ?: firstOrNull { word in it.otherNames }
}

/** Whether [a] and [b] name the same command: equal strings, or both found as one entry of [known]. */
fun sameShortcut(a: String, b: String, known: List<Shortcut>?): Boolean {
    if (a == b) return true
    if (known == null) return false
    val first = known.named(a) ?: return false
    return known.named(b) == first
}

/** The latest list noted for [cwd] (null and `""` are one folder), or null when none was. Snapshot state. */
fun knownShortcuts(cwd: String?): List<Shortcut>? = commandStore[cwd.orEmpty()]?.get(0)

/**
 * Keeps [list] itself (not a copy) as the list for [cwd] (null and `""` are one folder), replacing what
 * was there. Callers hand over lists nobody changes afterwards and may compare by identity.
 */
fun alertShortcuts(cwd: String?, list: List<Shortcut>) {
    val key = cwd.orEmpty()
    if (commandStore[key]?.get(0) === list) return
    commandStore[key] = arrayOf(list)
}

// ---- private helpers ----

/**
 * The one app-wide store, folder to list. Compose snapshot state so drawing screens see new lists.
 * Each list sits in a one-element array: arrays compare by identity, so noting a list that is equal
 * to, but not the same instance as, the stored one really replaces it (the map's persistent backing
 * keeps the old value when the new one is `==`).
 */
private val commandStore = mutableStateMapOf<String, Array<List<Shortcut>>>()

private const val SLASH = "/"
private const val BANG = "!"
private const val KIND_LOCAL = "local"
private const val KIND_SKILL = "ability"
private const val KIND_PROMPT = "words_sent"
private const val KIND_BASH = "shell_command"

/** The commands Claude Code runs itself, compared exactly (all lower case). */
private val OWN_COMMANDS: Set<String> = setOf(
    "add-dir", "advisor", "agents", "allowed-tools", "autocompact", "btw", "bug", "clear", "color",
    "compact", "config", "context", "cost", "doctor", "effort", "exit", "export", "fast", "feedback",
    "focus", "help", "hooks", "ide", "login", "logout", "loops", "mcp", "memory", "model", "new",
    "output-style", "permissions", "plugin", "privacy-settings", "quit", "rate-limit-options",
    "reload-plugins", "reload-skills", "rename", "reset", "resume", "rewind", "settings", "skills",
    "stats", "status", "stop", "tasks", "theme", "todos", "upgrade", "usage", "usage-credits",
    "version", "workflows",
)

/** A built-in entry runs by itself when its name or an alias is one of Claude Code's own commands. */
private fun Shortcut.runsItself(): Boolean =
    stock && (name in OWN_COMMANDS || otherNames.any { it in OWN_COMMANDS })

private fun Char.isAsciiLetterOrDigit(): Boolean = this in 'a'..'z' || this in 'A'..'Z' || this in '0'..'9'

/** Space, tab, line feed, carriage return, form feed, vertical tab. */
private fun Char.isAsciiSpace(): Boolean =
    this == ' ' || this == '\t' || this == '\n' || this == '\r' || this == '\u000C' || this == '\u000B'

/** A slash, an ASCII letter or digit, then ASCII letters, digits, `_`, `.`, `:` or `-`; nothing else. */
private fun isCommandName(text: String): Boolean {
    if (text.length < 2 || text[0] != '/' || !text[1].isAsciiLetterOrDigit()) return false
    for (i in 2 until text.length) {
        val c = text[i]
        if (!(c.isAsciiLetterOrDigit() || c == '_' || c == '.' || c == ':' || c == '-')) return false
    }
    return true
}

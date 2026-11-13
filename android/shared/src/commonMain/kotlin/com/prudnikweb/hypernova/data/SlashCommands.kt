package com.prudnikweb.hypernova.data

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.mutableStateMapOf

/** One entry of a project's "/" list, as Claude Code offers it there. */
@Immutable
data class SlashCommand(
    val name: String,
    val description: String,
    val argumentHint: String,
    val aliases: List<String>,
    val builtin: Boolean,
    val terminal: Boolean = false,
)

/** A command the person ran: `"/name"` with its args, or `"!"` with a shell line. */
@Immutable
data class CommandRun(val name: String, val args: String, val kind: String, val guessed: Boolean = false) {
    val bash: Boolean get() = kind == "bash" || name == "!"

    val type: CommandKind
        get() = when {
            bash -> CommandKind.Bash
            kind == "local" -> CommandKind.Local
            kind == "skill" -> CommandKind.Skill
            else -> CommandKind.Prompt
        }

    val bare: String get() = name.removePrefix("/")

    fun refined(known: List<SlashCommand>?): CommandRun {
        if (!guessed || bash || known == null) return this
        val found = known.find(name) ?: return this
        val ownLocal = found.builtin && (found.name in OWN_COMMANDS || found.aliases.any { it in OWN_COMMANDS })
        val want = if (ownLocal) "local" else "prompt"
        return if (want == kind) this else copy(kind = want)
    }

    companion object {
        fun typed(text: String): CommandRun? {
            val t = text.trim()
            if (t.startsWith("!")) {
                val line = t.substring(1).trim()
                return if (line.isEmpty()) null else CommandRun("!", line, "bash", guessed = true)
            }
            if (!t.startsWith("/")) return null
            var cut = 0
            while (cut < t.length && !isAsciiSpace(t[cut])) cut++
            val word = t.substring(0, cut)
            if (!isCommandName(word)) return null
            val rest = if (cut < t.length) t.substring(cut + 1).trim() else ""
            val kind = if (word.substring(1).lowercase() in OWN_COMMANDS) "local" else "prompt"
            return CommandRun(word, rest, kind, guessed = true)
        }

        fun lead(text: String): IntRange? {
            val start = text.indexOfFirst { !it.isWhitespace() }
            if (start < 0) return null
            return when (text[start]) {
                '!' -> start..start
                '/' -> {
                    var end = start
                    while (end < text.length && !text[end].isWhitespace()) end++
                    val word = text.substring(start, end)
                    if (isCommandName(word) || (word == "/" && end == text.length)) start until end else null
                }
                else -> null
            }
        }

        private fun isAsciiSpace(c: Char): Boolean =
            c == ' ' || c == '\t' || c == '\n' || c == '\r' || c == '\u000C' || c == '\u000B'

        private fun isAsciiAlnum(c: Char): Boolean = c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9'

        private fun isCommandName(word: String): Boolean {
            if (word.length < 2 || word[0] != '/' || !isAsciiAlnum(word[1])) return false
            for (i in 2 until word.length) {
                val c = word[i]
                if (!(isAsciiAlnum(c) || c == '_' || c == '.' || c == ':' || c == '-')) return false
            }
            return true
        }
    }
}

/** Claude Code's own commands, the ones it runs itself (all lower case; compared exactly). */
private val OWN_COMMANDS: Set<String> = setOf(
    "effort", "model", "compact", "clear", "reset", "new", "context", "usage", "cost", "stats",
    "config", "settings", "fast", "rename", "color", "theme", "login", "logout", "resume", "export",
    "rewind", "help", "status", "permissions", "allowed-tools", "memory", "mcp", "agents", "hooks", "doctor",
    "add-dir", "exit", "quit", "plugin", "todos", "ide", "upgrade", "output-style", "privacy-settings",
    "reload-plugins", "reload-skills", "skills", "autocompact", "rate-limit-options", "usage-credits",
    "advisor", "btw", "version", "stop", "tasks", "workflows", "loops", "focus", "bug", "feedback",
)

/** The first command named [name] (one leading "/" ignored); failing that, the first with it as an alias. */
fun List<SlashCommand>.find(name: String): SlashCommand? {
    val bare = name.removePrefix("/")
    for (c in this) if (c.name == bare) return c
    for (c in this) if (bare in c.aliases) return c
    return null
}

/** Whether [a] and [b] name one command, by exact equality or by resolving to the same entry of [known]. */
fun sameCommand(a: String, b: String, known: List<SlashCommand>?): Boolean {
    if (a == b) return true
    if (known == null) return false
    val found = known.find(a) ?: return false
    return known.find(b) == found
}

/** The last "/" list noted per project folder; `null` folder is stored as "". Snapshot state, so reads are observed. */
private val commandStore = mutableStateMapOf<String, List<SlashCommand>>()

fun knownCommands(cwd: String?): List<SlashCommand>? = commandStore[cwd ?: ""]

fun noteCommands(cwd: String?, list: List<SlashCommand>) {
    commandStore[cwd ?: ""] = list
}

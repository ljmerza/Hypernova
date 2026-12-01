package com.prudnikweb.hypernova.data.notify

/**
 * A notification's words, before Android reads its resources: a plain text from the data, an app's string by its
 * `R.string` id (with its own arguments), the agent's name, or lines (joined by line breaks; a bullet line reads
 * "• " and its words).
 */
sealed interface Say {
    data class Text(val text: String) : Say
    data class Res(val id: Int, val args: List<Say> = emptyList()) : Say
    /** The agent's name as the app says it (`engineName`): Codex's when [codex], else Claude's. */
    data class AgentName(val codex: Boolean) : Say
    data class Lines(val lines: List<Say>) : Say
    data class Bullet(val item: Say) : Say
}

/** [this] as text: [res] reads a string resource with its arguments already spelled, [agent] the agent's name. */
fun Say.spell(res: (Int, List<String>) -> String, agent: (Boolean) -> String): String = when (this) {
    is Say.Text -> text
    is Say.Res -> res(id, args.map { it.spell(res, agent) })
    is Say.AgentName -> agent(codex)
    is Say.Lines -> lines.joinToString("\n") { it.spell(res, agent) }
    is Say.Bullet -> "• " + item.spell(res, agent)
}

package com.prudnikweb.hypernova.data.providers

import androidx.compose.runtime.Immutable

/** Where a provider sends Claude Code's requests. Subscription: the login Claude Code already has. */
enum class BackendKind { Subscription, OpenRouter, Compatible }

data class ModelPicks(val main: String = "", val opus: String = "", val sonnet: String = "", val haiku: String = "")

enum class ModelRole { Main, Opus, Sonnet, Haiku }

/** The pick for [role]. */
fun ModelPicks.pickFor(role: ModelRole): String = when (role) {
    ModelRole.Main -> main
    ModelRole.Opus -> opus
    ModelRole.Sonnet -> sonnet
    ModelRole.Haiku -> haiku
}

/** A copy with [role] set to [value]. */
fun ModelPicks.with(role: ModelRole, value: String): ModelPicks = when (role) {
    ModelRole.Main -> copy(main = value)
    ModelRole.Opus -> copy(opus = value)
    ModelRole.Sonnet -> copy(sonnet = value)
    ModelRole.Haiku -> copy(haiku = value)
}

enum class BackendTroubleKind { OutOfCredit, KeyRejected, Throttled, Silent, Other }

/** The provider's current trouble. capReached: an OutOfCredit from a cap someone set. freesAtMs: when a Throttled one lifts, if said. detail: the server's own words. */
@Immutable
data class BackendTrouble(
    val kind: BackendTroubleKind,
    val detail: String = "",
    val capReached: Boolean = false,
    val freesAtMs: Long? = null,
)

enum class SpendReadError { KeyRejected, Unreachable }

/** What's left to spend, as far as the provider tells. leftUsd: dollars under a cap (null: no cap, so the balance can't be told). */
@Immutable
data class Spend(
    val leftUsd: Double?,
    val spentTodayUsd: Double?,
    val freeLeft: Int?,
    val freeDaily: Int?,
    val readError: SpendReadError? = null,
)

@Immutable
data class Backend(
    val id: String,
    val name: String,
    val kind: BackendKind,
    val address: String?,
    val keyStored: Boolean,
    val picks: ModelPicks,
    val included: Boolean,
    val trouble: BackendTrouble? = null,
    val spend: Spend? = null,
)

/**
 * A newer version of an agent that the server found. latest: the newer version, as the server words it.
 * canUpdate: the update can be started from this app. command: when it can't, what to run on the server
 * instead, if said. updating: an update is running on the server now.
 */
@Immutable
data class AgentUpdate(val latest: String, val canUpdate: Boolean, val command: String?, val updating: Boolean)

enum class ClaudeAccountState { Fine, Resting, SignedOut, PlanEnded, OnHold, OutOfCredit, Unknown }

/** version is null when unknown. backgroundSessions is null when the server doesn't say. */
@Immutable
data class ClaudeFacts(
    val installed: Boolean,
    val version: String?,
    val account: ClaudeAccountState,
    val plan: String?,
    val backgroundSessions: Boolean?,
    val update: AgentUpdate? = null,
)

@Immutable
data class CodexSignIn(val isSignedIn: Boolean, val usesApiKey: Boolean, val plan: String?)

/** usable: installed and new enough. inUse: switched on here. reached: the server is talking to it. oldestAllowed: the oldest version that works, if said. */
@Immutable
data class CodexFacts(
    val usable: Boolean,
    val inUse: Boolean,
    val reached: Boolean,
    val version: String?,
    val oldestAllowed: String?,
    val problem: String?,
    val signIn: CodexSignIn?,
    val update: AgentUpdate? = null,
)

/** server: this server's name. codex is null when Codex isn't on the server. */
@Immutable
data class OverviewFacts(val server: String, val claude: ClaudeFacts, val codex: CodexFacts?, val backends: List<Backend>)

/** One line of words about an account; needsOwner lines are drawn in the warning colour. */
data class AccountSummary(val text: String, val needsOwner: Boolean)

/** What a key check found. works, keyRejected, noCredit, throttled, wrongServer or noAnswer. */
enum class KeyCheckState { Works, KeyRejected, NoCredit, Throttled, WrongServer, NoAnswer }

/** words: the server's own sentence, blank when it gave none. models: model ids a compatible endpoint listed, may be empty. */
@Immutable
data class KeyCheck(val state: KeyCheckState, val words: String, val models: List<String> = emptyList(), val spend: Spend? = null)

/** An answer from the server. Declined carries the server's refusal code, if any, and its sentence. */
sealed interface Reply<out T> {
    data class Done<T>(val value: T) : Reply<T>
    data class Declined(val code: String?, val message: String) : Reply<Nothing>
}

/** What is saved. Not a data class: toString must not contain the key. */
class BackendDraft(val name: String, val kind: BackendKind, val address: String, val key: String?, val picks: ModelPicks) {
    override fun toString(): String =
        "BackendDraft(name=$name, kind=$kind, address=$address, key=${if (key != null) "present" else "absent"}, picks=$picks)"

    override fun equals(other: Any?): Boolean =
        other is BackendDraft && other.name == name && other.kind == kind && other.address == address &&
            other.key == key && other.picks == picks

    override fun hashCode(): Int = listOf(name, kind, address, key, picks).hashCode()
}

@Immutable
data class SavedBackend(val backend: Backend, val verdict: KeyCheck?, val keyRemoved: Boolean)

/** One model on offer. id: the model id the provider uses (absent: use alias). name: what to call it. */
@Immutable
data class OfferedModel(val id: String?, val alias: String?, val name: String)

@Immutable
data class ModelOffer(val backendId: String, val models: List<OfferedModel>)

@Immutable
data class ModelChoice(val id: String, val name: String?)

enum class EditorPart { Name, Address, Key, Elsewhere }

package io.github.ljmerza.nebrio.data.providers

import io.github.ljmerza.nebrio.data.AgentUpdateNotice
import io.github.ljmerza.nebrio.data.BackendInfo
import io.github.ljmerza.nebrio.data.BackendRejected
import io.github.ljmerza.nebrio.data.BackendStatus
import io.github.ljmerza.nebrio.data.BackendStored
import io.github.ljmerza.nebrio.data.BackendTrial
import io.github.ljmerza.nebrio.data.CodexIdentity
import io.github.ljmerza.nebrio.data.Credit
import io.github.ljmerza.nebrio.data.Identity
import io.github.ljmerza.nebrio.data.LlmList
import io.github.ljmerza.nebrio.data.Station
import io.github.ljmerza.nebrio.data.hasClaude
import io.github.ljmerza.nebrio.data.CodexFacts as WireCodexFacts

/*
 * The hub's records in the words of the agents-and-providers pages (`ui/providers`): what both apps feed them.
 */

fun backendKindOf(kind: String): BackendKind = when (kind) {
    "anthropic" -> BackendKind.Subscription
    "openrouter" -> BackendKind.OpenRouter
    else -> BackendKind.Compatible
}

fun BackendKind.wire(): String = when (this) {
    BackendKind.Subscription -> "anthropic"
    BackendKind.OpenRouter -> "openrouter"
    BackendKind.Compatible -> "self_hosted"
}

private fun Credit.spend() = Spend(
    leftOver, spentToday, freeRemaining, freeCap,
    when (trouble) {
        null -> null
        "key_refused" -> SpendReadError.KeyRejected
        else -> SpendReadError.Unreachable
    },
)

fun BackendInfo.pageBackend(): Backend = Backend(
    ref, name, backendKindOf(category), endpoint, secretStored,
    ModelPicks(llms.main.orEmpty(), llms.opus.orEmpty(), llms.sonnet.orEmpty(), llms.haiku.orEmpty()),
    shipped,
    standing?.let {
        val trouble = when (it.condition) {
            BackendStatus.CREDIT_OUT -> BackendTroubleKind.OutOfCredit
            BackendStatus.KEY_REFUSED -> BackendTroubleKind.KeyRejected
            BackendStatus.CAPPED -> BackendTroubleKind.Throttled
            BackendStatus.UNREACHABLE_NOW -> BackendTroubleKind.Silent
            else -> BackendTroubleKind.Other
        }
        BackendTrouble(trouble, it.content, it.spendCap, it.refillTime)
    },
    credit?.spend(),
)

fun Identity.accountState(now: Long): ClaudeAccountState = when (condition) {
    Identity.FINE -> ClaudeAccountState.Fine
    Identity.CAPPED -> if (capNow(now) != null) ClaudeAccountState.Resting else ClaudeAccountState.Fine
    Identity.SIGNED_OUT -> ClaudeAccountState.SignedOut
    Identity.PLAN_ABSENT -> ClaudeAccountState.PlanEnded
    Identity.PAUSED_NOW -> ClaudeAccountState.OnHold
    Identity.CREDIT_OUT -> ClaudeAccountState.OutOfCredit
    else -> ClaudeAccountState.Unknown
}

fun CodexIdentity.signInFacts(): CodexSignIn = CodexSignIn(loggedIn, onKey, tier)

private fun AgentUpdateNotice.facts() = AgentUpdate(latest, canUpdate, command, updating)

private fun WireCodexFacts.facts() = CodexFacts(present, isOn, linked, release, lower, issue, identity?.signInFacts(), update?.facts())

fun BackendTrial.keyCheck(): KeyCheck = KeyCheck(
    when (condition) {
        BackendTrial.FINE -> KeyCheckState.Works
        BackendTrial.KEY_REFUSED -> KeyCheckState.KeyRejected
        BackendTrial.CREDIT_OUT -> KeyCheckState.NoCredit
        BackendTrial.CAPPED -> KeyCheckState.Throttled
        BackendTrial.NOTHING_THERE -> KeyCheckState.WrongServer
        else -> KeyCheckState.NoAnswer
    },
    content, llms.orEmpty(), credit?.spend(),
)

fun BackendStored.savedBackend(): SavedBackend = SavedBackend(backend.pageBackend(), trial?.keyCheck(), secretCleared)

fun LlmList.offer(): ModelOffer = ModelOffer(backendId, llms.map { OfferedModel(it.llm, it.setTo, it.name) })

fun <T, R> Result<T>.pageReply(map: (T) -> R): Reply<R> = fold(
    onSuccess = { Reply.Done(map(it)) },
    onFailure = { e -> Reply.Declined((e as? BackendRejected)?.causeWord, e.message.orEmpty()) },
)

/** Everything the overview shows about [hub], as of [nowMs]. */
fun overviewFacts(hub: Station, nowMs: Long): OverviewFacts = OverviewFacts(
    server = hub.computer.name,
    claude = ClaudeFacts(
        installed = hub.hasClaude,
        version = (hub.claude?.release ?: hub.computer.claudeRelease)?.takeIf { hub.hasClaude },
        account = hub.identity.accountState(nowMs),
        plan = hub.identity.tier,
        backgroundSessions = hub.claude?.agents,
        update = hub.claude?.update?.facts()?.takeIf { hub.hasClaude },
    ),
    codex = hub.codex?.facts(),
    backends = hub.backends.map { it.pageBackend() },
)

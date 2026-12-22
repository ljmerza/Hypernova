package io.github.ljmerza.nebrio.data

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject

// Saved accounts on the client's side (docs/PROTOCOL.md, "Saved accounts"): for Claude Code and for Codex, the accounts the owner saved on a
// server, which one is main, which one is live, and the calls that save, switch, rename, mark and remove. The server keeps the sign-ins and
// swaps the live one; the apps only ask and show what it says, so no token ever reaches them. A refusal arrives as AgentSettingRefused with the
// server's own words; the server's ask before a switch arrives as AccountSwitchAsked with the words to show, naming how many sessions run.

/** One saved account. [email] is what its sign-in says, or null. */
@Immutable
data class SavedAccount(val id: String, val name: String, val email: String?, val isMain: Boolean, val isLive: Boolean, val savedAt: Long)

/** What is live now for an agent: [state] is one of [NONE], [SAVED] (its [id] is a saved account), [UNSAVED], [UNKNOWN] or [UNREADABLE]. */
@Immutable
data class LiveSignIn(val state: String, val id: String?, val email: String?) {
    /** A sign-in no saved account has, which Save current as… can keep. */
    val isUnsaved: Boolean get() = state == UNSAVED

    companion object {
        const val NONE = "none"
        const val SAVED = "saved"
        const val UNSAVED = "unsaved"
        const val UNKNOWN = "unknown"
        const val UNREADABLE = "unreadable"
    }
}

/**
 * One agent's accounts on a server. [isAvailable] false: saved sign-ins can't be swapped for it there, and [why] says why (the server's
 * words). [running] is how many of its sessions run now.
 */
@Immutable
data class AgentAccounts(
    val agent: String,
    val isAvailable: Boolean,
    val why: String?,
    val running: Int,
    val live: LiveSignIn,
    val accounts: List<SavedAccount>,
) {
    val main: SavedAccount? get() = accounts.firstOrNull { it.isMain }
    val liveAccount: SavedAccount? get() = accounts.firstOrNull { it.isLive }
}

/** What a server says of every agent it has. */
@Immutable
data class AccountsView(val agents: List<AgentAccounts>) {
    fun of(agent: String): AgentAccounts? = agents.firstOrNull { it.agent == agent }

    companion object {
        fun read(o: JSONObject): AccountsView {
            val list = o.optJSONArray("engines")
            return AccountsView(objects(list).mapNotNull { agent(it) })
        }

        private fun objects(a: JSONArray?): List<JSONObject> = if (a == null) emptyList() else (0 until a.length()).mapNotNull { a.opt(it) as? JSONObject }

        private fun text(o: JSONObject, key: String): String? = (o.opt(key) as? String)?.takeIf { it.isNotBlank() }

        private fun agent(o: JSONObject): AgentAccounts? {
            val name = text(o, "engine") ?: return null
            val live = o.optJSONObject("live")
            return AgentAccounts(
                agent = name,
                isAvailable = o.opt("available") != false,
                why = text(o, "why"),
                running = (o.opt("running") as? Number)?.toInt() ?: 0,
                live = LiveSignIn(live?.let { text(it, "state") } ?: LiveSignIn.NONE, live?.let { text(it, "id") }, live?.let { text(it, "email") }),
                accounts = objects(o.optJSONArray("accounts")).mapNotNull { a ->
                    val id = text(a, "id") ?: return@mapNotNull null
                    SavedAccount(id, a.optString("name", ""), text(a, "email"), a.opt("main") == true, a.opt("live") == true, (a.opt("savedAt") as? Number)?.toLong() ?: 0L)
                },
            )
        }
    }
}

/** The server wants a switch confirmed first: [words] are its own, naming both accounts and how many sessions run. */
class AccountSwitchAsked(val words: String) : StationException(words)

/** The accounts' calls, over [station]'s generic call. Every answer is the whole [AccountsView] as the server now has it. */
class AccountCalls(private val station: Station) {
    suspend fun list(): Result<AccountsView> = station.agentExt("GET", PATH).map(AccountsView::read)

    /** Keeps the sign-in that is live now for [agent] under [name]. */
    suspend fun save(agent: String, name: String): Result<AccountsView> = post(agent, "save", JSONObject().put("name", name))

    /**
     * Makes [account] (an id) the live sign-in of [agent], or its main one with [main]. With [sure] false the server checks everything and
     * answers with its ask ([AccountSwitchAsked]), or with the reason it refuses.
     */
    suspend fun switchTo(agent: String, account: String?, main: Boolean, sure: Boolean): Result<AccountsView> {
        val body = JSONObject().put("sure", sure)
        if (main) body.put("main", true) else body.put("account", account ?: "")
        val got = post(agent, "switch", body)
        val e = got.exceptionOrNull() as? AgentSettingRefused
        if (e != null && e.code == CONFIRM_NEEDED) return Result.failure(AccountSwitchAsked(e.message ?: ""))
        return got
    }

    suspend fun rename(agent: String, account: String, name: String): Result<AccountsView> = post(agent, "rename", JSONObject().put("account", account).put("name", name))

    suspend fun makeMain(agent: String, account: String): Result<AccountsView> = post(agent, "main", JSONObject().put("account", account))

    suspend fun remove(agent: String, account: String): Result<AccountsView> = post(agent, "remove", JSONObject().put("account", account))

    private suspend fun post(agent: String, action: String, body: JSONObject): Result<AccountsView> =
        station.agentExt("POST", "$PATH/${agent.filter { it.isLetter() }}/$action", body, slow = true).map(AccountsView::read)

    companion object {
        const val PATH = "/api/accounts"
        const val CONFIRM_NEEDED = "confirm_needed"
    }
}

/**
 * What this device last heard of each server's saved accounts, for its page in Settings. Compose state: whatever reads it composes again when it
 * changes. A server that has none (an older one) is [Entry.tooOld], and the apps draw nothing of accounts for it.
 */
object AccountsBook {
    @Immutable
    data class Entry(val view: AccountsView? = null, val failure: String? = null, val tooOld: Boolean = false, val busy: Boolean = false)

    private var entries: Map<String, Entry> by mutableStateOf(emptyMap())

    /** Which server [hub] is: a paired one's id; a test's hub names its own here. */
    var keyOf: (Station) -> String = { (it as? NetStation)?.serverId ?: it.computer.name }

    fun of(hub: Station): Entry? = entries[keyOf(hub)]

    /** Asks [hub]'s server, and keeps what it answers. */
    suspend fun look(hub: Station): Result<AccountsView> {
        val key = keyOf(hub)
        entries = entries + (key to (entries[key] ?: Entry()).copy(busy = true))
        val r = AccountCalls(hub).list()
        take(key, r, remember = true)
        return r
    }

    /** Runs a call that answers the whole view, and keeps its answer; a failure (and the server's ask) is only returned. */
    suspend fun act(hub: Station, call: suspend (AccountCalls) -> Result<AccountsView>): Result<AccountsView> {
        val key = keyOf(hub)
        entries = entries + (key to (entries[key] ?: Entry()).copy(busy = true))
        val r = call(AccountCalls(hub))
        take(key, r, remember = false)
        return r
    }

    /** [remember]: a failure is kept on the entry (for the list that couldn't be read); an action's failure is only the caller's to show. */
    private fun take(key: String, r: Result<AccountsView>, remember: Boolean) {
        val before = entries[key] ?: Entry()
        entries = entries + (key to r.fold(
            onSuccess = { before.copy(view = it, failure = null, tooOld = false, busy = false) },
            onFailure = { e ->
                if (remember) before.copy(failure = e.message, tooOld = e is AgentSettingsTooOld, busy = false) else before.copy(busy = false)
            },
        ))
    }

    /** Tests: [entry] as [hub]'s, or forget everything. */
    fun put(hub: Station, entry: Entry) {
        entries = entries + (keyOf(hub) to entry)
    }

    fun forget() {
        entries = emptyMap()
    }
}

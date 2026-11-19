package com.prudnikweb.hypernova.data

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.snapshots.SnapshotStateList

/** One screen of the app. [key] identifies the screen for its saved state. */
sealed interface Route {
    val key: String

    data object Home : Route {
        override val key get() = "home"
    }

    data class Session(val id: String) : Route {
        override val key get() = "session:$id"
    }

    data class Files(
        val root: String,
        val title: String,
        val start: String = root,
        val pickFor: String? = null,
    ) : Route {
        override val key get() = if (pickFor == null) "files:$root" else "files-pick:$pickFor:$root"
    }

    data class FileView(val path: String) : Route {
        override val key get() = "file:$path"
    }

    data class Web(
        val url: String,
        val title: String,
        val preview: Boolean = false,
        val port: Int? = null,
    ) : Route {
        override val key get() = "web:$url"
    }

    data class Terminal(val sessionId: String) : Route {
        override val key get() = "terminal:$sessionId"
    }

    data class Agent(val sessionId: String, val agentId: String) : Route {
        override val key get() = "agent:$sessionId:$agentId"
    }

    data object Statistics : Route {
        override val key get() = "statistics"
    }

    data object Scheduled : Route {
        override val key get() = "scheduled"
    }

    data object Providers : Route {
        override val key get() = "providers"
    }

    data class AgentSettings(val agent: String) : Route {
        override val key get() = "agent-settings:$agent"
    }

    data class McpServers(val agent: String) : Route {
        override val key get() = "mcp:$agent"
    }

    data class McpServerPage(val agent: String, val name: String, val scope: String, val folder: String?) : Route {
        override val key get() = "mcp:$agent:$scope:$folder:$name"
    }

    data class McpEdit(val agent: String, val name: String?, val scope: String?, val folder: String?) : Route {
        override val key get() = "mcp-edit:$agent:$scope:$folder:$name"
    }

    data class Plugins(val agent: String) : Route {
        override val key get() = "plugins:$agent"
    }

    data class PluginPage(
        val agent: String,
        val id: String,
        val scope: String,
        val folder: String?,
        val enabled: Boolean,
    ) : Route {
        override val key get() = "plugin:$agent:$scope:$folder:$id"
    }

    data class PluginBrowse(val agent: String, val folder: String?) : Route {
        override val key get() = "plugin-browse:$agent:$folder"
    }

    data class Skills(val agent: String) : Route {
        override val key get() = "skills:$agent"
    }

    data class AgentEnv(val agent: String) : Route {
        override val key get() = "agent-env:$agent"
    }

    data class AgentRules(val agent: String) : Route {
        override val key get() = "agent-rules:$agent"
    }

    data class AgentRaw(val agent: String) : Route {
        override val key get() = "agent-raw:$agent"
    }

    data class AgentForm(val agent: String) : Route {
        override val key get() = "agent-form:$agent"
    }

    data object ConnectionLog : Route {
        override val key get() = "connection-log"
    }

    data class ServerSettings(val server: String) : Route {
        override val key get() = "settings-server:$server"
    }

    data object NotificationSettings : Route {
        override val key get() = "settings-notifications"
    }

    data object TopBarSettings : Route {
        override val key get() = "settings-top-bar"
    }

    data object CardSwipeSettings : Route {
        override val key get() = "settings-card-swipes"
    }

    data object TypingVoiceSettings : Route {
        override val key get() = "settings-typing-voice"
    }

    data object LogSettings : Route {
        override val key get() = "settings-logs"
    }

    data object Tips : Route {
        override val key get() = "tips"
    }

    data class ProviderEdit(val id: String?, val kind: String) : Route {
        override val key get() = if (id == null) "provider:new-$kind" else "provider:$id"
    }
}

/** The screens the person has open, bottom first. All changes are made to [stack] in place. */
class Nav {
    val stack: SnapshotStateList<Route> = mutableStateListOf(Route.Home)

    val top: Route get() = stack.last()

    val depth: Int get() = stack.size

    fun push(r: Route) {
        if (stack.lastOrNull() != r) stack.add(r)
    }

    fun pop(): Boolean {
        if (stack.size <= 1) return false
        stack.removeAt(stack.lastIndex)
        return true
    }

    fun replaceTop(r: Route) {
        if (stack.size <= 1) push(r) else if (stack[stack.lastIndex] != r) stack[stack.lastIndex] = r
    }

    fun reset() = become(listOf(Route.Home))

    fun openSession(id: String, fresh: Boolean = false) = become(sessionStack(stack.toList(), id, fresh))

    fun switchSession(id: String) {
        if (stack.any { it.isSessionOwn() }) openSession(id)
    }

    // Brings the stack to [target] while keeping the entries it already shares at the bottom, and
    // writes nothing at all when it is already there.
    private fun become(target: List<Route>) {
        if (stack.toList() == target) return
        var same = 0
        while (same < stack.size && same < target.size && stack[same] == target[same]) same++
        if (same < stack.size) stack.removeRange(same, stack.size)
        if (same < target.size) stack.addAll(target.subList(same, target.size))
    }
}

private fun Route.isSessionOwn(): Boolean = this is Route.Session || this is Route.Agent || this is Route.Terminal

/** The stack that opening session [id] leads to; never a session above another session. */
fun sessionStack(stack: List<Route>, id: String, fresh: Boolean = false): List<Route> {
    val s = Route.Session(id)
    return when {
        stack.lastOrNull() == s -> stack
        fresh || stack.any { it.isSessionOwn() } -> listOf(Route.Home, s)
        else -> stack + s
    }
}

val Route.isSettingsPage: Boolean
    get() = when (this) {
        Route.Home, is Route.Session, is Route.Files, is Route.FileView,
        is Route.Web, is Route.Terminal, is Route.Agent -> false

        Route.Statistics, Route.Scheduled, Route.Providers, is Route.ProviderEdit,
        is Route.AgentSettings, is Route.McpServers, is Route.McpServerPage, is Route.McpEdit,
        is Route.Plugins, is Route.PluginPage, is Route.PluginBrowse, is Route.Skills,
        is Route.AgentEnv, is Route.AgentRaw, is Route.AgentRules, is Route.AgentForm,
        Route.ConnectionLog, is Route.ServerSettings, Route.NotificationSettings,
        Route.TopBarSettings, Route.CardSwipeSettings, Route.TypingVoiceSettings,
        Route.LogSettings, Route.Tips -> true
    }

/** Whether the stack is a walk through Settings (pages, plus web pages opened from them) above its bottom. */
fun inSettings(stack: List<Route>): Boolean {
    if (stack.size < 2 || !stack[1].isSettingsPage) return false
    return stack.drop(1).all { it.isSettingsPage || it is Route.Web }
}

/** The pairing screen's states. */
sealed interface PairFlow {
    @Immutable
    data class Working(val link: PairLink) : PairFlow

    @Immutable
    data class Done(val macName: String) : PairFlow

    @Immutable
    data class Failed(
        val link: PairLink?,
        val problem: Problem?,
        val message: String?,
        val code: String? = null,
        val retryAfterSeconds: Int = 0,
    ) : PairFlow
}

@Immutable
data class Toast(val id: Long, val text: String)

/** A question asked before something irreversible; [onConfirm] runs on yes. */
class Confirm(
    val title: String,
    val body: String,
    val action: String,
    val danger: Boolean,
    val onConfirm: () -> Unit,
)

/** True when [link] names a different server from the [current] one (names compared without case). */
fun replacesAnother(current: Pairing, link: PairLink): Boolean =
    !current.macName.equals(link.macName, ignoreCase = true)

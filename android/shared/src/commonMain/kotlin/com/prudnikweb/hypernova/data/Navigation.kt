package com.prudnikweb.hypernova.data

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.mutableStateListOf

/** One screen of the app. [slot] identifies the screen for its saved state. */
sealed interface Screen {
    val slot: String

    data object Front : Screen {
        override val slot get() = "home"
    }

    data class Chat(val ref: String) : Screen {
        override val slot get() = "session:$ref"
    }

    data class Documents(
        val topFolder: String,
        val heading: String,
        val openAt: String = topFolder,
        val pickFor: String? = null,
    ) : Screen {
        override val slot get() = if (pickFor == null) "files:$topFolder" else "files-pick:$pickFor:$topFolder"
    }

    data class Document(val location: String) : Screen {
        override val slot get() = "file:$location"
    }

    data class Page(
        val link: String,
        val heading: String,
        val preview: Boolean = false,
        val port: Int? = null,
    ) : Screen {
        override val slot get() = "web:$link"
    }

    data class Tty(val chatId: String) : Screen {
        override val slot get() = "terminal:$chatId"
    }

    data class Worker(val chatId: String, val workerId: String) : Screen {
        override val slot get() = "agent:$chatId:$workerId"
    }

    data object Statistics : Screen {
        override val slot get() = "statistics"
    }

    data object Scheduled : Screen {
        override val slot get() = "scheduled"
    }

    data object Backends : Screen {
        override val slot get() = "providers"
    }

    data class AgentSettings(val agent: String) : Screen {
        override val slot get() = "agent-settings:$agent"
    }

    data class McpServers(val agent: String) : Screen {
        override val slot get() = "mcp:$agent"
    }

    data class McpServerPage(val agent: String, val name: String, val scope: String, val folder: String?) : Screen {
        override val slot get() = "mcp:$agent:$scope:$folder:$name"
    }

    data class McpEdit(val agent: String, val name: String?, val scope: String?, val folder: String?) : Screen {
        override val slot get() = "mcp-edit:$agent:$scope:$folder:$name"
    }

    data class Plugins(val agent: String) : Screen {
        override val slot get() = "plugins:$agent"
    }

    data class PluginPage(
        val agent: String,
        val id: String,
        val scope: String,
        val folder: String?,
        val enabled: Boolean,
    ) : Screen {
        override val slot get() = "plugin:$agent:$scope:$folder:$id"
    }

    data class PluginBrowse(val agent: String, val folder: String?) : Screen {
        override val slot get() = "plugin-browse:$agent:$folder"
    }

    data class Skills(val agent: String) : Screen {
        override val slot get() = "skills:$agent"
    }

    data class AgentEnv(val agent: String) : Screen {
        override val slot get() = "agent-env:$agent"
    }

    data class AgentRules(val agent: String) : Screen {
        override val slot get() = "agent-rules:$agent"
    }

    data class AgentRaw(val agent: String) : Screen {
        override val slot get() = "agent-raw:$agent"
    }

    data class AgentForm(val agent: String) : Screen {
        override val slot get() = "agent-form:$agent"
    }

    data object DialLog : Screen {
        override val slot get() = "connection-log"
    }

    data class ServerSettings(val server: String) : Screen {
        override val slot get() = "settings-server:$server"
    }

    data class IsolatedSettings(val server: String) : Screen {
        override val slot get() = "settings-isolated:$server"
    }

    data object NotificationSettings : Screen {
        override val slot get() = "settings-notifications"
    }

    data object TopBarSettings : Screen {
        override val slot get() = "settings-top-bar"
    }

    data object CardSwipeSettings : Screen {
        override val slot get() = "settings-card-swipes"
    }

    data object TypingVoiceSettings : Screen {
        override val slot get() = "settings-typing-voice"
    }

    data object LogSettings : Screen {
        override val slot get() = "settings-logs"
    }

    data object Tips : Screen {
        override val slot get() = "tips"
    }

    data class BackendEdit(val ref: String?, val category: String) : Screen {
        override val slot get() = if (ref == null) "provider:new-$category" else "provider:$ref"
    }
}

/** The screens the person has open, bottom first. All changes are made to [screens] in place. */
class Navigator {
    val screens = mutableStateListOf<Screen>(Screen.Front)

    val current: Screen get() = screens.last()

    val count: Int get() = screens.size

    fun open(r: Screen) {
        if (screens.lastOrNull() != r) screens.add(r)
    }

    fun back(): Boolean {
        if (screens.size <= 1) return false
        screens.removeAt(screens.lastIndex)
        return true
    }

    fun swapTop(r: Screen) {
        if (screens.size <= 1) open(r) else if (screens[screens.lastIndex] != r) screens[screens.lastIndex] = r
    }

    fun home() = become(listOf(Screen.Front))

    fun openSession(id: String, fresh: Boolean = false) = become(sessionStack(screens.toList(), id, fresh))

    fun switchSession(id: String) {
        if (screens.any { it.isSessionOwn() }) openSession(id)
    }

    // Brings the stack to [target] while keeping the entries it already shares at the bottom, and
    // writes nothing at all when it is already there.
    private fun become(target: List<Screen>) {
        if (screens.toList() == target) return
        var same = 0
        while (same < screens.size && same < target.size && screens[same] == target[same]) same++
        if (same < screens.size) screens.removeRange(same, screens.size)
        if (same < target.size) screens.addAll(target.subList(same, target.size))
    }
}

private fun Screen.isSessionOwn(): Boolean = this is Screen.Chat || this is Screen.Worker || this is Screen.Tty

/** The stack that opening session [id] leads to; never a session above another session. */
fun sessionStack(stack: List<Screen>, id: String, fresh: Boolean = false): List<Screen> {
    val s = Screen.Chat(id)
    return when {
        stack.lastOrNull() == s -> stack
        fresh || stack.any { it.isSessionOwn() } -> listOf(Screen.Front, s)
        else -> stack + s
    }
}

val Screen.isSettingsPage: Boolean
    get() = when (this) {
        Screen.Front, is Screen.Chat, is Screen.Documents, is Screen.Document,
        is Screen.Page, is Screen.Tty, is Screen.Worker -> false

        Screen.Statistics, Screen.Scheduled, Screen.Backends, is Screen.BackendEdit,
        is Screen.AgentSettings, is Screen.McpServers, is Screen.McpServerPage, is Screen.McpEdit,
        is Screen.Plugins, is Screen.PluginPage, is Screen.PluginBrowse, is Screen.Skills,
        is Screen.AgentEnv, is Screen.AgentRaw, is Screen.AgentRules, is Screen.AgentForm,
        Screen.DialLog, is Screen.ServerSettings, is Screen.IsolatedSettings, Screen.NotificationSettings,
        Screen.TopBarSettings, Screen.CardSwipeSettings, Screen.TypingVoiceSettings,
        Screen.LogSettings, Screen.Tips -> true
    }

/** Whether the stack is a walk through Settings (pages, plus web pages opened from them) above its bottom. */
fun inSettings(stack: List<Screen>): Boolean {
    if (stack.size < 2 || !stack[1].isSettingsPage) return false
    return stack.drop(1).all { it.isSettingsPage || it is Screen.Page }
}

/** Where a pairing attempt stands: in progress, finished, or failed. */
sealed interface EnrolSteps {
    @Immutable
    data class Busy(val url: EnrolUrl) : EnrolSteps

    @Immutable
    data class Finished(val computerName: String) : EnrolSteps

    @Immutable
    data class Broke(
        val url: EnrolUrl?,
        val issue: Issue?,
        val sentence: String?,
        val cause: String? = null,
        val waitSeconds: Int = 0,
    ) : EnrolSteps
}

@Immutable
data class Flash(val ref: Long, val content: String)

/** A question asked before something irreversible; [onYes] runs on yes. */
class AreYouSure(
    val heading: String,
    val mainText: String,
    val intent: String,
    val risky: Boolean,
    val onYes: () -> Unit,
)

/** True when [link] names a different server from the [current] one (names compared without case). */
fun swapsComputer(current: Enrolment, link: EnrolUrl): Boolean =
    !current.computerName.equals(link.computerName, ignoreCase = true)

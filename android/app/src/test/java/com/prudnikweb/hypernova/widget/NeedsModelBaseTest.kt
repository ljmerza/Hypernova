package com.prudnikweb.hypernova.widget

import com.prudnikweb.hypernova.data.AgentKind
import com.prudnikweb.hypernova.data.LinkState
import com.prudnikweb.hypernova.data.Phase
import com.prudnikweb.hypernova.data.Question
import com.prudnikweb.hypernova.data.Session
import com.prudnikweb.hypernova.data.SessionState
import com.prudnikweb.hypernova.data.TermLink
import com.prudnikweb.hypernova.data.TermMenu
import com.prudnikweb.hypernova.data.WApproval

/** Host data for the model's tests, built with named arguments only (abstract: it holds no tests itself). */
abstract class NeedsModelBaseTest {
    internal fun session(
        id: String,
        name: String = "",
        project: String = "proj",
        state: SessionState = SessionState.Working,
        phase: Phase? = null,
        activity: String = "",
        term: TermLink? = null,
        menu: TermMenu? = null,
        createdAt: Long = 0L,
        agent: String = AgentKind.CLAUDE,
        switchedTo: String? = null,
    ) = Session(
        hex = "h-$id", id = id, name = name, project = project, state = state, model = "opus", mode = "default",
        activity = activity, updatedAt = 0L, phase = phase ?: Phase.of(state), term = term, menu = menu,
        createdAt = createdAt, agent = agent, switchedTo = switchedTo,
    )

    internal val term = TermLink(id = "t1", mac = 1, phone = 0)

    internal fun approval(
        id: String,
        sessionId: String,
        createdAt: Long = 0L,
        expiresAt: Long? = null,
        kind: String = "tool",
        toolName: String = "Bash",
        input: Map<String, String> = mapOf("command" to "git status"),
        summary: String = "",
        questions: List<Question> = emptyList(),
        plan: String? = null,
    ) = WApproval(
        id = id, sessionId = sessionId, createdAt = createdAt, expiresAt = expiresAt, kind = kind, toolName = toolName,
        summary = summary, input = input, reason = null, canAlways = false, questions = questions, plan = plan,
    )

    internal fun question(text: String) = Question(question = text, header = "Q", multiSelect = false, options = emptyList())

    internal fun option(label: String) = TermMenu.Option(label = label, detail = null, current = false)

    /** Claude Code's permission dialog: Yes (0), Yes and don't ask again (1), No (2). */
    internal fun dialog(
        id: String = "m1",
        tool: String? = "Bash command",
        command: String? = "rm -rf build",
        question: String = "Do you want to proceed?",
        body: List<String> = listOf("Remove the build folder", "Do you want to proceed?"),
    ) = TermMenu(
        id = id, title = null, body = body,
        options = listOf(option("Yes"), option("Yes, and don't ask again"), option("No")),
        cursor = 0, more = false, cancel = true, alt = null,
        permission = TermMenu.Permission(tool = tool, command = command, question = question),
    )

    internal fun menu(id: String = "menu1", title: String? = null, body: List<String> = emptyList()) = TermMenu(
        id = id, title = title, body = body, options = listOf(option("One"), option("Two")),
        cursor = 0, more = false, cancel = true, alt = null,
    )

    internal fun source(
        id: String = "srv",
        name: String = "studio",
        link: LinkState = LinkState.Connected,
        synced: Boolean = true,
        sessions: List<Session> = emptyList(),
        approvals: List<WApproval> = emptyList(),
    ) = WidgetModel.Source(id, name, link, synced, sessions, approvals)

    internal fun row(
        server: String = "srv",
        sessionId: String = "s1",
        title: String = "",
        project: String = "proj",
        kind: WidgetModel.Kind = WidgetModel.Kind.Tool,
        tool: String = "Bash",
        detail: String = "git status",
        whole: Boolean = true,
        askId: String? = "a1",
        allowChoice: Int = -1,
        denyChoice: Int = -1,
        more: Int = 0,
        since: Long = 0L,
        expiresAt: Long = 0L,
        deny: Boolean = false,
        allow: Boolean = false,
        answering: WidgetModel.Answering? = null,
    ) = WidgetModel.Row(
        server = server, sessionId = sessionId, title = title, project = project, kind = kind, tool = tool,
        detail = detail, whole = whole, askId = askId, allowChoice = allowChoice, denyChoice = denyChoice,
        more = more, since = since, expiresAt = expiresAt, deny = deny, allow = allow, answering = answering,
    )
}

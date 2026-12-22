package io.github.ljmerza.nebrio.widget

import io.github.ljmerza.nebrio.data.EngineKind
import io.github.ljmerza.nebrio.data.ReachState
import io.github.ljmerza.nebrio.data.ChatStage
import io.github.ljmerza.nebrio.data.Inquiry
import io.github.ljmerza.nebrio.data.Chat
import io.github.ljmerza.nebrio.data.ChatState
import io.github.ljmerza.nebrio.data.TtyLine
import io.github.ljmerza.nebrio.data.Dialog
import io.github.ljmerza.nebrio.data.PermitRecord

/** Host data for the model's tests, built with named arguments only (abstract: it holds no tests itself). */
abstract class NeedsModelBaseTest {
    internal fun session(
        id: String,
        name: String = "",
        project: String = "proj",
        state: ChatState = ChatState.Busy,
        phase: ChatStage? = null,
        activity: String = "",
        term: TtyLine? = null,
        menu: Dialog? = null,
        createdAt: Long = 0L,
        agent: String = EngineKind.CLAUDE,
        switchedTo: String? = null,
    ) = Chat(
        tag = "h-$id", ref = id, name = name, workspace = project, condition = state, llm = "opus", permissionLevel = "default",
        busyWith = activity, touchedTime = 0L, stage = phase ?: ChatStage.from(state), tty = term, dialog = menu,
        madeTime = createdAt, engine = agent, movedTo = switchedTo,
    )

    internal val term = TtyLine(ref = "t1", computerCols = 1, handsetCols = 0)

    internal fun approval(
        id: String,
        sessionId: String,
        createdAt: Long = 0L,
        expiresAt: Long? = null,
        kind: String = "call",
        toolName: String = "Bash",
        input: Map<String, String> = mapOf("command" to "git status"),
        summary: String = "",
        questions: List<Inquiry> = emptyList(),
        plan: String? = null,
    ) = PermitRecord(
        ref = id, chatRef = sessionId, madeTime = createdAt, lapseTime = expiresAt, category = kind, function = toolName,
        gist = summary, toolArgs = input, cause = null, canRemember = false, inquiries = questions, proposal = plan,
    )

    internal fun question(text: String) = Inquiry(inquiry = text, chip = "Q", pickMany = false, alternatives = emptyList())

    internal fun option(label: String) = Dialog.Choice(caption = label, subline = null, selected = false)

    /** Claude Code's permission dialog: Yes (0), Yes and don't ask again (1), No (2). */
    internal fun dialog(
        id: String = "m1",
        tool: String? = "Bash command",
        command: String? = "rm -rf build",
        question: String = "Do you want to proceed?",
        body: List<String> = listOf("Remove the build folder", "Do you want to proceed?"),
    ) = Dialog(
        ref = id, heading = null, mainText = body,
        alternatives = listOf(option("Yes"), option("Yes, and don't ask again"), option("No")),
        caret = 0, beyondShown = false, backOut = true, alternate = null,
        permission = Dialog.Permission(tool = tool, command = command, question = question),
    )

    internal fun menu(id: String = "menu1", title: String? = null, body: List<String> = emptyList()) = Dialog(
        ref = id, heading = title, mainText = body, alternatives = listOf(option("One"), option("Two")),
        caret = 0, beyondShown = false, backOut = true, alternate = null,
    )

    internal fun source(
        id: String = "srv",
        name: String = "studio",
        link: ReachState = ReachState.Open,
        synced: Boolean = true,
        sessions: List<Chat> = emptyList(),
        approvals: List<PermitRecord> = emptyList(),
    ) = WidgetState.Source(id, name, link, synced, sessions, approvals)

    internal fun row(
        server: String = "srv",
        sessionId: String = "s1",
        title: String = "",
        project: String = "proj",
        kind: WidgetState.Kind = WidgetState.Kind.Tool,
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
        answering: WidgetState.Replying? = null,
    ) = WidgetState.Line(
        server = server, sessionId = sessionId, heading = title, workspace = project, kind = kind, tool = tool,
        detail = detail, whole = whole, askId = askId, allowChoice = allowChoice, denyChoice = denyChoice,
        more = more, since = since, expiresAt = expiresAt, deny = deny, allow = allow, answering = answering,
    )
}

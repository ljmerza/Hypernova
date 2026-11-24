package com.prudnikweb.hypernova.data.notify

import com.prudnikweb.hypernova.data.AgentKind
import com.prudnikweb.hypernova.data.Notice
import com.prudnikweb.hypernova.data.Question
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.Session
import com.prudnikweb.hypernova.data.SessionState
import com.prudnikweb.hypernova.data.TermLink
import com.prudnikweb.hypernova.data.TermMenu
import com.prudnikweb.hypernova.data.WApproval

// Shared builders for the Shade tests (host types with named arguments only).

fun anAsk(
    id: String = "a1",
    sessionId: String = "s1",
    kind: String = "call",
    toolName: String = "Bash",
    summary: String = "Run ls -la",
    input: Map<String, String> = mapOf("command" to "ls -la"),
    reason: String? = null,
    questions: List<Question> = emptyList(),
    plan: String? = null,
    agentId: String? = null,
    agentLabel: String? = null,
): WApproval = WApproval(
    id = id, sessionId = sessionId, createdAt = 0L, expiresAt = null, kind = kind, toolName = toolName,
    summary = summary, input = input, reason = reason, canAlways = false, questions = questions, plan = plan,
    agentId = agentId, agentLabel = agentLabel,
)

fun aQuestion(text: String = "Which one?", vararg labels: String = arrayOf("Red", "Blue"), multi: Boolean = false): Question =
    Question(question = text, header = "Pick", multiSelect = multi, options = labels.map { Question.Option(label = it, description = null) })

fun aSession(
    id: String = "s1",
    name: String = "Fixer",
    project: String = "shop",
    agent: String = AgentKind.CLAUDE,
    menu: TermMenu? = null,
): Session = Session(
    hex = "h", id = id, name = name, project = project, state = SessionState.NeedsYou, model = "m", mode = "default",
    activity = "", updatedAt = 0L, term = TermLink(id = "t", mac = 1, phone = 1), menu = menu, agent = agent,
)

fun aMenu(
    id: String = "m1",
    title: String? = "Pick a colour",
    body: List<String> = emptyList(),
    labels: List<String> = listOf("Red", "Blue"),
    permission: TermMenu.Permission? = null,
    shownAt: Long? = 77L,
): TermMenu = TermMenu(
    id = id, title = title, body = body,
    options = labels.mapIndexed { i, l -> TermMenu.Option(label = l, detail = null, current = i == 0) },
    cursor = 0, more = false, cancel = true, alt = null, permission = permission, shownAt = shownAt,
)

fun aPermissionMenu(
    command: String?,
    tool: String? = "Bash command",
    question: String = "Do you want to proceed?",
    id: String = "pm",
    labels: List<String> = listOf("Yes", "Yes, and don't ask again for git commands in /src", "No"),
): TermMenu =
    aMenu(
        id = id, title = null, body = listOf(question),
        labels = labels,
        permission = TermMenu.Permission(tool = tool, command = command, question = question),
    )

fun aNotice(
    kind: Notice.Kind,
    sessionId: String? = "s1",
    id: String = "n1",
    title: String = "Fixer",
    text: String = "Done with the tests",
    menu: TermMenu? = null,
): Notice = Notice(id = id, kind = kind, sessionId = sessionId, title = title, text = text, menu = menu)

private val resNames: Map<Int, String> by lazy {
    R.string::class.java.declaredFields
        .filter { it.type == Int::class.javaPrimitiveType && java.lang.reflect.Modifier.isStatic(it.modifiers) }
        .associate { it.isAccessible = true; it.getInt(null) to it.name }
}

/** Words as the tests read them: a resource by its name, its arguments in brackets. */
fun Say?.read(): String = this?.spell(
    { id, args -> (resNames[id] ?: "#$id") + if (args.isEmpty()) "" else args.joinToString(",", "(", ")") },
    { codex -> if (codex) "Codex" else "Claude" },
) ?: "<none>"

fun Say?.readOrNull(): String? = this?.read()

/** A shade on the JVM: what was posted and cancelled, and what Android would list as active. */
class FakeTray : Tray {
    val posted = mutableListOf<Card>()
    val cancelled = mutableListOf<Int>()
    val cancelledTagged = mutableListOf<Pair<String?, Int>>()
    var shade: List<InShade> = emptyList()
    var activeFails = false

    override fun post(card: Card) { posted += card }
    override fun cancel(tag: String?, id: Int) { cancelled += id; cancelledTagged += tag to id }
    override fun active(): List<InShade> = if (activeFails) throw IllegalStateException("no") else shade
}

class FakeEnv(
    var post: Boolean = true,
    var allowed: Set<Notice.Kind> = Notice.Kind.values().toSet(),
    var labels: Map<String?, String> = emptyMap(),
    var sessions: Map<String, Session> = emptyMap(),
) : Env {
    override fun canPost(): Boolean = post
    override fun allows(kind: Notice.Kind): Boolean = kind in allowed
    override fun label(server: String?): String? = labels[server]
    override fun session(server: String?, id: String): Session? = sessions[id]
    override fun untitled(): String = "Untitled session"
}

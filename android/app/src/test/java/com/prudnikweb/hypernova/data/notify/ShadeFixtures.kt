package com.prudnikweb.hypernova.data.notify

import com.prudnikweb.hypernova.data.EngineKind
import com.prudnikweb.hypernova.data.Alert
import com.prudnikweb.hypernova.data.Inquiry
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.Chat
import com.prudnikweb.hypernova.data.ChatState
import com.prudnikweb.hypernova.data.TtyLine
import com.prudnikweb.hypernova.data.Dialog
import com.prudnikweb.hypernova.data.PermitRecord

// Shared builders for the Shade tests (host types with named arguments only).

fun anAsk(
    id: String = "a1",
    sessionId: String = "s1",
    kind: String = "call",
    toolName: String = "Bash",
    summary: String = "Run ls -la",
    input: Map<String, String> = mapOf("command" to "ls -la"),
    reason: String? = null,
    questions: List<Inquiry> = emptyList(),
    plan: String? = null,
    agentId: String? = null,
    agentLabel: String? = null,
): PermitRecord = PermitRecord(
    ref = id, chatRef = sessionId, madeTime = 0L, lapseTime = null, category = kind, function = toolName,
    gist = summary, toolArgs = input, cause = reason, canRemember = false, inquiries = questions, proposal = plan,
    workerRef = agentId, workerCaption = agentLabel,
)

fun aQuestion(text: String = "Which one?", vararg labels: String = arrayOf("Red", "Blue"), multi: Boolean = false): Inquiry =
    Inquiry(inquiry = text, chip = "Pick", pickMany = multi, alternatives = labels.map { Inquiry.Choice(caption = it, about = null) })

fun aSession(
    id: String = "s1",
    name: String = "Fixer",
    project: String = "shop",
    agent: String = EngineKind.CLAUDE,
    menu: Dialog? = null,
): Chat = Chat(
    tag = "h", ref = id, name = name, workspace = project, condition = ChatState.YourTurn, llm = "m", permissionLevel = "default",
    busyWith = "", touchedTime = 0L, tty = TtyLine(ref = "t", computerCols = 1, handsetCols = 1), dialog = menu, engine = agent,
)

fun aMenu(
    id: String = "m1",
    title: String? = "Pick a colour",
    body: List<String> = emptyList(),
    labels: List<String> = listOf("Red", "Blue"),
    permission: Dialog.Permission? = null,
    shownAt: Long? = 77L,
): Dialog = Dialog(
    ref = id, heading = title, mainText = body,
    alternatives = labels.mapIndexed { i, l -> Dialog.Choice(caption = l, subline = null, selected = i == 0) },
    caret = 0, beyondShown = false, backOut = true, alternate = null, permission = permission, shownAt = shownAt,
)

fun aPermissionMenu(
    command: String?,
    tool: String? = "Bash command",
    question: String = "Do you want to proceed?",
    id: String = "pm",
    labels: List<String> = listOf("Yes", "Yes, and don't ask again for git commands in /src", "No"),
): Dialog =
    aMenu(
        id = id, title = null, body = listOf(question),
        labels = labels,
        permission = Dialog.Permission(tool = tool, command = command, question = question),
    )

fun aNotice(
    kind: Alert.Sort,
    sessionId: String? = "s1",
    id: String = "n1",
    title: String = "Fixer",
    text: String = "Done with the tests",
    menu: Dialog? = null,
): Alert = Alert(ref = id, category = kind, chatId = sessionId, heading = title, content = text, menu = menu)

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
    var allowed: Set<Alert.Sort> = Alert.Sort.values().toSet(),
    var labels: Map<String?, String> = emptyMap(),
    var sessions: Map<String, Chat> = emptyMap(),
) : Env {
    override fun canPost(): Boolean = post
    override fun allows(kind: Alert.Sort): Boolean = kind in allowed
    override fun label(server: String?): String? = labels[server]
    override fun session(server: String?, id: String): Chat? = sessions[id]
    override fun untitled(): String = "Untitled session"
}

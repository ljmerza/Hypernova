package com.prudnikweb.hypernova.ui.screens

import com.prudnikweb.hypernova.data.ShortcutCall
import com.prudnikweb.hypernova.data.PatchLine
import com.prudnikweb.hypernova.data.Post
import com.prudnikweb.hypernova.data.Computer
import com.prudnikweb.hypernova.data.PermissionRules
import com.prudnikweb.hypernova.data.Workspace
import com.prudnikweb.hypernova.data.BackendInfo
import com.prudnikweb.hypernova.data.BackendLlms
import com.prudnikweb.hypernova.data.RuleSource
import com.prudnikweb.hypernova.data.Chat
import com.prudnikweb.hypernova.data.ChatState
import com.prudnikweb.hypernova.data.Shortcut
import com.prudnikweb.hypernova.data.TtyLine
import com.prudnikweb.hypernova.data.Dialog
import com.prudnikweb.hypernova.data.TodoNow
import com.prudnikweb.hypernova.data.Allowance
import com.prudnikweb.hypernova.data.PermitRecord
import com.prudnikweb.hypernova.data.Why

/**
 * The screen tests' sample data: a few sessions in each of Home's groups, their approvals and a
 * transcript. Times are relative to [NOW] (set again as each test starts, by [resetPrefs]), so
 * "2m ago" and "for 12 min" read the same on every run and in every snapshot. Nothing in a
 * snapshot may show a wall-clock time made from them ("Started 3:05 PM").
 */
object Samples {
    var NOW: Long = System.currentTimeMillis()
    private const val MIN = 60_000L

    // Ids, so tests name what they mean.
    const val BUILD = "s-build" // Needs input: a Bash ask, answerable from its card.
    const val DEPLOY = "s-deploy" // Needs input: Claude Code's own dialog in its terminal.
    const val PARSER = "s-parser" // Working: a to-do under way, 12 minutes into its turn.
    const val WIDGETS = "s-widgets" // Working.
    const val ZETA = "s-zeta" // Completed 2 minutes ago.
    const val MID = "s-mid" // Completed 20 minutes ago.
    const val ALPHA = "s-alpha" // Completed an hour ago.

    fun mac() = Computer(name = "vega", reachable = true, over = Computer.OVER_LOCAL, link = "https://192.168.1.20:47323", release = "0.9.0", claudeRelease = "2.1.316", os = Computer.LINUX)

    /** 42% of the 5-hour window (resets in 2h 10m), 18% of the week (resets in 3 days). */
    fun usage(fiveHourReported: Boolean = true) = Allowance(
        shortWindow = 0.42f, weeklyWindow = 0.18f,
        shortRefillTime = NOW + 130 * MIN + 30_000, weeklyRefillTime = NOW + 3 * 24 * 60 * MIN + 30_000,
        fiveHourReported = fiveHourReported,
    )

    fun session(
        id: String, name: String, state: ChatState, updatedAgoMin: Long, project: String = "hypernova",
        activity: String = "Idle", hex: String = id.takeLast(2), mode: String = "default",
    ) = Chat(
        tag = hex, ref = id, name = name, workspace = project, condition = state, llm = "claude-opus-5-5", permissionLevel = mode,
        busyWith = activity, touchedTime = NOW - updatedAgoMin * MIN, workFolder = "/home/owner/projects/$project",
        startedIn = "this_app", madeTime = NOW - 90 * MIN,
    )

    fun sessions(): List<Chat> = listOf(
        // Efforts as Claude Code reports them, a mix, and none (Zeta) for `default` on Home's cards.
        session(BUILD, "Fix the build", ChatState.YourTurn, 1, activity = "Bash: npm test").copy(effort = "high"),
        session(DEPLOY, "Deploy check", ChatState.YourTurn, 3, project = "infra", activity = "Waiting for you").copy(
            tty = TtyLine("t-deploy", computerCols = 0, handsetCols = 0),
            dialog = deployMenu(), effort = "medium",
        ),
        session(PARSER, "Refactor parser", ChatState.Busy, 0, activity = "Bash: gradle test").copy(
            turnStartedAt = NOW - 12 * MIN, todo = TodoNow("Running the tests", 3, 7), effort = "xhigh",
        ),
        session(WIDGETS, "Add widgets", ChatState.Busy, 0, activity = "Edit: Widget.kt").copy(turnStartedAt = NOW - 4 * MIN, effort = "high"),
        // A `claude agents` job whose process still runs: Stop on its menu (and Smart's swipe).
        session(ZETA, "Zeta cleanup", ChatState.Resting, 2, activity = "Done: removed the old flags").copy(agentJob = "j-zeta", agentRunning = true),
        session(MID, "Mid sprint notes", ChatState.Resting, 20, project = "notes", activity = "Wrote the summary").copy(effort = "medium"),
        // A job that has stopped: Delete.
        session(ALPHA, "Alpha release", ChatState.Resting, 60, activity = "Tagged v0.9.0").copy(agentJob = "j-alpha", agentRunning = false, effort = "low"),
    )

    /** Claude Code's permission dialog in Deploy check's terminal. */
    fun deployMenu() = Dialog(
        ref = "m-deploy", heading = "Bash command", mainText = listOf("Check the cluster", "Do you want to proceed?"),
        alternatives = listOf(
            Dialog.Choice("Yes", null, true),
            Dialog.Choice("Yes, and don't ask again for kubectl get", null, false),
            Dialog.Choice("No, and tell Claude what to do differently", null, false),
        ),
        caret = 0, beyondShown = false, backOut = true, alternate = null,
        permission = Dialog.Permission("Bash command", "kubectl get pods -n prod", "Do you want to proceed?", why = askRuleWhy("Bash(kubectl:*)")),
    )

    fun askRuleWhy(rule: String) = Why("ask_rule", "Ask rule $rule overrides auto mode for this command", rule, "claude")

    fun bashAsk(id: String, session: String, command: String, createdAgoMin: Long = 1, why: Why? = null) = PermitRecord(
        ref = id, chatRef = session, madeTime = NOW - createdAgoMin * MIN, lapseTime = null, category = "call", function = "Bash",
        gist = command, toolArgs = mapOf("command" to command), cause = null, canRemember = true, inquiries = emptyList(), proposal = null,
        alwaysRules = listOf("Bash(${command.substringBefore(' ')} *)"), alwaysScope = "project", why = why,
    )

    /** Fix the build waits on two Bash asks (an agent's too): Allow these 2 in its sheet. */
    fun approvals(): Map<String, List<PermitRecord>> = mapOf(
        BUILD to listOf(
            bashAsk("ap-test", BUILD, "npm test", 2, why = askRuleWhy("Bash(npm:*)")),
            bashAsk("ap-lint", BUILD, "npm run lint", 1, why = Why("no_allow_rule", "No allow rule matches npm run lint", null, "hypernova")).copy(workerCaption = "Lint fixer"),
        ),
    )

    /** Fix the build's chat: one of each kind of row, and its ask waiting at the end. */
    fun buildTranscript(): List<Post> = listOf(
        Post.Mine("u1", "The build fails on main, can you fix it?"),
        Post.Musing("th1", letterCount = 420, spentMs = 4_000),
        Post.Reply("a1", "I'll look at the failing test first."),
        Post.Call("t1", action = "Read", aim = "src/parser.ts", location = "/home/owner/projects/hypernova/src/parser.ts"),
        Post.Shell("b1", invocation = "npm run build", textRows = listOf("> tsc -p .", "src/parser.ts(12,5): error TS2322"), inFlight = false, exitStatus = 2, tookMs = 3_200),
        // Words between the calls, so no run of three folds them into one line (ToolRuns).
        Post.Reply("a15", "The counter is typed as a string."),
        Post.Patch("d1", document = "src/parser.ts", linesIn = 1, linesOut = 1, textRows = listOf(PatchLine('-', "  let n: string = 0"), PatchLine('+', "  let n: number = 0")), location = "/home/owner/projects/hypernova/src/parser.ts"),
        Post.Mine("u2", "/effort high", invocation = ShortcutCall("/effort", "high", "local")),
        Post.Reply("a2", "Fixed the type. Running the tests now."),
        Post.Permit(
            "ap-test", function = "Bash", subline = "npm test", cause = "", permitId = "ap-test",
            alwaysRules = listOf("Bash(npm test *)"), alwaysScope = "project",
        ),
    )

    fun transcripts(): Map<String, List<Post>> = mapOf(
        BUILD to buildTranscript(),
        DEPLOY to listOf(Post.Mine("u1", "Check the prod pods"), Post.Reply("a1", "Looking at the cluster.")),
        ZETA to listOf(Post.Mine("u1", "Remove the old flags"), Post.Reply("a1", "Done: removed the old flags.")),
    )

    fun projects() = listOf(
        Workspace("/home/owner/projects/hypernova", "hypernova", NOW - 5 * MIN, 4),
        Workspace("/home/owner/projects/infra", "infra", NOW - 60 * MIN, 1),
        Workspace("/home/owner/projects/notes", "notes", NOW - 24 * 60 * MIN, 1),
    )

    fun providers() = listOf(BackendInfo("anthropic", "Claude", "anthropic", null, secretStored = false, llms = BackendLlms(), shipped = true))

    fun rules() = PermissionRules(
        listOf(
            RuleSource(RuleSource.PROJECT, "/home/owner/projects/hypernova/.claude/settings.json", RuleSource.OK, allow = listOf("Bash(git status)", "Read"), ask = listOf("Bash(npm:*)"), deny = listOf("Bash(rm -rf *)"), defaultMode = null, additionalDirectories = emptyList(), clipped = false),
            RuleSource(RuleSource.USER, "/home/owner/.claude/settings.json", RuleSource.OK, allow = listOf("WebSearch"), ask = emptyList(), deny = emptyList(), defaultMode = "default", additionalDirectories = emptyList(), clipped = false),
        ),
        managedOnly = false,
    )

    fun commands() = listOf(
        Shortcut("compact", "Fold the conversation into a summary", "", emptyList(), stock = true),
        Shortcut("effort", "Set the reasoning effort", "low|medium|high", emptyList(), stock = true),
        Shortcut("review", "Review the branch", "", emptyList(), stock = false),
    )
}

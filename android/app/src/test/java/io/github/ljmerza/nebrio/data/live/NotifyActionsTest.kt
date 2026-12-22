package io.github.ljmerza.nebrio.data.live

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.content.Intent
import android.os.Bundle
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.app.RemoteInput
import io.github.ljmerza.nebrio.R
import io.github.ljmerza.nebrio.data.AndroidCore
import io.github.ljmerza.nebrio.data.HostWords
import io.github.ljmerza.nebrio.data.Kernel
import io.github.ljmerza.nebrio.data.ReachState
import io.github.ljmerza.nebrio.data.Alert
import io.github.ljmerza.nebrio.data.NotifyActions
import io.github.ljmerza.nebrio.data.Enrolment
import io.github.ljmerza.nebrio.data.live.FakeDaemon.Companion.approval
import io.github.ljmerza.nebrio.data.live.FakeDaemon.Companion.msg
import io.github.ljmerza.nebrio.data.live.FakeDaemon.Companion.refusal
import io.github.ljmerza.nebrio.data.live.FakeDaemon.Companion.session
import io.github.ljmerza.nebrio.data.live.FakeDaemon.Companion.snapshot
import io.github.ljmerza.nebrio.data.storage
import io.github.ljmerza.nebrio.widget.WidgetPush
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

/**
 * The notifications' buttons (data/NotifyActions.kt), as Android delivers them: a broadcast to the
 * receiver (not exported, so only the notifications' own PendingIntents reach it), which goes
 * through [Kernel] to the computer the notification names. Allow and Deny on an approval, Reply on a
 * session's notice; what becomes of the notification each way.
 */
@RunWith(RobolectricTestRunner::class)
class NotifyActionsTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val vega = FakeDaemon("vega")
    private lateinit var server: String
    private val nm get() = shadowOf(app.getSystemService(NotificationManager::class.java))

    private fun until(what: String, timeoutMs: Long = 10_000, cond: () -> Boolean) {
        val deadline = System.nanoTime() + timeoutMs * 1_000_000
        while (true) {
            shadowOf(Looper.getMainLooper()).idle()
            if (cond()) return
            if (System.nanoTime() > deadline) fail("timed out waiting for: $what")
            Thread.sleep(3)
        }
    }

    @Before fun pair() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        AndroidCore.init(app)
        HostWords.reset(app.storage)
        vega.snapshot = snapshot("vega", sessions = listOf(session("s1", state = "resting", title = "Fix the parser"), session("s2", state = "resting", title = "Ship the release")), approvals = listOf(approval("a1", "s1")))
        Kernel.enrolled(Enrolment(vega.base, "tok-vega", "vega", "m-vega", "dev-1"))
        server = Kernel.activeId!!
        until("linked") { Kernel.running?.reach?.condition == ReachState.Open && Kernel.running!!.pendingApprovals.isNotEmpty() }
    }

    @After fun forget() {
        for (s in Kernel.servers.toList()) Kernel.forget(s.id)
        shadowOf(Looper.getMainLooper()).idle()
        // An answer draws the widget off the main thread, and WidgetPush outlives a test: a picture dropped halfway at its end
        // would keep every later one in this process from being drawn. One more asked for and done means none is.
        var isDone = false
        WidgetPush.repaint(app) { isDone = true }
        until("the widget's last picture") { isDone }
        nm.allNotifications.clear()
        vega.close()
    }

    private fun send(action: String, build: Intent.() -> Unit) {
        app.sendBroadcast(Intent(app, NotifyActions::class.java).setAction(action).putExtra(NotifyActions.EXTRA_SERVER, server).apply(build))
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun showApproval() {
        val live = Kernel.running!!
        Kernel.alerts.permit(live.pendingApprovals.single(), live.chat("s1"), server = server)
        assertNotNull(nm.getNotification("a1".hashCode()))
    }

    private fun text(id: Int) = nm.getNotification(id)?.extras?.getCharSequence(NotificationCompat.EXTRA_TEXT)?.toString()

    private fun answers(action: String, decision: String) {
        showApproval()
        vega.ok("POST", "/api/permits/a1")
        send(action) { putExtra(NotifyActions.EXTRA_PERMIT, "a1") }
        until("the $decision") { vega.count("POST", "/api/permits/a1") == 1 }
        assertEquals(decision, vega.calls("POST", "/api/permits/a1").single().json.getString("verdict"))
        until("its notification gone") { nm.getNotification("a1".hashCode()) == null }
    }

    @Test fun allowAnswersTheApprovalAndTheNotificationGoes() = answers(NotifyActions.ACTION_GRANT, "grant")

    @Test fun denyAnswersTheApprovalAndTheNotificationGoes() = answers(NotifyActions.ACTION_REFUSE, "refuse")

    @Test fun anAnswerThatDidntGetThroughSaysSoOnTheNotification() {
        showApproval()
        vega.on("POST", "/api/permits/a1") { refusal(500, "boom", "Something went wrong.") }
        send(NotifyActions.ACTION_GRANT) { putExtra(NotifyActions.EXTRA_PERMIT, "a1") }
        until("said") { text("a1".hashCode()) == app.getString(R.string.shade_verdict_broke) }
        assertEquals(1, vega.count("POST", "/api/permits/a1"))
    }

    @Test fun anAnswerWithoutItsApprovalIdDoesNothing() {
        showApproval()
        send(NotifyActions.ACTION_GRANT) {}
        assertEquals(0, vega.count("POST", "/api/permits/a1"))
        assertNotNull(nm.getNotification("a1".hashCode()))
    }

    /** The session's notice with Reply, as an approval-free finished turn posts it. */
    private fun showNotice(): Int {
        Kernel.alerts.alert(Alert("n1", Alert.Sort.Done, "s1", "Fix the parser", "Done. Want me to commit?"), server = server)
        val id = ("session:" + (if (server == io.github.ljmerza.nebrio.data.Servers.LEGACY_ID) "s1" else "$server:s1")).hashCode()
        assertNotNull("the notice", nm.getNotification(id))
        return id
    }

    private fun reply(text: String?) = send(NotifyActions.ACTION_RESPOND) {
        putExtra(NotifyActions.EXTRA_CHAT, "s1")
        if (text != null) RemoteInput.addResultsToIntent(arrayOf(RemoteInput.Builder(NotifyActions.KEY_RESPONSE).build()), this, Bundle().apply { putCharSequence(NotifyActions.KEY_RESPONSE, text) })
    }

    @Test fun aReplySendsThePromptAndTheNoticeGoes() {
        val id = showNotice()
        vega.ok("POST", "/api/chats/s1/say", JSONObject().put("chat", session("s1", state = "busy")).put("addedToUpcoming", false))
        reply("  Yes, commit it  ")
        until("the prompt") { vega.count("POST", "/api/chats/s1/say") == 1 }
        assertEquals("Yes, commit it", vega.calls("POST", "/api/chats/s1/say").single().json.getString("content"))
        until("the notice gone") { nm.getNotification(id) == null }
    }

    @Test fun aReplyThatDidntGetThroughSaysWhyAndOffersReplyAgain() {
        val id = showNotice()
        val why = "There’s unsent text in this session’s terminal on the server. Send or clear it there first."
        vega.on("POST", "/api/chats/s1/say") { refusal(409, "unsent_text", why) { put("unsentText", "half a line") } }
        reply("Yes, commit it")
        until("said") { vega.count("POST", "/api/chats/s1/say") >= 1 && text(id) != "Done. Want me to commit?" && text(id) != null }
        val n = nm.getNotification(id)!!
        assertTrue(text(id)!!.isNotBlank())
        assertEquals("Fix the parser", n.extras.getCharSequence(NotificationCompat.EXTRA_TITLE).toString())
        assertEquals(app.getString(R.string.shade_respond), n.actions.single().title.toString())
        assertTrue("its remote input is there again", n.actions.single().remoteInputs?.isNotEmpty() == true)
    }

    @Test fun anEmptyReplyOnlyClearsTheNotice() {
        val id = showNotice()
        reply("   ")
        assertNull(nm.getNotification(id))
        assertEquals(0, vega.count("POST", "/api/chats/s1/say"))
    }

    @Test fun aReplyForAComputerNoLongerPairedSaysItWasntSent() {
        val id = showNotice()
        Kernel.forget(server)
        shadowOf(Looper.getMainLooper()).idle()
        Kernel.alerts.alert(Alert("n1", Alert.Sort.Done, "s1", "Fix the parser", "Done."), server = server)
        reply("Yes")
        assertEquals(app.getString(R.string.shade_respond_broke), text(id))
        assertEquals(0, vega.count("POST", "/api/chats/s1/say"))
    }

    // ─── Every "needs you" has its answers (owner, 2026-11-09) ───────────────

    /** [json] arrives as a new ask and is notified, as the hub does with the app in the background. */
    private fun notifyAsk(json: JSONObject): Int {
        val id = json.getString("ref")
        vega.push(msg("permit.opened") { put("permit", json) })
        until("the ask $id") { Kernel.hub(server)!!.pendingApprovals.any { it.ref == id } }
        val live = Kernel.hub(server)!!
        val a = live.pendingApprovals.first { it.ref == id }
        Kernel.alerts.permit(a, live.chat(a.chatRef), server = server)
        assertNotNull(nm.getNotification(id.hashCode()))
        return id.hashCode()
    }

    private fun titles(id: Int): List<String> = nm.getNotification(id)?.actions?.map { it.title.toString() }.orEmpty()

    /** Presses a button as Android does once the phone is unlocked: its own PendingIntent, sent. */
    private fun press(id: Int, title: String) {
        val action = nm.getNotification(id)!!.actions.first { it.title.toString() == title }
        assertTrue("$title asks for the phone to be unlocked", action.isAuthenticationRequired)
        action.actionIntent.send()
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun plan(id: String) = approval(id, "s1", summary = "Plan: ship it", kind = "proposal") {
        put("function", "ExitPlanMode").put("proposal", "# Ship it\n\n1. Build\n2. Release").put("toolArgs", JSONObject())
    }

    @Test fun aPlanHasKeepPlanningAndApprove_andApproveApprovesIt() {
        val id = notifyAsk(plan("p1"))
        assertEquals(listOf(app.getString(R.string.retain_drafting), app.getString(R.string.grant_plan)), titles(id))
        vega.ok("POST", "/api/permits/p1")
        press(id, app.getString(R.string.grant_plan))
        until("the answer") { vega.count("POST", "/api/permits/p1") == 1 }
        assertEquals("grant", vega.calls("POST", "/api/permits/p1").single().json.getString("verdict"))
        until("its notification gone") { nm.getNotification(id) == null }
    }

    @Test fun keepPlanningFromTheNotificationSaysSoAsTheCardDoes() {
        val id = notifyAsk(plan("p2"))
        vega.ok("POST", "/api/permits/p2")
        press(id, app.getString(R.string.retain_drafting))
        until("the answer") { vega.count("POST", "/api/permits/p2") == 1 }
        val body = vega.calls("POST", "/api/permits/p2").single().json
        assertEquals("refuse", body.getString("verdict"))
        assertEquals(app.getString(R.string.plan_retain_message), body.getString("sentence"))
        until("its notification gone") { nm.getNotification(id) == null }
    }

    @Test fun aPlanAnswerThatDidntGetThroughSaysSo_andItsButtonsAreThereAgain() {
        val id = notifyAsk(plan("p3"))
        vega.on("POST", "/api/permits/p3") { refusal(500, "boom", "Something went wrong.") }
        press(id, app.getString(R.string.grant_plan))
        until("said") { text(id) == app.getString(R.string.shade_verdict_broke) }
        assertEquals(listOf(app.getString(R.string.retain_drafting), app.getString(R.string.grant_plan)), titles(id))
    }

    private val which = "Which versioning scheme should releases use?"

    private fun question(id: String, labels: List<String>, multiSelect: Boolean = false, questions: Int = 1) =
        approval(id, "s1", summary = which, kind = "inquiry") {
            put("function", "AskUserQuestion").put("toolArgs", JSONObject())
            val q = { text: String ->
                JSONObject().put("inquiry", text).put("chip", "Versioning").put("pickMany", multiSelect)
                    .put("alternatives", org.json.JSONArray(labels.map { JSONObject().put("caption", it).put("about", "About $it") }))
            }
            put("inquiries", org.json.JSONArray((0 until questions).map { q(if (it == 0) which else "And then $it?") }))
        }

    @Test fun aQuestionOfThreeChoicesHasOneButtonEach_inClaudeCodesWords_andAPickAnswersIt() {
        val labels = listOf("Semver", "CalVer", "A build number the workflow bumps on each release")
        val id = notifyAsk(question("q1", labels))
        assertEquals("as Claude Code words them, cut only by Android", labels, titles(id))
        val big = nm.getNotification(id)!!.extras.getCharSequence(NotificationCompat.EXTRA_BIG_TEXT).toString()
        labels.forEach { assertTrue("$it listed whole: $big", big.contains(it)) }
        vega.ok("POST", "/api/permits/q1")
        press(id, "CalVer")
        until("the answer") { vega.count("POST", "/api/permits/q1") == 1 }
        val body = vega.calls("POST", "/api/permits/q1").single().json
        assertEquals("grant", body.getString("verdict"))
        assertEquals("CalVer", body.getJSONObject("responses").getString(which))
        assertEquals(1, body.getJSONObject("responses").length())
        until("its notification gone") { nm.getNotification(id) == null }
    }

    private fun opensTheSession(id: Int) {
        assertEquals(listOf(app.getString(R.string.notif_open)), titles(id))
        val open = nm.getNotification(id)!!.actions.single()
        assertTrue(open.isAuthenticationRequired)
        val sent = shadowOf(open.actionIntent).savedIntent
        assertEquals(io.github.ljmerza.nebrio.MainActivity.ACTION_OPEN_CHAT, sent.action)
        assertEquals("s1", sent.getStringExtra(io.github.ljmerza.nebrio.MainActivity.EXTRA_CHAT))
        assertEquals(server, sent.getStringExtra(io.github.ljmerza.nebrio.MainActivity.EXTRA_SERVER))
    }

    @Test fun moreThanThreeChoicesSeveralQuestionsOrAMultiSelectOnlyOpen() {
        opensTheSession(notifyAsk(question("q2", listOf("Semver", "CalVer", "Build number", "Date"))))
        opensTheSession(notifyAsk(question("q3", listOf("Semver", "CalVer"), multiSelect = true)))
        opensTheSession(notifyAsk(question("q4", listOf("Semver", "CalVer"), questions = 2)))
    }

    @Test fun choicesTooAlikeToTellApartOnceCutOnlyOpen() {
        opensTheSession(notifyAsk(question("q5", listOf("Release from main with tags", "Release from main without tags"))))
    }

    @Test fun aQuestionAnsweredElsewhereIsRefused_andTheNotificationSaysNothingWasSent() {
        val id = notifyAsk(question("q6", listOf("Semver", "CalVer")))
        vega.on("POST", "/api/permits/q6") { refusal(409, "settled_already", "This was already answered.") }
        press(id, "Semver")
        until("said") { text(id) == app.getString(R.string.notif_moved_on) }
        assertEquals(1, vega.count("POST", "/api/permits/q6"))
        assertEquals("nothing left to press", 0, nm.getNotification(id)!!.actions?.size ?: 0)
    }

    // ─── A terminal's menus and Claude Code's own permission dialog ─────────

    private fun menu(id: String, labels: List<String>, title: String? = which, shownAt: Long? = 1_700L, more: JSONObject.() -> Unit = {}) = JSONObject()
        .put("ref", id).put("heading", title ?: JSONObject.NULL).put("mainText", org.json.JSONArray())
        .put("alternatives", org.json.JSONArray(labels.mapIndexed { i, l -> JSONObject().put("caption", l).put("subline", JSONObject.NULL).put("selected", i == 0) }))
        .put("caret", 0).put("beyondShown", false).put("backOut", true).put("alternate", JSONObject.NULL)
        .apply { if (shownAt != null) put("appearTime", shownAt) }
        .apply(more)

    private fun dialog(id: String, command: String) = menu(id, listOf("Yes", "Yes, and don’t ask again for npm test commands", "No"), title = "Bash command") {
        put("permission", JSONObject().put("function", "Bash command").put("invocation", command).put("inquiry", "Do you want to proceed?"))
    }

    /** Session s1 waits on [menu] in its terminal, as the hub has it, and its notice is posted. */
    private fun notifyMenu(menu: JSONObject): Int {
        vega.push(msg("chat.changed") { put("chat", session("s1", state = "your_turn", title = "Fix the parser") { put("tty", JSONObject().put("ref", "t1").put("computerCols", 0).put("handsetCols", 0)).put("dialog", menu) }) })
        until("the menu") { Kernel.hub(server)!!.chat("s1")?.dialog?.ref == menu.getString("ref") }
        val m = Kernel.hub(server)!!.chat("s1")!!.dialog!!
        Kernel.alerts.alert(Alert("Waiting:s1:1", Alert.Sort.Pending, "s1", "Fix the parser", m.heading.orEmpty(), menu = m), server = server)
        val id = ("session:" + (if (server == io.github.ljmerza.nebrio.data.Servers.LEGACY_ID) "s1" else "$server:s1")).hashCode()
        assertNotNull("the notice", nm.getNotification(id))
        return id
    }

    @Test fun aPermissionDialogHasDenyAndAllow_besideItsWholeCommand_andAllowPressesItsYes() {
        val id = notifyMenu(dialog("m1", "npm test --prefix daemon"))
        assertEquals(listOf(app.getString(R.string.refuse), app.getString(R.string.let)), titles(id))
        val n = nm.getNotification(id)!!
        // Short, as an approval's (owner, 2026-11-18): the head, and the whole command as its one line.
        val head = app.getString(R.string.needs_you_head, "Fix the parser", "Bash command")
        assertEquals(head, n.extras.getCharSequence(NotificationCompat.EXTRA_TITLE).toString())
        assertEquals("npm test --prefix daemon", n.extras.getCharSequence(NotificationCompat.EXTRA_TEXT).toString())
        assertEquals("npm test --prefix daemon", n.extras.getCharSequence(NotificationCompat.EXTRA_BIG_TEXT).toString())
        // The lock screen: who waits, never the command, and no buttons.
        val locked = n.publicVersion!!
        assertEquals(android.app.Notification.VISIBILITY_PRIVATE, n.visibility)
        assertEquals(head, locked.extras.getCharSequence(NotificationCompat.EXTRA_TITLE).toString())
        assertEquals(app.getString(R.string.shade_unlock_to_see), locked.extras.getCharSequence(NotificationCompat.EXTRA_TEXT).toString())
        assertEquals(0, locked.actions?.size ?: 0)
        vega.ok("POST", "/api/chats/s1/dialog")
        press(id, app.getString(R.string.let))
        until("the answer") { vega.count("POST", "/api/chats/s1/dialog") == 1 }
        val body = vega.calls("POST", "/api/chats/s1/dialog").single().json
        assertEquals("m1", body.getString("dialogRef"))
        assertEquals("its Yes, the first option", 0, body.getInt("selection"))
        assertEquals("the showing it was posted for", 1_700L, body.getLong("appearTime"))
        until("the notice gone") { nm.getNotification(id) == null }
    }

    @Test fun denyOnAPermissionDialogPressesItsLastNo() {
        val id = notifyMenu(dialog("m2", "npm test"))
        vega.ok("POST", "/api/chats/s1/dialog")
        press(id, app.getString(R.string.refuse))
        until("the answer") { vega.count("POST", "/api/chats/s1/dialog") == 1 }
        assertEquals(2, vega.calls("POST", "/api/chats/s1/dialog").single().json.getInt("selection"))
    }

    @Test fun aPermissionDialogWhoseCommandDoesntShowWholeStillHasDenyAndAllow_andAllowPressesItsYes() {
        // Every alert offers Allow (owner, 2026-11-18, "Alerts always offer Allow"), with the line cut.
        val id = notifyMenu(dialog("m3", "echo " + "x".repeat(300)))
        assertEquals(listOf(app.getString(R.string.refuse), app.getString(R.string.let)), titles(id))
        val n = nm.getNotification(id)!!
        val text = n.extras.getCharSequence(NotificationCompat.EXTRA_TEXT).toString()
        assertTrue("one short line, cut: $text", text.endsWith("…") && text.length <= io.github.ljmerza.nebrio.data.NeedsYouSummary.LINE_MAX)
        // A tap on its body still opens the session on its server.
        val sent = shadowOf(n.contentIntent).savedIntent
        assertEquals(io.github.ljmerza.nebrio.MainActivity.ACTION_OPEN_CHAT, sent.action)
        assertEquals("s1", sent.getStringExtra(io.github.ljmerza.nebrio.MainActivity.EXTRA_CHAT))
        assertEquals(server, sent.getStringExtra(io.github.ljmerza.nebrio.MainActivity.EXTRA_SERVER))
        vega.ok("POST", "/api/chats/s1/dialog")
        press(id, app.getString(R.string.let))
        until("the answer") { vega.count("POST", "/api/chats/s1/dialog") == 1 }
        val body = vega.calls("POST", "/api/chats/s1/dialog").single().json
        assertEquals("m3", body.getString("dialogRef"))
        assertEquals("its Yes, the first option", 0, body.getInt("selection"))
    }

    @Test fun aPermissionDialogWithASecretShowsItMasked_andAllowPressesItsYes() {
        val id = notifyMenu(dialog("m6", "DB_PASSWORD=letmein ./migrate.sh --up"))
        assertEquals(listOf(app.getString(R.string.refuse), app.getString(R.string.let)), titles(id))
        val n = nm.getNotification(id)!!
        for (key in listOf(NotificationCompat.EXTRA_TITLE, NotificationCompat.EXTRA_TEXT, NotificationCompat.EXTRA_BIG_TEXT)) {
            val shown = n.extras.getCharSequence(key)?.toString().orEmpty()
            assertTrue("no secret in $key: $shown", !shown.contains("letmein"))
        }
        assertTrue(n.extras.getCharSequence(NotificationCompat.EXTRA_TEXT).toString().contains("•••"))
        vega.ok("POST", "/api/chats/s1/dialog")
        press(id, app.getString(R.string.let))
        until("the answer") { vega.count("POST", "/api/chats/s1/dialog") == 1 }
        val body = vega.calls("POST", "/api/chats/s1/dialog").single().json
        assertEquals("m6", body.getString("dialogRef"))
        assertEquals("its Yes: the real answer, not the masked words", 0, body.getInt("selection"))
    }

    @Test fun anApprovalWithALongCommandHasDenyAndAllow_andAllowAllowsIt() {
        val long = "cd /srv/app && ./gradlew --no-daemon clean assembleRelease && ./scripts/upload.sh --all --verbose --retries 3"
        val id = notifyAsk(approval("l1", "s1", summary = "Bash: $long") { put("toolArgs", JSONObject().put("command", long)) })
        assertEquals(listOf(app.getString(R.string.refuse), app.getString(R.string.let)), titles(id))
        val text = nm.getNotification(id)!!.extras.getCharSequence(NotificationCompat.EXTRA_TEXT).toString()
        assertTrue("one short line, cut: $text", text.endsWith("…") && text.length <= io.github.ljmerza.nebrio.data.NeedsYouSummary.LINE_MAX)
        vega.ok("POST", "/api/permits/l1")
        press(id, app.getString(R.string.let))
        until("the answer") { vega.count("POST", "/api/permits/l1") == 1 }
        assertEquals("grant", vega.calls("POST", "/api/permits/l1").single().json.getString("verdict"))
        until("its notification gone") { nm.getNotification(id) == null }
    }

    @Test fun anApprovalWithASecretShowsItMasked_andAllowSendsTheRealAllow() {
        val cmd = "DB_PASSWORD=letmein ./migrate.sh --up"
        val id = notifyAsk(approval("k1", "s1", summary = "Bash: $cmd") { put("toolArgs", JSONObject().put("command", cmd)) })
        assertEquals(listOf(app.getString(R.string.refuse), app.getString(R.string.let)), titles(id))
        val n = nm.getNotification(id)!!
        for (key in listOf(NotificationCompat.EXTRA_TITLE, NotificationCompat.EXTRA_TEXT, NotificationCompat.EXTRA_BIG_TEXT)) {
            val shown = n.extras.getCharSequence(key)?.toString().orEmpty()
            assertTrue("no secret in $key: $shown", !shown.contains("letmein"))
        }
        vega.ok("POST", "/api/permits/k1")
        press(id, app.getString(R.string.let))
        until("the answer") { vega.count("POST", "/api/permits/k1") == 1 }
        assertEquals("grant", vega.calls("POST", "/api/permits/k1").single().json.getString("verdict"))
    }

    @Test fun aMenuThatMovedOnIsRefused_nothingPressed_andTheNoticeSaysSo() {
        val id = notifyMenu(dialog("m4", "npm test"))
        vega.on("POST", "/api/chats/s1/dialog") { refusal(409, "dialog_closed", "That menu isn’t in the terminal any more.") }
        press(id, app.getString(R.string.let))
        until("said") { text(id) == app.getString(R.string.notif_moved_on) }
        assertEquals(1, vega.count("POST", "/api/chats/s1/dialog"))
        assertEquals(0, nm.getNotification(id)!!.actions?.size ?: 0)
    }

    @Test fun aMenuAnswerThatDidntGetThroughSaysSo_andItsButtonsAreThereAgain() {
        val id = notifyMenu(dialog("m5", "npm test"))
        vega.on("POST", "/api/chats/s1/dialog") { refusal(500, "boom", "Something went wrong.") }
        press(id, app.getString(R.string.let))
        until("said") { text(id) == app.getString(R.string.shade_verdict_broke) }
        assertEquals(listOf(app.getString(R.string.refuse), app.getString(R.string.let)), titles(id))
    }

    @Test fun aTerminalQuestionHasItsChoices_notTypeSomethingNorChatAboutThis() {
        val id = notifyMenu(menu("m6", listOf("Semver", "CalVer", "Type something.", "Chat about this")))
        assertEquals(listOf("Semver", "CalVer"), titles(id))
        vega.ok("POST", "/api/chats/s1/dialog")
        press(id, "CalVer")
        until("the answer") { vega.count("POST", "/api/chats/s1/dialog") == 1 }
        assertEquals(1, vega.calls("POST", "/api/chats/s1/dialog").single().json.getInt("selection"))
    }

    @Test fun aChecklistOrALongMenuOnlyOpens() {
        val checklist = menu("m7", listOf("server-a", "server-b", "Enable selected")) {
            put("submit", 2)
            getJSONArray("alternatives").getJSONObject(0).put("ticked", true)
            getJSONArray("alternatives").getJSONObject(1).put("ticked", false)
        }
        opensTheSession(notifyMenu(checklist))
        opensTheSession(notifyMenu(menu("m8", listOf("Opus", "Sonnet", "Haiku", "Default"))))
    }

    @Test fun aMenuFromAnOlderServerHasNoShowingToSend() {
        val id = notifyMenu(dialog("m9", "npm test").apply { remove("appearTime") })
        vega.ok("POST", "/api/chats/s1/dialog")
        press(id, app.getString(R.string.let))
        until("the answer") { vega.count("POST", "/api/chats/s1/dialog") == 1 }
        assertTrue(!vega.calls("POST", "/api/chats/s1/dialog").single().json.has("appearTime"))
    }

    @Test fun aSessionWaitingOnAMenuIsNotifiedWithItsButtons() {
        // As the hub does with the app in the background: s2 goes from idle to waiting on a dialog.
        io.github.ljmerza.nebrio.data.NotificationPrefsStore.set(app.storage, io.github.ljmerza.nebrio.data.NotificationPrefs())
        Kernel.markInView(false)
        vega.push(msg("chat.changed") { put("chat", session("s2", state = "your_turn", title = "Ship the release", lastActivityAt = 2_000L) { put("tty", JSONObject().put("ref", "t2").put("computerCols", 0).put("handsetCols", 0)).put("dialog", dialog("m10", "git push origin main")) }) })
        val id = ("session:" + (if (server == io.github.ljmerza.nebrio.data.Servers.LEGACY_ID) "s2" else "$server:s2")).hashCode()
        until("it waits") { Kernel.hub(server)!!.chat("s2")?.dialog?.ref == "m10" }
        // The hub checks again a moment later that it still waits.
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(1_600))
        until("the notice") { nm.getNotification(id) != null }
        assertEquals(listOf(app.getString(R.string.refuse), app.getString(R.string.let)), titles(id))
    }

    @Test fun anAnswerGoesToTheServerItsNotificationNames() {
        val mini = FakeDaemon("mini")
        try {
            mini.snapshot = snapshot("mini", sessions = listOf(session("s1", state = "resting", title = "Fix the parser")))
            Kernel.enrolled(Enrolment(mini.base, "tok-mini", "mini", "m-mini", "dev-mini"))
            until("both linked") { Kernel.everyHub.size == 2 && Kernel.everyHub.all { it.second.reach.condition == ReachState.Open } }
            org.junit.Assert.assertNotEquals("mini is on screen now", server, Kernel.activeId)
            val id = notifyMenu(dialog("m11", "npm test"))
            vega.ok("POST", "/api/chats/s1/dialog")
            mini.ok("POST", "/api/chats/s1/dialog")
            press(id, app.getString(R.string.let))
            until("the answer") { vega.count("POST", "/api/chats/s1/dialog") == 1 }
            assertEquals("never the one on screen", 0, mini.count("POST", "/api/chats/s1/dialog"))
        } finally {
            for (s in Kernel.servers.toList()) Kernel.forget(s.id)
            shadowOf(Looper.getMainLooper()).idle()
            mini.close()
        }
    }

    @Test fun aFailedServerUpdateOpensThatServersSettings_andGoesOnceItsFine() {
        val notice = Alert(io.github.ljmerza.nebrio.data.SERVER_UPDATE_NOTICE, Alert.Sort.ServerUpdateFailed, null, "vega", "Couldn't update to 0.14.0.")
        Kernel.alerts.alert(notice, server = server)
        val id = ("session:" + (if (server == io.github.ljmerza.nebrio.data.Servers.LEGACY_ID) notice.ref else "$server:${notice.ref}")).hashCode()
        val n = nm.getNotification(id)!!
        val sent = shadowOf(n.contentIntent).savedIntent
        assertEquals(io.github.ljmerza.nebrio.MainActivity.ACTION_SERVER_UPDATE, sent.action)
        assertEquals(server, sent.getStringExtra(io.github.ljmerza.nebrio.MainActivity.EXTRA_SERVER))
        assertEquals("vega", n.extras.getString(android.app.Notification.EXTRA_TITLE))
        assertEquals("nothing to press: it says what happened", 0, n.actions?.size ?: 0)
        Kernel.alerts.cancelServerUpdate(server)
        org.junit.Assert.assertNull(nm.getNotification(id))
    }
}

package com.prudnikweb.hypernova.data.notify

import kotlinx.coroutines.withTimeoutOrNull
import com.prudnikweb.hypernova.data.Answer
import com.prudnikweb.hypernova.data.Notice
import com.prudnikweb.hypernova.data.Notifier
import com.prudnikweb.hypernova.data.NotifySent
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.Session
import com.prudnikweb.hypernova.data.SessionState
import com.prudnikweb.hypernova.data.WApproval
import kotlin.coroutines.cancellation.CancellationException

/** A button's intent, as the Android side reads it. */
interface Bag {
    fun text(key: String): String?
    fun flag(key: String): Boolean
    /** The Int extra, or null without one. */
    fun whole(key: String): Int?
    /** The Long extra, or null without one. */
    fun long(key: String): Long?
    /** The reply's typed words (`RemoteInput`'s `KEY_REPLY`), or null. */
    fun typed(): String?
}

/** What a button asks the receiver to do. */
sealed interface Errand {
    /** Whether the broadcast is held (`goAsync`) while it's done. */
    val held: Boolean get() = true

    data object None : Errand { override val held: Boolean get() = false }
    data object Sample : Errand { override val held: Boolean get() = false }
    data class Verdict(val id: String, val allow: Boolean, val server: String?) : Errand
    data class Plan(val id: String, val session: String, val approve: Boolean, val server: String?) : Errand
    data class Pick(val id: String, val session: String, val question: String, val label: String, val server: String?) : Errand
    data class Menu(val session: String, val menu: String, val choice: Int, val shownAt: Long?, val server: String?) : Errand
    data class Reply(val session: String, val server: String?, val words: String) : Errand
}

/** Reads an intent: a missing required extra means nothing is done. */
object Intake {
    fun read(action: String?, bag: Bag, debug: Boolean): Errand {
        val server = bag.text(Wire.SERVER)
        return when (action) {
            Wire.SAMPLE -> if (debug) Errand.Sample else Errand.None
            Wire.ALLOW, Wire.DENY -> {
                val id = bag.text(Wire.APPROVAL) ?: return Errand.None
                Errand.Verdict(id, action == Wire.ALLOW, server)
            }
            Wire.PLAN -> {
                val id = bag.text(Wire.APPROVAL) ?: return Errand.None
                val session = bag.text(Wire.SESSION) ?: return Errand.None
                Errand.Plan(id, session, bag.flag(Wire.APPROVE), server)
            }
            Wire.PICK -> {
                val id = bag.text(Wire.APPROVAL) ?: return Errand.None
                val session = bag.text(Wire.SESSION) ?: return Errand.None
                val question = bag.text(Wire.QUESTION) ?: return Errand.None
                val label = bag.text(Wire.LABEL) ?: return Errand.None
                Errand.Pick(id, session, question, label, server)
            }
            Wire.MENU -> {
                val session = bag.text(Wire.SESSION) ?: return Errand.None
                val menu = bag.text(Wire.MENU_ID) ?: return Errand.None
                val choice = bag.whole(Wire.CHOICE)?.takeIf { it >= 0 } ?: return Errand.None
                Errand.Menu(session, menu, choice, bag.long(Wire.SHOWN), server)
            }
            Wire.REPLY -> {
                val session = bag.text(Wire.SESSION) ?: return Errand.None
                Errand.Reply(session, server, bag.typed()?.trim().orEmpty())
            }
            else -> Errand.None
        }
    }
}

/** One computer's hub, as the receiver uses it. Its calls may throw: that counts as not through. */
interface HubLink {
    val serverId: String
    /** The approval [id] when it is still pending here. */
    fun pending(id: String): WApproval?
    fun session(id: String): Session?
    suspend fun answer(id: String, answer: Answer): NotifySent
    suspend fun pressMenu(sessionId: String, menuId: String, choice: Int, shownAt: Long?): NotifySent
    suspend fun send(sessionId: String, text: String): Result<String>
}

/** `Core.hub` and `Core.hubForApproval`. */
interface HubFinder {
    fun hub(server: String?): HubLink?
    fun forApproval(server: String?, id: String): HubLink?
}

/** Everything the receiver does once it knows the errand; [spell] reads the app's words. */
class Errands(private val hubs: HubFinder, private val notifier: Notifier, private val spell: (Say) -> String) {
    companion object {
        /** A computer's answer not in by then counts as not through (Android gives a held broadcast about ten). */
        const val PATIENCE_MS = 9_000L
    }

    /** A sample approval and finished notice, with made-up words: nothing is answered or sent. */
    fun sample() {
        val now = System.currentTimeMillis()
        val session = Session(
            hex = "sample", id = "sample-session", name = "Sample session", project = "sample-project",
            state = SessionState.NeedsYou, model = "sample", mode = "default", activity = "", updatedAt = now,
        )
        val ask = WApproval(
            id = "sample-approval", sessionId = session.id, createdAt = now, expiresAt = null, kind = AskKind.CALL,
            toolName = "Bash", summary = "Bash: ls -la", input = mapOf("command" to "ls -la"),
            reason = "To see what the folder holds", canAlways = false, questions = emptyList(), plan = null,
        )
        notifier.approval(ask, session, false, null)
        notifier.notice(
            Notice(id = "sample-notice", kind = Notice.Kind.Finished, sessionId = session.id, title = session.name, text = "All the tests pass."),
            null,
        )
    }

    /** Allow or Deny went through the widget's path: [taken] says whether the computer took it. */
    fun allowed(e: Errand.Verdict, taken: Boolean) {
        if (taken) {
            notifier.answered(e.id)
            return
        }
        hubs.hub(e.server)?.let { repost(it, e.id) }
    }

    suspend fun run(e: Errand) {
        when (e) {
            is Errand.Plan -> answer(e.id, e.session, e.server, if (e.approve) Answer.ApprovePlan else Answer.KeepPlanning)
            is Errand.Pick -> answer(e.id, e.session, e.server, Answer.Answers(mapOf(e.question to e.label)))
            is Errand.Menu -> menu(e)
            is Errand.Reply -> reply(e)
            Errand.Sample -> sample()
            is Errand.Verdict, Errand.None -> Unit
        }
    }

    /** [block]'s value within [PATIENCE_MS] (null: not in time); a failure becomes [failed]'s. */
    private suspend fun <T> inTime(failed: (Exception) -> T, block: suspend () -> T): T? = try {
        withTimeoutOrNull(PATIENCE_MS) { block() }
    } catch (c: CancellationException) {
        throw c
    } catch (x: Exception) {
        failed(x)
    }

    private fun repost(hub: HubLink, id: String) {
        val a = hub.pending(id) ?: return
        notifier.approval(a, hub.session(a.sessionId), true, hub.serverId)
    }

    private suspend fun answer(id: String, session: String, server: String?, answer: Answer) {
        val hub = hubs.forApproval(server, id) ?: return
        when (inTime({ NotifySent.Failed }) { hub.answer(id, answer) } ?: NotifySent.Failed) {
            NotifySent.Ok -> notifier.answered(id)
            NotifySent.Moved -> notifier.answerMoved(session, id, hub.serverId)
            NotifySent.Failed -> repost(hub, id)
        }
    }

    private suspend fun menu(e: Errand.Menu) {
        val hub = hubs.hub(e.server) ?: return
        when (inTime({ NotifySent.Failed }) { hub.pressMenu(e.session, e.menu, e.choice, e.shownAt) } ?: NotifySent.Failed) {
            NotifySent.Ok -> notifier.replied(e.session, e.server)
            NotifySent.Moved -> notifier.answerMoved(e.session, null, e.server)
            NotifySent.Failed -> {
                val s = hub.session(e.session)
                val m = s?.menu
                if (s != null && m != null && m.id == e.menu) {
                    val text = m.title?.takeIf { it.isNotBlank() } ?: s.name
                    val n = Notice(id = e.session, kind = Notice.Kind.Waiting, sessionId = e.session, title = s.name, text = text, menu = m)
                    notifier.noticeFailed(n, e.server)
                } else {
                    notifier.answerMoved(e.session, null, e.server)
                }
            }
        }
    }

    private suspend fun reply(e: Errand.Reply) {
        if (e.words.isEmpty()) {
            notifier.replied(e.session, e.server)
            return
        }
        val generic = Say.Res(R.string.notif_reply_failed)
        val hub = hubs.hub(e.server)
        fun title(): String = spell(
            hub?.session(e.session)?.name?.takeIf { it.isNotBlank() }?.let { Say.Text(it) } ?: Say.Res(R.string.app_name),
        )
        if (hub == null) {
            notifier.replyFailed(e.session, title(), spell(generic), e.server)
            return
        }
        val sent = inTime({ Result.failure(it) }) { hub.send(e.session, e.words) }
        when {
            sent == null -> notifier.replyFailed(e.session, title(), spell(generic), e.server)
            sent.isSuccess -> notifier.replied(e.session, e.server)
            else -> {
                val why = sent.exceptionOrNull()?.message?.takeIf { it.isNotBlank() } ?: spell(generic)
                notifier.replyFailed(e.session, title(), why, e.server)
            }
        }
    }
}

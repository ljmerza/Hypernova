package com.prudnikweb.hypernova.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.Ruling
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.data.NeedsYouSummary
import com.prudnikweb.hypernova.data.Alert
import com.prudnikweb.hypernova.ui.components.NoticeAsk

/** The id a banner of an approval has: this, then the approval's id (the hub's notices). */
private const val ASK_NOTICE = "a:"

/**
 * The short banner for [notice] when it's an ask (a tool's, a question, a plan) on [hub]: "Needs you · <session> ·
 * <tool>" and one line of what it asks, with Deny and Allow for a tool's ask whether the whole command shows or not,
 * Open alone for a question or a plan (owner, 2026-11-17 and 2026-11-18; docs/DECISIONS.md, "Short Needs-you alerts"
 * and "Alerts always offer Allow"). Allow answers the ask by its id, so a cut or masked line still sends the real Allow.
 * Null for every other notice, which the banner draws as before. [onAnswered] is called once the computer took an
 * answer given here, to put the banner away.
 *
 * The ask is looked up among the session's waiting asks each time, so once it's answered elsewhere the banner loses its
 * Deny and Allow and keeps only Open, with the notice's own words masked on one line.
 */
@Composable
fun needsYouAsk(notice: Alert?, hub: Station?, onAnswered: () -> Unit): NoticeAsk? {
    if (notice == null || hub == null || !notice.ref.startsWith(ASK_NOTICE)) return null
    if (notice.category != Alert.Sort.Permit && notice.category != Alert.Sort.Inquiry && notice.category != Alert.Sort.Proposal) return null
    val untitled = stringResource(R.string.untitled_session)
    val sessionId = notice.chatId
    val session = sessionId?.let { hub.chat(it) }
    val ask = sessionId?.let { id -> hub.waitingAsks(id).firstOrNull { ASK_NOTICE + it.ref == notice.ref } }
    val summary = if (ask != null) NeedsYouSummary.of(ask, session, untitled) else NeedsYouSummary.of(notice, session, untitled)
    val what = when (summary.kind) {
        NeedsYouSummary.Kind.Question -> stringResource(R.string.needs_you_question)
        NeedsYouSummary.Kind.Plan -> stringResource(R.string.needs_you_plan)
        NeedsYouSummary.Kind.Tool -> summary.tool
    }
    val head = listOfNotNull(summary.session, what).joinToString(" · ")
    val tag = stringResource(R.string.notice_kind_needs_you)
    val whole = summary.exact != null
    val shown = summary.exact ?: NeedsYouSummary.cut(summary.line)
    val said = listOf(tag, head).filter { it.isNotEmpty() }.joinToString(" · ") + ". " + shown
    // Only a tool's ask is answered from the banner; a question or a plan opens its session.
    val askId = ask?.takeIf { summary.kind == NeedsYouSummary.Kind.Tool }?.ref
    fun answer(id: String, a: Ruling): suspend () -> Boolean = {
        val ok = hub.answerApproval(id, a)
        if (ok) onAnswered()
        ok
    }
    return NoticeAsk(
        noticeId = notice.ref,
        head = head,
        line = summary.exact ?: summary.line,
        whole = whole,
        said = said,
        deny = askId?.let { answer(it, Ruling.Refuse) },
        allow = askId?.let { answer(it, Ruling.Grant) },
    )
}

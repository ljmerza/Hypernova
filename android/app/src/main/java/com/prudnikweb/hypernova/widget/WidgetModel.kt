// Modified by Leonardo Merza, 2026. See NOTICE.
package com.prudnikweb.hypernova.widget

import com.prudnikweb.hypernova.data.AllowRule
import com.prudnikweb.hypernova.data.ReachState
import com.prudnikweb.hypernova.data.ChatStage
import com.prudnikweb.hypernova.data.Secrets
import com.prudnikweb.hypernova.data.Chat
import com.prudnikweb.hypernova.data.ChatState
import com.prudnikweb.hypernova.data.TerminalAsk
import com.prudnikweb.hypernova.data.PermitRecord
import com.prudnikweb.hypernova.widget.rules.AnswerNote
import com.prudnikweb.hypernova.widget.rules.AskKind
import com.prudnikweb.hypernova.widget.rules.EmptyLook
import com.prudnikweb.hypernova.widget.rules.EmptyRule
import com.prudnikweb.hypernova.widget.rules.HeaderLook
import com.prudnikweb.hypernova.widget.rules.HeaderRule
import com.prudnikweb.hypernova.widget.rules.RowFacts
import com.prudnikweb.hypernova.widget.rules.RowLook
import com.prudnikweb.hypernova.widget.rules.RowRule
import com.prudnikweb.hypernova.widget.rules.ServerLook
import com.prudnikweb.hypernova.widget.rules.ServerRule
import com.prudnikweb.hypernova.widget.rules.StableIds
import com.prudnikweb.hypernova.widget.rules.TapRoute
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.util.TimeZone

/** What the widget shows: across every paired computer, each session that needs the owner. Plain Kotlin. */
internal data class WidgetState(
    /** Some computer is paired with this phone and hasn't forgotten it. */
    val paired: Boolean,
    /** Changes reach the widget as they happen (a screen of the app shows, or the background connection runs). */
    val live: Boolean,
    /** Some paired computer has been heard from, or something was kept for one. */
    val known: Boolean,
    /** The computers with something waiting, in the order of the sources. */
    val groups: List<Group>,
    /** The names of the paired computers that can't be reached now. */
    val offline: List<String> = emptyList(),
    /** When this was last known to be current (wall clock ms; 0: never). */
    val updatedAt: Long = 0L,
) {
    /** The number of rows in all groups together. */
    val count: Int get() = groups.sumOf { it.rows.size }

    /** One computer with something waiting. A kept or offline group's rows only open; they never answer. */
    data class Group(
        val server: String,
        val name: String,
        val rows: List<Line>,
        val kept: Boolean = false,
        val offline: Boolean = false,
    )

    enum class Kind { Tool, Terminal, Question, Plan, Waiting }

    /** One session that needs the owner. */
    data class Line(
        val server: String,
        val sessionId: String,
        val title: String,
        val project: String,
        val kind: Kind,
        val tool: String,
        val detail: String,
        val whole: Boolean,
        val askId: String?,
        val allowChoice: Int = -1,
        val denyChoice: Int = -1,
        val more: Int = 0,
        val since: Long = 0L,
        val expiresAt: Long = 0L,
        val deny: Boolean = false,
        val allow: Boolean = false,
        val answering: Replying? = null,
    )

    enum class Replying { Allowing, Denying, Failed }

    /** One paired computer as its hub has it. */
    data class Source(
        val id: String,
        val name: String,
        val link: ReachState,
        val synced: Boolean,
        val sessions: List<Chat>,
        val approvals: List<PermitRecord>,
    )

    /** [o] isn't null and shows the same: equal once [updatedAt] is left aside. */
    fun sameContent(o: WidgetState?): Boolean = o != null && copy(updatedAt = 0L) == o.copy(updatedAt = 0L)

    /** What's still true at [now]: a model that isn't live loses the rows whose approval has expired by then. */
    fun at(now: Long): WidgetState {
        if (live) return this
        var removed = false
        val left = ArrayList<Group>(groups.size)
        for (g in groups) {
            val rows = g.rows.filter { it.expiresAt !in 1..now }
            if (rows.size != g.rows.size) removed = true
            if (rows.isEmpty()) continue
            left += if (rows.size == g.rows.size) g else g.copy(rows = rows)
        }
        return if (removed) copy(groups = left) else this
    }

    fun toJson(): JSONObject {
        val o = JSONObject()
        o.put(K_PAIRED, paired)
        o.put(K_KNOWN, known)
        o.put(K_UPDATED, updatedAt)
        o.put(K_OFFLINE, JSONArray(offline))
        val gs = JSONArray()
        for (g in groups) {
            val rows = JSONArray()
            for (r in g.rows) rows.put(rowJson(r))
            gs.put(JSONObject().put(K_SERVER, g.server).put(K_NAME, g.name).put(K_ROWS, rows))
        }
        o.put(K_GROUPS, gs)
        return o
    }

    companion object {
        fun unpaired(): WidgetState = WidgetState(paired = false, live = false, known = false, groups = emptyList())

        /** The stored form read back (every group kept), or null when [o] isn't that shape. */
        fun fromJson(o: JSONObject): WidgetState? = try {
            readJson(o)
        } catch (_: JSONException) {
            null
        } catch (_: ClassCastException) {
            null
        }

        fun of(
            sources: List<Source>,
            live: Boolean,
            answering: Map<String, Replying> = emptyMap(),
            done: Set<String> = emptySet(),
            kept: WidgetState? = null,
        ): WidgetState {
            val counting = sources.filter { it.link != ReachState.Unenrolled }
            if (counting.isEmpty()) return unpaired()
            var known = false
            val offline = ArrayList<String>()
            val groups = ArrayList<Group>()
            for (s in counting) {
                val isOffline = s.link == ReachState.Cut
                if (isOffline) offline += s.name
                if (s.synced) {
                    known = true
                    val rows = rowsOf(s, mayAnswer = !isOffline, answering = answering, done = done)
                    if (rows.isNotEmpty()) groups += Group(s.id, s.name, rows, kept = false, offline = isOffline)
                } else {
                    val k = kept?.groups?.firstOrNull { it.server == s.id } ?: continue
                    known = true
                    val rows = k.rows
                        .filter { it.askId == null || it.askId !in done }
                        .map { it.copy(deny = false, allow = false, answering = null) }
                    if (rows.isNotEmpty()) {
                        groups += Group(s.id, s.name.ifEmpty { k.name }, rows, kept = true, offline = isOffline)
                    }
                }
            }
            return WidgetState(paired = true, live = live, known = known, groups = groups, offline = offline)
        }

        internal const val DETAIL_MAX = AllowRule.DETAIL_MAX

        fun answerable(a: PermitRecord, max: Int = DETAIL_MAX): String? = AllowRule.answerable(a, max)

        internal fun exactText(text: String, max: Int = DETAIL_MAX): String? = AllowRule.exactText(text, max)

        fun oneLine(s: String): String = AllowRule.oneLine(s)

        // ---- the server's kind words ----

        /**
         * An approval's kind words as the server sends them. A tool's ask is `call`, which only the host's
         * `AllowRule` needs to tell apart; it reads these same words, so an approval reaches it as it came.
         */
        private const val WIRE_INQUIRY = "inquiry"
        private const val WIRE_PROPOSAL = "proposal"

        // ---- one computer's rows ----

        private val ORDER = compareBy<Line>({ it.since }, { it.sessionId })

        private fun rowsOf(s: Source, mayAnswer: Boolean, answering: Map<String, Replying>, done: Set<String>): List<Line> {
            val sessions = HashMap<String, Chat>()
            for (x in s.sessions) sessions.putIfAbsent(x.ref, x)
            val rows = ArrayList<Line>()
            val asked = LinkedHashMap<String, MutableList<PermitRecord>>()
            for (a in s.approvals) asked.getOrPut(a.chatRef) { ArrayList() } += a
            for ((sessionId, all) in asked) {
                val open = all.filter { it.ref !in done }.sortedWith(compareBy({ it.madeTime }, { it.ref }))
                if (open.isEmpty()) continue
                rows += approvalRow(s.id, sessions[sessionId], sessionId, open[0], open.size - 1, mayAnswer, answering)
            }
            for (x in s.sessions) {
                if (x.ref in asked || x.stage == ChatStage.Over || x.movedTo != null) continue
                if (rows.any { it.sessionId == x.ref }) continue
                val t = TerminalAsk.of(x)
                if (t != null) {
                    if (t.menuId !in done) rows += terminalRow(s.id, x, t, mayAnswer, answering)
                } else if (x.condition == ChatState.YourTurn) {
                    rows += waitingRow(s.id, x)
                }
            }
            return rows.sortedWith(ORDER)
        }

        private fun approvalRow(
            server: String,
            session: Chat?,
            sessionId: String,
            a: PermitRecord,
            more: Int,
            mayAnswer: Boolean,
            answering: Map<String, Replying>,
        ): Line {
            val kind = when (a.category) {
                WIRE_INQUIRY -> Kind.Question
                WIRE_PROPOSAL -> Kind.Plan
                else -> Kind.Tool
            }
            val (raw, isWhole) = AllowRule.detail(a)
            val text = raw.trim()
            val whole = kind == Kind.Tool && isWhole && exactText(text) != null
            val detail = if (whole) text else cut(Secrets.shown(text, command = kind == Kind.Tool))
            return Line(
                server = server,
                sessionId = sessionId,
                title = titleOf(session),
                project = session?.workspace ?: "",
                kind = kind,
                tool = if (kind == Kind.Tool) a.function else "",
                detail = detail,
                whole = whole,
                askId = a.ref,
                more = more,
                since = a.madeTime,
                expiresAt = a.lapseTime ?: 0L,
                deny = kind == Kind.Tool && mayAnswer,
                allow = kind == Kind.Tool && mayAnswer,
                answering = answering[a.ref],
            )
        }

        private fun terminalRow(server: String, x: Chat, t: TerminalAsk, mayAnswer: Boolean, answering: Map<String, Replying>): Line {
            val command = t.command?.trim()?.takeIf { it.isNotEmpty() }
            val whole = command != null && exactText(command) != null
            val detail = when {
                whole -> command
                command != null -> cut(Secrets.shown(command, command = true))
                else -> {
                    val q = x.dialog?.permission?.question?.takeIf { it.isNotBlank() } ?: t.lines.lastOrNull() ?: ""
                    cut(Secrets.shown(q, command = false))
                }
            }
            return Line(
                server = server,
                sessionId = x.ref,
                title = titleOf(x),
                project = x.workspace,
                kind = Kind.Terminal,
                tool = t.tool ?: "",
                detail = detail,
                whole = whole,
                askId = t.menuId,
                allowChoice = t.allow,
                denyChoice = t.deny,
                since = x.madeTime,
                deny = mayAnswer,
                allow = mayAnswer,
                answering = answering[t.menuId],
            )
        }

        private fun waitingRow(server: String, x: Chat): Line {
            val menu = x.dialog
            val words = menu?.heading?.takeIf { it.isNotBlank() } ?: menu?.mainText?.lastOrNull { it.isNotBlank() }
            val detail = if (words != null) Secrets.shown(words, command = false) else Secrets.shown(x.busyWith, command = true)
            return Line(
                server = server,
                sessionId = x.ref,
                title = titleOf(x),
                project = x.workspace,
                kind = Kind.Waiting,
                tool = "",
                detail = cut(detail),
                whole = false,
                askId = null,
                since = x.madeTime,
            )
        }

        private fun titleOf(x: Chat?): String = if (x == null) "" else Secrets.mask(x.name).trim()

        /** One line, at most [DETAIL_MAX] characters. */
        private fun cut(s: String): String = oneLine(s).take(DETAIL_MAX)

        // ---- the stored form ----

        private const val K_PAIRED = "paired"
        private const val K_KNOWN = "known"
        private const val K_UPDATED = "updatedAt"
        private const val K_OFFLINE = "offline"
        private const val K_GROUPS = "groups"
        private const val K_SERVER = "server"
        private const val K_NAME = "name"
        private const val K_ROWS = "rows"
        private const val K_SESSION = "sessionId"
        private const val K_TITLE = "title"
        private const val K_PROJECT = "project"
        private const val K_KIND = "kind"
        private const val K_TOOL = "tool"
        private const val K_DETAIL = "detail"
        private const val K_WHOLE = "whole"
        private const val K_ASK = "askId"
        private const val K_ALLOW_CHOICE = "allowChoice"
        private const val K_DENY_CHOICE = "denyChoice"
        private const val K_MORE = "more"
        private const val K_SINCE = "since"
        private const val K_EXPIRES = "expiresAt"

        private fun rowJson(r: Line): JSONObject = JSONObject()
            .put(K_SERVER, r.server)
            .put(K_SESSION, r.sessionId)
            .put(K_TITLE, r.title)
            .put(K_PROJECT, r.project)
            .put(K_KIND, r.kind.name)
            .put(K_TOOL, r.tool)
            .put(K_DETAIL, r.detail)
            .put(K_WHOLE, r.whole)
            .put(K_ASK, r.askId ?: JSONObject.NULL)
            .put(K_ALLOW_CHOICE, r.allowChoice)
            .put(K_DENY_CHOICE, r.denyChoice)
            .put(K_MORE, r.more)
            .put(K_SINCE, r.since)
            .put(K_EXPIRES, r.expiresAt)

        private fun readJson(o: JSONObject): WidgetState? {
            if (!o.has(K_PAIRED) || !o.has(K_GROUPS)) return null
            val paired = o.getBoolean(K_PAIRED)
            val gs = o.getJSONArray(K_GROUPS)
            val groups = ArrayList<Group>(gs.length())
            for (i in 0 until gs.length()) {
                val g = gs.getJSONObject(i)
                if (!g.has(K_SERVER) || !g.has(K_ROWS)) return null
                val server = g.getString(K_SERVER)
                val rs = g.getJSONArray(K_ROWS)
                val rows = ArrayList<Line>(rs.length())
                for (j in 0 until rs.length()) rows += readRow(rs.getJSONObject(j)) ?: return null
                groups += Group(server, g.optString(K_NAME, ""), rows, kept = true, offline = false)
            }
            val offline = ArrayList<String>()
            val off = o.optJSONArray(K_OFFLINE)
            if (off != null) for (i in 0 until off.length()) offline += off.getString(i)
            return WidgetState(
                paired = paired,
                live = false,
                known = o.optBoolean(K_KNOWN, false),
                groups = groups,
                offline = offline,
                updatedAt = o.optLong(K_UPDATED, 0L),
            )
        }

        private fun readRow(r: JSONObject): Line? {
            if (!r.has(K_SERVER) || !r.has(K_SESSION) || !r.has(K_KIND)) return null
            val kindName = r.getString(K_KIND)
            val kind = Kind.values().firstOrNull { it.name == kindName } ?: return null
            val ask = if (r.has(K_ASK) && !r.isNull(K_ASK)) r.getString(K_ASK).ifEmpty { null } else null
            return Line(
                server = r.getString(K_SERVER),
                sessionId = r.getString(K_SESSION),
                title = r.optString(K_TITLE, ""),
                project = r.optString(K_PROJECT, ""),
                kind = kind,
                tool = r.optString(K_TOOL, ""),
                detail = r.optString(K_DETAIL, ""),
                whole = r.optBoolean(K_WHOLE, false),
                askId = ask,
                allowChoice = r.optInt(K_ALLOW_CHOICE, -1),
                denyChoice = r.optInt(K_DENY_CHOICE, -1),
                more = r.optInt(K_MORE, 0),
                since = r.optLong(K_SINCE, 0L),
                expiresAt = r.optLong(K_EXPIRES, 0L),
            )
        }
    }
}

// ---- the model as the rules see it (for the views; plain, so tested) ----

/** One item of the widget's list: a computer's line, or a session's row. */
internal sealed interface ListItem {
    val id: Long

    data class ServerLine(override val id: Long, val server: String, val look: ServerLook) : ListItem

    data class SessionRow(override val id: Long, val row: WidgetState.Line, val look: RowLook) : ListItem
}

/** The list's items, in order: for each group, the computer's line, then its rows. */
internal fun WidgetState.items(ids: StableIds): List<ListItem> {
    val out = ArrayList<ListItem>(count + groups.size)
    for (g in groups) {
        out += ListItem.ServerLine(ids.server(g.server), g.server, ServerRule.look(g.name, g.rows.size, g.offline))
        val dimmed = RowRule.dimmed(kept = g.kept, offline = g.offline)
        for (r in g.rows) out += ListItem.SessionRow(ids.session(g.server, r.sessionId), r, r.look(dimmed))
    }
    return out
}

internal fun WidgetState.Line.look(dimmed: Boolean): RowLook = RowRule.look(
    RowFacts(
        title = title,
        project = project,
        kind = AskKind.valueOf(kind.name),
        tool = tool,
        detail = detail,
        whole = whole,
        more = more,
        deny = deny,
        allow = allow,
        note = answering?.let { AnswerNote.valueOf(it.name) },
        dimmed = dimmed,
    ),
)

/** Deny's or Allow's fill-in on this row: its id (and a terminal's choice), never its detail. */
internal fun WidgetState.Line.answerFill(allow: Boolean): Map<String, Any?> = TapRoute.answerFill(
    server = server,
    session = sessionId,
    askId = askId,
    terminal = kind == WidgetState.Kind.Terminal,
    allowChoice = allowChoice,
    denyChoice = denyChoice,
    allow = allow,
)

internal fun WidgetState.header(now: Long, zone: TimeZone): HeaderLook =
    HeaderRule.look(count = count, paired = paired, live = live, updatedAt = updatedAt, now = now, zone = zone)

internal fun WidgetState.empty(): EmptyLook = EmptyRule.look(paired = paired, live = live, known = known, offline = offline)

/** Every row's expiry (0: none). */
internal fun WidgetState.expiries(): List<Long> = groups.flatMap { g -> g.rows.map { it.expiresAt } }

/** The answers on their way, as the model has them. */
internal fun Map<String, AnswerNote>.asAnswering(): Map<String, WidgetState.Replying> =
    mapValues { WidgetState.Replying.valueOf(it.value.name) }

// Modified by Leonardo Merza, 2026. See NOTICE.
package com.prudnikweb.hypernova.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.format.DateFormat
import android.text.format.DateUtils
import android.text.style.ForegroundColorSpan
import android.view.View
import android.widget.RemoteViews
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.widget.rules.IntentKeys
import com.prudnikweb.hypernova.widget.rules.RowRule
import com.prudnikweb.hypernova.widget.rules.Say
import com.prudnikweb.hypernova.widget.rules.TapRoute
import com.prudnikweb.hypernova.widget.rules.TimeReading
import com.prudnikweb.hypernova.widget.rules.Tone
import java.util.Date
import java.util.TimeZone

/** The widget's views: each part as the rules say, translated into `RemoteViews` calls. */
internal object WidgetViews {
    /** The whole widget [id] showing [m]. */
    fun build(ctx: Context, id: Int, m: WidgetModel): RemoteViews {
        val v = RemoteViews(ctx.packageName, R.layout.widget_sessions)
        val open = Taps.openApp(ctx)
        v.setOnClickPendingIntent(android.R.id.background, open)
        v.setOnClickPendingIntent(R.id.w_header, open)

        val h = m.header(WidgetSync.clock(), TimeZone.getDefault())
        v.setTextViewText(R.id.w_count, h.count ?: "")
        v.setViewVisibility(R.id.w_count, shown(h.count != null))
        v.setTextViewText(R.id.w_note, h.note?.let { say(ctx, it) } ?: "")
        v.setViewVisibility(R.id.w_note, shown(h.note != null))
        v.setContentDescription(R.id.w_header, say(ctx, h.speech))

        @Suppress("DEPRECATION")
        v.setRemoteAdapter(R.id.w_list, Taps.list(ctx, id))
        v.setPendingIntentTemplate(R.id.w_list, Taps.template(ctx))
        v.setEmptyView(R.id.w_list, R.id.w_empty)
        val e = m.empty()
        v.setTextViewText(R.id.w_empty_first, say(ctx, e.first))
        v.setTextViewText(R.id.w_empty_second, e.second?.let { say(ctx, it) } ?: "")
        v.setViewVisibility(R.id.w_empty_second, shown(e.second != null))
        v.setOnClickPendingIntent(R.id.w_empty, open)
        return v
    }

    /** A computer's line; null: an empty one (a position the list no longer has). */
    internal fun serverLine(ctx: Context, item: ListItem.ServerLine?): RemoteViews {
        val v = RemoteViews(ctx.packageName, R.layout.widget_server_line)
        if (item == null) {
            v.setTextViewText(R.id.s_name, "")
            v.setTextViewText(R.id.s_count, "")
            v.setViewVisibility(R.id.s_state, View.GONE)
            v.setContentDescription(R.id.s_root, "")
            return v
        }
        val l = item.look
        v.setTextViewText(R.id.s_name, say(ctx, l.name))
        v.setTextViewText(R.id.s_count, l.count)
        v.setViewVisibility(R.id.s_state, shown(l.offline))
        v.setContentDescription(R.id.s_root, say(ctx, l.speech))
        v.setOnClickFillInIntent(R.id.s_root, Taps.open(item.server, null))
        return v
    }

    /** A session's row: every view set, visibility and colour included (the list hands one row's views to another). */
    internal fun sessionRow(ctx: Context, item: ListItem.SessionRow): RemoteViews {
        val v = RemoteViews(ctx.packageName, R.layout.widget_session_row)
        val l = item.look
        val r = item.row

        v.setViewVisibility(R.id.n_box, shown(l.boxAnswerable))
        v.setViewVisibility(R.id.n_box_dim, shown(!l.boxAnswerable))

        val tag = say(ctx, l.tag)
        val amberTag = l.tagFill == Tone.Amber
        v.setTextViewText(R.id.n_tag, tag)
        v.setTextViewText(R.id.n_tag_quiet, tag)
        v.setViewVisibility(R.id.n_tag, shown(amberTag))
        v.setViewVisibility(R.id.n_tag_quiet, shown(!amberTag))

        v.setTextViewText(R.id.n_title, say(ctx, l.title))
        v.setTextColor(R.id.n_title, color(ctx, l.titleTone))
        v.setTextViewText(R.id.n_more, l.more?.let { say(ctx, it) } ?: "")
        v.setViewVisibility(R.id.n_more, shown(l.more != null))

        v.setTextViewText(R.id.n_kind, say(ctx, l.waitsOn))
        v.setTextColor(R.id.n_kind, color(ctx, l.waitsOnTone))
        v.setTextViewText(R.id.n_project, l.project ?: "")
        v.setViewVisibility(R.id.n_project, shown(l.project != null))

        val c = l.command
        if (c != null) {
            val text = SpannableStringBuilder(c.prompt).append(c.text)
            text.setSpan(ForegroundColorSpan(color(ctx, c.promptTone)), 0, c.prompt.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            v.setTextViewText(R.id.n_command, text)
            v.setInt(R.id.n_command, "setMaxLines", c.maxLines)
        } else {
            v.setTextViewText(R.id.n_command, "")
        }
        v.setViewVisibility(R.id.n_command, shown(c != null))

        v.setTextViewText(R.id.n_text, l.prose ?: "")
        v.setInt(R.id.n_text, "setMaxLines", RowRule.PROSE_LINES)
        v.setViewVisibility(R.id.n_text, shown(l.prose != null))

        v.setTextViewText(R.id.n_note, l.note?.let { say(ctx, it) } ?: "")
        v.setTextColor(R.id.n_note, color(ctx, l.noteTone))

        v.setViewVisibility(R.id.n_deny, shown(l.deny))
        v.setViewVisibility(R.id.n_allow, shown(l.allow))
        v.setViewVisibility(R.id.n_open, shown(l.open))
        v.setContentDescription(R.id.n_deny, say(ctx, l.denySpeech))
        v.setContentDescription(R.id.n_allow, say(ctx, l.allowSpeech))
        v.setContentDescription(R.id.n_open, say(ctx, l.openSpeech))
        v.setContentDescription(R.id.n_root, say(ctx, l.rowSpeech))

        val open = Taps.open(r.server, r.sessionId)
        v.setOnClickFillInIntent(R.id.n_root, open)
        v.setOnClickFillInIntent(R.id.n_open, open)
        v.setOnClickFillInIntent(R.id.n_deny, Taps.answer(r, false))
        v.setOnClickFillInIntent(R.id.n_allow, Taps.answer(r, true))
        return v
    }

    private fun shown(b: Boolean): Int = if (b) View.VISIBLE else View.GONE

    private fun color(ctx: Context, t: Tone): Int = ctx.getColor(
        when (t) {
            Tone.Ink -> R.color.widget_ink
            Tone.Muted -> R.color.widget_muted
            Tone.Quiet -> R.color.widget_quiet
            Tone.Accent -> R.color.widget_accent
            Tone.Amber -> R.color.widget_amber
            Tone.Danger -> R.color.widget_danger
            Tone.Dark -> R.color.widget_dark
            Tone.Line -> R.color.widget_line
        },
    )

    /** The words [s] in the phone's language and formats. */
    internal fun say(ctx: Context, s: Say): CharSequence = when (s) {
        is Say.Plain -> s.text
        is Say.Res -> if (s.args.isEmpty()) ctx.getString(s.id) else ctx.getString(s.id, *args(ctx, s.args))
        is Say.Plural -> ctx.resources.getQuantityString(s.id, s.count, *args(ctx, s.args))
        is Say.Clock -> clock(ctx, s.at, s.form)
        is Say.Join -> s.parts.joinToString(s.separator) { say(ctx, it) }
    }

    private fun args(ctx: Context, a: List<Any>): Array<Any> = Array(a.size) { i ->
        val x = a[i]
        if (x is Say) say(ctx, x).toString() else x
    }

    private fun clock(ctx: Context, at: Long, form: TimeReading.Form): String {
        val time = DateFormat.getTimeFormat(ctx).format(Date(at))
        return when (form) {
            TimeReading.Form.Clock -> time
            TimeReading.Form.WeekdayClock ->
                DateUtils.formatDateTime(ctx, at, DateUtils.FORMAT_SHOW_WEEKDAY or DateUtils.FORMAT_ABBREV_WEEKDAY) + " " + time
            TimeReading.Form.Date ->
                DateUtils.formatDateTime(ctx, at, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH or DateUtils.FORMAT_NO_YEAR)
        }
    }
}

/** What each tap carries. */
internal object Taps {
    /** A fill-in: open the app on [server], at [session]. */
    fun open(server: String, session: String?): Intent = fill(TapRoute.openFill(server, session))

    /** A fill-in: Deny or Allow on [r]. */
    fun answer(r: WidgetModel.Row, allow: Boolean): Intent = fill(
        TapRoute.answerFill(
            server = r.server,
            session = r.sessionId,
            askId = r.askId,
            terminal = r.kind == WidgetModel.Kind.Terminal,
            allowChoice = r.allowChoice,
            denyChoice = r.denyChoice,
            allow = allow,
        ),
    )

    /** The list's rows for widget [id] (WidgetListService), with its own data so each widget gets its own. */
    fun list(ctx: Context, id: Int): Intent = Intent(ctx, WidgetListService::class.java)
        .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
        .setData(Uri.parse(TapRoute.listData(id)))

    /** The whole widget and its header: open the app's main activity. */
    internal fun openApp(ctx: Context): PendingIntent {
        val i = Intent().setClassName(ctx.packageName, IntentKeys.MAIN_ACTIVITY).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        return PendingIntent.getActivity(ctx, IntentKeys.OPEN_REQUEST, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    /** The list's template: every row's tap lands on WidgetTap; mutable so each row's fill-in reaches it. */
    internal fun template(ctx: Context): PendingIntent {
        val i = Intent(ctx, WidgetTap::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
        return PendingIntent.getActivity(ctx, IntentKeys.TEMPLATE_REQUEST, i, PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    private fun fill(extras: Map<String, Any?>): Intent {
        val i = Intent()
        for ((k, x) in extras) {
            when (x) {
                null -> i.putExtra(k, null as String?)
                is String -> i.putExtra(k, x)
                is Boolean -> i.putExtra(k, x)
                is Int -> i.putExtra(k, x)
                else -> i.putExtra(k, x.toString())
            }
        }
        return i
    }
}

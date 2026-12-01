package com.prudnikweb.hypernova.widget

import android.app.Application
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import android.widget.RemoteViewsService
import com.prudnikweb.hypernova.widget.rules.StableIds

/** The list's rows: for each computer its line, then its sessions' rows. */
class WidgetListService : RemoteViewsService() {
    override fun onGetViewFactory(intent: Intent): RemoteViewsFactory = Rows(applicationContext)

    private class Rows(private val ctx: Context) : RemoteViewsFactory {
        /** Read on a binder thread, replaced whole. */
        @Volatile private var items: List<ListItem> = emptyList()

        override fun onCreate() {
            try {
                WidgetPush.begin(ctx as Application)
            } catch (_: Throwable) {
            }
        }

        override fun onDataSetChanged() {
            // WidgetPush.current() reads one volatile picture: safe on this binder thread.
            items = WidgetPush.current().items(ids)
        }

        override fun onDestroy() {
            items = emptyList()
        }

        override fun getCount(): Int = items.size

        override fun getViewAt(position: Int): RemoteViews = when (val item = items.getOrNull(position)) {
            is ListItem.ServerLine -> WidgetDrawing.serverLine(ctx, item)
            is ListItem.SessionRow -> WidgetDrawing.sessionRow(ctx, item)
            null -> WidgetDrawing.serverLine(ctx, null)
        }

        override fun getLoadingView(): RemoteViews? = null

        override fun getViewTypeCount(): Int = 2

        override fun getItemId(position: Int): Long = items.getOrNull(position)?.id ?: -1L - position

        override fun hasStableIds(): Boolean = true
    }

    private companion object {
        /** One per process, so an item keeps its id across pictures and factories. */
        val ids = StableIds()
    }
}

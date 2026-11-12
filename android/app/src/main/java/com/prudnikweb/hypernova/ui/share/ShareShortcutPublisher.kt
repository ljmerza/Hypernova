package com.prudnikweb.hypernova.ui.share

import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.drawable.Icon
import com.prudnikweb.hypernova.data.share.ShortcutFolder
import kotlin.math.max
import kotlin.math.roundToInt

object ShortcutPublisher {
    /** Replaces the launcher's dynamic shortcuts with one per folder. Never throws. */
    fun publish(
        context: Context,
        folders: List<ShortcutFolder>,
        intentFor: (ShortcutFolder) -> Intent,
        longLabel: (String) -> String,
        ground: Int,
        mark: Int,
    ) {
        try {
            val manager = context.getSystemService(ShortcutManager::class.java) ?: return
            val icon = Icon.createWithAdaptiveBitmap(markBitmap(context.resources.displayMetrics.density, ground, mark))
            val shortcuts = folders.mapIndexedNotNull { index, folder ->
                // One folder the launcher refuses (an empty label, say) mustn't take the others with it.
                try {
                    ShortcutInfo.Builder(context, "project:${folder.path}")
                        .setShortLabel(folder.name)
                        .setLongLabel(longLabel(folder.name))
                        .setIcon(icon)
                        .setRank(index)
                        .setIntent(intentFor(folder))
                        .build()
                } catch (_: Exception) {
                    null
                }
            }
            manager.setDynamicShortcuts(shortcuts)
        } catch (_: Exception) {
            // Rate limited or a busy launcher: the next change tries again.
        }
    }

    /** The app's mark on an adaptive icon's 108dp square: a diamond between two open arcs. */
    private fun markBitmap(density: Float, ground: Int, mark: Int): Bitmap {
        val side = max(108, (108 * density).roundToInt())
        val bitmap = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(ground)

        val c = side / 2f
        val corner = side * 0.11f
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = mark
            style = Paint.Style.FILL
        }
        val diamond = Path().apply {
            moveTo(c, c - corner)
            lineTo(c + corner, c)
            lineTo(c, c + corner)
            lineTo(c - corner, c)
            close()
        }
        canvas.drawPath(diamond, fill)

        val radius = side * 0.21f
        val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = mark
            style = Paint.Style.STROKE
            strokeWidth = side * 0.04f
            strokeCap = Paint.Cap.ROUND
        }
        val oval = RectF(c - radius, c - radius, c + radius, c + radius)
        canvas.drawArc(oval, -60f, 120f, false, stroke)
        canvas.drawArc(oval, 120f, 120f, false, stroke)
        return bitmap
    }
}

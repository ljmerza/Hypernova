package io.github.ljmerza.nebrio.ui.files

import io.github.ljmerza.nebrio.data.Str
import androidx.compose.runtime.Composable
import io.github.ljmerza.nebrio.ui.platform.wordsNow
import java.util.Locale

@Composable
fun sizeWords(bytes: Long): String {
    val res = wordsNow()
    val kb = 1024.0
    return when {
        bytes < 1024 -> res.getString(Str.bulk_b, bytes.toInt())
        bytes < 1024 * 1024 -> String.format(Locale.ROOT, res.getString(Str.bulk_kb), bytes / kb)
        bytes < 1024L * 1024 * 1024 -> String.format(Locale.ROOT, res.getString(Str.bulk_mb), bytes / (kb * kb))
        else -> String.format(Locale.ROOT, res.getString(Str.bulk_gb), bytes / (kb * kb * kb))
    }
}

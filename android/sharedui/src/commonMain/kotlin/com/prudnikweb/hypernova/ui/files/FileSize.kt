package com.prudnikweb.hypernova.ui.files

import com.prudnikweb.hypernova.data.Str
import androidx.compose.runtime.Composable
import com.prudnikweb.hypernova.ui.platform.wordsNow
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

package com.prudnikweb.hypernova.ui.share

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Parcelable
import com.prudnikweb.hypernova.data.share.lentByAnotherApp
import com.prudnikweb.hypernova.data.share.sharedText

/** What a share screen's intent hands over. */
class SharedContent(val text: String?, val uris: List<Uri>)

fun sharedContentOf(intent: Intent, ownId: String): SharedContent {
    val text = sharedText(
        quietly { intent.getCharSequenceExtra(Intent.EXTRA_SUBJECT)?.toString() },
        quietly { intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString() },
    )

    val found = LinkedHashSet<Uri>()
    quietly {
        val clip = intent.clipData
        if (clip != null) for (i in 0 until clip.itemCount) clip.getItemAt(i)?.uri?.let { found += it }
    }
    quietly { streamOne(intent) }?.let { found += it }
    quietly { streamList(intent) }?.forEach { found += it }

    return SharedContent(text, found.filter { lentByAnotherApp(it.scheme, it.authority, ownId) })
}

private fun streamOne(intent: Intent): Uri? =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
    } else {
        @Suppress("DEPRECATION")
        intent.getParcelableExtra<Parcelable>(Intent.EXTRA_STREAM) as? Uri
    }

private fun streamList(intent: Intent): List<Uri>? =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)?.filterNotNull()
    } else {
        @Suppress("DEPRECATION")
        intent.getParcelableArrayListExtra<Parcelable>(Intent.EXTRA_STREAM)?.filterIsInstance<Uri>()
    }

/** A sending app's malformed extras (wrong types, bad parcels) mean "nothing there", never a crash. */
private inline fun <T> quietly(block: () -> T): T? = try {
    block()
} catch (_: Exception) {
    null
}

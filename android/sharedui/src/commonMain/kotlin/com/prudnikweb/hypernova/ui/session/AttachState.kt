package com.prudnikweb.hypernova.ui.session

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.graphics.ImageBitmap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import com.prudnikweb.hypernova.ui.platform.AttachSource
import com.prudnikweb.hypernova.data.DraftDocument
import com.prudnikweb.hypernova.data.EncloseDrafts
import com.prudnikweb.hypernova.data.Enclosure
import com.prudnikweb.hypernova.ui.LocalFlash
import com.prudnikweb.hypernova.ui.platform.SharedUi
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.data.Strings
import com.prudnikweb.hypernova.ui.platform.stringResource

// Reading a photo whole takes a lot of memory, so the whole app reads and sends two files at most at once.
// The semaphore hands out its permits first come, first served.
private val wireSlots = Semaphore(2)

@Stable
class EncloseState(
    val slot: String,
    private val hub: Station,
    private val picked: AttachSource,
    private val words: Strings,
    internal val jobs: CoroutineScope,
    internal val flash: (String) -> Unit,
) {
    val documents: List<DraftDocument> get() = EncloseDrafts.forKey(slot)

    val allSet: Boolean get() = documents.none { it.inTransit || it.broke != null }

    val transferring: Boolean get() = documents.any { it.inTransit }

    val firstBroken: DraftDocument? get() = documents.firstOrNull { it.broke != null }

    fun canWait(text: String): Boolean = (text.isNotBlank() || documents.isNotEmpty()) && allSet

    fun take(sources: List<Any>, temporary: Boolean = false) {
        val room = (EncloseDrafts.LIMIT - documents.size).coerceAtLeast(0)
        if (sources.size > room) flash(words.getString(Str.enclose_cap, EncloseDrafts.LIMIT))
        for (source in sources.take(room)) {
            val (name, size) = picked.nameAndSize(source)
            val image = picked.isImage(source, name)
            if (!picked.fits(image, size)) {
                flash(words.getString(Str.enclose_too_big_titled, name))
                continue
            }
            val doc = DraftDocument(EncloseDrafts.freshId(), name, image)
            doc.comesFrom = source
            doc.scratch = temporary
            EncloseDrafts.put(slot, doc)
            beginTransfer(doc)
        }
    }

    fun pasteRefused() {
        flash(words.getString(Str.paste_unusable))
    }

    fun tryAgain(f: DraftDocument) {
        if (f.broke == null || f.comesFrom == null) return
        beginTransfer(f)
    }

    fun drop(f: DraftDocument) {
        if (f.inTransit) f.work?.cancel()
        EncloseDrafts.drop(slot, f)
    }

    private fun beginTransfer(doc: DraftDocument) {
        val source = doc.comesFrom ?: return
        doc.broke = null
        doc.work = jobs.launch {
            try {
                carry(doc, source)
            } catch (stop: CancellationException) {
                throw stop
            } catch (e: Throwable) {
                val reason = when {
                    computerAway(hub) -> words.getString(Str.enclose_computer_absent)
                    !e.message.isNullOrBlank() -> e.message!!
                    else -> words.getString(Str.fault_transfer)
                }
                doc.broke = reason
                flash(words.getString(Str.enclose_broke_titled, doc.name, reason))
            }
        }
    }

    private suspend fun carry(doc: DraftDocument, source: Any) = coroutineScope {
        val preview = if (doc.picture && doc.preview == null) async {
            try {
                val small = picked.thumbnail(source)
                if (small != null && doc.preview == null) doc.preview = small
            } catch (stop: CancellationException) {
                throw stop
            } catch (_: Throwable) {
                // No preview is fine: the box shows the file's name.
            }
        } else null

        val landed: Enclosure = wireSlots.withPermit { hub.transfer(picked.read(source)) }.getOrThrow()
        try {
            preview?.await()
            val image = doc.preview
            if (image is ImageBitmap) {
                try {
                    SharedUi.platform.images.keep(landed.location, image)
                } catch (stop: CancellationException) {
                    throw stop
                } catch (_: Throwable) {
                }
            }
            doc.upload = landed
        } finally {
            if (doc.scratch) withContext(NonCancellable) {
                try {
                    picked.discard(source)
                } catch (_: Throwable) {
                }
            }
        }
    }
}

// A send waiting for its files, by gate: its replace flag. Kept outside the gate so the gate shows nothing but mayGo.
private val heldSends = mutableStateMapOf<FilesFirst, Boolean>()

@Stable
internal class FilesFirst(private val attach: EncloseState, private val warnBroken: (DraftDocument) -> Unit) {
    fun mayGo(replace: Boolean): Boolean {
        val broken = attach.firstBroken
        if (broken != null) {
            heldSends.remove(this)
            warnBroken(broken)
            return false
        }
        if (attach.transferring) {
            heldSends[this] = replace
            return false
        }
        heldSends.remove(this)
        return true
    }
}

@Composable
internal fun rememberFilesFirst(key: String, attach: EncloseState): FilesFirst {
    val flash by rememberUpdatedState(LocalFlash.current)
    val pattern by rememberUpdatedState(stringResource(Str.enclose_repair_first))
    return remember(key, attach) { FilesFirst(attach) { broken -> flash(pattern.format(broken.name)) } }
}

@Composable
internal fun FilesFirstEffect(first: FilesFirst, attach: EncloseState, send: (Boolean) -> Unit) {
    val latestSend by rememberUpdatedState(send)
    LaunchedEffect(first, attach) {
        snapshotFlow { Triple(heldSends[first], attach.firstBroken != null, attach.transferring) }
            .collect { (held, broken, going) ->
                if (held == null) return@collect
                if (broken) {
                    heldSends.remove(first)
                } else if (!going) {
                    heldSends.remove(first)
                    latestSend(held)
                }
            }
    }
    DisposableEffect(first) { onDispose { heldSends.remove(first) } }
}

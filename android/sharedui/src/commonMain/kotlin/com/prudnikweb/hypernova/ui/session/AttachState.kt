package com.prudnikweb.hypernova.ui.session

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.graphics.ImageBitmap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import com.prudnikweb.hypernova.data.EncloseDrafts
import com.prudnikweb.hypernova.ui.platform.AttachSource
import com.prudnikweb.hypernova.data.DraftDocument
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.ui.LocalFlash
import com.prudnikweb.hypernova.ui.platform.SharedUi
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.data.Strings
import com.prudnikweb.hypernova.ui.platform.stringResource

/**
 * App-wide cap on concurrent transfers. Loading a photo takes a lot of memory, so only two run together;
 * later callers queue up in arrival order.
 */
private val sendingSlots = Semaphore(2)

/** State and transfers for the attachments of a single compose box, stored in EncloseDrafts under [slot]. */
@Stable
class EncloseState(
    val slot: String,
    private val hub: Station,
    private val picked: AttachSource,
    private val words: Strings,
    internal val jobs: CoroutineScope,
    internal val flash: (String) -> Unit,
) {
    /** This box's drafts as they stand, oldest first. */
    val documents: List<DraftDocument> get() = EncloseDrafts.forKey(slot)

    /** True when no draft is pending or broken, including when the box is empty. */
    val allSet: Boolean get() = documents.all { !it.inTransit && it.broke == null }

    /** True while at least one draft is still being transferred. */
    val transferring: Boolean get() = documents.any { it.inTransit }

    /** Earliest draft whose transfer broke, or null. */
    val firstBroken: DraftDocument? get() = documents.firstOrNull { it.broke != null }

    /** Whether deferred sending can be offered: the message isn't empty (text or drafts) and all drafts have landed. */
    fun canWait(text: String): Boolean = (text.isNotBlank() || documents.isNotEmpty()) && allSet

    /** Accepts newly chosen or pasted items: caps them at the free slots, rejects oversized ones, and begins transferring the rest. */
    fun take(sources: List<Any>, temporary: Boolean = false) {
        val room = (EncloseDrafts.LIMIT - documents.size).coerceAtLeast(0)
        if (sources.size > room) flash(words.getString(Str.attach_limit, EncloseDrafts.LIMIT))
        for (source in sources.take(room)) {
            val (name, size) = picked.nameAndSize(source)
            val image = picked.isImage(source, name)
            if (!picked.fits(image, size)) {
                flash(words.getString(Str.attach_too_big_named, name))
                continue
            }
            val f = DraftDocument(EncloseDrafts.freshId(), name, image)
            f.comesFrom = source
            f.scratch = temporary
            EncloseDrafts.put(slot, f)
            send(f)
        }
    }

    /** Tells the owner the clipboard content couldn't be used. */
    fun pasteRefused() = flash(words.getString(Str.paste_unusable))

    /** Restarts a broken draft's transfer; ignored for drafts that haven't broken or have no origin. */
    fun tryAgain(f: DraftDocument) {
        if (f.broke == null || f.comesFrom == null) return
        send(f)
    }

    /** Cancels any transfer in progress and drops the draft from the box. */
    fun drop(f: DraftDocument) {
        f.work?.cancel()
        EncloseDrafts.drop(slot, f)
    }

    private fun send(f: DraftDocument) {
        val source = f.comesFrom ?: return
        f.broke = null
        f.work = jobs.launch {
            // The thumbnail is made concurrently with the transfer, so the tile can show it early.
            val preview: Job? = if (f.picture && f.preview == null) launch {
                val pic = quietly { picked.thumbnail(source) }
                if (pic != null && f.preview == null) f.preview = pic
            } else null
            try {
                val attachment = sendingSlots.withPermit { hub.transfer(picked.read(source)).getOrThrow() }
                preview?.join()
                (f.preview as? ImageBitmap)?.let { pic -> quietly { SharedUi.platform.images.keep(attachment.location, pic) } }
                f.upload = attachment
                // Transfer done: delete the app's scratch copy even if a removal races with this point.
                if (f.scratch) withContext(NonCancellable) { quietly { picked.discard(source) } }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                val reason = when {
                    computerAway(hub) -> words.getString(Str.attach_mac_away)
                    !e.message.isNullOrBlank() -> e.message!!
                    else -> words.getString(Str.err_upload)
                }
                f.broke = reason
                flash(words.getString(Str.attach_failed_named, f.name, reason))
            }
        }
    }
}

/** Evaluates [work]; any exception except cancellation yields null. */
private inline fun <T> quietly(work: () -> T): T? = try {
    work()
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    null
}

/** Holds back a send until the drafts it carries have landed. */
@Stable
internal class FilesFirst(private val attach: EncloseState, private val toast: (String) -> Unit, private val fixFirst: String) {
    /** The `replace` flag of a send parked until transfers finish; null when nothing is parked. */
    var waiting: Boolean? by mutableStateOf(null)

    /** Answers whether sending can proceed right now. When it can't, either a broken draft was reported or the send is parked. */
    fun mayGo(replace: Boolean): Boolean {
        attach.firstBroken?.let { f ->
            waiting = null
            toast(fixFirst.format(f.name))
            return false
        }
        if (attach.transferring) {
            waiting = replace
            return false
        }
        waiting = null
        return true
    }
}

/** One gate per box, rebuilt when the box key or the state object changes. */
@Composable
internal fun rememberFilesFirst(key: String, attach: EncloseState): FilesFirst {
    val toast = LocalFlash.current
    val fixFirst = stringResource(Str.attach_fix_first)
    return remember(key, attach) { FilesFirst(attach, toast, fixFirst) }
}

/** Completes a parked send once transfers settle; abandons it if a draft breaks in the meantime. */
@Composable
internal fun FilesFirstEffect(first: FilesFirst, attach: EncloseState, send: (Boolean) -> Unit) {
    val sendNow by rememberUpdatedState(send)
    LaunchedEffect(first, attach) {
        snapshotFlow { Triple(first.waiting, attach.firstBroken != null, attach.transferring) }.collect { (replace, failed, uploading) ->
            when {
                replace == null -> Unit
                failed -> first.waiting = null
                !uploading -> {
                    first.waiting = null
                    sendNow(replace)
                }
            }
        }
    }
}

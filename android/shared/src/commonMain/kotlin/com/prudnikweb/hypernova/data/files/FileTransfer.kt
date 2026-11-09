package com.prudnikweb.hypernova.data.files

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.cancellation.CancellationException

/**
 * One file coming to the device. [folder] is this file's own cache folder, made by the host from [cacheFolderName].
 * The download goes to `<folder>/<fileName>.part` and is renamed to `<folder>/<fileName>` when complete.
 *
 * [io] is where file work and [fetch] run; it defaults to [Dispatchers.IO] and exists so tests can choose.
 */
@Stable
class FileTransfer(
    private val scope: CoroutineScope,
    name: String,
    servedType: String?,
    private val folder: File,
    private val fetch: suspend (target: File, resume: ResumePoint?, onTag: (String?) -> Unit, onProgress: (done: Long, total: Long) -> Unit) -> Result<FetchResult>,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    private val lock = Any()

    /** Observable. */
    var state: TransferState by mutableStateOf(TransferState.Idle)
        private set

    var servedType: String? by mutableStateOf(servedType)

    val fileName: String = cleanFileName(name)

    val type: String get() = typeForHandOff(fileName, servedType)

    private val partFile get() = File(folder, "$fileName.part")
    private val finishedFile get() = File(folder, fileName)

    private var job: Job? = null
    private var pending: ((ReadyFile) -> Unit)? = null
    private var tag: String? = null
    private var knownTotal: Long = -1
    private var run = 0

    private fun ready() = ReadyFile(finishedFile.path, fileName, type)

    /** Apply [e] if it belongs to the current run [forRun] (or always, when null). */
    private fun send(e: TransferEvent, forRun: Int? = null): Boolean = synchronized(lock) {
        if (forRun != null && forRun != run) return false
        state = nextTransferState(state, e)
        true
    }

    fun start(then: ((ReadyFile) -> Unit)? = null) {
        var thisRun = 0
        var resume: ResumePoint? = null
        var doneAlready: ReadyFile? = null
        synchronized(lock) {
            when (state) {
                is TransferState.Done -> {
                    if (finishedFile.isFile) {
                        doneAlready = ready()
                    } else {
                        state = TransferState.Idle
                    }
                }
                is TransferState.Running -> {
                    if (then != null) pending = then
                    return
                }
                else -> Unit
            }
            if (doneAlready != null) return@synchronized
            val part = partFile
            val kept = if (part.isFile) part.length() else 0L
            val knownTag = tag
            val resumeHere = if (kept > 0 && knownTag != null && (knownTotal <= 0 || kept < knownTotal)) ResumePoint(kept, knownTag) else null
            resume = resumeHere
            if (resumeHere == null) {
                part.delete()
                // Starting over: whatever was got before is gone, so the count starts again from zero.
                state = TransferState.Idle
            }
            pending = then
            run++
            thisRun = run
            state = nextTransferState(state, TransferEvent.Begin(resumeHere?.fromByte ?: 0L))
        }
        doneAlready?.let { file ->
            then?.invoke(file)
            return
        }
        val resumeAt = resume
        job = scope.launch {
            try {
                val result = withContext(io) {
                    folder.mkdirs()
                    finishedFile.delete()
                    fetch(
                        partFile,
                        resumeAt,
                        { t -> synchronized(lock) { if (thisRun == run) tag = t } },
                        { done, total ->
                            synchronized(lock) { if (thisRun == run && total > 0) knownTotal = total }
                            send(TransferEvent.Progress(done, total), thisRun)
                        },
                    )
                }
                val got = result.getOrElse { throw it }
                got.tag?.let { t -> synchronized(lock) { if (thisRun == run) tag = t } }
                val placed = withContext(io) {
                    if (thisRun != run) return@withContext false
                    finishedFile.delete()
                    partFile.renameTo(finishedFile)
                }
                if (thisRun != run) return@launch
                if (!placed) {
                    send(TransferEvent.Fail(Trouble(TroubleKind.Other, canRetry = false, message = FilesWords.couldNotSave)), thisRun)
                    return@launch
                }
                if (send(TransferEvent.Finish(got.totalBytes), thisRun)) {
                    val then = synchronized(lock) { pending.also { pending = null } }
                    then?.invoke(ready())
                }
            } catch (c: CancellationException) {
                // A cancelled coroutine isn't a failure. If nobody called stop() (say the scope went away),
                // go back to Idle so a later start can pick up from the part on disk.
                synchronized(lock) {
                    if (thisRun == run) {
                        pending = null
                        state = nextTransferState(state, TransferEvent.Stop)
                    }
                }
                throw c
            } catch (e: Throwable) {
                if (thisRun != run) return@launch
                val trouble = troubleOf(e)
                if (!trouble.canRetry) withContext(io) { partFile.delete() }
                send(TransferEvent.Fail(trouble), thisRun)
            }
        }
    }

    fun stop() {
        synchronized(lock) {
            run++
            pending = null
        }
        job?.cancel()
        job = null
        partFile.delete()
        send(TransferEvent.Stop)
    }

    fun dismissFailure() {
        synchronized(lock) {
            if (state is TransferState.Failed) state = TransferState.Idle
        }
    }
}

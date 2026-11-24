package com.prudnikweb.hypernova.data.files

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TransferStateTest {
    private val retryable = Trouble(TroubleKind.NoConnection, true, "x")
    private val final = Trouble(TroubleKind.Gone, false, "x")
    private val idle = TransferState.Idle
    private val running = TransferState.Running(10, 100)
    private val done = TransferState.Done(100)
    private val failedRetry = TransferState.Failed(retryable, 40)
    private val failedFinal = TransferState.Failed(final, 40)

    @Test
    fun begin() {
        assertEquals(TransferState.Running(0, -1), nextTransferState(idle, TransferEvent.Begin()))
        assertEquals(TransferState.Running(7, -1), nextTransferState(idle, TransferEvent.Begin(7)))
        assertEquals(TransferState.Running(40, -1), nextTransferState(failedRetry, TransferEvent.Begin(10)))
        assertEquals(TransferState.Running(60, -1), nextTransferState(failedRetry, TransferEvent.Begin(60)))
        assertEquals(TransferState.Running(0, -1), nextTransferState(failedFinal, TransferEvent.Begin(60)))
        assertEquals(running, nextTransferState(running, TransferEvent.Begin(5)))
        assertEquals(done, nextTransferState(done, TransferEvent.Begin(5)))
    }

    @Test
    fun progress() {
        assertEquals(TransferState.Running(20, 100), nextTransferState(running, TransferEvent.Progress(20, -1)))
        assertEquals(TransferState.Running(20, 200), nextTransferState(running, TransferEvent.Progress(20, 200)))
        assertEquals(TransferState.Running(10, 100), nextTransferState(running, TransferEvent.Progress(5, 0)))
        for (s in listOf(idle, done, failedRetry, failedFinal)) assertEquals(s, nextTransferState(s, TransferEvent.Progress(1, 2)))
    }

    @Test
    fun finishFailStop() {
        assertEquals(TransferState.Done(99), nextTransferState(running, TransferEvent.Finish(99)))
        assertEquals(TransferState.Failed(final, 10), nextTransferState(running, TransferEvent.Fail(final)))
        assertEquals(idle, nextTransferState(running, TransferEvent.Stop))
        for (s in listOf(idle, done, failedRetry, failedFinal)) {
            assertEquals(s, nextTransferState(s, TransferEvent.Finish(1)))
            assertEquals(s, nextTransferState(s, TransferEvent.Fail(retryable)))
            assertEquals(s, nextTransferState(s, TransferEvent.Stop))
        }
    }
}

class RefusedException(override val refusal: Refusal) : Exception(refusal.message), CarriesRefusal

@OptIn(ExperimentalCoroutinesApi::class)
class FileTransferTest {
    private class Call(val target: File, val resume: ResumePoint?)

    private fun tempFolder(): File = Files.createTempDirectory("transfer").toFile()

    private fun TestScope.transfer(
        folder: File,
        name: String = "report.txt",
        fetch: suspend (File, ResumePoint?, (String?) -> Unit, (Long, Long) -> Unit) -> Result<FetchResult>,
    ) = FileTransfer(this, name, "text/plain", folder, fetch, StandardTestDispatcher(testScheduler))

    @Test
    fun startProgressFinishAndHandOff() = runTest {
        val folder = tempFolder()
        val calls = mutableListOf<Call>()
        val seen = mutableListOf<TransferState>()
        lateinit var t: FileTransfer
        t = transfer(folder) { target, resume, onTag, onProgress ->
            calls += Call(target, resume)
            onTag("etag-1")
            target.writeBytes(ByteArray(50))
            onProgress(50, 100)
            seen += t.state
            target.appendBytes(ByteArray(50))
            onProgress(100, 100)
            Result.success(FetchResult(100, "etag-1"))
        }
        val handed = mutableListOf<ReadyFile>()
        t.start { handed += it }
        assertEquals(TransferState.Running(0, -1), t.state)
        advanceUntilIdle()
        assertEquals(TransferState.Running(50, 100), seen.single())
        assertEquals(TransferState.Done(100), t.state)
        assertEquals(1, calls.size)
        assertEquals(File(folder, "report.txt.part"), calls[0].target)
        assertNull(calls[0].resume)
        val ready = handed.single()
        assertEquals(File(folder, "report.txt").path, ready.path)
        assertEquals("report.txt", ready.name)
        assertEquals("text/plain", ready.type)
        assertTrue(File(ready.path).isFile)
        assertFalse(File(folder, "report.txt.part").exists())

        // Done and the file is there: hand it over at once, no new fetch.
        val again = mutableListOf<ReadyFile>()
        t.start { again += it }
        assertEquals(1, again.size)
        advanceUntilIdle()
        assertEquals(1, calls.size)
        folder.deleteRecursively()
    }

    @Test
    fun secondStartWhileRunningReplacesPendingAndNeverRunsTwice() = runTest {
        val folder = tempFolder()
        val gate = CompletableDeferred<Unit>()
        var fetches = 0
        val t = transfer(folder) { target, _, _, _ ->
            fetches++
            gate.await()
            target.writeText("hello")
            Result.success(FetchResult(5, null))
        }
        val first = mutableListOf<String>()
        val second = mutableListOf<String>()
        t.start { first += it.name }
        advanceUntilIdle()
        t.start { second += it.name }
        t.start()
        advanceUntilIdle()
        assertIs<TransferState.Running>(t.state)
        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(1, fetches)
        assertEquals(TransferState.Done(5), t.state)
        assertTrue(first.isEmpty())
        assertEquals(listOf("report.txt"), second)
        folder.deleteRecursively()
    }

    private val noConnection = RefusedException(Refusal("Connection reset", 0, null, false))
    private val gone = RefusedException(Refusal("Not found", 404, "nothing_there", true))

    @Test
    fun resumeWithItsTag() = runTest {
        val folder = tempFolder()
        val calls = mutableListOf<Call>()
        var attempt = 0
        val t = transfer(folder) { target, resume, onTag, onProgress ->
            calls += Call(target, resume)
            attempt++
            if (attempt == 1) {
                onTag("v1")
                target.writeBytes(ByteArray(30))
                onProgress(30, 100)
                Result.failure(noConnection)
            } else {
                target.appendBytes(ByteArray(70))
                onProgress(100, 100)
                Result.success(FetchResult(100, "v1"))
            }
        }
        t.start()
        advanceUntilIdle()
        val failed = assertIs<TransferState.Failed>(t.state)
        assertEquals(30, failed.done)
        assertTrue(failed.trouble.canRetry)
        assertTrue(File(folder, "report.txt.part").isFile)
        t.start()
        assertEquals(TransferState.Running(30, -1), t.state)
        advanceUntilIdle()
        assertEquals(ResumePoint(30, "v1"), calls[1].resume)
        assertEquals(TransferState.Done(100), t.state)
        assertEquals(100, File(folder, "report.txt").length())
        folder.deleteRecursively()
    }

    @Test
    fun noResumeWithoutATagAndThePartIsDeleted() = runTest {
        val folder = tempFolder()
        val calls = mutableListOf<Call>()
        val partSizesAtFetch = mutableListOf<Long>()
        var attempt = 0
        val t = transfer(folder) { target, resume, _, onProgress ->
            calls += Call(target, resume)
            partSizesAtFetch += if (target.exists()) target.length() else -1
            attempt++
            if (attempt == 1) {
                target.writeBytes(ByteArray(30))
                onProgress(30, 100)
                Result.failure(noConnection)
            } else {
                target.writeBytes(ByteArray(100))
                Result.success(FetchResult(100, null))
            }
        }
        t.start()
        advanceUntilIdle()
        assertIs<TransferState.Failed>(t.state)
        t.start()
        assertEquals(TransferState.Running(0, -1), t.state)
        advanceUntilIdle()
        assertNull(calls[1].resume)
        assertEquals(-1L, partSizesAtFetch[1])
        assertEquals(TransferState.Done(100), t.state)
        folder.deleteRecursively()
    }

    @Test
    fun partNotResumedWhenAlreadyAsBigAsTheTotal() = runTest {
        val folder = tempFolder()
        val calls = mutableListOf<Call>()
        var attempt = 0
        val t = transfer(folder) { target, resume, onTag, onProgress ->
            calls += Call(target, resume)
            attempt++
            if (attempt == 1) {
                onTag("v1")
                target.writeBytes(ByteArray(100))
                onProgress(100, 100)
                Result.failure(noConnection)
            } else {
                assertFalse(target.exists())
                target.writeBytes(ByteArray(100))
                Result.success(FetchResult(100, "v1"))
            }
        }
        t.start()
        advanceUntilIdle()
        t.start()
        advanceUntilIdle()
        assertNull(calls[1].resume)
        assertEquals(TransferState.Done(100), t.state)
        folder.deleteRecursively()
    }

    @Test
    fun failureThatCantBeRetriedDeletesThePart() = runTest {
        val folder = tempFolder()
        val t = transfer(folder) { target, _, onTag, onProgress ->
            onTag("v1")
            target.writeBytes(ByteArray(10))
            onProgress(10, 100)
            Result.failure(gone)
        }
        t.start()
        advanceUntilIdle()
        val failed = assertIs<TransferState.Failed>(t.state)
        assertEquals(TroubleKind.Gone, failed.trouble.kind)
        assertFalse(failed.trouble.canRetry)
        assertFalse(File(folder, "report.txt.part").exists())
        t.dismissFailure()
        assertEquals(TransferState.Idle, t.state)
        folder.deleteRecursively()
    }

    @Test
    fun aThrownExceptionIsAFailureToo() = runTest {
        val folder = tempFolder()
        val t = transfer(folder) { _, _, _, _ -> throw IllegalStateException("disk full") }
        t.start()
        advanceUntilIdle()
        val failed = assertIs<TransferState.Failed>(t.state)
        assertEquals(TroubleKind.Other, failed.trouble.kind)
        assertEquals("disk full", failed.trouble.message)
        folder.deleteRecursively()
    }

    @Test
    fun finishedFileGoneBeforeASecondStart() = runTest {
        val folder = tempFolder()
        var fetches = 0
        val t = transfer(folder) { target, _, _, _ ->
            fetches++
            target.writeText("data")
            Result.success(FetchResult(4, null))
        }
        t.start()
        advanceUntilIdle()
        assertEquals(TransferState.Done(4), t.state)
        File(folder, "report.txt").delete()
        val handed = mutableListOf<ReadyFile>()
        t.start { handed += it }
        assertEquals(TransferState.Running(0, -1), t.state)
        advanceUntilIdle()
        assertEquals(2, fetches)
        assertEquals(1, handed.size)
        assertTrue(File(folder, "report.txt").isFile)
        folder.deleteRecursively()
    }

    @Test
    fun stopCancelsDeletesThePartAndForgetsTheHandOff() = runTest {
        val folder = tempFolder()
        val gate = CompletableDeferred<Unit>()
        val t = transfer(folder) { target, _, onTag, onProgress ->
            onTag("v1")
            target.writeBytes(ByteArray(10))
            onProgress(10, 100)
            gate.await()
            onProgress(100, 100)
            Result.success(FetchResult(100, "v1"))
        }
        val handed = mutableListOf<ReadyFile>()
        t.start { handed += it }
        advanceUntilIdle()
        assertEquals(TransferState.Running(10, 100), t.state)
        t.stop()
        assertEquals(TransferState.Idle, t.state)
        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(TransferState.Idle, t.state)
        assertFalse(File(folder, "report.txt.part").exists())
        assertFalse(File(folder, "report.txt").exists())
        assertTrue(handed.isEmpty())
        folder.deleteRecursively()
    }

    @Test
    fun aCancelledCoroutineIsntAFailure() = runTest {
        val folder = tempFolder()
        val outer = Job()
        val scope = TestScope(testScheduler + outer)
        val gate = CompletableDeferred<Unit>()
        val t = FileTransfer(scope, "a.bin", null, folder, { target, _, _, onProgress ->
            target.writeBytes(ByteArray(5))
            onProgress(5, -1)
            gate.await()
            Result.success(FetchResult(5, null))
        }, StandardTestDispatcher(testScheduler))
        t.start()
        advanceUntilIdle()
        assertEquals(TransferState.Running(5, -1), t.state)
        outer.cancel()
        advanceUntilIdle()
        assertFalse(t.state is TransferState.Failed)
        assertEquals(TransferState.Idle, t.state)
        folder.deleteRecursively()
    }

    @Test
    fun fetchReturningCancellationIsntAFailure() = runTest {
        val folder = tempFolder()
        val outer = Job()
        val scope = TestScope(testScheduler + outer)
        val t = FileTransfer(scope, "a.bin", null, folder, { _, _, _, _ ->
            outer.cancel()
            Result.failure(kotlin.coroutines.cancellation.CancellationException("gone"))
        }, StandardTestDispatcher(testScheduler))
        t.start()
        advanceUntilIdle()
        assertFalse(t.state is TransferState.Failed)
        folder.deleteRecursively()
    }

    @Test
    fun namesAndTypes() = runTest {
        val folder = tempFolder()
        val t = FileTransfer(this, "dir/we:ird.pdf", null, folder, { _, _, _, _ -> Result.success(FetchResult(0, null)) })
        assertEquals("we_ird.pdf", t.fileName)
        assertEquals("application/pdf", t.type)
        t.servedType = "application/x-custom"
        assertEquals("application/x-custom", t.type)
        folder.deleteRecursively()
    }
}

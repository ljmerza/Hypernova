package io.github.ljmerza.nebrio.ui.files

import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import io.github.ljmerza.nebrio.data.files.FetchResult
import io.github.ljmerza.nebrio.data.files.FileTransfer
import io.github.ljmerza.nebrio.data.files.ReadyFile
import io.github.ljmerza.nebrio.data.files.ResumePoint
import io.github.ljmerza.nebrio.data.files.TransferState
import org.junit.Rule
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class TransferBarTest {
    @get:Rule
    val rule = createComposeRule()

    private val folder = Files.createTempDirectory("bar").toFile()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private var note by mutableStateOf<HandOffNote?>(null)
    private val events = mutableListOf<String>()
    private val handed = mutableListOf<Pair<HandOff, ReadyFile>>()

    private fun show(transfer: FileTransfer, offers: Set<HandOff> = HandOff.entries.toSet()) {
        rule.setContent {
            TransferBar(
                transfer, testLook, note, offers,
                onHandOff = { k, f -> events += "handOff:$k"; handed += k to f },
                onOpenSaved = { events += "openSaved:${it.ref}" },
                onClearNote = { events += "clear" },
                modifier = Modifier.width(360.dp),
            )
        }
    }

    private fun gated(
        gate: CompletableDeferred<Result<FetchResult>>,
        before: (File, (Long, Long) -> Unit) -> Unit,
    ) = FileTransfer(scope, "report.txt", "text/plain", folder, { target: File, _: ResumePoint?, onTag: (String?) -> Unit, onProgress: (Long, Long) -> Unit ->
        onTag("t1")
        before(target, onProgress)
        gate.await()
    })

    @Test
    fun runningWithAKnownTotal() {
        val gate = CompletableDeferred<Result<FetchResult>>()
        val t = gated(gate) { target, p -> target.writeBytes(ByteArray(10)); p(51_200, 102_400) }
        show(t)
        t.start()
        rule.waitUntil(5_000) { (t.state as? TransferState.Running)?.done == 51_200L }
        rule.waitForIdle()
        rule.onNodeWithText("Getting report.txt").assertExists()
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
        rule.onNodeWithText("50.0 KB of 100.0 KB").assertExists()
        rule.onNodeWithTag(TransferProgressTag)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ProgressBarRangeInfo, ProgressBarRangeInfo(0.5f, 0f..1f)))
        rule.onNodeWithText("Stop").assert(hasRole(Role.Button)).performClick()
        rule.waitForIdle()
        assertEquals(TransferState.Idle, t.state)
        assertTrue(!File(folder, "report.txt.part").exists())
        gate.complete(Result.success(FetchResult(10, null)))
    }

    @Test
    fun runningWithAnUnknownTotal() {
        val gate = CompletableDeferred<Result<FetchResult>>()
        val t = gated(gate) { target, p -> target.writeBytes(ByteArray(2048)); p(2048, -1) }
        show(t)
        t.start()
        try {
            rule.waitUntil(5_000) { (t.state as? TransferState.Running)?.done == 2048L }
        } catch (e: Throwable) {
            throw AssertionError("state was ${t.state}", e)
        }
        rule.waitForIdle()
        rule.onNodeWithText("2.0 KB so far").assertExists()
        rule.onNodeWithTag(TransferProgressTag)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ProgressBarRangeInfo, ProgressBarRangeInfo.Indeterminate))
        gate.complete(Result.success(FetchResult(2048, null)))
        rule.waitUntil(5_000) { t.state is TransferState.Done }
        rule.waitForIdle()
        rule.onNodeWithText("2.0 KB downloaded").assertExists()
    }

    private fun failWith(error: Throwable, wrote: Long = 0): FileTransfer {
        val gate = CompletableDeferred<Result<FetchResult>>()
        gate.complete(Result.failure(error))
        return gated(gate) { target, p -> if (wrote > 0) { target.writeBytes(ByteArray(wrote.toInt())); p(wrote, 10_000) } }
    }

    private fun checkFailure(error: Throwable, words: String, retry: Boolean, wrote: Long = 0) {
        val t = failWith(error, wrote)
        show(t)
        t.start()
        rule.waitUntil(5_000) { t.state is TransferState.Failed }
        rule.waitForIdle()
        rule.onNodeWithText(words).assertExists()
        rule.onNodeWithText("Dismiss").assert(hasRole(Role.Button))
        if (retry) rule.onNodeWithText("Retry").assertExists() else rule.onNodeWithText("Retry").assertDoesNotExist()
        rule.onNodeWithText("Dismiss").performClick()
        rule.waitForIdle()
        assertEquals(TransferState.Idle, t.state)
        rule.onNodeWithText("Send to…").assertExists()
    }

    @Test
    fun failedTooBig() = checkFailure(
        refused("oversized", 413, size = 3L shl 30, max = 2L shl 30),
        "Too big to download: it's 3.0 GB, and downloads stop at 2.0 GB.", retry = false,
    )

    @Test
    fun failedPartWay() = checkFailure(
        refused(null, 0, reached = false, message = "Connection reset"),
        "Stopped after 2.0 KB. Retry picks up where it left off.", retry = true, wrote = 2048,
    )

    @Test
    fun failedRetryableWithMessage() = checkFailure(refused(null, 503, message = "Server busy"), "Server busy", retry = true)

    @Test
    fun failedRetryableWithoutMessage() = checkFailure(refused(null, 503, message = " "), "Couldn't finish downloading this.", retry = true)

    @Test
    fun failedForGood() = checkFailure(refused("nothing_there", 404), "Couldn't finish downloading this.", retry = false)

    @Test
    fun retryPicksUp() {
        var calls = 0
        val resumes = mutableListOf<ResumePoint?>()
        val t = FileTransfer(scope, "r.bin", null, folder, { target, resume, onTag, onProgress ->
            calls++
            resumes += resume
            onTag("tag")
            if (calls == 1) {
                target.writeBytes(ByteArray(100)); onProgress(100, 1000)
                Result.failure(refused(null, 0, reached = false))
            } else {
                target.appendBytes(ByteArray(900)); onProgress(1000, 1000)
                Result.success(FetchResult(1000, "tag"))
            }
        })
        show(t)
        t.start()
        rule.waitUntil(5_000) { t.state is TransferState.Failed }
        rule.onNodeWithText("Retry").performClick()
        rule.waitUntil(5_000) { t.state is TransferState.Done }
        assertEquals(listOf(null, ResumePoint(100, "tag")), resumes)
    }

    @Test
    fun savedNote() {
        note = HandOffNote.Saved("content://x")
        val t = failWith(IllegalStateException())
        show(t)
        rule.onNodeWithText("Copy saved.").assertExists()
        rule.onNodeWithText("Send to…").assertDoesNotExist()
        rule.onNodeWithText("View it").performClick()
        rule.onNodeWithText("Done").performClick()
        assertEquals(listOf("openSaved:content://x", "clear"), events)
    }

    @Test
    fun saveFailedNote() {
        note = HandOffNote.SaveFailed
        show(failWith(IllegalStateException()))
        rule.onNodeWithText("That location didn't work. Try another.").assertExists()
        rule.onNodeWithText("Save a copy").assertExists()
    }

    @Test
    fun noAppNote() {
        note = HandOffNote.NoAppForIt
        show(failWith(IllegalStateException()), offers = setOf(HandOff.Send, HandOff.Save))
        rule.onNodeWithText("Nothing here can open this kind of file. Send it on or save a copy instead.").assertExists()
        rule.onNodeWithText("Send to…").assertExists()
        rule.onNodeWithText("Open in…").assertDoesNotExist()
    }

    @Test
    fun eachHandOffCallsBackWithItsFile() {
        var fetches = 0
        val t = FileTransfer(scope, "report.txt", "text/plain", folder, { target, _, _, _ ->
            fetches++
            target.writeText("hi")
            Result.success(FetchResult(2, null))
        })
        note = HandOffNote.SaveFailed
        show(t)
        val labels = mapOf(HandOff.Send to "Send to…", HandOff.Save to "Save a copy", HandOff.OpenWith to "Open in…")
        for ((kind, label) in labels) {
            events.clear()
            rule.onNodeWithText(label).assert(hasRole(Role.Button)).performClick()
            rule.waitUntil(5_000) { events.any { it.startsWith("handOff") } }
            assertEquals(listOf("clear", "handOff:$kind"), events)
            val file = handed.last().second
            assertEquals(File(folder, "report.txt").path, file.path)
            assertEquals("text/plain", file.type)
        }
        assertEquals(1, fetches) // later hand-offs reuse the finished file
        assertIs<TransferState.Done>(t.state)
    }
}

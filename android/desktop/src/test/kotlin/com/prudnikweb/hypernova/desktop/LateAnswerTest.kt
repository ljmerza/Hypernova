package com.prudnikweb.hypernova.desktop

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import com.prudnikweb.hypernova.data.files.FolderPage
import com.prudnikweb.hypernova.data.files.FolderState
import com.prudnikweb.hypernova.ui.files.rememberFolderState
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Test
import java.io.File
import kotlin.concurrent.thread

/**
 * The screens' tests must run a screen's waiting work as a window does. A real window runs what a screen started on its one
 * drawing thread, so an answer from the network is taken up only between two drawings. Compose's older test scene ran it at
 * once on whichever thread answered, in the middle of a drawing on a busy machine, and the page then stayed on "Fetching…"
 * for good. Here the answer always arrives while the page is being drawn, so nothing is left to luck.
 */
@OptIn(ExperimentalTestApi::class)
class LateAnswerTest {
    /** Another thread hands the answer over, and has done so before this returns: as a socket's thread does, mid-drawing. */
    private fun <T> CompletableDeferred<T>.answerFromElsewhere(value: T) = thread(name = "the-network") { complete(value) }.join()

    @Test fun anAnswerThatLandsWhileThePageIsBeingDrawnIsShown() = runDesktopComposeUiTest {
        val answer = CompletableDeferred<Result<FolderPage>>()
        var folder: FolderState? = null
        setContent {
            folder = rememberFolderState("/work", "/work") { answer.await() }
            remember { answer.answerFromElsewhere(Result.success(FolderPage("/work", emptyList(), false, 0))) }
        }
        waitForIdle()
        assertNotNull("the answer", folder!!.page)
        assertFalse("still on Fetching…", folder!!.loading)
    }

    @Test fun whatAScreenWaitsForNeverGoesOnOnTheThreadThatAnswered() = runDesktopComposeUiTest {
        val answer = CompletableDeferred<Unit>()
        var wentOnOn: String? = null
        setContent {
            LaunchedEffect(Unit) {
                answer.await()
                wentOnOn = Thread.currentThread().name
            }
        }
        waitForIdle()
        answer.answerFromElsewhere(Unit)
        waitForIdle()
        assertNotNull("never went on", wentOnOn)
        assertFalse("went on on the thread that answered", wentOnOn!!.startsWith("the-network"))
    }

    /** One way into a test scene: the older one runs a screen's work on any thread, so no test goes back to it. */
    @Test fun everyScreenTestUsesTheSceneThatKeepsToItsThreads() {
        val old = Regex("""^import androidx\.compose\.ui\.test\.(junit4\.)?(\*|run\w*ComposeUiTest|create\w*ComposeRule)\b""", RegexOption.MULTILINE)
        val sources = File("src/test/kotlin").walk().filter { it.extension == "kt" }.toList()
        assertFalse("no sources read", sources.isEmpty())
        assertEquals(emptyList<String>(), sources.filter { old.containsMatchIn(it.readText()) }.map { it.name })
    }
}

package com.prudnikweb.hypernova.ui.screens

import android.Manifest
import android.app.Application
import android.content.Intent
import android.content.pm.ResolveInfo
import android.content.pm.ServiceInfo
import android.os.Bundle
import android.os.Looper
import android.speech.RecognitionService
import android.speech.SpeechRecognizer
import androidx.compose.runtime.Composer
import androidx.compose.runtime.CompositionTracer
import androidx.compose.runtime.InternalComposeTracingApi
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import com.prudnikweb.hypernova.data.ChatDefaults
import com.prudnikweb.hypernova.data.Post
import com.prudnikweb.hypernova.data.PatchLine
import com.prudnikweb.hypernova.data.storage
import com.prudnikweb.hypernova.data.voice.SpeechSettings
import com.prudnikweb.hypernova.ui.home.NewChatSheet
import com.prudnikweb.hypernova.ui.session.ChatScreen
import com.prudnikweb.hypernova.ui.voice.TalkWords
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowSpeechRecognizer
import java.io.File

/**
 * How much of a screen runs again when the words in its message box change one word at a time, as
 * dictation changes them (owner, 2026-12-17: the words fall behind the talking).
 *
 * Every composable that runs reports itself to Compose's tracer ([CompositionTracer], the one Android
 * Studio's layout inspector uses), so a change's cost is read in how many functions of which files ran
 * again, and how long the change took to settle. The numbers go to `build/voice-lag/<name>.txt` and the
 * test's output. They're a JVM's under Robolectric: good to compare one screen or one path with another,
 * not milliseconds on a phone.
 */
@OptIn(InternalComposeTracingApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp")
class VoiceLagTest {
    @get:Rule val rule = createComposeRule()
    private val spy = AppSpy()

    private val counts = HashMap<String, Int>()
    private val tracer = object : CompositionTracer {
        override fun traceEventStart(key: Int, dirty1: Int, dirty2: Int, info: String) {
            counts.merge(info, 1, Int::plus)
        }
        override fun traceEventEnd() = Unit
        override fun isTraceInProgress() = true
    }
    private val noTracer = object : CompositionTracer {
        override fun traceEventStart(key: Int, dirty1: Int, dirty2: Int, info: String) = Unit
        override fun traceEventEnd() = Unit
        override fun isTraceInProgress() = false
    }

    @Before fun setUp() {
        resetPrefs()
        ChatDefaults.typed = ""
        SpeechSettings.of(context.storage).firstTipShown = true
        val app = context as Application
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        shadowOf(app.packageManager).addResolveInfoForIntent(
            Intent(RecognitionService.SERVICE_INTERFACE),
            ResolveInfo().apply { serviceInfo = ServiceInfo().apply { packageName = "recognizer"; name = "Recognizer" } },
        )
        Composer.setTracer(tracer)
    }

    @After fun tearDown() {
        Composer.setTracer(noTracer)
    }

    // ─── The material ───

    private fun said(words: String) = Bundle().apply { putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, arrayListOf(words)) }

    private fun recognizer() = Shadow.extract<ShadowSpeechRecognizer>(ShadowSpeechRecognizer.getLatestSpeechRecognizer())

    /** 200 rows: long words, replies with code and a table, calls, shell output, patches. */
    private fun longTranscript(): List<Post> = buildList {
        val prose = "The parser reads the counter as a string, so every comparison after the first one quietly fails. " +
            "I changed its type and ran the build again; the second error is a different file and has the same cause. "
        val code = "```kotlin\nfun parse(line: String): Int {\n    var n: Int = 0\n    for (c in line) {\n" +
            "        if (c.isDigit()) n = n * 10 + (c - '0')\n    }\n    return n\n}\n```\n"
        for (i in 0 until 200) {
            add(
                when (i % 5) {
                    0 -> Post.Mine("u$i", "Please look at step $i again. " + prose.repeat(2))
                    1 -> Post.Reply("a$i", "Row $i. " + prose.repeat(3) + "\n\n" + code + "\n- one\n- two\n- three\n")
                    2 -> Post.Call("c$i", action = "Read", aim = "src/file$i.ts", location = "/home/owner/projects/hypernova/src/file$i.ts")
                    3 -> Post.Shell("s$i", invocation = "npm run build", textRows = List(12) { "line $it of the build output for row $i" }, inFlight = false, exitStatus = 0, tookMs = 3_200)
                    else -> Post.Patch(
                        "p$i", document = "src/file$i.ts", linesIn = 3, linesOut = 3,
                        textRows = listOf(PatchLine('-', "  let n: string = 0"), PatchLine('+', "  let n: number = 0"), PatchLine(' ', "  return n")),
                        location = "/home/owner/projects/hypernova/src/file$i.ts",
                    )
                },
            )
        }
    }

    private fun words(n: Int) = (1..n).joinToString(" ") { "word$it" }

    private fun chat(hub: DemoStation) {
        rule.setContent { Harness(spy) { ChatScreen(hub, Samples.ZETA, onBack = {}, usageOf = { _, _ -> null }, gitOf = { Result.failure(Exception("no git here")) }) } }
        rule.waitForIdle()
    }

    private fun sheet(hub: DemoStation) {
        rule.setContent { Harness(spy) { NewChatSheet(hub, initialProject = "/home/owner/projects/hypernova", onStarted = {}) } }
        rule.waitForIdle()
    }

    private fun box() = rule.onNode(hasSetTextAction())

    /**
     * The panel's Edit, with the test's clock held from before the click: waiting for the click to settle would run
     * the clock on by about a second of the 1.5 s a stopped listening has, and the run would end before it began.
     */
    private fun stopHoldingTheClock() {
        rule.mainClock.autoAdvance = false
        panelButton(TalkWords.EDIT).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        rule.mainClock.advanceTimeByFrame()
    }

    /** After partial number [i] the box ends with its [i] words. */
    private fun inTheBox(i: Int) {
        val shown = box().fetchSemanticsNode().config[SemanticsProperties.EditableText].text
        assertTrue("change $i: the box ends '${shown.takeLast(30)}'", shown.endsWith("word${i.coerceAtLeast(1)}"))
    }

    private fun panelButton(label: String): SemanticsNodeInteraction {
        val nodes = rule.onAllNodesWithText(label, useUnmergedTree = true)
        val placed = nodes.fetchSemanticsNodes().indices.filter { nodes[it].fetchSemanticsNode().layoutInfo.isPlaced }
        return nodes[placed.maxByOrNull { nodes[it].fetchSemanticsNode().boundsInRoot.top }!!]
    }

    /** The key's screen-reader click on an empty box: the microphone opens with no finger on it. */
    private fun listenHandsFree() {
        rule.onNode(hasContentDescription(TalkWords.SPEAK)).performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        recognizer().triggerOnReadyForSpeech(Bundle())
        rule.waitForIdle()
    }

    // ─── The measuring ───

    /** What [CHANGES] changes cost: per change, how many composables ran by file, and the time to settle. */
    private class Run(val name: String, val perFile: Map<String, Double>, val msPerChange: List<Double>, val heights: List<Int>) {
        /** How many of the changes made the box taller or shorter (the bottom bar then changes its height too). */
        val heightChanges: Int get() = heights.zipWithNext().count { (a, b) -> a != b }
        /** How many times the screen's own function ran, over all the changes: that is, when it wasn't only the bottom bar. */
        val screenRuns: Double get() = perFile.filterKeys { "SessionView (ChatScreen.kt" in it || "NewChatSheet (" in it }.values.sum() * CHANGES
        val total: Double get() = perFile.values.sum()
        val byFile: Map<String, Double> by lazy { perFile.entries.groupBy({ fileOf(it.key) }, { it.value }).mapValues { it.value.sum() } }
        val median: Double get() = msPerChange.sorted()[msPerChange.size / 2]
        val mean: Double get() = msPerChange.average()
        val worst: Double get() = msPerChange.max()
    }

    private val recorded = ArrayList<Run>()

    /**
     * Runs [change] with 1..[CHANGES] and takes the mean count per change over all of them. With [oneFrame] the
     * test's clock is held and moves one frame after each change, so a change costs the first frame after it (what
     * the person waits for) and the virtual time stays short: a listening that has stopped ends 1.5 s after
     * (TalkLimits.LAST_WORDS_MS), and it must not end in the middle of the run. [landed] checks, after each change,
     * that the change really got where it goes: a number measured on a path that did nothing would mean nothing.
     */
    private fun measure(name: String, settle: Boolean = false, oneFrame: Boolean = false, landed: ((Int) -> Unit)? = null, change: (Int) -> Unit): Run {
        // Two changes first, to warm the JIT and the first-use costs, which aren't what dictation pays again and again.
        if (oneFrame) rule.mainClock.autoAdvance = false
        change(-2)
        change(-1)
        if (oneFrame) {
            shadowOf(Looper.getMainLooper()).idle()
            rule.mainClock.advanceTimeByFrame()
        }
        // Typing focuses the box and the keyboard's coming up runs for a while in the test's own clock: let it end first.
        // Not while listening: the clock is what ends a listening (its last-words timer), and then nothing would be measured.
        if (settle) {
            rule.mainClock.advanceTimeBy(3_000)
            rule.waitForIdle()
        }
        val sum = HashMap<String, Int>()
        val times = ArrayList<Double>()
        val heights = ArrayList<Int>()
        for (i in 1..CHANGES) {
            counts.clear()
            val t0 = System.nanoTime()
            change(i)
            if (oneFrame) {
                // The recognizer's callback is a message on the main looper; then the one frame.
                shadowOf(Looper.getMainLooper()).idle()
                rule.mainClock.advanceTimeByFrame()
            } else {
                rule.waitForIdle()
            }
            times += (System.nanoTime() - t0) / 1e6
            // Looking things up in the screen's tree costs tens of milliseconds, and a stopped listening ends after 1.5 s of
            // the real clock: so with [oneFrame] only the last change is looked at (it must have landed, or the run ended early).
            if (!oneFrame) heights += box().fetchSemanticsNode().size.height
            if (!oneFrame || i == CHANGES) landed?.invoke(i)
            counts.forEach { (f, n) -> sum.merge(f, n, Int::plus) }
        }
        if (oneFrame) rule.mainClock.autoAdvance = true
        val run = Run(name, sum.mapValues { it.value.toDouble() / CHANGES }, times, heights)
        recorded += run
        return run
    }

    private fun report(file: String) {
        val text = buildString {
            for (r in recorded) {
                appendLine("== ${r.name}")
                appendLine("time per change: median %.1f ms, mean %.1f ms, worst %.1f ms (%d changes)".format(r.median, r.mean, r.worst, CHANGES))
                appendLine("the box changed its height on %s of %d changes; the screen's own function ran %.0f times".format(if (r.heights.isEmpty()) "(not looked at)" else r.heightChanges.toString(), CHANGES, r.screenRuns))
                appendLine("composables run per change: %.1f in all, %.2f of them the transcript's rows".format(r.total, transcript(r)))
                val rowRuns = r.perFile.filterKeys { k -> ROW_ENTRY.any { it in k } }
                if (rowRuns.isNotEmpty()) {
                    appendLine("transcript row composables that ran again (per change):")
                    for ((f, n) in rowRuns) appendLine("  %7.2f  %s".format(n, f.removePrefix("com.prudnikweb.hypernova.")))
                }
                appendLine("by file:")
                for ((f, n) in r.byFile.entries.sortedByDescending { it.value }.take(25)) appendLine("  %-34s %7.2f".format(f, n))
                appendLine("by function (the app's own, more than 0.05 per change):")
                for ((f, n) in r.perFile.entries.filter { it.key.startsWith("com.prudnikweb") && it.value > 0.05 }.sortedByDescending { it.value }.take(80)) {
                    appendLine("  %7.2f  %s".format(n, f.removePrefix("com.prudnikweb.hypernova.")))
                }
                appendLine()
            }
        }
        val dir = File("build/voice-lag").apply { mkdirs() }
        File(dir, "$file.txt").writeText(text)
        println(text)
    }

    /**
     * Composables of the transcript's rows: a row's own lambda (ChatList.kt's RowDrawing), a post, a run of tool calls,
     * a stack of asks. What those call (the text, the code, the tables) runs under them, so none of it runs without one of these.
     */
    private fun transcript(r: Run): Double =
        r.perFile.filterKeys { k -> ROW_ENTRY.any { it in k } }.values.sum()

    // ─── 0. The meter itself ───

    /** A zero below would mean nothing if the tracer couldn't see rows at all: the first drawing must show them. */
    @Test fun theTracerSeesTheRowsWhenTheyAreFirstDrawn() {
        counts.clear()
        chat(DemoStation(transcripts = Samples.transcripts() + (Samples.ZETA to longTranscript())))
        val rows = counts.filterKeys { k -> ROW_ENTRY.any { it in k } }.values.sum()
        assertTrue("rows seen in the first drawing: $rows", rows > 0)
    }

    // ─── 1. The session's box ───

    @Test fun theSessionsBoxTypedOneWordAtATime() {
        val hub = DemoStation(transcripts = Samples.transcripts() + (Samples.ZETA to longTranscript()))
        chat(hub)
        val r = measure("chat: typed into the box, a word more each change, 200 rows", settle = true) { i -> box().performTextReplacement(words(i.coerceAtLeast(1))) }
        report("chat-typed")
        assertEquals("rows of the transcript that ran again per change", 0.0, transcript(r), 0.0)
    }

    @Test fun theSessionsBoxHearingWhileTheKeyIsHeld() {
        val hub = DemoStation(transcripts = Samples.transcripts() + (Samples.ZETA to longTranscript()))
        chat(hub)
        listenHandsFree()
        // Capturing: the recognizer's partials go to the panel, not the box.
        val r = measure("chat: 50 partial results while listening (the panel's words), 200 rows") { i ->
            recognizer().triggerOnPartialResults(said(words(i.coerceAtLeast(1))))
        }
        report("chat-capturing")
        assertEquals("rows of the transcript that ran again per change", 0.0, transcript(r), 0.0)
    }

    @Test fun theSessionsBoxHearingWhileWrappingUp() {
        val hub = DemoStation(transcripts = Samples.transcripts() + (Samples.ZETA to longTranscript()))
        chat(hub)
        listenHandsFree()
        recognizer().triggerOnPartialResults(said("first"))
        rule.waitForIdle()
        // Edit stops listening and keeps the words: from here each partial goes to the box (BoxVoice.placeWhileWrapping).
        stopHoldingTheClock()
        val r = measure("chat: 50 partial results after stopping (into the box through setBoxText), 200 rows", oneFrame = true, landed = ::inTheBox) { i ->
            recognizer().triggerOnPartialResults(said(words(i.coerceAtLeast(1))))
        }
        report("chat-wrapping")
        box().assert(hasText(words(CHANGES), substring = true))
        // The box grows a line now and then and the list follows its end: a row that was off the screen is drawn for the first
        // time then (a row or two in the whole run). That isn't a row drawn again; any more than that would be.
        assertTrue("rows of the transcript that ran again per change: ${transcript(r)}", transcript(r) <= 0.1)
    }

    // ─── 2. The New session sheet's box ───

    @Test fun theNewSessionSheetsBoxTypedOneWordAtATime() {
        sheet(DemoStation())
        measure("sheet: typed into the box, a word more each change", settle = true) { i -> box().performTextReplacement(words(i.coerceAtLeast(1))) }
        report("sheet-typed")
    }

    @Test fun theNewSessionSheetsBoxHearingWhileWrappingUp() {
        sheet(DemoStation())
        listenHandsFree()
        recognizer().triggerOnPartialResults(said("first"))
        rule.waitForIdle()
        stopHoldingTheClock()
        measure("sheet: 50 partial results after stopping (into the box through setBoxText)", oneFrame = true, landed = ::inTheBox) { i ->
            recognizer().triggerOnPartialResults(said(words(i.coerceAtLeast(1))))
        }
        report("sheet-wrapping")
    }

    // ─── 3. A long box ───

    @Test fun theSessionsBoxAlreadyHoldingTwoThousandWordsHearingWhileWrappingUp() {
        val hub = DemoStation(transcripts = Samples.transcripts() + (Samples.ZETA to longTranscript()))
        chat(hub)
        listenHandsFree()
        box().performTextReplacement(words(LONG))
        rule.waitForIdle()
        recognizer().triggerOnPartialResults(said("first"))
        rule.waitForIdle()
        stopHoldingTheClock()
        measure("chat: the box holds $LONG words; 50 partial results after stopping", oneFrame = true, landed = ::inTheBox) { i ->
            recognizer().triggerOnPartialResults(said(words(i.coerceAtLeast(1))))
        }
        report("chat-long-box-wrapping")
    }

    @Test fun theSessionsBoxHoldingTwoThousandWordsTypedOneWordAtATime() {
        val hub = DemoStation(transcripts = Samples.transcripts() + (Samples.ZETA to longTranscript()))
        chat(hub)
        box().performTextReplacement(words(LONG))
        rule.waitForIdle()
        measure("chat: the box holds $LONG words; a word more each change", settle = true) { i -> box().performTextReplacement(words(LONG + i.coerceAtLeast(1))) }
        report("chat-long-box-typed")
    }

    // ─── A control: the same text in a bare field ───

    /**
     * A Compose text field with nothing else around it, holding a short text and then 2,000 words, a word more each
     * frame. What this costs a long box is the framework's own, whatever the screen or the voice logic does.
     */
    @Test fun aBareTextFieldWithTenWordsAndWithTwoThousandWords() {
        var text by mutableStateOf("")
        rule.setContent { BasicTextField(text, { text = it }, Modifier.fillMaxWidth()) }
        rule.waitForIdle()
        for (base in listOf(10, LONG)) {
            text = words(base)
            rule.waitForIdle()
            measure("a bare text field holding $base words, a word more each change", oneFrame = true) { i -> text = words(base + i.coerceAtLeast(1)) }
            rule.mainClock.autoAdvance = true
        }
        report("bare-field")
    }

    private companion object {
        const val CHANGES = 50
        const val LONG = 2_000

        /** The file a trace line names: "com.x.FooKt.bar (Foo.kt:12)" is "Foo.kt". */
        fun fileOf(info: String): String = FILE.find(info)?.groupValues?.get(1) ?: "?"
        val FILE = Regex("""\(([^():]+\.kt):""")

        val ROW_ENTRY = listOf("RowDrawing", "TranscriptPost", "ToolRunRow", "AskStack")
    }
}

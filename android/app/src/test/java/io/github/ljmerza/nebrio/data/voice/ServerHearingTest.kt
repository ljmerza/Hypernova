package io.github.ljmerza.nebrio.data.voice

import io.github.ljmerza.nebrio.data.Caller
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.ByteString
import org.junit.After
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.math.PI
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The server's listening against a real socket: [FakeDelays] is the main thread, moved by hand. */
class ServerHearingTest {
    private val web = MockWebServer()
    private val delays = object : Delays {
        val inner = FakeDelays()
        override fun after(ms: Long, block: () -> Unit) = synchronized(this) { inner.after(ms, block) }
        fun advance(ms: Long) = synchronized(this) { inner.advance(ms) }
    }
    private val phases = mutableListOf<HearingPhase>()
    private val got = ConcurrentLinkedQueue<Any>()
    @Volatile private var server: WebSocket? = null
    private val phone = FakeHearing()
    private var asked = 0

    private class Mic(private val opens: Boolean = true) : SoundSource {
        var onSound: (ByteArray) -> Unit = {}
        var onFault: () -> Unit = {}
        var closes = 0
        override fun open(onSound: (ByteArray) -> Unit, onFault: () -> Unit): Boolean {
            this.onSound = onSound
            this.onFault = onFault
            return opens
        }
        override fun close() { closes++ }
    }
    private val mic = Mic()

    @After fun down() = web.shutdown()

    private fun up(answer: MockResponse? = null, mic: Mic = this.mic, instead: () -> Hearing? = { asked++; phone }): ServerHearing {
        web.enqueue(answer ?: MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: okhttp3.Response) { server = webSocket; webSocket.send("""{"topic":"speech.ready"}""") }
            override fun onMessage(webSocket: WebSocket, bytes: ByteString) { got += bytes.size }
            override fun onMessage(webSocket: WebSocket, text: String) { got += text }
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(1000, null) }
        }))
        web.start()
        val h = ServerHearing(mic, delays, { delays.inner.now }, { Caller(web.url("/").toString(), "tok").openLive(SPEECH_LIVE, it) }, instead)
        h.watch { phases += it }
        h.begin()
        return h
    }

    private fun until(what: String, is_: () -> Boolean) {
        repeat(1000) {
            delays.advance(0)
            if (is_()) return
            Thread.sleep(5)
        }
        throw AssertionError("$what; phases $phases")
    }

    private fun say(json: String) { server!!.send(json) }

    @Test fun soundGoesOutAndWordsComeBackWhileTalking() {
        val h = up()
        mic.onSound(ByteArray(1920))
        until("listening") { phases.last() == HearingPhase.Capturing("", "") }
        assertEquals("/api/speech/live", web.takeRequest().path)
        until("the sound said before the line was up") { got.contains(1920) }
        say("""{"topic":"speech.words","firm":"","tentative":"Fix the"}""")
        until("words") { phases.last() == HearingPhase.Capturing("", "Fix the") }
        say("""{"topic":"speech.words","firm":"Fix the test.","tentative":"Push it"}""")
        until("settled words") { phases.last() == HearingPhase.Capturing("Fix the test.", "Push it") }
        h.wrapUp()
        assertEquals(HearingPhase.WrappingUp("Fix the test. Push it", 14), phases.last())
        assertTrue(mic.closes > 0)
        until("it's told the take is done") { got.contains("""{"topic":"speech.done"}""") }
        say("""{"topic":"speech.over","words":"Fix the test. Push it now."}""")
        until("the end") { phases.last() == HearingPhase.Finished("Fix the test. Push it now.") }
        assertEquals(0, asked)
    }

    @Test fun aServerThatRefusesHandsOverToThePhone() {
        up(MockResponse().setResponseCode(401))
        until("the phone listens") { asked == 1 }
        assertTrue(mic.closes > 0, "the microphone was let go of")
        phone.lastWatcher!!(HearingPhase.Capturing("", "hello"))
        assertEquals(HearingPhase.Capturing("", "hello"), phases.last())
    }

    @Test fun aServerWithoutARecognizerHandsOverAndThePhoneIsTheOneAskedFromThen() {
        val h = up()
        until("listening") { phases.last() == HearingPhase.Capturing("", "") }
        say("""{"topic":"speech.failed","cause":"speech_unavailable"}""")
        until("the phone listens") { asked == 1 }
        phone.level = 0.7f
        assertEquals(0.7f, h.loudness())
        h.wrapUp()
        assertEquals(1, phone.wrapUps)
    }

    @Test fun aServerThatNeverAnswersIsGivenUpOnSoon() {
        up(MockResponse().setSocketPolicy(okhttp3.mockwebserver.SocketPolicy.NO_RESPONSE))
        delays.advance(ServerHearing.ANSWER_MS - 1)
        assertEquals(0, asked)
        delays.advance(1)
        assertEquals(1, asked)
    }

    @Test fun wordsAlreadyHereAreKeptWhenTheLineIsLost() {
        up()
        until("listening") { phases.last() == HearingPhase.Capturing("", "") }
        say("""{"topic":"speech.words","firm":"Keep this.","tentative":"and"}""")
        until("words") { phases.last() == HearingPhase.Capturing("Keep this.", "and") }
        server!!.close(1011, null)
        until("the end") { phases.last() == HearingPhase.Finished("Keep this. and") }
        assertEquals(0, asked)
    }

    @Test fun aLastAnswerThatNeverComesLeavesTheWordsShown() {
        val h = up()
        until("listening") { phases.last() == HearingPhase.Capturing("", "") }
        say("""{"topic":"speech.words","firm":"","tentative":"Fix it"}""")
        until("words") { phases.last() == HearingPhase.Capturing("", "Fix it") }
        h.wrapUp()
        delays.advance(ServerHearing.LAST_WORDS_MS)
        assertEquals(HearingPhase.Finished("Fix it"), phases.last())
        assertTrue(ServerHearing.LAST_WORDS_MS < TalkLimits.BOX_WAIT_MS)
    }

    @Test fun aTakeEndsAtTheLimitAndSaysSo() {
        up()
        until("listening") { phases.last() == HearingPhase.Capturing("", "") }
        delays.advance(TalkLimits.LIMIT_MS)
        until("it's told the take is done") { got.contains("""{"topic":"speech.done"}""") }
        say("""{"topic":"speech.over","words":"Long."}""")
        until("the end") { phases.last() == HearingPhase.Finished("Long.", TalkFault.OverLimit) }
    }

    @Test fun droppedMeansDropped() {
        val h = up()
        until("listening") { phases.last() == HearingPhase.Capturing("", "") }
        h.discard()
        assertEquals(HearingPhase.Discarded, phases.last())
        Thread.sleep(50)
        delays.advance(10_000)
        assertEquals(HearingPhase.Discarded, phases.last())
        assertEquals(0, asked)
    }

    @Test fun aMicrophoneThatWontOpenIsSaid() {
        up(mic = Mic(opens = false))
        assertEquals(HearingPhase.Finished("", TalkFault.MicFailed), phases.last())
        assertEquals(0, asked)
    }

    @Test fun noPhoneRecognizerEitherIsSaid() {
        up(MockResponse().setResponseCode(404), instead = { null })
        until("the end") { phases.last() == HearingPhase.Finished("", TalkFault.NoRecognizer) }
    }

    @Test fun oneServerListensForEveryChatTheChatsOwnFirst() {
        fun pick(vararg said: Pair<String, Boolean?>) = listenerOf(said.map { it.first }) { s -> said.first { it.first == s }.second }
        assertEquals("own", pick("own" to true, "b" to true))
        assertEquals("b", pick("own" to false, "b" to true), "the chat's server has no recognizer, another has")
        assertEquals("c", pick("own" to null, "b" to false, "c" to true), "one that said it can, before one not asked yet")
        assertEquals("b", pick("own" to false, "b" to null), "not asked yet: tried")
        assertNull(pick("own" to false, "b" to false), "the phone's own recognizer then")
        assertNull(pick())
    }

    @Test fun loudnessRunsFromSilenceToALoudVoice() {
        fun tone(level: Int) = ByteArray(3200).also { b ->
            for (i in 0 until 1600) {
                val v = (sin(2 * PI * i / 40) * level).toInt()
                b[2 * i] = v.toByte()
                b[2 * i + 1] = (v shr 8).toByte()
            }
        }
        assertEquals(0f, loudnessOfSound(ByteArray(3200)))
        assertEquals(0f, loudnessOfSound(ByteArray(0)))
        assertTrue(loudnessOfSound(tone(400)) in 0.1f..0.5f)
        assertTrue(loudnessOfSound(tone(3000)) in 0.55f..0.9f)
        assertEquals(1f, loudnessOfSound(tone(32000)))
    }

    @Test fun aTrialTimesTheWordsAndCountsTheWrongOnes() {
        var now = 0L
        val t = VoiceTrial("Fix the test, and don’t push.") { now }
        t.level(0.1f)
        now = 500; t.level(0.6f)
        now = 900; assertNull(t.phase(HearingPhase.Capturing("", "Fix")))
        now = 3000; t.stopped()
        now = 3400
        assertEquals(TrialResult(400, 400, 2, 6), t.phase(HearingPhase.Finished("fix the best and don't")))
        assertNull(VoiceTrial("a") { 0 }.phase(HearingPhase.Finished("")))
    }
}

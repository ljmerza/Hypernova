package com.prudnikweb.hypernova.data.voice

import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString.Companion.toByteString
import org.json.JSONException
import org.json.JSONObject
import kotlin.math.log10
import kotlin.math.sqrt

/** The microphone as sound: 16-bit little-endian, one channel, 16 kHz. [onSound] and [onFault] may be called on any thread. */
interface SoundSource {
    /** False when it can't be opened at all. */
    fun open(onSound: (ByteArray) -> Unit, onFault: () -> Unit): Boolean
    fun close()
}

/**
 * One listening through the owner's own server (docs/PROTOCOL.md, "Speech"): the sound goes to it as it's heard and the
 * words come back while the owner still talks. [dial] opens the socket; what's said before it's up is sent once it is.
 *
 * A server that can't, with no words shown yet, hands over to [instead] (the device's own recognizer), which goes on
 * from there. After that the words already here are kept and the listening ends.
 *
 * On the main thread, but for the socket and the microphone, which come to it through [delays].
 */
class ServerHearing(
    private val source: SoundSource,
    private val delays: Delays,
    private val nowMs: () -> Long,
    private val dial: (WebSocketListener) -> WebSocket,
    private val instead: () -> Hearing?,
    private val log: (String) -> Unit = {},
) : Hearing {
    override val startedAtMs: Long = nowMs()

    private var phase: HearingPhase = HearingPhase.Warming
    private var watcher: ((HearingPhase) -> Unit)? = null
    private var firm = ""
    private var tentative = ""
    private var released = false
    private var over = false
    private var fault: TalkFault? = null
    private var socket: WebSocket? = null
    private var other: Hearing? = null
    private var limit: TimerHandle? = null
    private var lastWords: TimerHandle? = null
    private var firstAnswer: TimerHandle? = null

    @Volatile private var loud = 0f
    @Volatile private var sending = true

    fun begin() {
        val ws = try {
            dial(Line())
        } catch (e: RuntimeException) {
            return handOver("no line")
        }
        socket = ws
        val opened = source.open(
            onSound = { pcm ->
                if (sending) {
                    loud = loudnessOfSound(pcm)
                    ws.send(pcm.toByteString())
                }
            },
            onFault = { delays.after(0) { micFailed() } },
        )
        if (!opened) return micFailed()
        limit = delays.after(TalkLimits.LIMIT_MS) {
            fault = TalkFault.OverLimit
            wrapUp()
        }
        firstAnswer = delays.after(ANSWER_MS) { if (phase == HearingPhase.Warming) handOver("no answer") }
    }

    override fun watch(watcher: ((HearingPhase) -> Unit)?) {
        this.watcher = watcher
        other?.let { return it.watch(watcher) }
        watcher?.invoke(phase)
    }

    override fun loudness(): Float = other?.loudness() ?: loud

    override fun wrapUp() {
        other?.let { return it.wrapUp() }
        if (over || released) return
        released = true
        stopSound()
        show()
        socket?.send(DONE)
        lastWords = delays.after(LAST_WORDS_MS) { end(shown(), fault) }
    }

    override fun discard() {
        other?.let { return it.discard() }
        if (over) return
        over = true
        setPhase(HearingPhase.Discarded)
        teardown()
        socket?.cancel()
    }

    private fun micFailed() {
        if (over || released || other != null) return
        end(shown(), TalkFault.MicFailed)
        socket?.cancel()
    }

    private fun heard(text: String) {
        if (over || other != null) return
        val o = try {
            JSONObject(text)
        } catch (e: JSONException) {
            return
        }
        when (o.optString("topic")) {
            "speech.ready" -> show()
            "speech.words" -> {
                firm = o.optString("firm")
                tentative = o.optString("tentative")
                show()
            }
            "speech.over" -> end(o.optString("words"), fault)
            "speech.failed" -> lineLost(o.optString("cause"))
        }
    }

    private fun lineLost(why: String) {
        if (over || other != null) return
        if (shown().isEmpty() && !released) handOver(why) else end(shown(), fault)
    }

    /** The device's own recognizer goes on. The microphone is let go of first: it can't be had twice. */
    private fun handOver(why: String) {
        if (over || other != null) return
        log("voice: the server can't listen ($why), the device does")
        teardown()
        socket?.cancel()
        val next = instead()
        if (next == null) {
            over = true
            return setPhase(HearingPhase.Finished("", TalkFault.NoRecognizer))
        }
        other = next
        next.watch(watcher)
        if (released) next.wrapUp()
    }

    private fun shown() = listOf(firm, tentative).filter { it.isNotEmpty() }.joinToString(" ")

    private fun show() {
        if (over) return
        setPhase(
            if (released) HearingPhase.WrappingUp(shown(), shown().length - tentative.length)
            else HearingPhase.Capturing(firm, tentative),
        )
    }

    private fun end(words: String, why: TalkFault?) {
        if (over) return
        over = true
        teardown()
        setPhase(HearingPhase.Finished(words, why))
        socket?.close(1000, null)
        log("voice: engine=server ms=${nowMs() - startedAtMs} fault=${why ?: "none"}")
    }

    private fun stopSound() {
        sending = false
        loud = 0f
        source.close()
    }

    private fun teardown() {
        stopSound()
        for (t in listOf(limit, lastWords, firstAnswer)) t?.cancel()
    }

    private fun setPhase(next: HearingPhase) {
        if (next == phase) return
        phase = next
        watcher?.invoke(next)
    }

    private inner class Line : WebSocketListener() {
        override fun onMessage(webSocket: WebSocket, text: String) { delays.after(0) { heard(text) } }
        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(1000, null)
            delays.after(0) { lineLost("closed $code") }
        }
        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            delays.after(0) { lineLost(response?.let { "${it.code}" } ?: t.javaClass.simpleName) }
        }
    }

    companion object {
        private const val DONE = """{"topic":"speech.done"}"""
        /** A server that hasn't answered by now isn't going to be the fast one. */
        const val ANSWER_MS = 2_500L
        /** Inside what a box waits for its last words ([TalkLimits.BOX_WAIT_MS]). */
        const val LAST_WORDS_MS = 3_000L
    }
}

/** How loud a piece of sound is, 0 to 1, on the scale of a voice near a phone: -50 dB is silence, -12 dB is loud. */
fun loudnessOfSound(pcm: ByteArray): Float {
    val n = pcm.size / 2
    if (n == 0) return 0f
    var sum = 0.0
    for (i in 0 until n) {
        val v = (pcm[2 * i].toInt() and 0xff) or (pcm[2 * i + 1].toInt() shl 8)
        sum += v.toDouble() * v
    }
    val rms = sqrt(sum / n) / 32768.0
    if (rms <= 0.0) return 0f
    return (((20 * log10(rms)) + 50) / 38).toFloat().coerceIn(0f, 1f)
}

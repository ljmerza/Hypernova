package com.prudnikweb.hypernova.data.voice

import com.prudnikweb.hypernova.data.voice.Delays
import com.prudnikweb.hypernova.data.voice.Hearing
import com.prudnikweb.hypernova.data.voice.HearingPhase
import com.prudnikweb.hypernova.data.voice.Recognizer
import com.prudnikweb.hypernova.data.voice.SpeechStitcher
import com.prudnikweb.hypernova.data.voice.StitchMove
import com.prudnikweb.hypernova.data.voice.TalkFault
import com.prudnikweb.hypernova.data.voice.TalkLimits
import com.prudnikweb.hypernova.data.voice.TimerHandle

/** The logic of one listening: everything but the Android calls. Touches no android.* class at run time. */
class SpokenSession(
    private val port: SpeechPort,
    private val delays: Delays,
    private val nowMs: () -> Long,
    private val engine: Recognizer,
    private val sdk: Int,
    private val log: (String) -> Unit = {},
) : Hearing {
    override val startedAtMs: Long = nowMs()

    private val stitcher = SpeechStitcher(firstStyle(sdk))
    private var phase: HearingPhase = HearingPhase.Warming
    private var watcher: ((HearingPhase) -> Unit)? = null
    private var loud = 0f
    private var over = false
    private var rememberedFault: TalkFault? = null

    private var limitTimer: TimerHandle? = null
    private var lastWordsTimer: TimerHandle? = null
    private var reopenTimer: TimerHandle? = null

    fun begin() {
        if (over) return
        setPhase(HearingPhase.Warming)
        openSession()
        limitTimer = delays.after(TalkLimits.LIMIT_MS) { limitReached() }
    }

    fun ready() {
        if (over) return
        stitcher.markReady()
        if (!stitcher.released) setPhase(HearingPhase.Capturing(stitcher.firm, stitcher.tentative))
    }

    fun level(rmsDb: Float) {
        if (over) return
        loud = loudnessOf(rmsDb)
    }

    fun speechEnded() {
        loud = 0f
    }

    fun partialHeard(words: String) {
        if (over) return
        stitcher.partial(words)
        refresh()
    }

    fun segmentHeard(words: String) {
        if (over) return
        stitcher.segment(words)
        refresh()
    }

    fun segmentedSessionEnded() {
        if (over) return
        act(stitcher.segmentedSessionEnded(nowMs()))
    }

    fun resultsHeard(words: String) {
        if (over) return
        act(stitcher.sessionResults(words, nowMs()))
    }

    fun failed(code: Int) {
        if (over) return
        act(stitcher.failed(failureOf(code), nowMs()))
    }

    override fun watch(watcher: ((HearingPhase) -> Unit)?) {
        this.watcher = watcher
        watcher?.invoke(phase)
    }

    override fun loudness(): Float = loud

    override fun wrapUp() {
        if (over || stitcher.released) return
        val move = stitcher.release()
        refresh()
        if (move is StitchMove.Conclude) {
            end(move.text, rememberedFault)
            return
        }
        port.stop()
        lastWordsTimer = delays.after(TalkLimits.LAST_WORDS_MS) {
            lastWordsTimer = null
            end(stitcher.allText, rememberedFault)
        }
    }

    override fun discard() {
        if (over) return
        over = true
        setPhase(HearingPhase.Discarded)
        port.abort()
        teardown()
    }

    private fun limitReached() {
        limitTimer = null
        if (over) return
        rememberedFault = TalkFault.OverLimit
        wrapUp()
    }

    private fun act(move: StitchMove) {
        when (move) {
            StitchMove.Stay -> refresh()
            is StitchMove.Conclude -> end(move.text, move.fault ?: rememberedFault)
            is StitchMove.Reopen -> {
                loud = 0f
                refresh()
                if (move.abortFirst) port.abort()
                reopenTimer?.cancel()
                reopenTimer = delays.after(move.afterMs) {
                    reopenTimer = null
                    if (!over && !stitcher.released) openSession()
                }
            }
        }
    }

    private fun openSession() {
        loud = 0f
        stitcher.sessionOpened(nowMs())
        port.open(recognizerExtras(engine, sdk, stitcher.style, TalkLimits.LIMIT_MS))
    }

    private fun refresh() {
        val next = when {
            stitcher.released -> HearingPhase.WrappingUp(stitcher.allText, stitcher.tentativeStart)
            phase == HearingPhase.Warming && stitcher.allText.isEmpty() -> HearingPhase.Warming
            else -> HearingPhase.Capturing(stitcher.firm, stitcher.tentative)
        }
        setPhase(next)
    }

    private fun end(text: String, fault: TalkFault?) {
        if (over) return
        over = true
        setPhase(HearingPhase.Finished(text, fault))
        teardown()
        log(
            "voice: style=${stitcher.style} segments=${stitcher.segmentCount} " +
                "restarts=${stitcher.restartCount} engine=$engine sdk=$sdk fault=${fault ?: "none"}",
        )
    }

    private fun teardown() {
        limitTimer?.cancel()
        limitTimer = null
        lastWordsTimer?.cancel()
        lastWordsTimer = null
        reopenTimer?.cancel()
        reopenTimer = null
        loud = 0f
        delays.after(0) { port.close() }
    }

    private fun setPhase(next: HearingPhase) {
        if (next == phase) return
        phase = next
        watcher?.invoke(next)
    }
}

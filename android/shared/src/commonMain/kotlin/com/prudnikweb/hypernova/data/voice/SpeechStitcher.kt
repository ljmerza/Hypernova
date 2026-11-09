package com.prudnikweb.hypernova.data.voice

enum class ListenStyle { Segmented, OneUtterance }
enum class RecognizerFailure { NoMatch, NoSpeech, ClientSide, AudioTrouble, EngineBusy, Other }
enum class TalkFault { NoRecognizer, OverLimit, MicTaken, MicFailed }

sealed interface StitchMove {
    data object Stay : StitchMove
    data class Reopen(val afterMs: Long, val abortFirst: Boolean = false) : StitchMove
    data class Conclude(val text: String, val fault: TalkFault?) : StitchMove
}

/**
 * Turns the reports of many recognizer sessions into the text of one listening,
 * and decides what should happen after each session ends.
 */
class SpeechStitcher(firstStyle: ListenStyle) {
    var style: ListenStyle = firstStyle
        private set
    var firm: String = ""
        private set
    var tentative: String = ""
        private set
    var released: Boolean = false
        private set
    var sessionOpen: Boolean = false
        private set
    var segmentCount: Int = 0
        private set
    var restartCount: Int = 0
        private set

    val allText: String
        get() {
            val f = firm.trim()
            val t = tentative.trim()
            return when {
                f.isEmpty() -> t
                t.isEmpty() -> f
                else -> "$f $t"
            }
        }

    val tentativeStart: Int
        get() {
            val f = firm.trim()
            val t = tentative.trim()
            return when {
                t.isEmpty() -> allText.length
                f.isEmpty() -> 0
                else -> f.length + 1
            }
        }

    // Per session.
    private var sessionsOpened = 0
    private var sessionSettled = ""
    private var sessionHeard = false
    private var sessionReady = false
    private var sessionOpenedAtMs = 0L

    // Per listening.
    private var quickSessions = 0

    fun sessionOpened(nowMs: Long) {
        if (sessionsOpened > 0) restartCount++
        sessionsOpened++
        sessionOpen = true
        sessionSettled = ""
        sessionHeard = false
        sessionReady = false
        sessionOpenedAtMs = nowMs
    }

    fun markReady() {
        sessionReady = true
    }

    fun partial(words: String) {
        if (!sessionOpen) return
        val remainder = withoutSettledPrefix(words.trim())
        if (remainder.isEmpty()) return
        sessionHeard = true
        tentative = joinedUtterance(firm, remainder)
    }

    fun segment(words: String) {
        segmentCount++
        settle(words)
    }

    fun sessionResults(words: String, nowMs: Long): StitchMove {
        val w = words.trim()
        val remainder = if (endsWithWholeWords(sessionSettled, w)) "" else withoutSettledPrefix(w)
        settle(remainder)
        if (!sessionOpen) return StitchMove.Stay
        sessionOpen = false
        if (released) return StitchMove.Conclude(firm, null)
        if (segmentCount == 0) style = ListenStyle.OneUtterance
        return nextSession(nowMs)
    }

    fun segmentedSessionEnded(nowMs: Long): StitchMove {
        if (!sessionOpen) return StitchMove.Stay
        settle("")
        sessionOpen = false
        if (released) return StitchMove.Conclude(firm, null)
        if (segmentCount == 0) style = ListenStyle.OneUtterance
        return nextSession(nowMs)
    }

    fun failed(failure: RecognizerFailure, nowMs: Long): StitchMove {
        if (!sessionOpen) return StitchMove.Stay
        sessionOpen = false
        if (released) return StitchMove.Conclude(allText, faultFor(failure))
        if (failure == RecognizerFailure.NoMatch || failure == RecognizerFailure.NoSpeech) {
            settle("")
            val move = nextSession(nowMs)
            if (quickSessions > 0 && segmentCount == 0) style = ListenStyle.OneUtterance
            return move
        }
        if (style == ListenStyle.Segmented && segmentCount == 0 && !sessionReady) {
            settle("")
            style = ListenStyle.OneUtterance
            return StitchMove.Reopen(0, abortFirst = true)
        }
        val engineStillBusy = failure == RecognizerFailure.AudioTrouble ||
            failure == RecognizerFailure.EngineBusy ||
            failure == RecognizerFailure.ClientSide
        if (restartCount > 0 && !sessionReady && engineStillBusy) {
            settle("")
            quickSessions++
            if (quickSessions >= TalkLimits.QUICK_SESSIONS_MAX) {
                return StitchMove.Conclude(firm, faultFor(failure) ?: TalkFault.MicFailed)
            }
            return StitchMove.Reopen(backoff(), abortFirst = true)
        }
        return StitchMove.Conclude(allText, faultFor(failure))
    }

    fun release(): StitchMove {
        released = true
        return if (sessionOpen) StitchMove.Stay else StitchMove.Conclude(allText, null)
    }

    private fun nextSession(nowMs: Long): StitchMove {
        val quick = !sessionHeard && nowMs - sessionOpenedAtMs < TalkLimits.QUICK_SESSION_MS
        quickSessions = if (quick) quickSessions + 1 else 0
        if (quickSessions >= TalkLimits.QUICK_SESSIONS_MAX) return StitchMove.Conclude(firm, TalkFault.MicFailed)
        return StitchMove.Reopen(backoff())
    }

    private fun backoff(): Long = if (quickSessions == 0) 0L else 100L shl (quickSessions - 1)

    private fun settle(words: String) {
        val w = words.trim().ifEmpty { tentative.trim() }
        if (w.isNotEmpty()) {
            sessionHeard = true
            val joined = joinedUtterance(firm, w)
            firm = if (firm.isEmpty()) joined else "${firm.trimEnd()} $joined"
            sessionSettled = if (sessionSettled.isEmpty()) w else "$sessionSettled $w"
        }
        tentative = ""
    }

    /** Drops what this session already settled from the front of [w] (already trimmed), when it's repeated there. */
    private fun withoutSettledPrefix(w: String): String {
        if (sessionSettled.isEmpty()) return w
        if (!w.startsWith(sessionSettled, ignoreCase = true)) return w
        val rest = w.substring(sessionSettled.length)
        return if (rest.isEmpty() || rest[0].isWhitespace()) rest.trim() else w
    }

    private fun endsWithWholeWords(settled: String, w: String): Boolean {
        if (w.isEmpty() || settled.isEmpty()) return false
        if (!settled.endsWith(w, ignoreCase = true)) return false
        val before = settled.length - w.length
        return before == 0 || settled[before - 1].isWhitespace()
    }
}

fun faultFor(failure: RecognizerFailure): TalkFault? = when (failure) {
    RecognizerFailure.NoMatch, RecognizerFailure.NoSpeech, RecognizerFailure.ClientSide -> null
    RecognizerFailure.AudioTrouble, RecognizerFailure.EngineBusy -> TalkFault.MicTaken
    RecognizerFailure.Other -> TalkFault.MicFailed
}

private const val SENTENCE_ENDS = ".?!…"

/** How an utterance, which always arrives capitalised, reads after what came before it. */
fun joinedUtterance(before: String, words: String): String {
    val b = before.trimEnd()
    val w = words.trim()
    if (b.isEmpty() || w.isEmpty()) return w
    if (b.last() in SENTENCE_ENDS) return w[0].uppercaseChar() + w.substring(1)
    val first = w[0]
    val isI = w == "I" || w.startsWith("I ") || w.startsWith("I'") || w.startsWith("I’")
    val acronym = w.length > 1 && w[1].isUpperCase()
    if (!first.isUpperCase() || isI || acronym) return w
    return first.lowercaseChar() + w.substring(1)
}

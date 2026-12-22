package io.github.ljmerza.nebrio.data.voice

/** What one try of a recognizer came to: how long after the voice began the first words showed, how long after the end the last ones did, and how many words were wrong. */
data class TrialResult(val firstWordsMs: Long?, val lastWordsMs: Long, val wrong: Int, val of: Int)

/** Times one listening while [asked] is read out loud (Settings → Voice). Fed by the screen: [level] often, [phase] from the [Hearing]. */
class VoiceTrial(private val asked: String, private val nowMs: () -> Long) {
    private var voiceAt: Long? = null
    private var wordsAt: Long? = null
    private var stoppedAt: Long? = null

    fun level(loudness: Float) {
        if (voiceAt == null && loudness >= VOICE) voiceAt = nowMs()
    }

    fun stopped() {
        if (stoppedAt == null) stoppedAt = nowMs()
    }

    /** The result once the listening is over; null until then, and when it ended with nothing heard. */
    fun phase(p: HearingPhase): TrialResult? {
        val words = when (p) {
            is HearingPhase.Capturing -> p.firm + p.tentative
            is HearingPhase.WrappingUp -> p.allText
            is HearingPhase.Finished -> p.allText
            else -> ""
        }
        if (wordsAt == null && words.isNotBlank()) wordsAt = nowMs()
        if (p !is HearingPhase.Finished || p.allText.isBlank()) return null
        val first = voiceAt?.let { from -> wordsAt?.let { (it - from).coerceAtLeast(0) } }
        val want = wordsOf(asked)
        return TrialResult(first, nowMs() - (stoppedAt ?: nowMs()), wrongWords(want, wordsOf(p.allText)), want.size)
    }

    private companion object {
        const val VOICE = 0.35f
    }
}

/** The words alone: no capitals, no punctuation. */
internal fun wordsOf(text: String): List<String> =
    text.lowercase().replace('’', '\'').split(Regex("[^\\p{L}\\p{N}']+")).filter { it.isNotEmpty() }

/** How many words have to be changed, added or taken out to get from [said] to [want]. */
internal fun wrongWords(want: List<String>, said: List<String>): Int {
    var row = IntArray(said.size + 1) { it }
    for (i in want.indices) {
        val next = IntArray(said.size + 1)
        next[0] = i + 1
        for (j in said.indices) next[j + 1] = minOf(row[j + 1] + 1, next[j] + 1, row[j] + if (want[i] == said[j]) 0 else 1)
        row = next
    }
    return row[said.size]
}

package io.github.ljmerza.nebrio.data.voice

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import io.github.ljmerza.nebrio.data.Caller
import io.github.ljmerza.nebrio.data.Enrolment
import io.github.ljmerza.nebrio.data.Kernel
import io.github.ljmerza.nebrio.data.NetStation
import io.github.ljmerza.nebrio.data.Station
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

/**
 * Which of the ways to listen is used: the owner's server ([ServerHearing]) or the phone's own recognizer ([AndroidSpeech]).
 * One server does it for every chat, whichever server the chat is on (owner, 2026-12-22): the chat's own when it can, else
 * the first of the others that can. The words come back to the phone, so the chat's server never hears of it. Main thread only.
 */
object VoiceEngines {
    /** What each server said last, by its address: true it can, false it can't. One not asked yet is tried. */
    private val said = mutableMapOf<String, Boolean>()

    /** Asks the servers whether they can listen, so the next take needn't wait to find out. Does nothing when the server isn't chosen. */
    suspend fun lookUp(hub: Station, settings: SpeechSettings) {
        if (settings.viaServer) ask(hub)
    }

    /** Every server asked, all at once: [hub]'s first in the answers, then the others in the app's own order. */
    suspend fun ask(hub: Station): List<Pair<Station, Result<SpeechServer>>> = coroutineScope {
        everyServer(hub).map { s -> async { s to s.speechServer().also { note(s, it) } } }.awaitAll()
    }

    /** Keeps [answer], for the takes to come. */
    private fun note(hub: Station, answer: Result<SpeechServer>) {
        pairingOf(hub)?.let { said[it.address] = answer.getOrNull()?.isReady ?: false }
    }

    fun canListen(hub: Station, context: Context, settings: SpeechSettings): Boolean =
        settings.viaServer || AndroidSpeech.canListen(context, settings.choice)

    fun startHearing(hub: Station, context: Context, settings: SpeechSettings): Hearing? {
        val phone = { AndroidSpeech.startHearing(context, settings.choice) }
        val pairing = if (settings.viaServer) listener(hub) else null
        return if (pairing == null) phone() else onServer(pairing, phone)
    }

    /** A listening on the server that would do it for [hub]'s chats and nothing else, for the test in Settings. */
    fun onServerOnly(hub: Station): Hearing? = listener(hub)?.let { onServer(it) { null } }

    private fun listener(hub: Station): Enrolment? =
        listenerOf(everyServer(hub).mapNotNull(::pairingOf)) { said[it.address] }

    private fun everyServer(hub: Station): List<Station> = listOf(hub) + Kernel.allHubs.filter { it !== hub }

    private fun pairingOf(hub: Station): Enrolment? =
        (hub as? NetStation)?.let { net -> Kernel.servers.firstOrNull { it.id == net.serverId }?.pairing }

    private fun onServer(pairing: Enrolment, instead: () -> Hearing?): Hearing =
        ServerHearing(
            source = Microphone(),
            delays = MainThreadDelays,
            nowMs = { SystemClock.elapsedRealtime() },
            dial = { Caller(pairing.address, pairing.secret).openLive(SPEECH_LIVE, it) },
            instead = instead,
            log = { Log.i("NebrioVoice", it) },
        ).also { it.begin() }
}

/** Of [servers], the chat's own first, the one to listen: the first that said it can, else the first not asked yet; null when all said they can't. */
internal fun <T> listenerOf(servers: List<T>, said: (T) -> Boolean?): T? =
    servers.firstOrNull { said(it) == true } ?: servers.firstOrNull { said(it) == null }

private object MainThreadDelays : Delays {
    private val handler = Handler(Looper.getMainLooper())
    override fun after(ms: Long, block: () -> Unit): TimerHandle {
        val run = Runnable { block() }
        handler.postDelayed(run, ms.coerceAtLeast(0L))
        return TimerHandle { handler.removeCallbacks(run) }
    }
}

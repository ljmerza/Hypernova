package com.prudnikweb.hypernova.data.voice

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import com.prudnikweb.hypernova.data.Caller
import com.prudnikweb.hypernova.data.Enrolment
import com.prudnikweb.hypernova.data.Kernel
import com.prudnikweb.hypernova.data.NetStation
import com.prudnikweb.hypernova.data.Station

/** Which of the ways to listen is used: the owner's server ([ServerHearing]) or the phone's own recognizer ([AndroidSpeech]). Main thread only. */
object VoiceEngines {
    /** What each server said last, by its address: true it can, false it can't. One not asked yet is tried. */
    private val said = mutableMapOf<String, Boolean>()

    /** Asks [hub]'s server whether it can listen, so the next take needn't wait to find out. Does nothing when the server isn't chosen. */
    suspend fun lookUp(hub: Station, settings: SpeechSettings) {
        if (!settings.viaServer) return
        note(hub, hub.speechServer())
    }

    /** Keeps [answer], for the takes to come. */
    fun note(hub: Station, answer: Result<SpeechServer>) {
        pairingOf(hub)?.let { said[it.address] = answer.getOrNull()?.isReady ?: false }
    }

    fun canListen(hub: Station, context: Context, settings: SpeechSettings): Boolean =
        settings.viaServer || AndroidSpeech.canListen(context, settings.choice)

    fun startHearing(hub: Station, context: Context, settings: SpeechSettings): Hearing? {
        val phone = { AndroidSpeech.startHearing(context, settings.choice) }
        val pairing = pairingOf(hub)
        if (!settings.viaServer || pairing == null || said[pairing.address] == false) return phone()
        return onServer(pairing, phone)
    }

    /** A listening on [hub]'s server and nothing else, for the test in Settings. */
    fun onServerOnly(hub: Station): Hearing? = pairingOf(hub)?.let { onServer(it) { null } }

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

private object MainThreadDelays : Delays {
    private val handler = Handler(Looper.getMainLooper())
    override fun after(ms: Long, block: () -> Unit): TimerHandle {
        val run = Runnable { block() }
        handler.postDelayed(run, ms.coerceAtLeast(0L))
        return TimerHandle { handler.removeCallbacks(run) }
    }
}

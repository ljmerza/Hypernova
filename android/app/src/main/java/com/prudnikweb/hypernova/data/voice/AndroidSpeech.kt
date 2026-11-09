package com.prudnikweb.hypernova.data.voice

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.view.HapticFeedbackConstants
import android.view.View
import com.prudnikweb.hypernova.data.voice.Delays
import com.prudnikweb.hypernova.data.voice.Feel
import com.prudnikweb.hypernova.data.voice.Hearing
import com.prudnikweb.hypernova.data.voice.Recognizer
import com.prudnikweb.hypernova.data.voice.SpeechChoice
import com.prudnikweb.hypernova.data.voice.TimerHandle
import com.prudnikweb.hypernova.data.voice.pickRecognizer

/** Real binding: only this file touches `android.*` classes at run time. Must be used on the main thread. */
object AndroidSpeech {
    fun canListen(context: Context, choice: SpeechChoice): Boolean = pick(context, choice) != null

    fun startHearing(context: Context, choice: SpeechChoice): Hearing? {
        val engine = pick(context, choice) ?: return null
        val sdk = Build.VERSION.SDK_INT
        val recognizer = try {
            if (engine == Recognizer.Local && sdk >= Build.VERSION_CODES.S) {
                SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
            } else {
                SpeechRecognizer.createSpeechRecognizer(context)
            }
        } catch (e: RuntimeException) {
            return null
        }
        val delays = MainDelays()
        val port = RecognizerPort(recognizer)
        val session = SpokenSession(port, delays, { SystemClock.elapsedRealtime() }, engine, sdk) { line ->
            android.util.Log.i("NebrioVoice", line)
        }
        recognizer.setRecognitionListener(Listener(session))
        session.begin()
        return session
    }

    fun micGranted(context: Context): Boolean =
        context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    fun mayAskMicAgain(activity: Activity): Boolean =
        activity.shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)

    fun openAppSettings(context: Context) {
        try {
            val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                .setData(Uri.parse("package:" + context.packageName))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            // No settings page: nothing to do.
        } catch (e: RuntimeException) {
            // Some phones throw other things here; never crash for it.
        }
    }

    fun buzz(view: View, feel: Feel) {
        val modern = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
        val constant = when (feel) {
            Feel.Began -> if (modern) HapticFeedbackConstants.GESTURE_START else HapticFeedbackConstants.VIRTUAL_KEY
            Feel.NearDrop -> HapticFeedbackConstants.CLOCK_TICK
            Feel.Kept -> if (modern) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.VIRTUAL_KEY
            Feel.Dropped -> if (modern) HapticFeedbackConstants.REJECT else HapticFeedbackConstants.LONG_PRESS
        }
        view.performHapticFeedback(constant)
    }

    @Suppress("DEPRECATION")
    fun say(view: View, text: String) {
        view.announceForAccessibility(text)
    }

    private fun pick(context: Context, choice: SpeechChoice): Recognizer? {
        val hasStandard = try {
            SpeechRecognizer.isRecognitionAvailable(context)
        } catch (e: RuntimeException) {
            false
        }
        val hasOnDevice = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && try {
            SpeechRecognizer.isOnDeviceRecognitionAvailable(context)
        } catch (e: RuntimeException) {
            false
        }
        return pickRecognizer(choice, hasStandard, hasOnDevice)
    }
}

private class MainDelays : Delays {
    private val handler = Handler(Looper.getMainLooper())
    override fun after(ms: Long, block: () -> Unit): TimerHandle {
        val runnable = Runnable { block() }
        handler.postDelayed(runnable, ms.coerceAtLeast(0L))
        return TimerHandle { handler.removeCallbacks(runnable) }
    }
}

private class RecognizerPort(private val recognizer: SpeechRecognizer) : SpeechPort {
    private var closed = false

    override fun open(extras: Map<String, Any>) {
        if (closed) return
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        for ((key, value) in extras) {
            when (value) {
                is Boolean -> intent.putExtra(key, value)
                is Int -> intent.putExtra(key, value)
                is Long -> intent.putExtra(key, value)
                is String -> intent.putExtra(key, value)
                else -> intent.putExtra(key, value.toString())
            }
        }
        recognizer.startListening(intent)
    }

    override fun stop() {
        if (!closed) recognizer.stopListening()
    }

    override fun abort() {
        if (!closed) recognizer.cancel()
    }

    override fun close() {
        if (closed) return
        closed = true
        recognizer.destroy()
    }
}

private class Listener(private val session: SpokenSession) : RecognitionListener {
    override fun onReadyForSpeech(params: Bundle?) = session.ready()
    override fun onBeginningOfSpeech() = Unit
    override fun onRmsChanged(rmsdB: Float) = session.level(rmsdB)
    override fun onBufferReceived(buffer: ByteArray?) = Unit
    override fun onEndOfSpeech() = session.speechEnded()
    override fun onError(error: Int) = session.failed(error)
    override fun onResults(results: Bundle?) = session.resultsHeard(best(results))
    override fun onPartialResults(partialResults: Bundle?) = session.partialHeard(best(partialResults))
    override fun onEvent(eventType: Int, params: Bundle?) = Unit
    override fun onSegmentResults(segmentResults: Bundle) = session.segmentHeard(best(segmentResults))
    override fun onEndOfSegmentedSession() = session.segmentedSessionEnded()

    private fun best(bundle: Bundle?): String =
        bundle?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull() ?: ""
}

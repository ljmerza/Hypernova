package com.prudnikweb.hypernova.data.voice

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder

/** The phone's microphone as sound, for the owner's server ([ServerHearing]). The caller has the permission. */
class Microphone : SoundSource {
    @Volatile private var on = false

    @SuppressLint("MissingPermission")
    override fun open(onSound: (ByteArray) -> Unit, onFault: () -> Unit): Boolean {
        val least = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (least <= 0) return false
        val record = try {
            // Android's own choice for speech: no music processing, and what a recognizer expects.
            AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(least, PIECE * 8))
        } catch (e: RuntimeException) {
            return false
        }
        val started = record.state == AudioRecord.STATE_INITIALIZED && try {
            record.startRecording()
            record.recordingState == AudioRecord.RECORDSTATE_RECORDING
        } catch (e: IllegalStateException) {
            false
        }
        if (!started) {
            record.release()
            return false
        }
        on = true
        // The thread owns the record: it's stopped and let go of where it's read, so never under a read.
        Thread({
            val piece = ByteArray(PIECE)
            try {
                while (on) {
                    val n = record.read(piece, 0, piece.size)
                    if (n < 0) {
                        if (on) onFault()
                        break
                    }
                    if (n > 0 && on) onSound(piece.copyOf(n))
                }
            } finally {
                try {
                    record.stop()
                } catch (e: IllegalStateException) {
                    // Already stopped.
                }
                record.release()
            }
        }, "microphone").apply { isDaemon = true }.start()
        return true
    }

    override fun close() {
        on = false
    }

    private companion object {
        const val RATE = 16_000
        /** 60 ms: small enough that words don't wait for it. */
        const val PIECE = RATE * 2 * 60 / 1000
    }
}

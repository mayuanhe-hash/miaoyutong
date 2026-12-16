package com.miaoyutong.app.audio

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlin.math.sqrt

/**
 * Microphone recorder delivering mono float PCM at 16 kHz.
 * Records on a background thread, reports level updates, supports a max-duration auto stop.
 */
class AudioRecorder(private val sampleRate: Int = 16000) {

    interface Listener {
        fun onLevel(rms: Double, seconds: Double)
        fun onAutoStop(samples: FloatArray, seconds: Double)
    }

    private val lock = Any()
    @Volatile
    private var recording = false
    private var thread: Thread? = null
    private var record: AudioRecord? = null
    private val buffer = ArrayList<Float>(sampleRate * 12)
    @Volatile
    private var lastSeconds = 0.0

    val isRecording: Boolean get() = recording
    val seconds: Double get() = lastSeconds

    @SuppressLint("MissingPermission")
    fun start(listener: Listener?, maxSeconds: Double = 8.0): Boolean {
        synchronized(lock) {
            if (recording) return true
            val minBuf = AudioRecord.getMinBufferSize(
                sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
            )
            if (minBuf <= 0) return false
            val rec: AudioRecord = try {
                AudioRecord(
                    MediaRecorder.AudioSource.MIC,
                    sampleRate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    maxOf(minBuf, sampleRate * 2)
                )
            } catch (e: Exception) {
                return false
            }
            if (rec.state != AudioRecord.STATE_INITIALIZED) {
                rec.release()
                return false
            }
            try {
                rec.startRecording()
            } catch (e: Exception) {
                rec.release()
                return false
            }
            if (rec.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                rec.release()
                return false
            }
            buffer.clear()
            lastSeconds = 0.0
            record = rec
            recording = true
            val t = Thread {
                val chunk = ShortArray(1024)
                var lastNotify = 0L
                try {
                    while (recording) {
                        val read = rec.read(chunk, 0, chunk.size)
                        if (read > 0) {
                            var sum = 0.0
                            synchronized(lock) {
                                for (i in 0 until read) {
                                    val f = chunk[i] / 32768f
                                    buffer.add(f)
                                    sum += (f * f).toDouble()
                                }
                            }
                            val rms = sqrt(sum / read)
                            lastSeconds = buffer.size.toDouble() / sampleRate
                            val now = System.currentTimeMillis()
                            if (now - lastNotify >= 60L) {
                                lastNotify = now
                                try {
                                    listener?.onLevel(rms, lastSeconds)
                                } catch (_: Exception) {
                                }
                            }
                            if (lastSeconds >= maxSeconds) {
                                recording = false
                                releaseRecord()
                                val samples = snapshot()
                                try {
                                    listener?.onAutoStop(samples, lastSeconds)
                                } catch (_: Exception) {
                                }
                                return@Thread
                            }
                        } else if (read < 0) {
                            break
                        }
                    }
                } catch (_: Exception) {
                }
                releaseRecord()
            }
            thread = t
            t.start()
            return true
        }
    }

    /** Stops recording and returns the captured mono samples (16 kHz, float). */
    fun stop(): FloatArray {
        synchronized(lock) {
            if (!recording) return snapshot()
            recording = false
        }
        releaseRecord()
        try {
            thread?.join(800)
        } catch (_: InterruptedException) {
        }
        return snapshot()
    }

    fun cancel() {
        synchronized(lock) { recording = false }
        releaseRecord()
        try {
            thread?.join(400)
        } catch (_: InterruptedException) {
        }
        synchronized(lock) { buffer.clear() }
    }

    private fun releaseRecord() {
        val rec: AudioRecord?
        synchronized(lock) {
            rec = record
            record = null
        }
        if (rec != null) {
            try {
                if (rec.recordingState == AudioRecord.RECORDSTATE_RECORDING) rec.stop()
            } catch (_: Exception) {
            }
            try {
                rec.release()
            } catch (_: Exception) {
            }
        }
    }

    private fun snapshot(): FloatArray = synchronized(lock) {
        FloatArray(buffer.size) { buffer[it] }
    }
}

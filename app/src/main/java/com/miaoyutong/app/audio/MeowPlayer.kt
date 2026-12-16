package com.miaoyutong.app.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Handler
import android.os.Looper
import kotlin.math.roundToInt

/** Plays short mono float buffers with AudioTrack (static mode). */
class MeowPlayer {

    private val main = Handler(Looper.getMainLooper())
    @Volatile
    private var track: AudioTrack? = null
    @Volatile
    private var token = 0

    @Volatile
    var isPlaying: Boolean = false
        private set

    fun play(samples: FloatArray, sampleRate: Int, onComplete: (() -> Unit)? = null): Boolean {
        if (samples.isEmpty()) return false
        stop()
        val pcm = ShortArray(samples.size) {
            (samples[it].coerceIn(-1f, 1f) * 32767f).roundToInt().coerceIn(-32768, 32767).toShort()
        }
        val minBuf = AudioTrack.getMinBufferSize(
            sampleRate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuf <= 0) return false
        return try {
            val t = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(maxOf(minBuf, pcm.size * 2))
                .setTransferMode(AudioTrack.MODE_STATIC)
                .build()
            t.write(pcm, 0, pcm.size)
            val my = ++token
            track = t
            t.play()
            isPlaying = true
            val durationMs = pcm.size * 1000L / sampleRate + 140L
            main.postDelayed({
                if (my == token) {
                    isPlaying = false
                    try {
                        t.stop()
                    } catch (_: Exception) {
                    }
                    try {
                        t.release()
                    } catch (_: Exception) {
                    }
                    if (track === t) track = null
                    onComplete?.invoke()
                }
            }, durationMs)
            true
        } catch (e: Exception) {
            isPlaying = false
            false
        }
    }

    fun stop() {
        token++
        isPlaying = false
        val t = track
        track = null
        if (t != null) {
            try {
                t.stop()
            } catch (_: Exception) {
            }
            try {
                t.release()
            } catch (_: Exception) {
            }
        }
    }
}

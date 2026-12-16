package com.miaoyutong.app.dsp

import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

data class VoiceContour(val catF0: DoubleArray, val env: DoubleArray)

data class VoiceMeow(
    val audio: FloatArray,
    val contour: VoiceContour,
    val durationSec: Double,
    val f0Min: Double,
    val f0Max: Double
)

/**
 * "My voice -> meow": extracts the pitch contour and loudness envelope of the user's
 * speech (16 kHz) and drives the meow synthesiser with it, so the generated meow keeps
 * the user's intonation and rhythm. Mirrors prototype/cat_dsp.py.
 */
object VoiceMeowConverter {
    private const val SR = 16000
    private const val HOP = 160
    private const val FRAME = 512
    private const val MAX_FRAMES = 320

    fun convert(voice: FloatArray, sampleRate: Int): VoiceMeow? {
        val v = if (sampleRate != SR) AcousticAnalyzer.resample(voice, sampleRate, SR) else voice
        val contour = extractContour(v) ?: return null
        val audio = CatSynth.synthesizeContour(contour.catF0, contour.env)
        if (audio.isEmpty()) return null
        return VoiceMeow(
            audio = audio,
            contour = contour,
            durationSec = audio.size.toDouble() / CatSynth.SAMPLE_RATE,
            f0Min = contour.catF0.minOrNull() ?: 0.0,
            f0Max = contour.catF0.maxOrNull() ?: 0.0
        )
    }

    fun extractContour(voice: FloatArray): VoiceContour? {
        val n = voice.size
        if (n < SR / 4) return null
        val nFrames = (n - FRAME) / HOP + 1
        if (nFrames <= 0) return null
        val x = DoubleArray(n) { voice[it].toDouble() }
        val amps = DoubleArray(nFrames)
        val f0s = DoubleArray(nFrames)
        for (i in 0 until nFrames) {
            val st = i * HOP
            var s = 0.0
            for (j in 0 until FRAME) {
                val v = x[st + j]
                s += v * v
            }
            amps[i] = sqrt(s / FRAME)
            val yin = AcousticAnalyzer.yinPitch(x, st, SR, 80.0, 600.0)
            f0s[i] = if (yin[1] >= 0.45) yin[0] else 0.0
        }
        val mx = amps.maxOrNull() ?: return null
        if (mx < 1e-4) return null
        val floor = max(mx * 10.0.pow(-25.0 / 20.0), 1e-4)
        var a0 = -1
        var a1 = -1
        for (i in 0 until nFrames) {
            if (amps[i] > floor) {
                if (a0 < 0) a0 = i
                a1 = i
            }
        }
        if (a0 < 0) return null
        val count = a1 - a0 + 1
        if (count < 12) return null
        val end = min(a1 + 1, a0 + MAX_FRAMES)
        val len = end - a0
        var pk = 0.0
        for (i in 0 until len) if (amps[a0 + i] > pk) pk = amps[a0 + i]
        // smooth envelope: fast attack, slower release
        val sm = DoubleArray(len)
        var cur = 0.0
        for (i in 0 until len) {
            val e = amps[a0 + i] / pk
            val coef = if (e > cur) 0.35 else 0.10
            cur += coef * (e - cur)
            sm[i] = cur
        }
        val mx2 = (sm.maxOrNull() ?: 1.0).let { if (it > 1e-9) it else 1.0 }
        val env = DoubleArray(len) { max(0.05, sm[it] / mx2) }
        val f0seg = DoubleArray(len) { f0s[a0 + it] }
        val voiced = (0 until len).filter { f0seg[it] > 0.0 }
        val cat: DoubleArray
        if (voiced.size >= 3) {
            val outF0 = DoubleArray(len)
            for (i in 0 until len) {
                if (f0seg[i] > 0.0) {
                    outF0[i] = f0seg[i]
                } else {
                    val prev = voiced.lastOrNull { it < i }
                    val next = voiced.firstOrNull { it > i }
                    outF0[i] = when {
                        prev == null && next == null -> 0.0
                        prev == null -> f0seg[next!!]
                        next == null -> f0seg[prev]
                        else -> {
                            val w = (i - prev).toDouble() / (next - prev)
                            f0seg[prev] * (1.0 - w) + f0seg[next] * w
                        }
                    }
                }
            }
            cat = DoubleArray(len) { i ->
                val f = outF0[i]
                if (f > 0.0) (f * 2.6).coerceIn(270.0, 1250.0) else 0.0
            }
        } else {
            // fallback: energy-driven rise-fall contour
            val kp = doubleArrayOf(0.85, 1.10, 1.20, 0.74)
            cat = DoubleArray(len) { i -> 430.0 * contourVal(kp, i.toDouble() / max(1, len - 1)) }
        }
        return VoiceContour(cat, env)
    }

    internal fun contourVal(kp: DoubleArray, u: Double): Double {
        val xs = doubleArrayOf(0.0, 0.30, 0.65, 1.0)
        if (u <= 0.0) return kp[0]
        if (u >= 1.0) return kp[3]
        for (i in 0 until 3) {
            if (u <= xs[i + 1]) {
                val t = (u - xs[i]) / (xs[i + 1] - xs[i])
                return kp[i] + (kp[i + 1] - kp[i]) * t
            }
        }
        return kp[3]
    }
}

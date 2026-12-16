package com.miaoyutong.app.dsp

import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.tanh

/**
 * Source-filter meow synthesiser (glottal harmonics -> 4 formant resonators).
 * Also produces purr (low-frequency pulsatile rumble) and hiss (band-passed noise).
 * Mirrors prototype/cat_dsp.py; all presets are deterministic for a given seed.
 */
object CatSynth {

    const val SAMPLE_RATE = 22050

    private class Reson(sr: Int) {
        private val srD = sr.toDouble()
        private var y1 = 0.0
        private var y2 = 0.0
        private var a = 1.0
        private var b = 0.0
        private var c = 0.0
        fun set(f: Double, bw: Double) {
            val r = exp(-PI * max(20.0, bw) / srD)
            b = 2.0 * r * cos(2.0 * PI * min(f, srD * 0.45) / srD)
            c = -r * r
            a = 1.0 - b - c
        }
        fun process(x: Double): Double {
            val y = a * x + b * y1 + c * y2
            y2 = y1
            y1 = y
            return y
        }
    }

    private class Vowel(val f: DoubleArray, val q: DoubleArray)

    private data class Preset(
        val n: Int = 1,
        val f0: Double = 500.0,
        val dur: Double = 0.5,
        val gap: Double = 0.2,
        val contour: DoubleArray = doubleArrayOf(0.9, 1.1, 1.1, 0.8),
        val formants: List<String>? = listOf("m", "e", "a", "o"),
        val energy: Double = 0.7,
        val breath: Double = 0.06,
        val vibratoRate: Double = 0.0,
        val vibratoDepth: Double = 0.0,
        val trill: Double = 0.0,
        val sharp: Double = 0.3,
        val rough: Double = 0.0,
        val purr: Boolean = false,
        val hiss: Boolean = false
    )

    private val VOWELS: Map<String, Vowel> = mapOf(
        "m" to Vowel(doubleArrayOf(280.0, 1100.0, 2300.0), doubleArrayOf(4.0, 5.0, 6.0)),
        "e" to Vowel(doubleArrayOf(560.0, 2100.0, 2900.0), doubleArrayOf(5.0, 6.0, 7.0)),
        "a" to Vowel(doubleArrayOf(980.0, 1750.0, 2900.0), doubleArrayOf(5.0, 6.0, 7.0)),
        "o" to Vowel(doubleArrayOf(650.0, 1150.0, 2700.0), doubleArrayOf(5.0, 6.0, 7.0)),
        "u" to Vowel(doubleArrayOf(430.0, 950.0, 2500.0), doubleArrayOf(4.5, 5.5, 6.5)),
        "i" to Vowel(doubleArrayOf(380.0, 2500.0, 3200.0), doubleArrayOf(4.0, 6.0, 7.0))
    )

    private val HARM = DoubleArray(25) { if (it == 0) 0.0 else 1.0 / it.toDouble().pow(1.15) }

    private val PRESETS: Map<String, Preset> = mapOf(
        "food" to Preset(
            n = 3, f0 = 520.0, dur = 0.42, gap = 0.17, contour = doubleArrayOf(0.84, 1.08, 1.26, 1.02),
            formants = listOf("m", "e", "a", "o"), energy = 0.78, breath = 0.06, sharp = 0.35
        ),
        "happy" to Preset(
            n = 2, f0 = 600.0, dur = 0.30, gap = 0.14, contour = doubleArrayOf(0.95, 1.30, 1.10, 0.80),
            formants = listOf("m", "e", "i", "a"), energy = 0.72, breath = 0.05, sharp = 0.3
        ),
        "attention" to Preset(
            n = 1, f0 = 500.0, dur = 0.72, gap = 0.2, contour = doubleArrayOf(0.88, 1.02, 1.08, 0.86),
            formants = listOf("m", "e", "a", "o"), energy = 0.50, breath = 0.09, sharp = 0.25
        ),
        "play" to Preset(
            n = 3, f0 = 680.0, dur = 0.20, gap = 0.10, contour = doubleArrayOf(0.92, 1.26, 1.12, 0.86),
            formants = listOf("m", "e", "i", "e"), energy = 0.74, breath = 0.05, sharp = 0.3
        ),
        "affection" to Preset(
            n = 1, f0 = 380.0, dur = 0.62, gap = 0.2, contour = doubleArrayOf(0.95, 1.08, 1.02, 0.90),
            formants = listOf("m", "e", "e", "o"), energy = 0.52, breath = 0.07, trill = 0.55, sharp = 0.5
        ),
        "relaxed" to Preset(
            n = 1, f0 = 26.0, dur = 1.6, gap = 0.0, contour = doubleArrayOf(1.0, 1.0, 1.0, 1.0),
            formants = null, energy = 0.5, breath = 0.0, sharp = 0.0, purr = true
        ),
        "lonely" to Preset(
            n = 2, f0 = 430.0, dur = 1.05, gap = 0.35, contour = doubleArrayOf(0.80, 1.24, 1.06, 0.62),
            formants = listOf("m", "e", "a", "o"), energy = 0.68, breath = 0.08, sharp = 0.25
        ),
        "angry" to Preset(
            n = 1, f0 = 265.0, dur = 0.78, gap = 0.2, contour = doubleArrayOf(1.06, 1.06, 0.98, 0.86),
            formants = listOf("m", "a", "a", "o"), energy = 0.86, breath = 0.22, sharp = 0.6, rough = 0.95
        ),
        "warning" to Preset(
            n = 1, f0 = 150.0, dur = 0.6, gap = 0.2, contour = doubleArrayOf(1.0, 1.05, 1.0, 0.9),
            formants = null, energy = 0.8, breath = 0.0, sharp = 0.0, hiss = true
        ),
        "pain" to Preset(
            n = 1, f0 = 980.0, dur = 0.76, gap = 0.2, contour = doubleArrayOf(1.10, 1.26, 1.08, 0.72),
            formants = listOf("m", "e", "i", "e"), energy = 0.86, breath = 0.18, sharp = 0.12, rough = 0.75
        ),
        "mating" to Preset(
            n = 2, f0 = 390.0, dur = 1.15, gap = 0.3, contour = doubleArrayOf(0.88, 1.16, 1.10, 0.78),
            formants = listOf("m", "e", "a", "o"), energy = 0.72, breath = 0.08,
            vibratoRate = 5.5, vibratoDepth = 0.07, sharp = 0.3
        ),
        "gentle" to Preset(
            n = 1, f0 = 360.0, dur = 0.55, gap = 0.2, contour = doubleArrayOf(0.92, 1.04, 1.0, 0.88),
            formants = listOf("m", "e", "e", "o"), energy = 0.45, breath = 0.08, trill = 0.35, sharp = 0.5
        )
    )

    private val PRESET_LABELS: Map<String, String> = mapOf(
        "food" to "讨食连喵",
        "happy" to "开心短喵",
        "attention" to "轻柔长喵",
        "play" to "急促邀玩喵",
        "affection" to "撒娇颤音",
        "relaxed" to "满足呼噜",
        "lonely" to "悠长呼唤",
        "angry" to "低沉不满喵",
        "warning" to "哈气警告",
        "pain" to "尖促痛叫",
        "mating" to "发情长唤",
        "gentle" to "温柔颤音"
    )

    fun presetLabel(id: String): String = PRESET_LABELS[id] ?: "猫叫"
    fun hasPreset(id: String): Boolean = PRESETS.containsKey(id)

    private fun contourVal(kp: DoubleArray, u: Double): Double {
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

    private fun vowelAt(formants: List<String>, u: Double): Pair<DoubleArray, DoubleArray> {
        val xs = doubleArrayOf(0.0, 0.30, 0.65, 1.0)
        var a: String
        var b: String
        var t = 0.0
        if (u <= 0.0) {
            a = formants[0]; b = formants[0]
        } else if (u >= 1.0) {
            a = formants[3]; b = formants[3]
        } else {
            var idx = 3
            for (i in 0 until 3) {
                if (u <= xs[i + 1]) {
                    idx = i
                    break
                }
            }
            a = formants[idx]
            b = formants[idx + 1]
            t = (u - xs[idx]) / (xs[idx + 1] - xs[idx])
        }
        val va = VOWELS.getValue(a)
        val vb = VOWELS.getValue(b)
        val f = DoubleArray(3) { va.f[it] + (vb.f[it] - va.f[it]) * t }
        val q = DoubleArray(3) { va.q[it] + (vb.q[it] - va.q[it]) * t }
        return Pair(f, q)
    }

    fun synthesize(presetId: String, seed: Long = 7L): FloatArray {
        val p = PRESETS[presetId] ?: PRESETS.getValue("attention")
        return when {
            p.purr -> synthPurr(p, SAMPLE_RATE, seed)
            p.hiss -> synthHiss(p, SAMPLE_RATE, seed)
            else -> synthMeow(p, SAMPLE_RATE, seed)
        }
    }

    private fun synthMeow(p: Preset, sr: Int, seed: Long): FloatArray {
        val rnd = Random(seed)
        val n = max(1, p.n)
        val dur = p.dur
        val gap = p.gap
        val formants = p.formants ?: listOf("m", "e", "a", "o")
        val total = n * dur + (n - 1) * gap
        val out = DoubleArray(((total + 0.08) * sr).toInt())
        for (s in 0 until n) {
            val off = s * (dur + gap) + 0.03
            val start = (off * sr).toInt()
            val len = (dur * sr).toInt()
            val f0Mul = 1.0 + (rnd.nextDouble() * 2 - 1) * 0.03
            var phase = 0.0
            val r1 = Reson(sr)
            val r2 = Reson(sr)
            val r3 = Reson(sr)
            val r4 = Reson(sr)
            var lowpass = 0.0
            for (i in 0 until len) {
                val u = i.toDouble() / len
                if (i % 64 == 0) {
                    val (fm, qm) = vowelAt(formants, u)
                    r1.set(fm[0], 80.0 + 25.0 * qm[0])
                    r2.set(fm[1], 100.0 + 25.0 * qm[1])
                    r3.set(fm[2], 160.0 + 30.0 * qm[2])
                    r4.set(3600.0 + 0.22 * fm[1], 320.0)
                }
                var c = contourVal(p.contour, u)
                if (p.vibratoDepth > 0.0) c *= 1.0 + p.vibratoDepth * sin(2.0 * PI * p.vibratoRate * u * dur)
                if (p.rough > 0.0) {
                    c *= 1.0 + p.rough * 0.08 * sin(2.0 * PI * 31.0 * u * dur) + p.rough * 0.05 * (rnd.nextDouble() - 0.5)
                }
                val f0 = p.f0 * c * f0Mul
                var src = 0.0
                val kmax = min(24, (sr * 0.45 / f0).toInt())
                for (k in 1..kmax) src += sin(k * phase) * HARM[k]
                phase += 2.0 * PI * f0 / sr
                var am = 1.0
                if (p.trill > 0.0) am = 1.0 - p.trill * (0.5 + 0.5 * sin(2.0 * PI * 28.0 * u * dur - PI / 2.0))
                src *= am
                val att = max(0.012, 0.05 * p.sharp + 0.004)
                val rel = max(0.03, 0.20 - 0.10 * p.sharp)
                var env = when {
                    u * dur < att -> (u * dur) / att
                    u > 1.0 - rel / dur -> max(0.0, (1.0 - u) * dur / rel)
                    else -> 1.0
                }
                env *= (1.0 - 0.25 * u)
                var v = src + (rnd.nextDouble() * 2 - 1) * p.breath
                if (u < 0.12) {
                    lowpass += 0.12 * (v - lowpass)
                    v = lowpass * 1.6 + v * 0.45
                }
                var y = r1.process(v)
                y = r2.process(y)
                y = r3.process(y)
                y = r4.process(y) * 3.2
                y *= env * p.energy * 1.4
                if (start + i < out.size) out[start + i] += y
            }
        }
        return finish(out, 0.34 * p.energy, sr)
    }

    private fun synthHiss(p: Preset, sr: Int, seed: Long): FloatArray {
        val rnd = Random(seed)
        val dur = p.dur
        val len = (dur * sr).toInt()
        val out = DoubleArray(len + (0.05 * sr).toInt())
        val bp1 = Reson(sr)
        val bp2 = Reson(sr)
        var lp = 0.0
        for (i in 0 until len) {
            val u = i.toDouble() / len
            if (i % 64 == 0) {
                bp1.set(2900.0 + 900.0 * u, 1900.0)
                bp2.set(5200.0 + 500.0 * u, 2200.0)
            }
            val noise = rnd.nextDouble() * 2 - 1
            var v = bp1.process(noise) + bp2.process(noise) * 0.8
            lp += 0.06 * (noise - lp)
            v += lp * 0.9 * sin(2.0 * PI * 110.0 * i / sr)
            val env = min(1.0, i / (0.03 * sr)) * min(1.0, (len - i) / (0.06 * sr)) * (1.0 - 0.35 * u)
            out[i] = v * env * p.energy * 2.2
        }
        return finish(out, 0.34 * p.energy, sr)
    }

    private fun synthPurr(p: Preset, sr: Int, seed: Long): FloatArray {
        val rnd = Random(seed)
        val dur = p.dur
        val len = (dur * sr).toInt()
        val out = DoubleArray(len + (0.05 * sr).toInt())
        val bp = Reson(sr)
        val bp2 = Reson(sr)
        var lp = 0.0
        for (i in 0 until len) {
            val u = i.toDouble() / len
            if (i % 64 == 0) {
                bp.set(240.0, 140.0)
                bp2.set(560.0, 200.0)
            }
            val ph = (u * dur * 26.0) % 1.0
            val pulse = max(0.0, sin(2.0 * PI * ph)).pow(2.0)
            val noise = rnd.nextDouble() * 2 - 1
            val v = pulse * 0.9 + noise * 0.25
            lp += 0.05 * (v - lp)
            val y = bp.process(v) * 1.0 + bp2.process(v) * 0.6 + lp * 0.5
            val env = min(1.0, i / (0.12 * sr)) * min(1.0, (len - i) / (0.25 * sr))
            out[i] = y * env * p.energy * 3.0
        }
        return finish(out, 0.34 * p.energy, sr)
    }

    /** Normalise to target peak, soft clip, fade edges. */
    private fun finish(out: DoubleArray, target: Double, sr: Int): FloatArray {
        var pk = 0.0
        for (v in out) if (abs(v) > pk) pk = abs(v)
        val g = if (pk > 1e-6) 1.0 / pk else 1.0
        val res = FloatArray(out.size) { (tanh(out[it] * g * 1.15) * target).toFloat() }
        val f = min(res.size / 2, (0.005 * sr).toInt())
        for (i in 0 until f) {
            val k = i.toFloat() / f
            res[i] *= k
            res[res.size - 1 - i] *= k
        }
        return res
    }

    /**
     * Contour-driven meow: f0 and amplitude envelopes sampled at 100 Hz (10 ms).
     * Used for "my voice -> meow" and tested in unit tests.
     */
    fun synthesizeContour(
        catF0: DoubleArray,
        env: DoubleArray,
        energy: Double = 0.75,
        breath: Double = 0.08,
        rough: Double = 0.06,
        seed: Long = 5L,
        formants: List<String> = listOf("m", "e", "a", "o")
    ): FloatArray {
        val n = min(catF0.size, env.size)
        if (n < 3) return FloatArray(0)
        val rnd = Random(seed)
        val sr = SAMPLE_RATE
        val hop = 0.01
        val len = (n * hop * sr).toInt()
        if (len <= 0) return FloatArray(0)
        val r1 = Reson(sr)
        val r2 = Reson(sr)
        val r3 = Reson(sr)
        val r4 = Reson(sr)
        var phase = 0.0
        val out = DoubleArray(len)
        for (i in 0 until len) {
            val fi = (i.toDouble() / sr) / hop
            val idx = min(n - 1, fi.toInt())
            val idx2 = min(n - 1, idx + 1)
            val t = fi - idx
            val f0 = catF0[idx] + (catF0[idx2] - catF0[idx]) * t
            val amp = env[idx] + (env[idx2] - env[idx]) * t
            val u = i.toDouble() / len
            if (i % 64 == 0) {
                val (fm, qm) = vowelAt(formants, u)
                r1.set(fm[0], 80.0 + 25.0 * qm[0])
                r2.set(fm[1], 100.0 + 25.0 * qm[1])
                r3.set(fm[2], 160.0 + 30.0 * qm[2])
                r4.set(3600.0 + 0.22 * fm[1], 320.0)
            }
            var src = 0.0
            val kmax = min(22, (sr * 0.45 / max(60.0, f0)).toInt())
            for (k in 1..kmax) src += sin(k * phase) * HARM[k]
            phase += 2.0 * PI * f0 / sr
            src *= 1.0 + rough * 0.10 * (rnd.nextDouble() - 0.5)
            val v = src + (rnd.nextDouble() * 2 - 1) * breath
            var y = r1.process(v)
            y = r2.process(y)
            y = r3.process(y)
            y = r4.process(y) * 3.2
            val edge = min(1.0, min(i / (0.008 * sr), (len - i) / (0.02 * sr)))
            out[i] = y * amp * edge
        }
        return finish(out, 0.34 * energy, sr)
    }
}

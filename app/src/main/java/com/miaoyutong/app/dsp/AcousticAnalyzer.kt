package com.miaoyutong.app.dsp

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** Per-segment acoustic descriptors. Mirrors prototype/cat_dsp.py analyze_seg(). */
data class SegFeatures(
    val dur: Double,
    val meanDb: Double,
    val peakDb: Double,
    val attackMs: Double,
    val f0: Double,
    val slope: Double,
    val f0Range: Double,
    val f0Std: Double,
    val rise: Double,
    val fall: Double,
    val peakPos: Double,
    val centroid: Double,
    val flatness: Double,
    val harm: Double,
    val zcr: Double,
    val high: Double,
    val mod: Double,
    val voicedRatio: Double
)

/** Recording-level descriptors fed to the rule engine. */
data class AggFeatures(
    val nSegs: Int,
    val voicedSegs: Int,
    val dur: Double,
    val span: Double,
    val f0: Double,
    val peakDb: Double,
    val meanDb: Double,
    val attackMs: Double,
    val slope: Double,
    val f0Range: Double,
    val f0Std: Double,
    val rise: Double,
    val fall: Double,
    val centroid: Double,
    val flatness: Double,
    val harm: Double,
    val zcr: Double,
    val high: Double,
    val mod: Double,
    val rate: Double
)

data class CatAnalysis(
    val ok: Boolean,
    val agg: AggFeatures,
    val segments: List<SegFeatures>
)

/**
 * On-device acoustic analyzer for cat vocalisations (16 kHz mono):
 * VAD + meow segmentation, YIN pitch tracking, spectral descriptors, envelope modulation.
 * Pure Kotlin/JVM, no Android dependencies.
 */
object AcousticAnalyzer {
    const val TARGET_SR = 16000
    const val FRAME = 512
    const val HOP = 160
    const val ENV_HOP = 80
    const val F0_MIN = 180.0
    const val F0_MAX = 1600.0

    private val EMPTY_AGG = AggFeatures(
        nSegs = 0, voicedSegs = 0, dur = 0.0, span = 0.0, f0 = 0.0, peakDb = -90.0, meanDb = -90.0,
        attackMs = 0.0, slope = 0.0, f0Range = 0.0, f0Std = 0.0, rise = 0.0, fall = 0.0, centroid = 0.0,
        flatness = 0.0, harm = 0.0, zcr = 0.0, high = 0.0, mod = 0.0, rate = 0.0
    )

    private fun hzDb(lin: Double): Double = (20.0 * kotlin.math.log10(lin + 1e-9)).coerceIn(-90.0, 0.0)

    private fun percentileSorted(sorted: DoubleArray, p: Double): Double {
        if (sorted.isEmpty()) return 0.0
        val k = (sorted.size - 1) * p / 100.0
        val lo = kotlin.math.floor(k).toInt()
        val hi = kotlin.math.ceil(k).toInt()
        if (lo == hi) return sorted[lo]
        return sorted[lo] + (sorted[hi] - sorted[lo]) * (k - lo)
    }

    private fun percentileOf(values: List<Double>, p: Double): Double {
        if (values.isEmpty()) return 0.0
        val sorted = values.toDoubleArray()
        sorted.sort()
        return percentileSorted(sorted, p)
    }

    /** Linear-interpolation resampler. */
    fun resample(samples: FloatArray, srIn: Int, srOut: Int): FloatArray {
        if (srIn == srOut || samples.isEmpty()) return samples.copyOf()
        val nOut = (samples.size.toDouble() * srOut / srIn).roundToInt()
        val ratio = srIn.toDouble() / srOut
        val out = FloatArray(nOut)
        for (i in 0 until nOut) {
            val pos = i * ratio
            val i0 = pos.toInt()
            val frac = pos - i0
            val a = if (i0 < samples.size) samples[i0].toDouble() else 0.0
            val b = if (i0 + 1 < samples.size) samples[i0 + 1].toDouble() else a
            out[i] = (a + (b - a) * frac).toFloat()
        }
        return out
    }

    /**
     * YIN pitch estimator on x[start .. start+512).
     * Returns [f0Hz, harmonicity]; f0 = 0 when unvoiced/unknown.
     */
    fun yinPitch(
        x: DoubleArray,
        start: Int,
        sr: Int,
        f0Min: Double = F0_MIN,
        f0Max: Double = F0_MAX
    ): DoubleArray {
        val tauMin = max(2, (sr / f0Max).toInt())
        val tauMax = (sr / f0Min).toInt()
        val w = 512
        if (start + w + tauMax >= x.size) return doubleArrayOf(0.0, 0.0)
        val d = DoubleArray(tauMax + 1)
        for (tau in 1..tauMax) {
            var s = 0.0
            for (i in tau until w) {
                val diff = x[start + i] - x[start + i - tau]
                s += diff * diff
            }
            d[tau] = s
        }
        val cmnd = DoubleArray(tauMax + 1)
        cmnd[0] = 1.0
        var run = 0.0
        for (tau in 1..tauMax) {
            run += d[tau]
            cmnd[tau] = if (run > 1e-12) d[tau] * tau / run else 1.0
        }
        var tauEst = -1
        var tau = tauMin
        while (tau < tauMax) {
            if (cmnd[tau] < 0.32) {
                while (tau + 1 < tauMax && cmnd[tau + 1] < cmnd[tau]) tau++
                tauEst = tau
                break
            }
            tau++
        }
        if (tauEst < 0) {
            var best = tauMin
            for (t in tauMin..tauMax) if (cmnd[t] < cmnd[best]) best = t
            if (cmnd[best] > 0.78) return doubleArrayOf(0.0, max(0.0, 1.0 - cmnd[best]))
            tauEst = best
        }
        var shift = 0.0
        if (tauEst in 1 until tauMax) {
            val a = cmnd[tauEst - 1]
            val b = cmnd[tauEst]
            val c = cmnd[tauEst + 1]
            val denom = a - 2 * b + c
            if (abs(denom) > 1e-9) shift = 0.5 * (a - c) / denom
            shift = shift.coerceIn(-1.0, 1.0)
        }
        val f0 = sr / (tauEst + shift)
        val harm = (1.0 - cmnd[tauEst]).coerceIn(0.0, 1.0)
        return doubleArrayOf(f0, harm)
    }

    fun analyze(pcm: FloatArray, sampleRate: Int): CatAnalysis {
        if (pcm.size < FRAME + 200) return CatAnalysis(false, EMPTY_AGG, emptyList())
        val sr = TARGET_SR
        val res = if (sampleRate != sr) resample(pcm, sampleRate, sr) else pcm.copyOf()
        val n = res.size
        if (n < FRAME + 200) return CatAnalysis(false, EMPTY_AGG, emptyList())

        // DC removal
        var mean = 0.0
        for (v in res) mean += v
        mean /= n
        val x = DoubleArray(n)
        for (i in 0 until n) x[i] = res[i].toDouble() - mean

        // 1-pole high-pass @ 60 Hz, then peak-normalise to 0.9
        val a = exp(-2.0 * PI * 60.0 / sr)
        var prevIn = 0.0
        var prevOut = 0.0
        var peak = 0.0
        for (i in 0 until n) {
            val y = a * (prevOut + x[i] - prevIn)
            prevIn = x[i]
            prevOut = y
            x[i] = y
            if (abs(y) > peak) peak = abs(y)
        }
        if (peak > 1e-6) {
            val g = 0.9 / peak
            for (i in 0 until n) x[i] *= g
        }

        // ---- frames (10 ms hop) ----
        val nFrames = max(0, (n - FRAME) / HOP + 1)
        val win = DoubleArray(FRAME) { 0.5 - 0.5 * cos(2.0 * PI * it / (FRAME - 1)) }
        val rmsDb = DoubleArray(nFrames)
        val centroid = DoubleArray(nFrames)
        val flatness = DoubleArray(nFrames)
        val zcrArr = DoubleArray(nFrames)
        val f0Arr = DoubleArray(nFrames)
        val harmArr = DoubleArray(nFrames)
        val highArr = DoubleArray(nFrames)
        val weighted = DoubleArray(FRAME)
        val bLo = (150.0 * FRAME / sr).roundToInt()
        for (fi in 0 until nFrames) {
            val st = fi * HOP
            var rms = 0.0
            var zc = 0
            for (i in 0 until FRAME) {
                val v = x[st + i]
                rms += v * v
                weighted[i] = v * win[i]
                if (i > 0 && ((x[st + i - 1] < 0.0) != (v < 0.0))) zc++
            }
            rms = sqrt(rms / FRAME)
            rmsDb[fi] = hzDb(rms)
            zcrArr[fi] = zc / (FRAME.toDouble() / sr) / 2.0
            val mag = Fft.magnitude(weighted)
            var totP = 0.0
            var cenNum = 0.0
            var logSum = 0.0
            var cnt = 0
            var high = 0.0
            for (k in bLo until FRAME / 2) {
                val p = mag[k] * mag[k] + 1e-12
                val f = k * sr.toDouble() / FRAME
                totP += p
                cenNum += f * p
                logSum += ln(p)
                cnt++
                if (f >= 2500.0) high += p
            }
            centroid[fi] = if (totP > 0) cenNum / totP else 0.0
            flatness[fi] = if (cnt > 0) (exp(logSum / cnt) / (totP / cnt + 1e-12)).coerceIn(0.0, 1.0) else 0.0
            highArr[fi] = if (totP > 0) high / (totP + 1e-12) else 0.0
            val yin = yinPitch(x, st, sr)
            val voiced = yin[0] > 0.0 && rmsDb[fi] > -55.0 && yin[1] >= 0.35
            f0Arr[fi] = if (voiced) yin[0] else 0.0
            harmArr[fi] = if (voiced) yin[1] else 0.0
        }

        // ---- envelope @ 200 Hz ----
        val envCount = max(1, n - ENV_HOP + 1)
        val envLen = (envCount + ENV_HOP - 1) / ENV_HOP
        val env = DoubleArray(envLen)
        for (ei in 0 until envLen) {
            val st = ei * ENV_HOP
            var s = 0.0
            val end = min(n, st + ENV_HOP)
            for (j in st until end) s += x[j] * x[j]
            env[ei] = sqrt(s / ENV_HOP)
        }

        if (nFrames == 0) return CatAnalysis(false, EMPTY_AGG, emptyList())
        val sortedDb = rmsDb.sortedArray()
        val peakDb = sortedDb.last()
        val noiseFloor = percentileSorted(sortedDb, 15.0)
        var thr = max(peakDb - 26.0, -52.0)
        if (peakDb - noiseFloor > 12.0) thr = max(thr, noiseFloor + 9.0)
        val active = BooleanArray(nFrames) { rmsDb[it] > thr }

        // ---- segment ----
        val segRanges = ArrayList<IntArray>()
        var i = 0
        while (i < nFrames) {
            if (!active[i]) {
                i++
                continue
            }
            var j = i
            while (j + 1 < nFrames) {
                if (active[j + 1]) {
                    j++
                    continue
                }
                var gap = 0
                var k = j + 1
                while (k < nFrames && !active[k]) {
                    gap++
                    k++
                }
                if (gap <= 6 && k < nFrames) j = k else break
            }
            if (j - i + 1 >= 5) segRanges.add(intArrayOf(i, j + 1))
            i = j + 1
        }

        fun analyzeSeg(a: Int, b: Int): SegFeatures {
            val dur = (b - a) * HOP.toDouble() / sr
            var meanDb = 0.0
            var activeCount = 0
            var segPeak = -90.0
            var peakIdx = 0
            var cent = 0.0
            var flat = 0.0
            var zcrSum = 0.0
            var highSum = 0.0
            for (idx in a until b) {
                if (rmsDb[idx] > thr) {
                    meanDb += rmsDb[idx]
                    activeCount++
                    cent += centroid[idx]
                    flat += flatness[idx]
                    zcrSum += zcrArr[idx]
                    highSum += highArr[idx]
                }
                if (rmsDb[idx] > segPeak) {
                    segPeak = rmsDb[idx]
                    peakIdx = idx - a
                }
            }
            val actN = max(1, activeCount)
            meanDb /= actN
            cent /= actN
            flat /= actN
            zcrSum /= actN
            highSum /= actN
            // attack: walk back from the RMS peak while above peak-20 dB
            var ai = peakIdx
            while (ai > 0 && rmsDb[a + ai - 1] > segPeak - 20.0) ai--
            val attack = (peakIdx - ai) * HOP.toDouble() / sr * 1000.0

            val f0Vals = ArrayList<Double>()
            var harmSum = 0.0
            var voicedCount = 0
            for (idx in a until b) {
                if (f0Arr[idx] > 0.0) {
                    f0Vals.add(f0Arr[idx])
                    harmSum += harmArr[idx]
                    voicedCount++
                }
            }
            val voicedRatio = voicedCount.toDouble() / (b - a)
            val harm = if (voicedCount > 0) harmSum / voicedCount else 0.0
            var f0Med = 0.0
            var slope = 0.0
            var f0Range = 0.0
            var f0Std = 0.0
            var rise = 0.0
            var fall = 0.0
            var peakPos = 0.5
            val nv = f0Vals.size
            if (nv >= 3) {
                val arr = f0Vals.toDoubleArray()
                f0Med = percentileSorted(arr.sortedArray(), 50.0)
                val k = max(1, nv / 5)
                var first = 0.0
                var last = 0.0
                var f0Max = 0.0
                var maxIdx = 0
                for (t in 0 until k) {
                    first += arr[t]
                    last += arr[nv - 1 - t]
                }
                first /= k
                last /= k
                for (t in 0 until nv) {
                    if (arr[t] > f0Max) {
                        f0Max = arr[t]
                        maxIdx = t
                    }
                }
                rise = 12.0 * log2(max(1e-3, f0Max) / max(1e-3, first))
                fall = 12.0 * log2(max(1e-3, f0Max) / max(1e-3, last))
                peakPos = maxIdx.toDouble() / max(1, nv - 1)
                val sortedF = arr.sortedArray()
                val p90 = percentileSorted(sortedF, 90.0)
                val p10 = percentileSorted(sortedF, 10.0)
                f0Range = 12.0 * log2(max(1e-3, p90) / max(1e-3, p10))
                // linear regression slope of semitones over time
                val ys = DoubleArray(nv) { 12.0 * log2(max(1e-3, arr[it])) }
                val mx = (nv - 1) / 2.0 * HOP / sr
                var my = 0.0
                for (v in ys) my += v
                my /= nv
                var num = 0.0
                var den = 0.0
                for (t in 0 until nv) {
                    val dx = t * HOP.toDouble() / sr - mx
                    num += dx * (ys[t] - my)
                    den += dx * dx
                }
                slope = if (den > 1e-9) num / den else 0.0
                var sq = 0.0
                for (v in arr) sq += (v - f0Med) * (v - f0Med)
                val sd = sqrt(sq / nv)
                f0Std = 12.0 * log2(max(1e-3, f0Med + sd) / max(1e-3, f0Med))
            }

            // envelope modulation 20-38 Hz inside this segment
            val ea = max(0, (a * HOP) / ENV_HOP)
            val eb = min(env.size, (b * HOP) / ENV_HOP + 1)
            var mod = 0.0
            if (eb - ea >= 16) {
                var em = 0.0
                for (t in ea until eb) em += env[t]
                em /= (eb - ea)
                val e = DoubleArray(eb - ea) { env[ea + it] - em }
                var varr = 0.0
                for (v in e) varr += v * v
                varr /= e.size
                if (varr > 1e-10) {
                    val srEnv = sr.toDouble() / ENV_HOP
                    var best = 0.0
                    var fhz = 20
                    while (fhz <= 38) {
                        val w = 2.0 * PI * fhz / srEnv
                        var re = 0.0
                        var im = 0.0
                        for (t in e.indices) {
                            re += e[t] * cos(w * t)
                            im += e[t] * sin(w * t)
                        }
                        val p = (re * re + im * im) * 2.0 / (e.size.toDouble() * e.size)
                        if (p / varr > best) best = p / varr
                        fhz += 2
                    }
                    mod = min(1.2, best * 2.0)
                }
            }

            return SegFeatures(
                dur = dur, meanDb = meanDb, peakDb = segPeak, attackMs = attack,
                f0 = f0Med, slope = slope, f0Range = f0Range, f0Std = f0Std,
                rise = rise, fall = fall, peakPos = peakPos,
                centroid = cent, flatness = flat, harm = harm, zcr = zcrSum,
                high = highSum, mod = mod, voicedRatio = voicedRatio
            )
        }

        val segs = segRanges.map { analyzeSeg(it[0], it[1]) }
        if (segs.isEmpty()) return CatAnalysis(false, EMPTY_AGG, emptyList())
        val voiced = segs.filter { it.f0 > 0.0 }
        val nSegs = segs.size
        val span = (segRanges.last()[1] - segRanges.first()[0]) * HOP.toDouble() / sr
        val agg = AggFeatures(
            nSegs = nSegs,
            voicedSegs = voiced.size,
            dur = segs.sumOf { it.dur } / nSegs,
            span = span,
            f0 = if (voiced.isNotEmpty()) percentileOf(voiced.map { it.f0 }, 50.0) else 0.0,
            peakDb = segs.maxOf { it.peakDb },
            meanDb = segs.sumOf { it.meanDb } / nSegs,
            attackMs = percentileOf(segs.map { it.attackMs }, 50.0),
            slope = if (voiced.isNotEmpty()) voiced.sumOf { it.slope } / voiced.size else 0.0,
            f0Range = if (voiced.isNotEmpty()) voiced.sumOf { it.f0Range } / voiced.size else 0.0,
            f0Std = if (voiced.isNotEmpty()) voiced.sumOf { it.f0Std } / voiced.size else 0.0,
            rise = if (voiced.isNotEmpty()) voiced.sumOf { it.rise } / voiced.size else 0.0,
            fall = if (voiced.isNotEmpty()) voiced.sumOf { it.fall } / voiced.size else 0.0,
            centroid = segs.sumOf { it.centroid } / nSegs,
            flatness = segs.sumOf { it.flatness } / nSegs,
            harm = if (voiced.isNotEmpty()) voiced.sumOf { it.harm } / voiced.size else 0.0,
            zcr = segs.sumOf { it.zcr } / nSegs,
            high = segs.sumOf { it.high } / nSegs,
            mod = segs.maxOf { it.mod },
            rate = if (span > 0.05) nSegs / span else 0.0
        )
        return CatAnalysis(true, agg, segs)
    }
}

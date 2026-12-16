package com.miaoyutong.app.dsp

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

data class Classification(
    val intentId: String,
    val guessId: String,
    val confidence: Int,
    val ranked: List<Pair<String, Double>>
)

/**
 * Transparent rule engine: maps acoustic descriptors to 10 cat vocal intents.
 * Mirrors prototype/classifier.py (thresholds verified against synthetic presets
 * and 3 real CatMeows samples bundled in assets/samples).
 */
object IntentClassifier {

    const val UNKNOWN = "unknown"
    private const val MIN_SCORE = 0.45

    fun band(x: Double, a: Double, b: Double, c: Double, d: Double): Double {
        if (x <= a || x >= d) return 0.0
        if (x >= b && x <= c) return 1.0
        return if (x < b) (x - a) / (b - a) else (d - x) / (d - c)
    }

    private fun clamp(v: Double, lo: Double, hi: Double) = max(lo, min(hi, v))

    fun noiseLike(s: SegFeatures): Double {
        val flat = band(s.flatness, 0.16, 0.34, 1.0, 1.2)
        val aper = if (s.harm > 0.0) band(1.0 - s.harm, 0.30, 0.55, 1.1, 1.2) else 1.0
        return clamp(flat * aper, 0.0, 1.0)
    }

    fun growlLike(s: SegFeatures): Double {
        val low = if (s.f0 > 0.0) band(s.f0, 0.0, 70.0, 300.0, 420.0) else 1.0
        val rough = band(1.0 - s.harm, 0.18, 0.38, 1.05, 1.15)
        return clamp(low * rough, 0.0, 1.0)
    }

    fun classify(agg: AggFeatures, segs: List<SegFeatures>): Classification {
        val f0 = agg.f0
        val dur = agg.dur
        val slope = agg.slope
        val frange = agg.f0Range
        val fstd = min(4.5, agg.f0Std)
        val cent = agg.centroid
        val harm = agg.harm
        val mod = agg.mod
        val high = agg.high
        val count = agg.nSegs.toDouble()
        val rise = agg.rise
        val fall = agg.fall
        val rfb = rise - fall
        val rate = agg.rate
        val noise = segs.maxOfOrNull { noiseLike(it) } ?: 0.0
        val growl = segs.maxOfOrNull { growlLike(it) } ?: 0.0

        val sc = LinkedHashMap<String, Double>()
        sc["hungry"] =
            0.20 * band(f0, 330.0, 390.0, 660.0, 800.0) +
                0.16 * band(dur, 0.25, 0.40, 1.05, 1.45) +
                0.14 * band(rfb, -3.0, 0.5, 14.0, 22.0) +
                0.12 * band(frange, 2.5, 5.0, 16.0, 24.0) +
                0.12 * band(harm, 0.55, 0.70, 1.01, 1.05) +
                0.12 * band(cent, 950.0, 1150.0, 2600.0, 3400.0) +
                0.08 * band(count, 0.5, 2.0, 6.0, 9.0) +
                0.06 * (1.0 - band(mod, 0.15, 0.3, 1.0, 1.2))

        sc["attention"] =
            0.22 * band(f0, 330.0, 420.0, 760.0, 920.0) +
                0.20 * band(dur, 0.38, 0.55, 0.95, 1.25) +
                0.18 * band(frange, 0.0, 0.8, 4.5, 7.5) +
                0.14 * band(harm, 0.55, 0.72, 1.01, 1.05) +
                0.12 * band(cent, 550.0, 700.0, 1700.0, 2400.0) +
                0.06 * band(rfb, -5.0, -1.5, 2.5, 6.0) +
                0.08 * band(count, 0.5, 1.0, 2.0, 3.0)

        sc["play"] =
            0.24 * band(dur, 0.05, 0.12, 0.34, 0.50) +
                0.22 * band(f0, 540.0, 650.0, 1250.0, 1550.0) +
                0.16 * band(count, 0.5, 2.0, 7.0, 11.0) +
                0.12 * band(rate, 1.4, 2.2, 8.0, 12.0) +
                0.12 * band(cent, 950.0, 1250.0, 3600.0, 4600.0) +
                0.08 * band(rfb, -2.0, 1.0, 10.0, 16.0) +
                0.06 * band(frange, 1.0, 2.5, 12.0, 18.0)

        sc["affection"] =
            0.22 * band(dur, 0.06, 0.14, 0.85, 1.25) +
                0.20 * band(f0, 220.0, 290.0, 560.0, 700.0) +
                0.20 * band(mod, 0.05, 0.15, 1.05, 1.2) +
                0.12 * band(harm, 0.55, 0.72, 1.01, 1.05) +
                0.14 * (1.0 - band(cent, 1500.0, 2000.0, 3500.0, 4500.0)) +
                0.12 * band(frange, 0.0, 0.8, 4.0, 6.5)

        sc["relaxed"] =
            0.30 * band(dur, 0.75, 1.05, 6.0, 12.0) +
                0.34 * band(mod, 0.35, 0.55, 1.2, 1.35) +
                0.18 * (if (f0 > 0.0) band(f0, 0.0, 20.0, 320.0, 460.0) else 1.0) +
                0.18 * band(cent, 100.0, 200.0, 1000.0, 1600.0)

        sc["lonely"] =
            0.24 * band(dur, 0.60, 0.85, 1.8, 2.6) +
                0.18 * band(f0, 250.0, 330.0, 600.0, 760.0) +
                0.18 * band(-rfb, 0.0, 4.0, 18.0, 28.0) +
                0.14 * band(frange, 3.0, 6.0, 22.0, 30.0) +
                0.14 * band(harm, 0.55, 0.70, 1.01, 1.05) +
                0.12 * band(count, 0.5, 1.0, 4.0, 7.0)

        sc["angry"] =
            0.26 * band(f0, 140.0, 200.0, 340.0, 430.0) +
                0.24 * band(harm, 0.35, 0.55, 0.74, 0.86) +
                0.16 * band(dur, 0.35, 0.50, 1.6, 2.3) +
                0.12 * band(abs(slope), 0.0, 6.0, 30.0, 55.0) +
                0.10 * band(frange, 0.0, 1.0, 5.0, 8.0) +
                0.12 * (1.0 - noise)

        sc["warning"] =
            0.44 * noise +
                0.20 * growl +
                0.12 * band(high, 0.15, 0.30, 1.0, 1.1) +
                0.12 * band(dur, 0.12, 0.25, 1.6, 2.4) +
                0.12 * band(mod, 0.0, 0.05, 0.25, 0.4)

        sc["pain"] =
            0.34 * band(f0, 780.0, 900.0, 1500.0, 1700.0) +
                0.18 * band(dur, 0.35, 0.55, 1.5, 2.1) +
                0.14 * band(fall, 1.5, 4.0, 14.0, 22.0) +
                0.12 * band(cent, 900.0, 1200.0, 3000.0, 4000.0) +
                0.12 * band(harm, 0.40, 0.60, 0.85, 0.95) +
                0.10 * band(count, 0.3, 1.0, 2.0, 3.0)

        sc["mating"] =
            0.24 * band(dur, 0.65, 0.90, 2.0, 3.0) +
                0.18 * band(f0, 260.0, 330.0, 540.0, 660.0) +
                0.20 * band(fstd, 0.5, 0.9, 2.2, 3.4) +
                0.18 * band(count, 1.5, 2.0, 9.0, 14.0) +
                0.10 * band(harm, 0.55, 0.70, 1.01, 1.05) +
                0.10 * band(frange, 2.5, 4.0, 8.0, 12.0)

        val ranked = sc.entries.sortedByDescending { it.value }.map { it.key to it.value }
        val top = ranked[0]
        val second = ranked[1]
        val s1 = top.second
        val s2 = second.second
        if (s1 < MIN_SCORE) {
            val conf = (clamp(s1 * 60.0, 10.0, 45.0)).toInt()
            return Classification(UNKNOWN, top.first, conf, ranked)
        }
        val margin = (s1 - s2) / max(s1, 1e-6)
        val conf = clamp((0.35 + 0.60 * s1) * (0.72 + 0.28 * margin), 0.20, 0.92)
        return Classification(top.first, top.first, Math.round(conf * 100).toInt(), ranked)
    }
}

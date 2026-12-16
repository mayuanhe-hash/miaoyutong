package com.miaoyutong.app.dsp

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** Iterative radix-2 FFT (in-place). Mirrors prototype/cat_dsp.py. */
object Fft {

    fun transform(re: DoubleArray, im: DoubleArray) {
        val n = re.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j or bit
            if (i < j) {
                val tr = re[i]; re[i] = re[j]; re[j] = tr
                val ti = im[i]; im[i] = im[j]; im[j] = ti
            }
        }
        var length = 2
        while (length <= n) {
            val half = length / 2
            for (start in 0 until n step length) {
                for (k in 0 until half) {
                    val a = -2.0 * PI * k / length
                    val c = cos(a)
                    val s = sin(a)
                    val ur = re[start + k]
                    val ui = im[start + k]
                    val xr = re[start + k + half]
                    val xi = im[start + k + half]
                    val vr = xr * c - xi * s
                    val vi = xr * s + xi * c
                    re[start + k] = ur + vr
                    im[start + k] = ui + vi
                    re[start + k + half] = ur - vr
                    im[start + k + half] = ui - vi
                }
            }
            length = length shl 1
        }
    }

    /** Magnitude spectrum of a real signal, length = n/2 + 1. */
    fun magnitude(x: DoubleArray): DoubleArray {
        val n = x.size
        val re = x.copyOf()
        val im = DoubleArray(n)
        transform(re, im)
        val half = n / 2
        return DoubleArray(half + 1) { k -> hypot(re[k], im[k]) }
    }
}

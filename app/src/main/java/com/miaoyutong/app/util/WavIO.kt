package com.miaoyutong.app.util

import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Minimal RIFF/WAVE reader & PCM16 writer (no Android dependencies, JVM-testable). */
object WavIO {

    data class Wav(val samples: FloatArray, val sampleRate: Int)

    fun decode(stream: InputStream): Wav = decode(stream.readBytes())

    fun decode(bytes: ByteArray): Wav {
        require(bytes.size >= 44) { "WAV too short" }
        require(String(bytes, 0, 4, Charsets.US_ASCII) == "RIFF" &&
            String(bytes, 8, 4, Charsets.US_ASCII) == "WAVE") { "Not a RIFF/WAVE file" }
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        var pos = 12
        var audioFormat = 1
        var channels = 1
        var sampleRate = 16000
        var bits = 16
        var dataOffset = -1
        var dataSize = 0
        while (pos + 8 <= bytes.size) {
            val id = String(bytes, pos, 4, Charsets.US_ASCII)
            val size = buf.getInt(pos + 4)
            val body = pos + 8
            if (id == "fmt " && size >= 16) {
                audioFormat = buf.getShort(body).toInt() and 0xFFFF
                channels = buf.getShort(body + 2).toInt() and 0xFFFF
                sampleRate = buf.getInt(body + 4)
                bits = buf.getShort(body + 14).toInt() and 0xFFFF
                if (audioFormat == 0xFFFE && size >= 26) {
                    audioFormat = buf.getShort(body + 24).toInt() and 0xFFFF
                }
            } else if (id == "data") {
                dataOffset = body
                dataSize = minOf(size, bytes.size - body)
            }
            if (size < 0) break
            pos = body + size + (size and 1)
        }
        require(dataOffset >= 0) { "WAV has no data chunk" }
        val bytesPerSample = bits / 8
        val frameBytes = bytesPerSample * channels
        if (bytesPerSample <= 0 || frameBytes <= 0) return Wav(FloatArray(0), sampleRate)
        val nFrames = dataSize / frameBytes
        val out = FloatArray(nFrames)
        for (i in 0 until nFrames) {
            var sum = 0.0
            for (c in 0 until channels) {
                val off = dataOffset + i * frameBytes + c * bytesPerSample
                val v: Double = when {
                    audioFormat == 3 && bits == 32 -> buf.getFloat(off).toDouble()
                    bits == 8 -> ((bytes[off].toInt() and 0xFF) - 128) / 128.0
                    bits == 16 -> buf.getShort(off) / 32768.0
                    bits == 24 -> {
                        val b0 = bytes[off].toInt() and 0xFF
                        val b1 = bytes[off + 1].toInt() and 0xFF
                        val s = (bytes[off + 2].toInt() shl 16) or (b1 shl 8) or b0
                        s / 8388608.0
                    }
                    bits == 32 -> buf.getInt(off) / 2147483648.0
                    else -> 0.0
                }
                sum += v
            }
            out[i] = (sum / channels).toFloat()
        }
        return Wav(out, sampleRate)
    }

    /** Encodes mono float samples to a 16-bit PCM WAV byte array. */
    fun encodePcm16(samples: FloatArray, sampleRate: Int): ByteArray {
        val dataSize = samples.size * 2
        val buf = ByteBuffer.allocate(44 + dataSize).order(ByteOrder.LITTLE_ENDIAN)
        buf.put("RIFF".toByteArray(Charsets.US_ASCII))
        buf.putInt(36 + dataSize)
        buf.put("WAVE".toByteArray(Charsets.US_ASCII))
        buf.put("fmt ".toByteArray(Charsets.US_ASCII))
        buf.putInt(16)
        buf.putShort(1)
        buf.putShort(1)
        buf.putInt(sampleRate)
        buf.putInt(sampleRate * 2)
        buf.putShort(2)
        buf.putShort(16)
        buf.put("data".toByteArray(Charsets.US_ASCII))
        buf.putInt(dataSize)
        for (s in samples) {
            val v = (s.coerceIn(-1f, 1f) * 32767f).toInt().coerceIn(-32768, 32767)
            buf.putShort(v.toShort())
        }
        return buf.array()
    }
}

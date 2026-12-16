package com.miaoyutong.app

import com.miaoyutong.app.data.CatTextTranslator
import com.miaoyutong.app.dsp.AcousticAnalyzer
import com.miaoyutong.app.dsp.CatAnalysis
import com.miaoyutong.app.dsp.CatSynth
import com.miaoyutong.app.dsp.Classification
import com.miaoyutong.app.dsp.IntentClassifier
import com.miaoyutong.app.dsp.VoiceMeowConverter
import com.miaoyutong.app.util.WavIO
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

class AcousticPipelineTest {

    private fun classifyPreset(id: String): Pair<Classification, CatAnalysis> {
        val audio = CatSynth.synthesize(id)
        val pcm = AcousticAnalyzer.resample(audio, CatSynth.SAMPLE_RATE, AcousticAnalyzer.TARGET_SR)
        val analysis = AcousticAnalyzer.analyze(pcm, AcousticAnalyzer.TARGET_SR)
        assertTrue("analysis ok for $id", analysis.ok)
        return Pair(IntentClassifier.classify(analysis.agg, analysis.segments), analysis)
    }

    @Test
    fun syntheticPresetsMapToExpectedIntents() {
        val expected = mapOf(
            "food" to "hungry",
            "happy" to "play",
            "attention" to "attention",
            "play" to "play",
            "affection" to "affection",
            "relaxed" to "relaxed",
            "lonely" to "lonely",
            "angry" to "angry",
            "warning" to "warning",
            "pain" to "pain",
            "mating" to "mating"
        )
        for ((preset, intent) in expected) {
            val (cls, analysis) = classifyPreset(preset)
            assertEquals("preset=$preset agg=${analysis.agg}", intent, cls.intentId)
            assertTrue("confidence sane for $preset: ${cls.confidence}", cls.confidence in 40..92)
        }
    }

    @Test
    fun realCatMeowsClassifyPlausibly() {
        // Real samples bundled from the public CatMeows-derived set via MParsa9011/Meow (MIT).
        val expectations = linkedMapOf(
            "F_MIN01_EU_FN_BEN01_102.wav" to "hungry",
            "I_MIN01_EU_FN_BEN01_106.wav" to "lonely",
            "B_BRA01_MC_MN_SIM01_301.wav" to "affection"
        )
        for ((name, intent) in expectations) {
            val f = File("src/main/assets/samples/$name")
            assertTrue("missing sample $name", f.exists())
            val wav = WavIO.decode(f.readBytes())
            assertEquals(8000, wav.sampleRate)
            val analysis = AcousticAnalyzer.analyze(wav.samples, wav.sampleRate)
            assertTrue("real sample analysis ok: $name", analysis.ok)
            val cls = IntentClassifier.classify(analysis.agg, analysis.segments)
            assertEquals("real sample $name agg=${analysis.agg}", intent, cls.intentId)
            assertTrue("pitch plausible for $name: ${analysis.agg.f0}", analysis.agg.f0 in 200.0..1200.0)
        }
    }

    @Test
    fun wavEncodeDecodeRoundTrip() {
        val src = FloatArray(1600) { (sin(it * 0.1) * 0.5).toFloat() }
        val bytes = WavIO.encodePcm16(src, 16000)
        val wav = WavIO.decode(bytes)
        assertEquals(16000, wav.sampleRate)
        assertEquals(src.size, wav.samples.size)
        for (i in src.indices) assertEquals(src[i], wav.samples[i], 1e-3f)
    }

    @Test
    fun silenceIsRejected() {
        val analysis = AcousticAnalyzer.analyze(FloatArray(16000), 16000)
        assertFalse(analysis.ok)
    }

    @Test
    fun synthIsDeterministicAndBounded() {
        val ids = listOf(
            "food", "happy", "attention", "play", "affection", "relaxed",
            "lonely", "angry", "warning", "pain", "mating", "gentle"
        )
        for (id in ids) {
            val a = CatSynth.synthesize(id)
            val b = CatSynth.synthesize(id)
            assertTrue("$id non-empty", a.isNotEmpty())
            assertTrue("$id deterministic", a.contentEquals(b))
            val peak = a.maxOf { abs(it) }
            assertTrue("$id peak=$peak", peak in 0.01f..1.0f)
            assertTrue("$id finite", a.all { it.isFinite() })
        }
    }

    @Test
    fun voiceContourBecomesMeow() {
        val voice = FakeVoice.make(220.0)
        val vm = VoiceMeowConverter.convert(voice, 16000)
        assertNotNull("voice contour should convert", vm)
        val audio = vm!!.audio
        assertTrue("audio long enough: ${audio.size}", audio.size > 8000)
        assertTrue("cat f0 range: ${vm.f0Min}..${vm.f0Max}", vm.f0Min in 250.0..1300.0 && vm.f0Max in vm.f0Min..1300.0)
        assertTrue("finite", audio.all { it.isFinite() })
    }

    @Test
    fun textTranslationRules() {
        assertEquals("food", CatTextTranslator.translate("开饭啦！").presetId)
        assertEquals("play", CatTextTranslator.translate("过来陪我玩").presetId)
        assertEquals("gentle", CatTextTranslator.translate("别怕，没事").presetId)
        assertEquals("angry", CatTextTranslator.translate("不许上桌").presetId)
        assertEquals("affection", CatTextTranslator.translate("宝贝真乖").presetId)
        assertEquals("attention", CatTextTranslator.translate("今天天气不错").presetId)
        assertEquals("attention", CatTextTranslator.translate("").presetId)
    }
}

/** Test-only formant-ish sawtooth "voice" with 3 gated syllables. */
object FakeVoice {
    fun make(f0Base: Double, sr: Int = 16000): FloatArray {
        val dur = 1.0
        val len = (dur * sr).toInt()
        val contour = doubleArrayOf(0.85, 1.05, 1.25, 0.95)
        val xs = doubleArrayOf(0.0, 0.30, 0.65, 1.0)
        val out = FloatArray(len)
        var phase = 0.0
        var y1 = 0.0
        var y2 = 0.0
        for (i in 0 until len) {
            val u = i.toDouble() / len
            var c = contour[3]
            for (k in 0 until 3) {
                if (u <= xs[k + 1]) {
                    val t = (u - xs[k]) / (xs[k + 1] - xs[k])
                    c = contour[k] + (contour[k + 1] - contour[k]) * t
                    break
                }
            }
            val syl = (u * 3.0) % 1.0
            val gate = if (syl > 0.12 && syl < 0.86) 1.0 else 0.0
            phase += 2.0 * PI * f0Base * c / sr
            var src = 0.0
            for (k in 1..10) src += sin(k * phase) / k
            // crude 2-pole low-pass to give a voice-like spectral tilt
            y1 += 0.25 * (src - y1)
            y2 += 0.08 * (y1 - y2)
            out[i] = (y2 * gate * 0.6).toFloat()
        }
        val pk = out.maxOf { abs(it) }
        if (pk > 1e-6f) for (i in out.indices) out[i] = out[i] / pk * 0.4f
        return out
    }
}

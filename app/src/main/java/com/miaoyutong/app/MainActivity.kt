package com.miaoyutong.app

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.view.MotionEvent
import android.view.View
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.miaoyutong.app.audio.AudioRecorder
import com.miaoyutong.app.audio.MeowPlayer
import com.miaoyutong.app.data.CatPhrase
import com.miaoyutong.app.data.CatTextTranslator
import com.miaoyutong.app.data.Intents
import com.miaoyutong.app.data.Tone
import com.miaoyutong.app.databinding.ActivityMainBinding
import com.miaoyutong.app.dsp.AcousticAnalyzer
import com.miaoyutong.app.dsp.CatAnalysis
import com.miaoyutong.app.dsp.CatSynth
import com.miaoyutong.app.dsp.Classification
import com.miaoyutong.app.dsp.IntentClassifier
import com.miaoyutong.app.dsp.VoiceMeow
import com.miaoyutong.app.dsp.VoiceMeowConverter
import com.miaoyutong.app.util.WavIO
import java.util.Locale
import kotlin.math.roundToInt

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var recorder: AudioRecorder
    private lateinit var player: MeowPlayer
    private val main = Handler(Looper.getMainLooper())

    // listen tab state
    private var isRecordingCat = false
    private var isAnalyzing = false
    private var lastCatSamples: FloatArray? = null
    private var lastCatSampleRate = 16000
    private var currentIntentId: String? = null
    private var lastReplyLabel = ""

    // speak tab state
    private var speakAudio: FloatArray? = null
    private var voiceMeow: VoiceMeow? = null
    private var isRecordingVoice = false
    private var isConvertingVoice = false
    private var isListeningSpeech = false

    private var pendingPermissionAction: (() -> Unit)? = null

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            val action = pendingPermissionAction
            pendingPermissionAction = null
            if (granted) action?.invoke() else toast("需要麦克风权限才能使用这个功能")
        }

    private val speechLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            isListeningSpeech = false
            if (result.resultCode == Activity.RESULT_OK && result.data != null) {
                val list = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                val text = list?.firstOrNull().orEmpty()
                if (text.isNotEmpty()) {
                    binding.etText.setText(text)
                    binding.etText.setSelection(text.length)
                    binding.tvVoiceInputState.text = "已识别：$text"
                    return@registerForActivityResult
                }
            }
            updateVoiceInputState()
            binding.tvVoiceInputState.text = "没听清，再试一次或直接打字"
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        recorder = AudioRecorder(16000)
        player = MeowPlayer()
        setupTabs()
        setupListen()
        setupSpeak()
        switchTab(0)
    }

    // ------------------------------------------------------------------ tabs
    private fun setupTabs() {
        binding.tabListen.setOnClickListener { switchTab(0) }
        binding.tabSpeak.setOnClickListener { switchTab(1) }
    }

    private fun switchTab(tab: Int) {
        binding.screenListen.visibility = if (tab == 0) View.VISIBLE else View.GONE
        binding.screenSpeak.visibility = if (tab == 1) View.VISIBLE else View.GONE
        val accentDeep = ContextCompat.getColor(this, R.color.accent_deep)
        val inkSoft = ContextCompat.getColor(this, R.color.ink_soft)
        if (tab == 0) {
            binding.tabListen.setBackgroundResource(R.drawable.bg_chip)
            binding.tabSpeak.setBackgroundResource(0)
            binding.tvTabListen.setTextColor(accentDeep)
            binding.ivTabListen.setColorFilter(accentDeep)
            binding.tvTabSpeak.setTextColor(inkSoft)
            binding.ivTabSpeak.setColorFilter(inkSoft)
        } else {
            binding.tabSpeak.setBackgroundResource(R.drawable.bg_chip)
            binding.tabListen.setBackgroundResource(0)
            binding.tvTabSpeak.setTextColor(accentDeep)
            binding.ivTabSpeak.setColorFilter(accentDeep)
            binding.tvTabListen.setTextColor(inkSoft)
            binding.ivTabListen.setColorFilter(inkSoft)
        }
    }

    // ------------------------------------------------------------------ listen tab
    private fun setupListen() {
        binding.btnRecord.setOnClickListener {
            if (isAnalyzing) return@setOnClickListener
            if (isRecordingCat) finishCatRecording() else startCatRecording()
        }
        binding.chipSampleFood.setOnClickListener {
            loadSample("samples/F_MIN01_EU_FN_BEN01_102.wav")
        }
        binding.chipSampleBrush.setOnClickListener {
            loadSample("samples/B_BRA01_MC_MN_SIM01_301.wav")
        }
        binding.chipSampleLonely.setOnClickListener {
            loadSample("samples/I_MIN01_EU_FN_BEN01_106.wav")
        }
        binding.btnReply.setOnClickListener { playCatReply() }
        binding.btnReplayCat.setOnClickListener {
            val s = lastCatSamples
            if (s == null) {
                toast("还没有可播放的猫叫")
                return@setOnClickListener
            }
            if (!player.play(s, lastCatSampleRate)) toast("播放失败，请检查媒体音量")
        }
    }

    private fun ensureMicPermission(action: () -> Unit) {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            action()
        } else {
            pendingPermissionAction = action
            permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    private fun startCatRecording() {
        ensureMicPermission {
            if (isRecordingVoice || isRecordingCat) return@ensureMicPermission
            player.stop()
            val ok = recorder.start(object : AudioRecorder.Listener {
                override fun onLevel(rms: Double, seconds: Double) {
                    runOnUiThread {
                        if (!isRecordingCat) return@runOnUiThread
                        if (seconds <= 0.14) binding.waveView.clear()
                        binding.waveView.pushLevel(rms)
                        binding.tvRecorderHint.text =
                            String.format(Locale.CHINA, "正在聆听… %.1f 秒（再点一下结束）", seconds)
                    }
                }

                override fun onAutoStop(samples: FloatArray, seconds: Double) {
                    runOnUiThread {
                        if (!isRecordingCat) return@runOnUiThread
                        isRecordingCat = false
                        resetRecordButton()
                        handleCatSamples(samples)
                    }
                }
            }, 8.0)
            if (!ok) {
                toast("麦克风启动失败，请检查是否被其他应用占用")
                return@ensureMicPermission
            }
            isRecordingCat = true
            binding.btnRecord.setBackgroundResource(R.drawable.bg_oval_coral)
            binding.tvRecorderHint.text = "正在聆听… 0.0 秒（再点一下结束）"
            binding.waveView.clear()
        }
    }

    private fun finishCatRecording() {
        if (!recorder.isRecording) {
            isRecordingCat = false
            resetRecordButton()
            return
        }
        val samples = recorder.stop()
        isRecordingCat = false
        resetRecordButton()
        handleCatSamples(samples)
    }

    private fun resetRecordButton() {
        binding.btnRecord.setBackgroundResource(R.drawable.bg_oval_accent)
        binding.tvRecorderHint.text = "点一下开始录音，再点一下结束"
    }

    private fun handleCatSamples(samples: FloatArray) {
        val seconds = samples.size / 16000.0
        if (seconds < 0.3) {
            toast("录音太短了，至少录 0.3 秒")
            binding.waveView.clear()
            return
        }
        isAnalyzing = true
        binding.tvRecorderHint.text = "正在分析声学特征…"
        binding.waveView.setWaveform(samples)
        Thread {
            val analysis = try {
                AcousticAnalyzer.analyze(samples, 16000)
            } catch (e: Exception) {
                null
            }
            val cls = if (analysis != null && analysis.ok) {
                try {
                    IntentClassifier.classify(analysis.agg, analysis.segments)
                } catch (e: Exception) {
                    null
                }
            } else null
            runOnUiThread {
                isAnalyzing = false
                if (analysis == null || cls == null) {
                    binding.tvRecorderHint.text = "分析失败，请再试一次"
                    return@runOnUiThread
                }
                if (!analysis.ok) {
                    binding.tvRecorderHint.text = "没听到明显的猫叫声，靠近一点再试"
                    binding.cardListenResult.visibility = View.GONE
                    return@runOnUiThread
                }
                lastCatSamples = samples
                lastCatSampleRate = 16000
                showListenResult(analysis, cls)
                binding.tvRecorderHint.text = String.format(
                    Locale.CHINA, "录到约 %.1f 秒 · 再点按钮可以重新录", analysis.agg.span
                )
            }
        }.start()
    }

    private fun loadSample(assetPath: String) {
        if (isRecordingCat || isAnalyzing) return
        player.stop()
        isAnalyzing = true
        binding.tvRecorderHint.text = "正在载入真实样本并分析…"
        Thread {
            val result = try {
                val wav = assets.open(assetPath).use { WavIO.decode(it) }
                val analysis = AcousticAnalyzer.analyze(wav.samples, wav.sampleRate)
                val cls = if (analysis.ok) IntentClassifier.classify(analysis.agg, analysis.segments) else null
                Triple(wav, analysis, cls)
            } catch (e: Exception) {
                null
            }
            runOnUiThread {
                isAnalyzing = false
                val wav = result?.first
                val analysis = result?.second
                val cls = result?.third
                if (wav == null || analysis == null || cls == null || !analysis.ok) {
                    binding.tvRecorderHint.text = "点一下开始录音，再点一下结束"
                    toast("样本载入失败")
                    return@runOnUiThread
                }
                lastCatSamples = wav.samples
                lastCatSampleRate = wav.sampleRate
                binding.waveView.setWaveform(wav.samples)
                showListenResult(analysis, cls)
                binding.tvRecorderHint.text = "已分析真实猫叫样本 · 点按钮可以录自己的猫"
            }
        }.start()
    }

    private fun showListenResult(analysis: CatAnalysis, cls: Classification) {
        val intent = Intents.get(cls.intentId)
        val a = analysis.agg
        currentIntentId = intent.id
        binding.cardListenResult.visibility = View.VISIBLE
        binding.tvIntentBadge.text = intent.tone.label
        styleBadge(intent.tone)
        binding.tvIntentName.text = intent.name
        binding.tvConfidence.text = if (cls.intentId == IntentClassifier.UNKNOWN) {
            "推测 ${cls.confidence}%"
        } else {
            "置信度 ${cls.confidence}%"
        }
        binding.pbConfidence.progress = cls.confidence
        binding.tvMeanings.text = intent.meanings.joinToString("\n")
        binding.tvEvidence.text = buildEvidence(analysis)

        val topScore = cls.ranked.first().second
        val alts = cls.ranked.drop(1)
            .filter { it.first != cls.intentId && it.second >= topScore - 0.07 && it.second > 0.5 }
            .take(2)
            .map { Intents.get(it.first).name }
        if (alts.isNotEmpty() && cls.intentId != IntentClassifier.UNKNOWN) {
            binding.tvAlso.visibility = View.VISIBLE
            binding.tvAlso.text = "也可能是：" + alts.joinToString("、")
        } else {
            binding.tvAlso.visibility = View.GONE
        }
        binding.tvSuggestions.text = intent.suggestions.joinToString("\n") { "· $it" }
        lastReplyLabel = ""
        binding.tvReplyLabel.visibility = View.GONE
        binding.btnReply.text = "用猫语回它"
    }

    private fun styleBadge(tone: Tone) {
        val (bg, fg) = when (tone) {
            Tone.NEED -> R.color.accent_soft to R.color.accent_deep
            Tone.EMOTION -> R.color.teal_soft to R.color.teal
            Tone.ALERT, Tone.BODY -> R.color.alert_soft to R.color.alert
            Tone.CALM -> R.color.green_soft to R.color.green
            Tone.UNSURE -> R.color.chip_bg to R.color.ink_soft
        }
        binding.tvIntentBadge.backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(this, bg))
        binding.tvIntentBadge.setTextColor(ContextCompat.getColor(this, fg))
    }

    private fun buildEvidence(analysis: CatAnalysis): String {
        val a = analysis.agg
        val parts = ArrayList<String>()
        parts.add(if (a.f0 > 0.0) "音高约 ${a.f0.roundToInt()} Hz" else "音高：无明显音调（气声/低鸣）")
        parts.add(String.format(Locale.CHINA, "每声约 %.2f 秒", a.dur))
        parts.add("连叫 ${a.nSegs} 声")
        val rfb = a.rise - a.fall
        parts.add(
            when {
                a.voicedSegs == 0 -> "无明显音调起伏"
                rfb > 3.0 -> "音调上扬"
                rfb < -3.0 -> "音调先高后落"
                else -> "音调较平稳"
            }
        )
        val timbre = when {
            a.voicedSegs == 0 -> "沙沙的气声"
            a.harm >= 0.8 -> "清亮"
            a.harm >= 0.6 -> "略带沙哑"
            else -> "低沉粗哑"
        }
        parts.add("音色$timbre")
        if (a.mod > 0.35) {
            parts.add(if (a.voicedSegs == 0) "有明显低频颤动（呼噜）" else "带快速颤音")
        }
        return "声学依据：" + parts.joinToString(" · ")
    }

    private fun playCatReply() {
        val intent = Intents.get(currentIntentId ?: return)
        val audio = CatSynth.synthesize(intent.replyPreset)
        if (audio.isEmpty()) {
            toast("生成猫叫失败")
            return
        }
        lastReplyLabel = String.format(
            Locale.CHINA, "已生成：%s（约 %.1f 秒）", CatSynth.presetLabel(intent.replyPreset),
            audio.size.toFloat() / CatSynth.SAMPLE_RATE
        )
        val ok = player.play(audio, CatSynth.SAMPLE_RATE) {
            binding.btnReply.text = "再回一句"
            binding.tvReplyLabel.text = "$lastReplyLabel · 播放完了"
        }
        if (!ok) {
            toast("播放失败，请检查媒体音量")
            return
        }
        binding.btnReply.text = "正在播放…"
        binding.tvReplyLabel.visibility = View.VISIBLE
        binding.tvReplyLabel.text = "$lastReplyLabel · ${intent.replyLabel}"
        intent.replyCaution?.let { toast(it) }
    }

    // ------------------------------------------------------------------ speak tab
    private fun setupSpeak() {
        binding.btnTranslate.setOnClickListener { translateText() }
        binding.btnPlaySpeak.setOnClickListener { playSpeakAudio() }
        binding.btnVoiceInput.setOnClickListener { startSpeechInput() }
        binding.btnVoiceHold.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startVoiceRecording()
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (isRecordingVoice) finishVoiceRecording()
                    v.performClick()
                    true
                }
                else -> true
            }
        }
        binding.btnPlayVoice.setOnClickListener { playVoiceMeow() }
    }

    private fun updateVoiceInputState() {
        binding.tvVoiceInputState.text =
            if (isListeningSpeech) "正在听你说话…" else "用手机系统语音识别，把你说的话填进输入框"
    }

    private fun startSpeechInput() {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            binding.tvVoiceInputState.text = "系统语音识别不可用，请直接打字"
            toast("这台手机没有可用的语音识别服务，直接打字也一样")
            return
        }
        ensureMicPermission {
            try {
                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, "zh-CN")
                    putExtra(RecognizerIntent.EXTRA_PROMPT, "对猫咪说点什么…")
                }
                isListeningSpeech = true
                updateVoiceInputState()
                speechLauncher.launch(intent)
            } catch (e: Exception) {
                isListeningSpeech = false
                updateVoiceInputState()
                toast("语音识别启动失败，请直接打字")
            }
        }
    }

    private fun translateText() {
        val text = binding.etText.text.toString().trim()
        if (text.isEmpty()) {
            toast("先输入一句话，比如“开饭啦”")
            return
        }
        val phrase: CatPhrase = CatTextTranslator.translate(text)
        val audio = CatSynth.synthesize(phrase.presetId)
        if (audio.isEmpty()) {
            toast("生成失败，请换一句试试")
            return
        }
        speakAudio = audio
        binding.cardSpeakResult.visibility = View.VISIBLE
        binding.tvSpeakMoodChip.text = "猫语字幕 · ${phrase.moodLabel}"
        binding.tvSpeakPreset.text = String.format(
            Locale.CHINA, "%s · 约 %.1f 秒", CatSynth.presetLabel(phrase.presetId),
            audio.size.toFloat() / CatSynth.SAMPLE_RATE
        )
        binding.tvSpeakGloss.text = phrase.gloss
        binding.tvSpeakMeaning.text = "“${phrase.meaning}”"
        binding.tvSpeakTip.text = "小提示：${phrase.tip}"
        binding.btnPlaySpeak.text = "播放给猫听"
        player.stop()
    }

    private fun playSpeakAudio() {
        val audio = speakAudio ?: return
        val ok = player.play(audio, CatSynth.SAMPLE_RATE) {
            binding.btnPlaySpeak.text = "再播一次"
        }
        if (ok) binding.btnPlaySpeak.text = "正在播放…" else toast("播放失败，请检查媒体音量")
    }

    private fun startVoiceRecording() {
        if (isRecordingVoice || isConvertingVoice || isRecordingCat) return
        ensureMicPermission {
            if (isRecordingVoice || isRecordingCat) return@ensureMicPermission
            player.stop()
            val ok = recorder.start(object : AudioRecorder.Listener {
                override fun onLevel(rms: Double, seconds: Double) {
                    runOnUiThread {
                        if (!isRecordingVoice) return@runOnUiThread
                        binding.tvVoiceHoldHint.text =
                            String.format(Locale.CHINA, "正在听你说… %.1f 秒（松手生成）", seconds)
                    }
                }

                override fun onAutoStop(samples: FloatArray, seconds: Double) {
                    runOnUiThread {
                        if (!isRecordingVoice) return@runOnUiThread
                        isRecordingVoice = false
                        resetVoiceHoldButton()
                        handleVoiceSamples(samples)
                    }
                }
            }, 5.0)
            if (!ok) {
                toast("麦克风启动失败，请检查是否被其他应用占用")
                return@ensureMicPermission
            }
            isRecordingVoice = true
            binding.btnVoiceHold.setBackgroundResource(R.drawable.bg_btn_coral)
            binding.btnVoiceHold.setTextColor(ContextCompat.getColor(this, R.color.white))
            binding.btnVoiceHold.text = "松手 生成猫叫"
            binding.tvVoiceHoldHint.text = "正在听你说… 0.0 秒（松手生成）"
        }
    }

    private fun finishVoiceRecording() {
        if (!recorder.isRecording) {
            isRecordingVoice = false
            resetVoiceHoldButton()
            return
        }
        val samples = recorder.stop()
        isRecordingVoice = false
        resetVoiceHoldButton()
        handleVoiceSamples(samples)
    }

    private fun resetVoiceHoldButton() {
        binding.btnVoiceHold.setBackgroundResource(R.drawable.bg_btn_secondary)
        binding.btnVoiceHold.setTextColor(ContextCompat.getColor(this, R.color.accent_deep))
        binding.btnVoiceHold.text = "按住 说话"
        binding.tvVoiceHoldHint.text = "最长 5 秒 · 松手即生成"
    }

    private fun handleVoiceSamples(samples: FloatArray) {
        val seconds = samples.size / 16000.0
        if (seconds < 0.35) {
            toast("说得太短了，至少说半秒")
            return
        }
        isConvertingVoice = true
        binding.tvVoiceHoldHint.text = "正在按你的语气生成猫叫…"
        Thread {
            val vm = try {
                VoiceMeowConverter.convert(samples, 16000)
            } catch (e: Exception) {
                null
            }
            runOnUiThread {
                isConvertingVoice = false
                binding.tvVoiceHoldHint.text = "最长 5 秒 · 松手即生成"
                if (vm == null) {
                    toast("没听清，靠近手机再说一次")
                    return@runOnUiThread
                }
                voiceMeow = vm
                binding.cardVoiceResult.visibility = View.VISIBLE
                binding.tvVoiceMeta.text = String.format(
                    Locale.CHINA, "约 %.1f 秒 · 音高 %d–%d Hz", vm.durationSec,
                    vm.f0Min.roundToInt(), vm.f0Max.roundToInt()
                )
                binding.tvVoiceDesc.text = "已按你刚才说话的音高起伏和节奏，生成了一句猫叫。"
                binding.btnPlayVoice.text = "播放这句猫叫"
            }
        }.start()
    }

    private fun playVoiceMeow() {
        val vm = voiceMeow ?: return
        val ok = player.play(vm.audio, CatSynth.SAMPLE_RATE) {
            binding.btnPlayVoice.text = "再播一次"
        }
        if (ok) binding.btnPlayVoice.text = "正在播放…" else toast("播放失败，请检查媒体音量")
    }

    // ------------------------------------------------------------------ lifecycle
    override fun onPause() {
        super.onPause()
        player.stop()
        if (isRecordingCat || isRecordingVoice) {
            recorder.cancel()
            isRecordingCat = false
            isRecordingVoice = false
            resetRecordButton()
            resetVoiceHoldButton()
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        main.removeCallbacksAndMessages(null)
        player.stop()
        recorder.cancel()
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
}

# 喵语通（Miaoyutong）· 人猫声学互译

一个**完全离线**的安卓猫语翻译 App：录下猫咪的叫声，用声学特征与透明规则推断它的意图；也可以说/打一句人话，按语气合成为猫叫播放给真猫听，或用你自己的声音语气生成猫叫。

> 猫咪的叫声没有人类语言那样的词汇和语法。「喵语通」做的是**声学特征 → 情绪/意图**的经验推断，结果仅供娱乐与参考，不能替代兽医判断，也不保证每只猫都适用。

## 功能

### 1. 听懂猫语（猫叫 → 人话）
- 点击录音（最长 8 秒），实时波形与秒数提示；也可直接用 3 个内置真实猫叫样本体验。
- 本地提取：YIN 基频（音高）曲线、每声时长、连叫次数、音高上扬/回落、频谱质心与亮度、谐噪比、气声比例、20–38 Hz 包络调制（呼噜/颤音检测）。
- 规则引擎输出 10 类意图 + 不确定兜底：饥饿求食、求关注/撒娇、想玩/兴奋、亲昵/撒娇、放松满足（呼噜）、孤单呼唤、生气/不满、警告/戒备（哈气/低吼）、疼痛/不适、发情呼唤。
- 结果卡片展示：意图、置信度条、可能的意思、声学依据、可能的其他解读、可执行的应对建议。
- 「用猫语回它」：按意图合成对应的猫叫回复；对警戒/疼痛类会改用轻柔颤音并弹出安全提示。

### 2. 对猫说话（人话 → 猫叫）
- 打字或调用系统语音识别（中文）输入一句话，按关键词规则匹配语气（讨食/邀玩/安抚/亲昵/夸奖/呼唤/不满），生成对应猫叫并显示「猫语字幕」和含义。
- **程序合成猫叫**：声门谐波源 + 4 个时变共振峰（m→e→a→o 元音过渡）的源-滤波器合成，12 套预设参数（连喵、短喵、颤音、呼噜、哈气等），每次输出确定、无外部采样。
- **用我的声音变猫叫**：按住说话（最长 5 秒），提取你说话的音高曲线和响度包络，映射到猫的音域驱动合成器——保留你的语气起伏和节奏，不保留音色。
- 播放安全提醒：控制音量，不要对真猫循环播放警戒/痛叫类声音。

### 3. 工程特性
- 完全离线：Manifest 不申请网络权限，所有分析、合成、规则都在手机本地完成。
- 原生 Kotlin + 经典 View，依赖只有 AndroidX Core / AppCompat / Material，APK 体积小。
- DSP、规则、合成均为纯 Kotlin 对象，可直接在 JVM 单元测试里验证（见 `app/src/test`）。
- 通过 GitHub Actions 云端构建 APK（JDK 17 + Gradle 8.9 + AGP 8.7.3）。

## 目录结构

```
miaoyutong/
├── .github/workflows/build-apk.yml      # 云端跑单测 + 编译 release APK + 上传产物
├── app/
│   ├── build.gradle.kts
│   └── src/
│       ├── main/
│       │   ├── AndroidManifest.xml
│       │   ├── assets/samples/          # 3 个真实猫叫样本（见下方来源说明）
│       │   ├── java/com/miaoyutong/app/
│       │   │   ├── MainActivity.kt      # 两个页签的交互与状态
│       │   │   ├── audio/               # AudioRecorder（16k 录音）、MeowPlayer（AudioTrack 播放）
│       │   │   ├── data/                # Intents 意图文案库、CatTextTranslator 文本规则
│       │   │   ├── dsp/                 # Fft、AcousticAnalyzer、IntentClassifier、CatSynth、VoiceMeowConverter
│       │   │   ├── ui/WaveformView.kt   # 自绘波形条
│       │   │   └── util/WavIO.kt        # 纯 Kotlin WAV 编解码
│       │   └── res/                     # 布局、主题、颜色、矢量图标（爪印自适应图标）
│       └── test/java/com/miaoyutong/app/AcousticPipelineTest.kt
├── build.gradle.kts / settings.gradle.kts / gradle.properties
└── README.md
```

## 构建

### 云端构建（推荐，仓库已配置）
推送到 `main` 后，GitHub Actions 自动执行：
1. 生成调试签名 keystore；
2. `gradle :app:testDebugUnitTest` 跑算法单元测试；
3. `gradle :app:assembleRelease` 生成已签名（debug key）的 release APK；
4. 上传 `miaoyutong-v1.0.0-apk` 与单测报告两个 artifact。

### 本地构建
需要 JDK 17 与 Android SDK（platform 35 / build-tools 35.0.0）：

```bash
keytool -genkey -keystore debug.keystore -storepass android -alias androiddebugkey \
  -keypass android -keyalg RSA -keysize 2048 -validity 10000 \
  -dname "CN=Miaoyutong Debug,O=Miaoyutong,C=CN"
gradle :app:testDebugUnitTest
gradle :app:assembleRelease
# 产物：app/build/outputs/apk/release/app-release.apk
```

安装：`adb install -r app/build/outputs/apk/release/app-release.apk`，或把 APK 发到手机点击安装（需允许安装未知来源应用）。最低 Android 8.0（API 26）。

## 算法说明与验证

原型与阈值先用 Python 在 `prototype/` 目录调通，再一比一移植到 Kotlin：

| 验证项 | 结果 |
|---|---|
| 11 个合成预设 → 声学分析 → 规则分类 | 全部命中预期意图（food→hungry、play→play、affection→affection、relaxed→relaxed、angry→angry、warning→warning、pain→pain、mating→mating 等） |
| 3 个真实猫叫样本（CatMeows 体系标注：Food / Isolation / Brushing） | 分别归为 hungry（置信度约 70%）、lonely（约 76%）、affection（约 69%） |
| 人声语气 → 猫叫映射 | 男声/女声/兴奋高音/疑问尾音 4 组测试均生成有效猫叫，音域映射到 270–1250 Hz |
| WAV 编解码、静音拒识、合成确定性 | 单元测试覆盖 |

这些测试固化在 `AcousticPipelineTest.kt` 里，每次云端构建都会先跑单测再打包。

### 声学特征与规则要点
- **分段**：帧能量（10 ms 步进）相对峰值 −26 dB 且高于噪声底 +9 dB 判为有效；合并 ≤60 ms 间隙，丢弃 <50 ms 碎段，得到「连叫几声」。
- **基频**：512 点 YIN（累计均值归一化差分），猫叫搜索 180–1600 Hz，用抛物线插值细化；人声搜索 80–600 Hz。
- **轮廓**：每声内用线性回归求斜率（半音/秒），并计算「起音→峰值」的上升量 `rise` 与「峰值→尾音」的回落量 `fall`，用二者差值区分上扬型（讨食）、回落型（孤单呼唤）、平稳型（求关注/不满）。
- **音色**：频谱质心、谱平坦度（气声程度）、谐噪比、高频能量占比。
- **调制**：5 ms 包络在 20–38 Hz 的归一化能量；呼噜（持续 >0.75 s、低音高、强调制）与短颤音（亲昵）由此区分。
- **规则打分**：每个意图由若干加权隶属度函数（梯形 band）求和，得分最高者为结论；最高分 <0.45 时输出「情绪表达（不确定）」并给出推测；置信度由最高分与领先幅度共同决定（上限 92%）。

## 已知边界（如实说明）
- 这是规则 + 声学特征方案，不是神经网络模型：对未见过的猫、方言式叫声、环境噪声大的录音可能判断偏差；它更像「把叫声的可测量特征翻译成通俗解释」。
- 绝对音量不参与判断（录音会被归一化），因为手机增益与距离不可控。
- 系统语音识别依赖手机自带的识别服务，部分机型离线不可用或无服务，此时可直接打字。
- 合成猫叫是参数化合成，不会复刻你家猫的真实叫声；对真猫的效果因猫而异。

## 参考与致谢
本项目在协议与实现上参考/借鉴了以下公开项目，并**未**直接复制其应用代码：
- [MEOW / MParsa9011/Meow](https://github.com/MParsa9011/Meow)（MIT）：安卓端离线猫叫分析应用；本项目使用了其 `assets/samples` 下的 3 个真实猫叫样本（原始数据来自公开猫叫数据集 CatMeows 系列，Food / Isolation / Brushing 三类标注样本），以及其 GitHub Actions 构建思路。
- [clider0915/cat-translator](https://github.com/clider0915/cat-translator)（MIT）：基于 MeowTalk 的 11 类意图规则思路。
- [mycyg/meow-gpt](https://github.com/mycyg/meow-gpt)：人猫双向语音翻译的产品形态与意图分类参考（非商用许可，本项目未使用其代码或权重）。
- 猫叫发声与情绪研究公开资料：MeowTalk 意图分类、FGC（Feline Grimace Scale）相关科普、猫呼噜/颤音声学特征。

## 许可
- 本项目代码：MIT License（见 `LICENSE`）。
- `app/src/main/assets/samples/*.wav`：来自公开猫叫数据集（经 MParsa9011/Meow 打包，MIT），仅用于示例体验与测试；如原数据集有署名要求，请保留本说明。

package com.miaoyutong.app.data

/** Human text -> cat phrase (rule based, offline). */
data class CatPhrase(
    val presetId: String,
    val moodLabel: String,
    val gloss: String,
    val meaning: String,
    val tip: String
)

object CatTextTranslator {

    private data class Rule(
        val id: String,
        val presetId: String,
        val moodLabel: String,
        val gloss: String,
        val meaning: String,
        val tip: String,
        val keywords: List<String>
    )

    // Order matters: earlier rules win ties (see translate()).
    private val RULES: List<Rule> = listOf(
        Rule(
            id = "soothe", presetId = "gentle", moodLabel = "安抚",
            gloss = "喵～呜～", meaning = "别怕别怕，我在呢，安心休息吧～",
            tip = "温柔的长音能让猫咪放松，适合它紧张、躲起来或准备睡觉时用。",
            keywords = listOf("别怕", "不怕", "不要怕", "别紧张", "没事", "乖睡", "晚安", "睡吧", "睡觉", "休息", "放松", "安静")
        ),
        Rule(
            id = "scold", presetId = "angry", moodLabel = "不满",
            gloss = "喵嗷——！", meaning = "不许这样！我不高兴了！",
            tip = "训斥类语气比较冲，轻点一次就好，别对着猫反复大声播。",
            keywords = listOf("不许", "不准", "不行", "不可以", "不要", "别动", "停下", "住手", "下来", "走开", "讨厌", "生气", "坏", "揍", "再这样", "不能", "别")
        ),
        Rule(
            id = "food", presetId = "food", moodLabel = "讨食",
            gloss = "喵——！喵喵～", meaning = "开饭啦！快给我好吃的！",
            tip = "连声上扬的“开饭喵”，饭点或拿零食时对着它播效果最好。",
            keywords = listOf("吃", "饿", "饭", "罐头", "猫粮", "小鱼干", "零食", "冻干", "开饭", "肉", "好吃", "喂", "粮")
        ),
        Rule(
            id = "play", presetId = "play", moodLabel = "邀玩",
            gloss = "喵！喵！喵～", meaning = "来玩呀！快来追我！",
            tip = "急促短喵像在邀玩，配上逗猫棒更容易让它兴奋起来。",
            keywords = listOf("玩", "来玩", "陪我玩", "逗猫棒", "球", "追", "抓", "游戏", "跑", "出去", "散步", "嗨")
        ),
        Rule(
            id = "affection", presetId = "affection", moodLabel = "亲昵",
            gloss = "喵呜～♡", meaning = "我也喜欢你，蹭蹭你～",
            tip = "带颤音的软喵适合撒娇、蹭你或求摸摸的时候回应它。",
            keywords = listOf("爱你", "喜欢", "真乖", "乖乖", "宝贝", "亲亲", "抱抱", "摸摸", "贴贴", "好孩子", "想你", "可爱", "漂亮", "好棒", "乖宝", "乖")
        ),
        Rule(
            id = "praise", presetId = "happy", moodLabel = "开心",
            gloss = "喵喵♪", meaning = "好开心！再来一次！",
            tip = "轻快短喵是夸奖的语气，它做对事时配合零食更有效。",
            keywords = listOf("真棒", "好猫", "厉害", "不错", "好乖", "聪明", "干得好")
        ),
        Rule(
            id = "call", presetId = "attention", moodLabel = "回应",
            gloss = "喵？喵～", meaning = "我在呢，叫我干嘛？",
            tip = "像应答一样的喵，适合喊它名字、叫它过来时用。",
            keywords = listOf("过来", "看我", "理我", "陪我", "在吗", "你好", "嗨", "叫我", "喂", "名字")
        )
    )

    private val DEFAULT = Rule(
        id = "default", presetId = "attention", moodLabel = "回应",
        gloss = "喵～", meaning = "嗯？我听到了～",
        tip = "普通陈述句翻译成了一声轻柔的回应喵。",
        keywords = emptyList()
    )

    fun translate(text: String): CatPhrase {
        val t = text.trim().lowercase().replace(Regex("\\s+"), "")
        if (t.isEmpty()) {
            return DEFAULT.toPhrase()
        }
        var best: Rule? = null
        var bestHits = 0
        for (rule in RULES) {
            var hits = 0
            for (k in rule.keywords) {
                if (t.contains(k)) hits++
            }
            if (hits > bestHits) {
                bestHits = hits
                best = rule
            }
        }
        return (best ?: DEFAULT).toPhrase()
    }

    private fun Rule.toPhrase() = CatPhrase(presetId, moodLabel, gloss, meaning, tip)
}

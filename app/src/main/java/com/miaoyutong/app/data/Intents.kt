package com.miaoyutong.app.data

/** Tone buckets used for the intent badge colour. */
enum class Tone(val label: String) {
    NEED("需求"),
    EMOTION("情绪"),
    ALERT("警戒"),
    BODY("身体"),
    CALM("状态"),
    UNSURE("观察")
}

data class CatIntent(
    val id: String,
    val name: String,
    val tone: Tone,
    val meanings: List<String>,
    val suggestions: List<String>,
    val replyPreset: String,
    val replyLabel: String,
    val replyCaution: String? = null
)

object Intents {

    val all: Map<String, CatIntent> = listOf(
        CatIntent(
            id = "hungry", name = "饥饿求食", tone = Tone.NEED,
            meanings = listOf("“我饿了，快给我开饭！”", "“闻到好吃的了，赶紧的！”"),
            suggestions = listOf(
                "先看猫粮盆和水碗，粮不足就添上，水也要新鲜",
                "如果正好到饭点，多半是在催饭，定时定量喂更省心",
                "刚喂过还一直叫：留意是不是想要零食、罐头，或者只是嘴馋"
            ),
            replyPreset = "food", replyLabel = "回它一句“开饭啦”连喵"
        ),
        CatIntent(
            id = "attention", name = "求关注·撒娇", tone = Tone.EMOTION,
            meanings = listOf("“看我一眼嘛，陪我玩会儿～”", "“铲屎的，理理我！”"),
            suggestions = listOf(
                "放下手机回应它：摸摸头、说句话，或者陪玩 5 分钟",
                "顺手检查猫砂盆是否该清、水碗是否空了",
                "每天固定两次陪玩，能减少它用叫声换关注"
            ),
            replyPreset = "affection", replyLabel = "回它一句撒娇颤音"
        ),
        CatIntent(
            id = "play", name = "想玩·兴奋", tone = Tone.EMOTION,
            meanings = listOf("“快来陪我玩！我超兴奋！”", "“逗猫棒！球！快拿出来！”"),
            suggestions = listOf(
                "拿逗猫棒陪玩 10 分钟，模拟“追踪—扑抓—抓到—吃零食”的捕猎流程",
                "短促高频的连叫也可能只是打招呼，回应一声即可",
                "玩完给一小口零食收尾，它会更满足"
            ),
            replyPreset = "play", replyLabel = "回它一句“来玩呀”短喵"
        ),
        CatIntent(
            id = "affection", name = "亲昵·撒娇", tone = Tone.EMOTION,
            meanings = listOf("“我喜欢你，蹭蹭～”", "“好舒服，再摸摸我。”"),
            suggestions = listOf(
                "轻轻挠下巴或耳后，顺着毛摸",
                "它现在心情不错，适合梳毛、擦眼睛等日常护理",
                "用轻柔的声音回应它，别突然大声"
            ),
            replyPreset = "affection", replyLabel = "回它一句亲昵颤音"
        ),
        CatIntent(
            id = "relaxed", name = "放松满足（呼噜）", tone = Tone.CALM,
            meanings = listOf("“呼噜呼噜……好舒服。”", "“我在你身边很安心。”"),
            suggestions = listOf(
                "保持安静陪伴，不要突然打扰它",
                "呼噜通常是满足，但紧张或疼痛时也可能出现，要结合场景判断",
                "可以轻声和它说话或轻抚，它会更有安全感"
            ),
            replyPreset = "relaxed", replyLabel = "陪它一起呼噜"
        ),
        CatIntent(
            id = "lonely", name = "孤单呼唤", tone = Tone.EMOTION,
            meanings = listOf("“你在哪？快回来陪陪我……”", "“一个人好无聊，好想你。”"),
            suggestions = listOf(
                "回应一声，让它知道你在附近",
                "过去摸摸它，或者把它带到你所在的房间",
                "出门前留一件带气味的旧衣服，或开一点白噪音"
            ),
            replyPreset = "gentle", replyLabel = "回它一句轻柔回应"
        ),
        CatIntent(
            id = "angry", name = "生气·不满", tone = Tone.EMOTION,
            meanings = listOf("“别惹我，我现在很不爽！”", "“放我下来！不要碰那里！”"),
            suggestions = listOf(
                "立刻停止当前动作，给它空间和退路",
                "不要直视、追逐或大声呵斥，越凶它越紧张",
                "等它平静后，再用零食或玩具慢慢缓和关系"
            ),
            replyPreset = "gentle", replyLabel = "用轻柔颤音缓和气氛"
        ),
        CatIntent(
            id = "warning", name = "警告·戒备", tone = Tone.ALERT,
            meanings = listOf("“别再靠近，我要生气了！”（哈气/低吼）", "“我很害怕，离我远点！”"),
            suggestions = listOf(
                "慢慢后退，不要直视它的眼睛，也别伸手去摸",
                "移开让它紧张的刺激：陌生人、别的猫、噪音、洗澡等",
                "等它耳朵放松、不再哈气再接近；被抓伤要及时处理伤口"
            ),
            replyPreset = "gentle", replyLabel = "轻声安抚（先别大声回应）",
            replyCaution = "它正在戒备，先保持距离，不要对着它播放大声的猫叫"
        ),
        CatIntent(
            id = "pain", name = "疼痛·不适", tone = Tone.BODY,
            meanings = listOf("“好痛！别碰我！”", "“我身体不舒服……”"),
            suggestions = listOf(
                "观察有没有跛行、食欲下降、频繁舔某一处、躲起来",
                "别强行抱它，给它一个安静温暖的地方",
                "若持续尖叫、精神差、不吃不喝或呼吸异常，请尽快联系兽医"
            ),
            replyPreset = "gentle", replyLabel = "轻声安抚它",
            replyCaution = "它可能正在疼痛，别播放较大声音，先观察身体状况"
        ),
        CatIntent(
            id = "mating", name = "发情呼唤", tone = Tone.CALM,
            meanings = listOf("“喵呜——喵呜——”（发情期长而起伏的连声呼唤）", "“想找伴儿了。”"),
            suggestions = listOf(
                "考虑绝育，可以明显减少发情叫声和它的压力",
                "发情期一定关好门窗，防止走失",
                "多陪伴安抚，保持猫砂盆清洁，注意它是否食欲下降"
            ),
            replyPreset = "attention", replyLabel = "回它一声温柔的喵"
        ),
        CatIntent(
            id = "unknown", name = "情绪表达（不确定）", tone = Tone.UNSURE,
            meanings = listOf("“喵～”（可能是随口回应，也可能是某种需求）"),
            suggestions = listOf(
                "结合场景判断：饭点、门口、猫砂盆旁、你刚回家时，指向性更强",
                "检查水、粮、猫砂、温度这些基本需求",
                "录到连续几声时再试一次，通常更容易分辨"
            ),
            replyPreset = "happy", replyLabel = "回它一声轻快短喵"
        )
    ).associateBy { it.id }

    fun get(id: String): CatIntent = all[id] ?: all.getValue("unknown")
}

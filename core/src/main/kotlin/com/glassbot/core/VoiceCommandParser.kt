package com.glassbot.core

import java.text.Normalizer

enum class AcMode(val code: Int, val label: String) {
    AUTO(1, "自動"), COOL(2, "冷房"), DRY(3, "除湿"), FAN(4, "送風"), HEAT(5, "暖房")
}

sealed interface Action {
    data object On : Action
    data object Off : Action
    data object Open : Action
    data object Close : Action
    data object Lock : Action
    data object Unlock : Action
    data object Run : Action
    data object Status : Action
    data class Brightness(val percent: Int) : Action
    data class Climate(val celsius: Int?, val mode: AcMode?) : Action
}

data class ParsedCommand(val target: Target, val action: Action)

sealed interface ParseResult {
    data class Success(val command: ParsedCommand) : ParseResult
    data class NoTarget(val text: String) : ParseResult
    data class NoAction(val target: Target) : ParseResult
    data class Ambiguous(val candidates: List<Target>) : ParseResult
}

/**
 * 日本語の音声コマンドを解析する。
 * 例: 「リビングの電気つけて」「エアコン冷房25度」「寝室の明るさ30%」「おやすみ」（シーン名）
 */
class VoiceCommandParser(private val targets: List<Target>) {

    fun parse(utterance: String): ParseResult {
        val text = normalize(utterance)
        if (text.isEmpty()) return ParseResult.NoTarget(utterance)

        val (target, remaining) = when (val r = findTarget(text)) {
            is TargetMatch.Found -> r.target to r.remaining
            is TargetMatch.Many -> return ParseResult.Ambiguous(r.candidates)
            TargetMatch.None -> return ParseResult.NoTarget(utterance)
        }

        val action = detectAction(remaining, target) ?: return ParseResult.NoAction(target)
        return ParseResult.Success(ParsedCommand(target, action))
    }

    // ---------- ターゲット検出 ----------

    private sealed interface TargetMatch {
        data class Found(val target: Target, val remaining: String) : TargetMatch
        data class Many(val candidates: List<Target>) : TargetMatch
        data object None : TargetMatch
    }

    private fun findTarget(text: String): TargetMatch {
        // 1) デバイス名・シーン名・別名の部分一致（最長一致を優先）
        val hits = targets.flatMap { t ->
            (listOf(t.name) + t.aliases).map(::normalize).filter { it.isNotEmpty() && it in text }.map { t to it }
        }
        if (hits.isNotEmpty()) {
            val longest = hits.maxOf { it.second.length }
            val best = hits.filter { it.second.length == longest }.distinctBy { it.first.id }
            if (best.size == 1) {
                val (t, key) = best.first()
                return TargetMatch.Found(t, text.replace(key, " "))
            }
            return TargetMatch.Many(best.map { it.first })
        }

        // 2) 「電気」「エアコン」など種類の一般名で、該当が1台だけなら採用
        val kind = KIND_WORDS.entries.firstOrNull { (_, words) -> words.any { it in text } }?.key
            ?: return TargetMatch.None
        val ofKind = targets.filter { it.kind == kind }
        return when (ofKind.size) {
            0 -> TargetMatch.None
            1 -> TargetMatch.Found(ofKind.first(), text)
            else -> TargetMatch.Many(ofKind)
        }
    }

    // ---------- 動作検出 ----------

    private fun detectAction(text: String, target: Target): Action? {
        if (STATUS_WORDS.any { it in text }) return Action.Status

        when (target.kind) {
            Target.Kind.SCENE -> return Action.Run
            Target.Kind.LOCK -> {
                if (UNLOCK_WORDS.any { it in text }) return Action.Unlock
                if (LOCK_WORDS.any { it in text }) return Action.Lock
                return null
            }
            Target.Kind.AIR_CONDITIONER -> {
                if (OFF_WORDS.any { it in text }) return Action.Off
                val temp = TEMP_REGEX.find(text)?.groupValues?.get(1)?.toInt()?.takeIf { it in 16..30 }
                val mode = MODE_WORDS.entries.firstOrNull { (_, ws) -> ws.any { it in text } }?.key
                if (temp != null || mode != null) return Action.Climate(temp, mode)
                if (ON_WORDS.any { it in text }) return Action.On
                return null
            }
            Target.Kind.CURTAIN -> {
                if (OPEN_WORDS.any { it in text }) return Action.Open
                if (CLOSE_WORDS.any { it in text }) return Action.Close
            }
            Target.Kind.LIGHT -> {
                val pct = PERCENT_REGEX.find(text)?.groupValues?.get(1)?.toInt()
                    ?: BRIGHTNESS_REGEX.find(text)?.groupValues?.get(1)?.toInt()
                if (pct != null) return Action.Brightness(pct.coerceIn(1, 100))
            }
            else -> Unit
        }

        if (OFF_WORDS.any { it in text }) return Action.Off
        if (ON_WORDS.any { it in text }) return Action.On
        return null
    }

    companion object {
        /** 全角→半角、カタカナ/ひらがなの揺れはそのまま、空白と句読点を除去、小文字化。 */
        fun normalize(s: String): String =
            Normalizer.normalize(s, Normalizer.Form.NFKC)
                .lowercase()
                .replace(Regex("[\\s、。,.!?！？「」]"), "")

        private val ON_WORDS = listOf("つけ", "点け", "付け", "オン", "on", "起動", "入れ", "いれ", "スタート", "start")
        private val OFF_WORDS = listOf("消", "けし", "けす", "オフ", "off", "止め", "とめ", "停止", "切", "きって", "きる")
        private val OPEN_WORDS = listOf("開け", "あけ", "開いて", "ひらいて", "オープン", "open")
        private val CLOSE_WORDS = listOf("閉め", "しめ", "閉じ", "とじ", "クローズ", "close")
        private val LOCK_WORDS = listOf("施錠", "ロックして", "鍵かけ", "鍵閉め", "かぎかけ", "かぎしめ", "閉め", "しめ", "lock")
        private val UNLOCK_WORDS = listOf("解錠", "開錠", "ロック解除", "鍵開け", "かぎあけ", "開け", "あけ", "unlock")
        private val STATUS_WORDS = listOf("状態", "ステータス", "何度", "温度は", "湿度", "どうなって", "status")

        private val MODE_WORDS = linkedMapOf(
            AcMode.COOL to listOf("冷房", "クーラー", "れいぼう"),
            AcMode.HEAT to listOf("暖房", "だんぼう", "ヒーター"),
            AcMode.DRY to listOf("除湿", "ドライ", "じょしつ"),
            AcMode.FAN to listOf("送風", "そうふう"),
            AcMode.AUTO to listOf("自動", "オート", "auto"),
        )

        private val KIND_WORDS = linkedMapOf(
            Target.Kind.AIR_CONDITIONER to listOf("エアコン", "冷房", "暖房", "クーラー"),
            Target.Kind.LIGHT to listOf("電気", "でんき", "ライト", "照明", "明かり", "あかり"),
            Target.Kind.CURTAIN to listOf("カーテン", "ブラインド"),
            Target.Kind.TV to listOf("テレビ", "tv"),
            Target.Kind.FAN to listOf("扇風機", "サーキュレーター", "空気清浄機"),
            Target.Kind.HUMIDIFIER to listOf("加湿器"),
            Target.Kind.LOCK to listOf("鍵", "かぎ", "ロック"),
        )

        private val TEMP_REGEX = Regex("(\\d{2})(度|℃|°)")
        private val PERCENT_REGEX = Regex("(\\d{1,3})(%|パーセント)")
        private val BRIGHTNESS_REGEX = Regex("明るさ(\\d{1,3})")
    }
}

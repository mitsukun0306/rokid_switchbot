package com.glassbot.core

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** グラスに表示する短い行と、読み上げ用の文。 */
data class Feedback(
    val success: Boolean,
    val lines: List<String>,
    val speech: String,
)

/** ParsedCommand を SwitchBot API 呼び出しに変換して実行する。 */
class CommandExecutor(
    private val client: SwitchBotClient,
    /** 音声での解錠は既定で禁止（誤認識で玄関が開くのを防ぐ）。 */
    private val allowVoiceUnlock: Boolean = false,
) {
    /** 赤外線エアコンは状態を返さないので、最後に送った設定を覚えておく。 */
    private val acState = mutableMapOf<String, Pair<Int, AcMode>>()

    fun execute(cmd: ParsedCommand): Feedback = try {
        val t = cmd.target
        when (val a = cmd.action) {
            Action.Status -> status(t)
            Action.Run -> {
                client.executeScene(t.id)
                ok(t, "実行しました")
            }
            Action.Unlock -> if (!allowVoiceUnlock) {
                Feedback(false, listOf(t.name, "音声での解錠は無効です"), "安全のため音声での解錠は無効になっています")
            } else send(t, CommandRequest("unlock"), "解錠しました")
            else -> {
                val (req, done) = toRequest(t, a)
                send(t, req, done)
            }
        }
    } catch (e: SwitchBotException) {
        Feedback(false, listOf(cmd.target.name, e.message ?: "エラー"), e.message ?: "エラーが発生しました")
    } catch (e: UnsupportedOperationException) {
        Feedback(false, listOf(cmd.target.name, e.message ?: "未対応"), e.message ?: "その操作には対応していません")
    } catch (e: Exception) {
        Feedback(false, listOf("通信エラー", e.message?.take(40) ?: ""), "通信エラーが発生しました")
    }

    /** 実際には送信せず、送る予定のリクエストを返す（ドライラン・テスト用）。 */
    fun plan(cmd: ParsedCommand): String = when (val a = cmd.action) {
        Action.Status -> "GET /devices/${cmd.target.id}/status"
        Action.Run -> "POST /scenes/${cmd.target.id}/execute"
        Action.Unlock -> "POST /devices/${cmd.target.id}/commands unlock"
        else -> toRequest(cmd.target, a).first.let { "POST /devices/${cmd.target.id}/commands ${it.command} ${it.parameter}" }
    }

    private fun toRequest(t: Target, a: Action): Pair<CommandRequest, String> = when (a) {
        Action.On -> CommandRequest("turnOn") to "ON"
        Action.Off -> CommandRequest("turnOff") to "OFF"
        Action.Open -> when {
            t.rawType.contains("Blind", true) -> CommandRequest("fullyOpen")
            t.rawType.contains("Shade", true) -> CommandRequest("setPosition", "0")
            else -> CommandRequest("turnOn")
        } to "開けます"
        Action.Close -> when {
            t.rawType.contains("Blind", true) -> CommandRequest("closeUp")
            t.rawType.contains("Shade", true) -> CommandRequest("setPosition", "100")
            else -> CommandRequest("turnOff")
        } to "閉めます"
        Action.Lock -> CommandRequest("lock") to "施錠しました"
        is Action.Brightness -> {
            if (t.source == Target.Source.INFRARED) {
                throw UnsupportedOperationException("赤外線ライトは明るさ指定に未対応です")
            }
            CommandRequest("setBrightness", a.percent.toString()) to "明るさ ${a.percent}%"
        }
        is Action.Climate -> {
            if (t.source != Target.Source.INFRARED) {
                throw UnsupportedOperationException("温度指定は赤外線エアコンのみ対応です")
            }
            val (prevTemp, prevMode) = acState[t.id] ?: (26 to AcMode.COOL)
            val temp = a.celsius ?: prevTemp
            val mode = a.mode ?: prevMode
            acState[t.id] = temp to mode
            // setAll: 温度,モード(1自動 2冷房 3除湿 4送風 5暖房),風量(1自動),電源
            CommandRequest("setAll", "$temp,${mode.code},1,on") to "${mode.label} ${temp}℃"
        }
        else -> throw UnsupportedOperationException("未対応の操作です")
    }

    private fun send(t: Target, req: CommandRequest, done: String): Feedback {
        client.sendCommand(t.id, req)
        return ok(t, done)
    }

    private fun ok(t: Target, done: String) =
        Feedback(true, listOf(t.name, "→ $done"), "${t.name}、$done")

    private fun status(t: Target): Feedback {
        if (t.source != Target.Source.PHYSICAL) {
            throw UnsupportedOperationException("この機器は状態を取得できません")
        }
        val s = client.getStatus(t.id)
        val parts = buildList {
            s.str("power")?.let { add("電源 ${it.uppercase()}") }
            s.str("brightness")?.let { add("明るさ $it%") }
            s.str("temperature")?.let { add("${it}℃") }
            s.str("humidity")?.let { add("湿度 $it%") }
            s.str("slidePosition")?.let { add("開度 ${100 - (it.toIntOrNull() ?: 0)}%") }
            s.str("lockState")?.let { add(if (it == "locked") "施錠中" else "解錠中") }
            s.str("battery")?.let { add("電池 $it%") }
        }
        val summary = parts.ifEmpty { listOf("状態情報なし") }
        return Feedback(true, listOf(t.name) + summary.take(3), "${t.name}は、" + summary.joinToString("、"))
    }

    private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.content
}

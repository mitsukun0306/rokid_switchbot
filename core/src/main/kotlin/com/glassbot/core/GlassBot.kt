package com.glassbot.core

/**
 * 「発話テキスト → 解析 → 実行 → 表示用フィードバック」をまとめた入口。
 * Android アプリ・CLI のどちらからもこれを呼ぶ。
 */
class GlassBot(
    private val client: SwitchBotClient,
    allowVoiceUnlock: Boolean = false,
    private val aliases: Map<String, List<String>> = emptyMap(), // deviceName -> 呼び名
) {
    private val executor = CommandExecutor(client, allowVoiceUnlock)
    var targets: List<Target> = emptyList()
        private set
    private var parser = VoiceCommandParser(emptyList())

    /** 起動時と「デバイス更新」時に呼ぶ（API 呼び出し 2 回）。 */
    fun refresh(): List<Target> {
        targets = client.loadTargets().map { t -> t.copy(aliases = aliases[t.name].orEmpty()) }
        parser = VoiceCommandParser(targets)
        return targets
    }

    /** メニュー操作など、対象と動作が決まっている場合に直接実行する。 */
    fun run(target: Target, action: Action): Feedback = executor.execute(ParsedCommand(target, action))

    fun handle(utterance: String, dryRun: Boolean = false): Feedback =
        when (val r = parser.parse(utterance)) {
            is ParseResult.Success ->
                if (dryRun) Feedback(true, listOf(r.command.target.name, executor.plan(r.command)), "ドライラン")
                else executor.execute(r.command)
            is ParseResult.NoTarget ->
                Feedback(false, listOf("機器が見つかりません", "「$utterance」"), "どの機器か分かりませんでした")
            is ParseResult.NoAction ->
                Feedback(false, listOf(r.target.name, "操作が分かりません"), "${r.target.name}をどうしますか")
            is ParseResult.Ambiguous -> {
                val names = r.candidates.take(3).map { it.name }
                Feedback(false, listOf("候補が複数あります") + names, "どれですか。" + names.joinToString("、"))
            }
        }
}

package com.glassbot.app.glasses

import com.glassbot.core.Feedback

/**
 * グラスとの入出力をまとめた抽象。
 * アプリ本体はこのインターフェースだけを使うので、Rokid SDK の差し替えや
 * SDK なし（スマホ単体）での動作確認が簡単にできる。
 */
interface GlassesBridge {
    /** グラス側で「話しかけ開始」の操作（タッチパッドのタップ等）が行われたときに呼ばれる。 */
    var onListenRequested: (() -> Unit)?

    fun connect()
    fun disconnect()

    /** 視界に数行のカードを表示する（緑単色ディスプレイ前提で短く）。 */
    fun showCard(lines: List<String>, success: Boolean)

    /** 「聞き取り中…」などの一時表示。 */
    fun showListening(partial: String?)

    /** グラスのスピーカーで読み上げる（未対応ならスマホ側TTSで代替）。 */
    fun speak(text: String)

    val isConnected: Boolean

    companion object {
        /** HUD に収まるように各行を切り詰める。 */
        fun fit(lines: List<String>, maxLines: Int = 4, maxChars: Int = 16): List<String> =
            lines.take(maxLines).map { if (it.length > maxChars) it.take(maxChars - 1) + "…" else it }

        fun Feedback.toHud(): List<String> = fit(lines)
    }
}

package com.glassbot.app.glasses

import android.content.Context
import android.speech.tts.TextToSpeech
import java.util.Locale

/**
 * グラスなしで動作確認するための実装。
 * 表示はアプリ画面の「HUDプレビュー」に出し、読み上げはスマホのTTSで行う。
 * グラスを Bluetooth ヘッドセットとして接続していれば、音声はグラスから再生される。
 */
class PhoneOnlyBridge(
    context: Context,
    private val render: (lines: List<String>, success: Boolean) -> Unit,
) : GlassesBridge {

    override var onListenRequested: (() -> Unit)? = null
    override val isConnected = true

    private var ttsReady = false
    private val tts = TextToSpeech(context.applicationContext) { status ->
        ttsReady = status == TextToSpeech.SUCCESS
    }.apply { language = Locale.JAPAN }

    override fun connect() = Unit

    override fun disconnect() {
        tts.shutdown()
    }

    override fun showCard(lines: List<String>, success: Boolean) =
        render(GlassesBridge.fit(lines), success)

    override fun showListening(partial: String?) =
        render(listOf("🎤 聞き取り中", partial ?: ""), true)

    override fun speak(text: String) {
        if (ttsReady) tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "glassbot")
    }
}

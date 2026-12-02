package com.glassbot.app.glasses

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Rokid AI Glasses 用の実装（CXR-M SDK 経由）。
 *
 * ⚠️ CXR-M SDK の正確なクラス名・メソッド名は SDK のバージョンで変わるため、
 *    ここでは「どこで何を呼ぶか」だけを TODO として残している。
 *    Rokid 開発者サイトのドキュメントとサンプル（RokidDemo）を見ながら埋めること。
 *
 * 統合の流れ:
 *   1. app/build.gradle.kts で CXR-M SDK の依存を有効化
 *   2. connect(): Bluetooth でグラスを探索・接続（SDK の接続 API）
 *   3. showCard(): カスタムビュー（JSON で画面レイアウトを定義）を開く / 更新する
 *   4. グラスのタッチパッド操作 or 独自ウェイクワードのイベントを購読して onListenRequested を呼ぶ
 *   5. speak(): グラス側 TTS が使えればそれを、なければ fallback を使う
 */
class RokidCxrBridge(
    context: Context,
    /** SDK の TTS が使えない場合の代替（PhoneOnlyBridge を渡す） */
    private val fallback: GlassesBridge,
) : GlassesBridge {

    private val appContext = context.applicationContext
    override var onListenRequested: (() -> Unit)? = null

    @Volatile
    override var isConnected = false
        private set

    private var viewOpened = false

    override fun connect() {
        // TODO(CXR-M): Bluetooth 権限確認 → グラス探索 → 接続。
        //   接続成功コールバックで isConnected = true にする。
        //   キー/タッチ操作イベントのリスナーを登録し、その中で onListenRequested?.invoke() を呼ぶ。
    }

    override fun disconnect() {
        // TODO(CXR-M): カスタムビューを閉じて切断する。
        isConnected = false
        viewOpened = false
    }

    override fun showCard(lines: List<String>, success: Boolean) {
        if (!isConnected) return fallback.showCard(lines, success)
        val json = buildCardJson(GlassesBridge.fit(lines), success)
        if (!viewOpened) {
            // TODO(CXR-M): カスタムビューを json で開く
            viewOpened = true
        } else {
            // TODO(CXR-M): カスタムビューを json で更新する
        }
        fallback.showCard(lines, success) // スマホ画面のプレビューも更新
    }

    override fun showListening(partial: String?) =
        showCard(listOf("● 聞き取り中", partial ?: ""), true)

    override fun speak(text: String) {
        // TODO(CXR-M): グラス側 TTS API があればそちらを使う
        fallback.speak(text)
    }

    /**
     * カスタムビュー用の JSON。
     * スキーマは SDK ドキュメントの「カスタムビュー」の仕様に合わせて調整すること。
     * ここでは縦並びのテキスト行という最小構成を想定している。
     */
    internal fun buildCardJson(lines: List<String>, success: Boolean): String {
        val children = JSONArray()
        lines.forEachIndexed { i, line ->
            children.put(
                JSONObject()
                    .put("type", "TextView")
                    .put("props", JSONObject()
                        .put("id", "line$i")
                        .put("text", line)
                        .put("textSize", if (i == 0) "18sp" else "16sp")
                        .put("textColor", if (success || i == 0) "#FF00FF00" else "#FF80FF80")
                    )
            )
        }
        return JSONObject()
            .put("type", "LinearLayout")
            .put("props", JSONObject()
                .put("layout_width", "match_parent")
                .put("layout_height", "match_parent")
                .put("orientation", "vertical")
                .put("gravity", "center")
            )
            .put("children", children)
            .toString()
    }
}

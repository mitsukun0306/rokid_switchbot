package com.glassbot.app

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.glassbot.app.glasses.GlassesBridge
import com.glassbot.app.glasses.PhoneOnlyBridge
import com.glassbot.app.glasses.RokidCxrBridge
import com.glassbot.core.GlassBot
import com.glassbot.core.Pairing
import com.glassbot.core.SwitchBotClient
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * スマホ側のコンパニオンアプリ。
 *  - SwitchBot のトークン/シークレット設定
 *  - デバイス一覧の取得
 *  - 音声認識 → SwitchBot 操作 → グラスに結果表示
 */
class MainActivity : AppCompatActivity() {

    private val prefs by lazy { getSharedPreferences("glassbot", MODE_PRIVATE) }

    private lateinit var tokenInput: EditText
    private lateinit var secretInput: EditText
    private lateinit var hudPreview: TextView
    private lateinit var log: TextView

    private var bot: GlassBot? = null
    private lateinit var glasses: GlassesBridge
    private lateinit var voice: VoiceInput

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(buildUi())

        val phone = PhoneOnlyBridge(this) { lines, ok -> runOnUiThread { renderHud(lines, ok) } }
        // CXR-M SDK を統合したら USE_ROKID_SDK を true にする
        glasses = if (USE_ROKID_SDK) RokidCxrBridge(this, phone) else phone
        glasses.onListenRequested = { runOnUiThread { startListening() } }
        glasses.connect()

        voice = VoiceInput(
            this,
            onPartial = { glasses.showListening(it) },
            onResult = { handleUtterance(it) },
            onError = { msg -> glasses.showCard(listOf("音声", msg), false) },
        )

        if (tokenInput.text.isNotBlank() && secretInput.text.isNotBlank()) loadDevices()
    }

    override fun onDestroy() {
        voice.destroy()
        glasses.disconnect()
        super.onDestroy()
    }

    private fun loadDevices() {
        val token = tokenInput.text.toString().trim()
        val secret = secretInput.text.toString().trim()
        if (token.isEmpty() || secret.isEmpty()) {
            toast("トークンとシークレットを入力してください"); return
        }
        prefs.edit().putString(KEY_TOKEN, token).putString(KEY_SECRET, secret).apply()

        val newBot = GlassBot(SwitchBotClient(token, secret))
        lifecycleScope.launch {
            appendLog("デバイスを取得中…")
            val result = withContext(Dispatchers.IO) { runCatching { newBot.refresh() } }
            result.onSuccess { targets ->
                bot = newBot
                appendLog("✅ ${targets.size}件のデバイス/シーンを読み込みました")
                targets.groupBy { it.kind }.forEach { (kind, list) ->
                    appendLog("  [${kind.label}] " + list.joinToString(" / ") { it.name })
                }
                glasses.showCard(listOf("SwitchBot", "${targets.size}件 準備OK"), true)
            }.onFailure { appendLog("❌ ${it.message}") }
        }
    }

    private fun startListening() {
        if (bot == null) {
            toast("先にデバイスを読み込んでください"); return
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.RECORD_AUDIO), REQ_MIC)
            return
        }
        glasses.showListening(null)
        voice.start()
    }

    private fun handleUtterance(text: String) {
        val b = bot ?: return
        appendLog("🎤 $text")
        lifecycleScope.launch {
            val fb = withContext(Dispatchers.IO) { b.handle(text) }
            glasses.showCard(fb.lines, fb.success)
            glasses.speak(fb.speech)
            appendLog((if (fb.success) "✅ " else "⚠️ ") + fb.lines.joinToString(" "))
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_MIC && grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) startListening()
    }

    // ---------- UI（XML なしの最小構成） ----------

    private fun buildUi(): ScrollView {
        val pad = (16 * resources.displayMetrics.density).toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }

        tokenInput = EditText(this).apply {
            hint = "SwitchBot トークン"
            setText(prefs.getString(KEY_TOKEN, ""))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        secretInput = EditText(this).apply {
            hint = "SwitchBot シークレット"
            setText(prefs.getString(KEY_SECRET, ""))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        val loadBtn = Button(this).apply { text = "デバイスを読み込む"; setOnClickListener { loadDevices() } }
        val qrBtn = Button(this).apply { text = "👓 グラス用QRを表示"; setOnClickListener { showGlassesQr() } }

        hudPreview = TextView(this).apply {
            text = "（グラス表示プレビュー）"
            setBackgroundColor(Color.BLACK)
            setTextColor(HUD_GREEN)
            typeface = Typeface.MONOSPACE
            textSize = 20f
            gravity = Gravity.CENTER
            minLines = 4
            setPadding(pad, pad, pad, pad)
        }
        val micBtn = Button(this).apply {
            text = "🎤 話しかける"
            textSize = 18f
            setOnClickListener { startListening() }
        }

        val testInput = EditText(this).apply { hint = "テキストで試す（例: リビングの電気つけて）" }
        val testBtn = Button(this).apply {
            text = "送信"
            setOnClickListener {
                val t = testInput.text.toString()
                if (t.isNotBlank() && bot != null) handleUtterance(t) else toast("デバイス未読み込み、または入力が空です")
            }
        }

        log = TextView(this).apply { textSize = 12f; setPadding(0, pad, 0, 0) }

        listOf(tokenInput, secretInput, loadBtn, qrBtn, hudPreview, micBtn, testInput, testBtn, log).forEach(root::addView)
        return ScrollView(this).apply { addView(root) }
    }

    /** グラス版アプリにトークン/シークレットを渡す QR を表示する。 */
    private fun showGlassesQr() {
        val token = tokenInput.text.toString().trim()
        val secret = secretInput.text.toString().trim()
        if (token.isEmpty() || secret.isEmpty()) {
            toast("トークンとシークレットを入力してください"); return
        }
        val size = 800
        val matrix = QRCodeWriter().encode(
            Pairing.encode(Pairing.Credentials(token, secret)), BarcodeFormat.QR_CODE, size, size,
            mapOf(EncodeHintType.MARGIN to 2),
        )
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.RGB_565)
        for (x in 0 until size) for (y in 0 until size) {
            bmp.setPixel(x, y, if (matrix[x, y]) Color.BLACK else Color.WHITE)
        }
        // QR が読み取りやすいよう画面を最大の明るさにする
        val lp = window.attributes
        val oldBrightness = lp.screenBrightness
        window.attributes = lp.apply { screenBrightness = 1f }
        AlertDialog.Builder(this)
            .setTitle("グラスでこのQRを見てください")
            .setMessage("トークンを含むので、他人に見せないでください")
            .setView(ImageView(this).apply { setImageBitmap(bmp); adjustViewBounds = true })
            .setPositiveButton("閉じる", null)
            .setOnDismissListener { window.attributes = window.attributes.apply { screenBrightness = oldBrightness } }
            .show()
    }

    private fun renderHud(lines: List<String>, success: Boolean) {
        hudPreview.text = lines.joinToString("\n")
        hudPreview.setTextColor(if (success) HUD_GREEN else HUD_DIM)
    }

    private fun appendLog(line: String) = runOnUiThread { log.append(line + "\n") }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    companion object {
        private const val USE_ROKID_SDK = false
        private const val REQ_MIC = 1
        private const val KEY_TOKEN = "token"
        private const val KEY_SECRET = "secret"
        private val HUD_GREEN = Color.rgb(0, 255, 90)
        private val HUD_DIM = Color.rgb(120, 200, 120)
    }
}

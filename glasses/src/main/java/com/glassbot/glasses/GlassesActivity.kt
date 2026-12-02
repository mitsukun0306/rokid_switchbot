package com.glassbot.glasses

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.view.GestureDetector
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.glassbot.core.Action
import com.glassbot.core.Feedback
import com.glassbot.core.GlassBot
import com.glassbot.core.MenuActions
import com.glassbot.core.MenuItem
import com.glassbot.core.SwitchBotClient
import com.glassbot.core.Target
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.abs

/**
 * Rokid Glasses 本体で動く GlassBot。
 *
 * 操作:
 *   タッチパッドを前後にスワイプ（または十字キー）… 項目を移動
 *   タップ（または決定キー）………………………… 選択
 *   長押し ………………………………………………… 音声で操作（グラスで音声認識が使える場合）
 *   戻る ………………………………………………… 一覧へ戻る
 */
class GlassesActivity : AppCompatActivity() {

    private sealed interface Screen {
        data object Devices : Screen
        data class Actions(val target: Target, val items: List<MenuItem>) : Screen
        data class Message(val lines: List<String>) : Screen
    }

    private val prefs by lazy { getSharedPreferences("glassbot", MODE_PRIVATE) }

    private lateinit var header: TextView
    private lateinit var list: LinearLayout
    private lateinit var footer: TextView

    private var bot: GlassBot? = null
    private var devices: List<Target> = emptyList()
    private var screen: Screen = Screen.Message(listOf("起動中…"))
    private var index = 0
    private var lastKey = "-"
    private var messageJob: Job? = null

    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var recognizer: SpeechRecognizer? = null

    private val scanLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (hasCredentials()) loadDevices() else showSetupNeeded()
    }

    private val micPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startVoice() else flash(listOf("マイクの権限がありません"), false)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContentView(buildUi())

        tts = TextToSpeech(this) { ttsReady = it == TextToSpeech.SUCCESS }.apply { language = Locale.JAPAN }

        if (hasCredentials()) loadDevices() else showSetupNeeded()
    }

    override fun onDestroy() {
        tts?.shutdown()
        recognizer?.destroy()
        super.onDestroy()
    }

    // ---------- データ ----------

    private fun hasCredentials() =
        !prefs.getString(KEY_TOKEN, null).isNullOrBlank() && !prefs.getString(KEY_SECRET, null).isNullOrBlank()

    private fun showSetupNeeded() {
        screen = Screen.Message(listOf("初期設定", "スマホのGlassBotで", "「グラス用QR」を表示", "タップでQR読み取り"))
        render()
    }

    private fun loadDevices() {
        val b = GlassBot(SwitchBotClient(prefs.getString(KEY_TOKEN, "")!!, prefs.getString(KEY_SECRET, "")!!))
        screen = Screen.Message(listOf("SwitchBot", "読み込み中…"))
        render()
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { b.refresh() } }
            result.onSuccess { targets ->
                bot = b
                devices = MenuActions.sortForMenu(targets)
                screen = Screen.Devices
                index = 0
                render()
            }.onFailure { e ->
                screen = Screen.Message(listOf("読み込み失敗", (e.message ?: "").take(16), "Wi-Fiを確認", "タップで再試行"))
                render()
            }
        }
    }

    // ---------- 操作 ----------

    private fun move(delta: Int) {
        val size = when (val s = screen) {
            Screen.Devices -> devices.size
            is Screen.Actions -> s.items.size
            is Screen.Message -> 0
        }
        if (size == 0) return
        index = (index + delta).mod(size)
        render()
    }

    private fun select() {
        when (val s = screen) {
            Screen.Devices -> devices.getOrNull(index)?.let { t ->
                val items = MenuActions.actionsFor(t)
                // シーンは選んだら即実行
                if (t.kind == Target.Kind.SCENE) execute(t, Action.Run)
                else { screen = Screen.Actions(t, items); index = 0; render() }
            }
            is Screen.Actions -> s.items.getOrNull(index)?.let { execute(s.target, it.action) }
            is Screen.Message -> when {
                !hasCredentials() -> scanLauncher.launch(Intent(this, ScanActivity::class.java))
                bot == null -> loadDevices()
                else -> back()
            }
        }
    }

    private fun back(): Boolean = when (screen) {
        is Screen.Actions, is Screen.Message -> {
            if (bot != null) {
                messageJob?.cancel()
                screen = Screen.Devices
                index = index.coerceAtMost((devices.size - 1).coerceAtLeast(0))
                render()
                true
            } else false
        }
        Screen.Devices -> false
    }

    private fun execute(t: Target, a: Action) {
        val b = bot ?: return
        flash(listOf(t.name, "送信中…"), true, autoBack = false)
        lifecycleScope.launch {
            val fb = withContext(Dispatchers.IO) { b.run(t, a) }
            showFeedback(fb)
        }
    }

    private fun showFeedback(fb: Feedback) {
        flash(fb.lines, fb.success)
        if (ttsReady) tts?.speak(fb.speech, TextToSpeech.QUEUE_FLUSH, null, "glassbot")
    }

    /** 結果を数秒表示してから一覧へ戻る。 */
    private fun flash(lines: List<String>, success: Boolean, autoBack: Boolean = true) {
        messageJob?.cancel()
        screen = Screen.Message(lines)
        render(dim = !success)
        if (autoBack && bot != null) {
            messageJob = lifecycleScope.launch {
                delay(if (success) 2500 else 4000)
                screen = Screen.Devices
                render()
            }
        }
    }

    // ---------- 音声（使える場合のみ） ----------

    private fun startVoice() {
        val b = bot ?: return
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            flash(listOf("音声認識は", "このグラスでは", "使えません"), false); return
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            micPermission.launch(Manifest.permission.RECORD_AUDIO); return
        }
        flash(listOf("● 聞き取り中"), true, autoBack = false)
        val r = recognizer ?: SpeechRecognizer.createSpeechRecognizer(this).also { recognizer = it }
        r.setRecognitionListener(object : android.speech.RecognitionListener {
            override fun onResults(results: Bundle) {
                val text = results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                if (text.isNullOrBlank()) { flash(listOf("聞き取れませんでした"), false); return }
                flash(listOf("「$text」", "送信中…"), true, autoBack = false)
                lifecycleScope.launch { showFeedback(withContext(Dispatchers.IO) { b.handle(text) }) }
            }
            override fun onError(error: Int) = flash(listOf("聞き取れませんでした", "($error)"), false)
            override fun onReadyForSpeech(params: Bundle?) = Unit
            override fun onBeginningOfSpeech() = Unit
            override fun onRmsChanged(rmsdB: Float) = Unit
            override fun onBufferReceived(buffer: ByteArray?) = Unit
            override fun onEndOfSpeech() = Unit
            override fun onPartialResults(partialResults: Bundle?) = Unit
            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        })
        r.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ja-JP")
        })
    }

    // ---------- 入力（キー + タッチ） ----------

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        lastKey = KeyEvent.keyCodeToString(keyCode).removePrefix("KEYCODE_")
        val handled = when (keyCode) {
            KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_TAB,
            KeyEvent.KEYCODE_PAGE_DOWN, KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_MEDIA_NEXT -> { move(1); true }
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_LEFT,
            KeyEvent.KEYCODE_PAGE_UP, KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_MEDIA_PREVIOUS -> { move(-1); true }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER,
            KeyEvent.KEYCODE_SPACE, KeyEvent.KEYCODE_BUTTON_A -> {
                if (event.repeatCount == 0) select(); true
            }
            KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE -> back()
            else -> false
        }
        if (!handled) renderFooter()
        return handled || super.onKeyDown(keyCode, event)
    }

    override fun onKeyLongPress(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER) { startVoice(); return true }
        return super.onKeyLongPress(keyCode, event)
    }

    private val gestures by lazy {
        GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent) = true
            override fun onSingleTapUp(e: MotionEvent): Boolean { lastKey = "TAP"; select(); return true }
            override fun onLongPress(e: MotionEvent) { lastKey = "LONG"; startVoice() }
            override fun onFling(e1: MotionEvent?, e2: MotionEvent, vx: Float, vy: Float): Boolean {
                // 縦横どちらのスワイプでも「前へ / 次へ」として扱う
                val v = if (abs(vx) > abs(vy)) vx else vy
                lastKey = if (v > 0) "SWIPE+" else "SWIPE-"
                move(if (v > 0) 1 else -1)
                return true
            }
        })
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean = gestures.onTouchEvent(ev) || super.dispatchTouchEvent(ev)

    override fun onGenericMotionEvent(event: MotionEvent): Boolean = gestures.onTouchEvent(event) || super.onGenericMotionEvent(event)

    // ---------- 表示（黒背景 + 緑文字。グラスでは黒は透明に見える） ----------

    private fun buildUi(): LinearLayout {
        val pad = dp(16)
        header = text(20f, bold = true)
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_VERTICAL }
        footer = text(12f).apply { setTextColor(DIM) }
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.BLACK)
            setPadding(pad, pad, pad, pad)
            addView(header)
            addView(list, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
            addView(footer)
        }
    }

    private fun render(dim: Boolean = false) {
        list.removeAllViews()
        when (val s = screen) {
            Screen.Devices -> {
                header.text = "SwitchBot  ${index + 1}/${devices.size}"
                if (devices.isEmpty()) list.addView(text(18f).apply { text = "操作できる機器がありません" })
                window(devices.map { "${icon(it)} ${it.name}" })
            }
            is Screen.Actions -> {
                header.text = s.target.name
                window(s.items.map { it.label })
            }
            is Screen.Message -> {
                header.text = ""
                s.lines.forEachIndexed { i, line ->
                    list.addView(text(if (i == 0) 24f else 20f, bold = i == 0).apply {
                        text = line
                        setTextColor(if (dim) DIM else GREEN)
                    })
                }
            }
        }
        renderFooter()
    }

    /** 選択中の項目を中心に最大5行だけ表示する。 */
    private fun window(labels: List<String>) {
        if (labels.isEmpty()) return
        val start = (index - 2).coerceIn(0, (labels.size - 5).coerceAtLeast(0))
        labels.drop(start).take(5).forEachIndexed { i, label ->
            val selected = start + i == index
            list.addView(text(20f, bold = selected).apply {
                text = (if (selected) "▶ " else "   ") + label
                setTextColor(if (selected) GREEN else DIM)
            })
        }
    }

    private fun renderFooter() {
        val hint = when (screen) {
            Screen.Devices -> "スワイプ:移動 タップ:選択 長押し:音声"
            is Screen.Actions -> "タップ:実行 戻る:一覧"
            is Screen.Message -> ""
        }
        footer.text = "$hint   [入力: $lastKey]"
    }

    private fun icon(t: Target) = when (t.kind) {
        Target.Kind.SCENE -> "★"
        Target.Kind.LIGHT -> "○"
        Target.Kind.AIR_CONDITIONER -> "❄"
        Target.Kind.CURTAIN -> "≡"
        Target.Kind.LOCK -> "■"
        else -> "・"
    }

    private fun text(size: Float, bold: Boolean = false) = TextView(this).apply {
        textSize = size
        setTextColor(GREEN)
        typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        isSingleLine = true
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    companion object {
        const val KEY_TOKEN = "token"
        const val KEY_SECRET = "secret"
        private val GREEN = Color.rgb(0, 255, 90)
        private val DIM = Color.rgb(0, 140, 50)
    }
}

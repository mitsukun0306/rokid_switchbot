package com.glassbot.glasses

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.KeyEvent
import android.view.WindowManager
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import com.glassbot.core.Pairing
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.HybridBinarizer
import java.util.concurrent.Executors

/**
 * グラスのカメラで、スマホの GlassBot が表示した QR を読み取り、
 * トークン/シークレットを保存する（グラスで文字入力しなくて済むように）。
 */
class ScanActivity : AppCompatActivity() {

    private lateinit var message: TextView
    private val analyzerExecutor = Executors.newSingleThreadExecutor()
    @Volatile private var done = false

    private val reader = MultiFormatReader().apply {
        setHints(mapOf(
            DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
            DecodeHintType.TRY_HARDER to true,
        ))
    }

    private val cameraPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startCamera() else show("カメラの権限がありません")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        message = TextView(this).apply {
            setBackgroundColor(Color.BLACK)
            setTextColor(Color.rgb(0, 255, 90))
            textSize = 22f
            gravity = Gravity.CENTER
        }
        setContentView(message)
        show("スマホのQRコードを\n正面から見てください\n\n(戻る: キャンセル)")

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            startCamera()
        } else {
            cameraPermission.launch(Manifest.permission.CAMERA)
        }
    }

    override fun onDestroy() {
        analyzerExecutor.shutdown()
        super.onDestroy()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BACK) { finish(); return true }
        return super.onKeyDown(keyCode, event)
    }

    private fun startCamera() {
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            try {
                val provider = future.get()
                val selector = listOf(CameraSelector.DEFAULT_BACK_CAMERA, CameraSelector.DEFAULT_FRONT_CAMERA)
                    .firstOrNull { runCatching { provider.hasCamera(it) }.getOrDefault(false) }
                    ?: return@addListener show("カメラが見つかりません")

                val analysis = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()
                analysis.setAnalyzer(analyzerExecutor) { image ->
                    val text = image.use { decode(it) }
                    if (text != null && !done) runOnUiThread { onDecoded(text) }
                }
                provider.unbindAll()
                provider.bindToLifecycle(this, selector, analysis)
            } catch (e: Exception) {
                show("カメラを起動できません\n${e.message?.take(30)}")
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun decode(image: ImageProxy): String? {
        val plane = image.planes[0] // Y（輝度）面だけで十分
        val buffer = plane.buffer
        val data = ByteArray(buffer.remaining()).also { buffer.get(it) }
        val source = PlanarYUVLuminanceSource(
            data, plane.rowStride, image.height, 0, 0, image.width, image.height, false,
        )
        return try {
            reader.decodeWithState(BinaryBitmap(HybridBinarizer(source))).text
        } catch (e: ReaderException) {
            null
        } finally {
            reader.reset()
        }
    }

    private fun onDecoded(text: String) {
        val creds = Pairing.decode(text)
        if (creds == null) {
            show("GlassBot用のQRでは\nありません")
            return
        }
        done = true
        getSharedPreferences("glassbot", MODE_PRIVATE).edit()
            .putString(GlassesActivity.KEY_TOKEN, creds.token)
            .putString(GlassesActivity.KEY_SECRET, creds.secret)
            .apply()
        show("✔ 設定しました")
        message.postDelayed({ setResult(RESULT_OK); finish() }, 1200)
    }

    private fun show(text: String) = runOnUiThread { message.text = text }
}

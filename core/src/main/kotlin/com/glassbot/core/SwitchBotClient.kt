package com.glassbot.core

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Base64
import java.util.UUID
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

// ---------- API モデル（SwitchBot API v1.1） ----------

@Serializable
data class ApiResponse<T>(
    val statusCode: Int,
    val message: String = "",
    val body: T? = null,
)

@Serializable
data class DeviceListBody(
    val deviceList: List<PhysicalDevice> = emptyList(),
    val infraredRemoteList: List<InfraredRemote> = emptyList(),
)

@Serializable
data class PhysicalDevice(
    val deviceId: String,
    val deviceName: String,
    val deviceType: String = "",
    val hubDeviceId: String? = null,
)

@Serializable
data class InfraredRemote(
    val deviceId: String,
    val deviceName: String,
    val remoteType: String = "",
    val hubDeviceId: String? = null,
)

@Serializable
data class SceneInfo(
    val sceneId: String,
    val sceneName: String,
)

@Serializable
data class CommandRequest(
    val command: String,
    val parameter: String = "default",
    val commandType: String = "command",
)

class SwitchBotException(message: String, val statusCode: Int? = null) : Exception(message)

// ---------- HTTP 抽象（テストで差し替え可能にする） ----------

data class HttpResponse(val code: Int, val body: String)

fun interface HttpTransport {
    fun execute(method: String, url: String, headers: Map<String, String>, body: String?): HttpResponse
}

/** Android / JVM どちらでも動く標準ライブラリだけの実装。 */
class UrlConnectionTransport(private val timeoutMs: Int = 10_000) : HttpTransport {
    override fun execute(method: String, url: String, headers: Map<String, String>, body: String?): HttpResponse {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = method
            conn.connectTimeout = timeoutMs
            conn.readTimeout = timeoutMs
            headers.forEach { (k, v) -> conn.setRequestProperty(k, v) }
            if (body != null) {
                conn.doOutput = true
                conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
            return HttpResponse(code, text)
        } finally {
            conn.disconnect()
        }
    }
}

// ---------- クライアント本体 ----------

/**
 * SwitchBot Cloud API v1.1 クライアント。
 * トークンとシークレットは SwitchBot アプリ → プロフィール → 設定 →「アプリバージョン」を10回タップ →「開発者向けオプション」で取得。
 */
class SwitchBotClient(
    private val token: String,
    private val secret: String,
    private val baseUrl: String = "https://api.switch-bot.com/v1.1",
    private val http: HttpTransport = UrlConnectionTransport(),
    private val clock: () -> Long = System::currentTimeMillis,
    private val nonce: () -> String = { UUID.randomUUID().toString() },
) {
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false; encodeDefaults = true }

    fun getDevices(): DeviceListBody =
        request("GET", "/devices", null, DeviceListBody.serializer())

    fun getStatus(deviceId: String): JsonObject =
        request("GET", "/devices/$deviceId/status", null, JsonObject.serializer())

    fun sendCommand(deviceId: String, command: CommandRequest) {
        request(
            "POST", "/devices/$deviceId/commands",
            json.encodeToString(CommandRequest.serializer(), command),
            JsonElement.serializer(),
        )
    }

    fun getScenes(): List<SceneInfo> =
        request("GET", "/scenes", null, ListSerializer(SceneInfo.serializer()))

    fun executeScene(sceneId: String) {
        request("POST", "/scenes/$sceneId/execute", null, JsonElement.serializer())
    }

    /** デバイスとシーンをまとめて音声操作用のターゲット一覧に変換する。 */
    fun loadTargets(): List<Target> {
        val devices = getDevices()
        val scenes = runCatching { getScenes() }.getOrDefault(emptyList())
        return devices.deviceList.map { Target.fromPhysical(it) } +
            devices.infraredRemoteList.map { Target.fromInfrared(it) } +
            scenes.map { Target.fromScene(it) }
    }

    internal fun authHeaders(): Map<String, String> {
        val t = clock().toString()
        val n = nonce()
        return mapOf(
            "Authorization" to token,
            "sign" to sign(token, secret, t, n),
            "t" to t,
            "nonce" to n,
            "Content-Type" to "application/json; charset=utf8",
        )
    }

    private fun <T> request(method: String, path: String, body: String?, serializer: KSerializer<T>): T {
        val res = http.execute(method, baseUrl + path, authHeaders(), body)
        if (res.code == 401) throw SwitchBotException("認証エラー: トークン/シークレットを確認してください", 401)
        if (res.code == 429) throw SwitchBotException("API呼び出し上限（1日10,000回）に達しました", 429)
        if (res.code !in 200..299) throw SwitchBotException("HTTP ${res.code}: ${res.body.take(200)}", res.code)

        val parsed = json.decodeFromString(ApiResponse.serializer(serializer), res.body)
        if (parsed.statusCode != 100) {
            throw SwitchBotException(describeStatus(parsed.statusCode, parsed.message), parsed.statusCode)
        }
        @Suppress("UNCHECKED_CAST")
        return parsed.body ?: (json.decodeFromString(serializer, "{}") as T)
    }

    companion object {
        fun sign(token: String, secret: String, t: String, nonce: String): String {
            val mac = Mac.getInstance("HmacSHA256")
            mac.init(SecretKeySpec(secret.toByteArray(Charsets.UTF_8), "HmacSHA256"))
            val digest = mac.doFinal((token + t + nonce).toByteArray(Charsets.UTF_8))
            return Base64.getEncoder().encodeToString(digest)
        }

        fun describeStatus(code: Int, message: String): String = when (code) {
            151 -> "このデバイスはその操作に対応していません"
            152 -> "デバイスが見つかりません"
            160 -> "このコマンドには対応していません"
            161 -> "デバイスがオフラインです"
            171 -> "ハブがオフラインです"
            190 -> "デバイス内部エラー（パラメータを確認してください）"
            else -> "SwitchBotエラー $code: $message"
        }
    }
}

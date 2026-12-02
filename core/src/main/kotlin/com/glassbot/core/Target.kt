package com.glassbot.core

/** 音声操作の対象になるもの（物理デバイス・赤外線リモコン・シーン）。 */
data class Target(
    val id: String,
    val name: String,
    val kind: Kind,
    val source: Source,
    val rawType: String,
    /** ユーザーが追加した呼び名（例: 「電気」→ リビングのシーリングライト）。 */
    val aliases: List<String> = emptyList(),
) {
    enum class Source { PHYSICAL, INFRARED, SCENE }

    enum class Kind(val label: String) {
        LIGHT("照明"),
        AIR_CONDITIONER("エアコン"),
        CURTAIN("カーテン"),
        PLUG("プラグ"),
        BOT("ボット"),
        TV("テレビ"),
        FAN("扇風機"),
        HUMIDIFIER("加湿器"),
        LOCK("ロック"),
        SENSOR("センサー"),
        SCENE("シーン"),
        OTHER("その他"),
    }

    companion object {
        fun fromPhysical(d: PhysicalDevice) =
            Target(d.deviceId, d.deviceName, kindOf(d.deviceType), Source.PHYSICAL, d.deviceType)

        fun fromInfrared(d: InfraredRemote) =
            Target(d.deviceId, d.deviceName, kindOf(d.remoteType), Source.INFRARED, d.remoteType)

        fun fromScene(s: SceneInfo) =
            Target(s.sceneId, s.sceneName, Kind.SCENE, Source.SCENE, "Scene")

        /** SwitchBot の deviceType / remoteType 文字列から種類を推定する。 */
        fun kindOf(type: String): Kind {
            val t = type.lowercase().removePrefix("diy ")
            return when {
                "air conditioner" in t -> Kind.AIR_CONDITIONER
                "light" in t || "bulb" in t -> Kind.LIGHT
                "curtain" in t || "blind" in t || "shade" in t -> Kind.CURTAIN
                "lock" in t -> Kind.LOCK
                "plug" in t -> Kind.PLUG
                t == "bot" -> Kind.BOT
                "tv" in t || "set top box" in t || "projector" in t -> Kind.TV
                "fan" in t || "air purifier" in t -> Kind.FAN
                "humidifier" in t -> Kind.HUMIDIFIER
                "meter" in t || "sensor" in t || "hub" in t -> Kind.SENSOR
                else -> Kind.OTHER
            }
        }
    }
}

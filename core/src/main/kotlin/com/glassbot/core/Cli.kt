package com.glassbot.core

import kotlin.system.exitProcess

/**
 * PC から SwitchBot 連携を試すための CLI。
 *
 *   export SWITCHBOT_TOKEN=... SWITCHBOT_SECRET=...
 *   gradle :core:run --args="devices"
 *   gradle :core:run --args="say リビングの電気つけて"
 *   gradle :core:run --args="say --dry-run エアコン冷房25度"
 */
fun main(args: Array<String>) {
    val token = System.getenv("SWITCHBOT_TOKEN")
    val secret = System.getenv("SWITCHBOT_SECRET")
    if (token.isNullOrBlank() || secret.isNullOrBlank()) {
        System.err.println("環境変数 SWITCHBOT_TOKEN と SWITCHBOT_SECRET を設定してください")
        exitProcess(1)
    }
    val bot = GlassBot(SwitchBotClient(token, secret))

    when (args.firstOrNull()) {
        "devices" -> bot.refresh().groupBy { it.kind }.forEach { (kind, list) ->
            println("[${kind.label}]")
            list.forEach { println("  ${it.name}  (${it.rawType}, ${it.id})") }
        }
        "say" -> {
            val dry = args.getOrNull(1) == "--dry-run"
            val text = args.drop(if (dry) 2 else 1).joinToString(" ")
            bot.refresh()
            val fb = bot.handle(text, dryRun = dry)
            println("┌──────── HUD ────────")
            fb.lines.forEach { println("│ $it") }
            println("└─────────────────────")
            println("🔊 ${fb.speech}")
            if (!fb.success) exitProcess(2)
        }
        else -> {
            println("使い方: devices | say [--dry-run] <発話>")
            exitProcess(1)
        }
    }
}

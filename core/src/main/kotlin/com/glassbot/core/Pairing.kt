package com.glassbot.core

/** スマホ→グラスへ QR コードでトークン/シークレットを渡すための形式。 */
object Pairing {
    private const val PREFIX = "glassbot:1"

    data class Credentials(val token: String, val secret: String)

    fun encode(c: Credentials): String = "$PREFIX\n${c.token.trim()}\n${c.secret.trim()}"

    /** GlassBot 用の QR でなければ null。 */
    fun decode(text: String): Credentials? {
        val lines = text.trim().lines().map { it.trim() }
        if (lines.size != 3 || lines[0] != PREFIX) return null
        if (lines[1].isEmpty() || lines[2].isEmpty()) return null
        return Credentials(lines[1], lines[2])
    }
}

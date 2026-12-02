package com.glassbot.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class CoreTest {
    private val targets = listOf(
        Target("L1", "リビング照明", Target.Kind.LIGHT, Target.Source.PHYSICAL, "Ceiling Light"),
        Target("L2", "寝室ライト", Target.Kind.LIGHT, Target.Source.PHYSICAL, "Color Bulb"),
        Target("A1", "エアコン", Target.Kind.AIR_CONDITIONER, Target.Source.INFRARED, "Air Conditioner"),
        Target("C1", "リビングカーテン", Target.Kind.CURTAIN, Target.Source.PHYSICAL, "Curtain3"),
        Target("K1", "玄関", Target.Kind.LOCK, Target.Source.PHYSICAL, "Smart Lock Pro"),
        Target("S1", "おやすみ", Target.Kind.SCENE, Target.Source.SCENE, "Scene"),
    )
    private val parser = VoiceCommandParser(targets)

    private fun ok(text: String): ParsedCommand {
        val r = parser.parse(text)
        assertIs<ParseResult.Success>(r, "parse failed for: $text -> $r")
        return r.command
    }

    @Test fun lightOnOff() {
        assertEquals(ParsedCommand(targets[0], Action.On), ok("リビング照明つけて"))
        assertEquals(ParsedCommand(targets[1], Action.Off), ok("寝室ライト消して"))
        assertEquals(Action.Off, ok("リビング照明をオフ").action)
    }

    @Test fun brightness() {
        assertEquals(Action.Brightness(30), ok("寝室ライト30%").action)
        assertEquals(Action.Brightness(50), ok("寝室ライトの明るさ５０").action) // 全角数字
    }

    @Test fun airConditioner() {
        assertEquals(Action.Climate(25, AcMode.COOL), ok("エアコン冷房25度").action)
        assertEquals(Action.Climate(null, AcMode.HEAT), ok("暖房つけて").action) // 一般名で特定
        assertEquals(Action.Off, ok("エアコン消して").action)
    }

    @Test fun curtainUsesLongestName() {
        // 「リビング」だけでなく「リビングカーテン」に最長一致する
        assertEquals(ParsedCommand(targets[3], Action.Open), ok("リビングカーテン開けて"))
    }

    @Test fun lockAndScene() {
        assertEquals(Action.Lock, ok("玄関ロックして").action)
        assertEquals(Action.Unlock, ok("玄関を開けて").action)
        assertEquals(ParsedCommand(targets[5], Action.Run), ok("おやすみ"))
    }

    @Test fun ambiguousAndUnknown() {
        assertIs<ParseResult.Ambiguous>(parser.parse("電気つけて")) // 照明が2台
        assertIs<ParseResult.NoTarget>(parser.parse("こんにちは"))
        assertIs<ParseResult.NoAction>(parser.parse("リビング照明"))
    }

    @Test fun signatureMatchesReferenceImplementation() {
        // 値は Python の hmac/base64 で独立に計算したもの
        val sign = SwitchBotClient.sign("tok", "sec", "1700000000000", "abc")
        assertEquals(EXPECTED_SIGN, sign)
    }

    @Test fun executorSendsExpectedRequests() {
        val calls = mutableListOf<String>()
        val http = HttpTransport { method, url, headers, body ->
            assertTrue(headers.keys.containsAll(listOf("Authorization", "sign", "t", "nonce")))
            calls += "$method ${url.substringAfter("v1.1")} ${body ?: ""}"
            HttpResponse(200, """{"statusCode":100,"body":{},"message":"success"}""")
        }
        val exec = CommandExecutor(SwitchBotClient("tok", "sec", http = http))

        assertTrue(exec.execute(ParsedCommand(targets[2], Action.Climate(25, AcMode.COOL))).success)
        assertTrue(exec.execute(ParsedCommand(targets[2], Action.Climate(27, null))).success) // モードは前回を引き継ぐ
        assertTrue(exec.execute(ParsedCommand(targets[5], Action.Run)).success)
        val unlock = exec.execute(ParsedCommand(targets[4], Action.Unlock))

        assertEquals(false, unlock.success) // 既定で音声解錠は拒否
        assertEquals(
            listOf(
                """POST /devices/A1/commands {"command":"setAll","parameter":"25,2,1,on","commandType":"command"}""",
                """POST /devices/A1/commands {"command":"setAll","parameter":"27,2,1,on","commandType":"command"}""",
                "POST /scenes/S1/execute ",
            ),
            calls,
        )
    }

    @Test fun apiErrorIsReported() {
        val http = HttpTransport { _, _, _, _ -> HttpResponse(200, """{"statusCode":161,"body":{},"message":"offline"}""") }
        val fb = CommandExecutor(SwitchBotClient("t", "s", http = http)).execute(ParsedCommand(targets[0], Action.On))
        assertEquals(false, fb.success)
        assertEquals("デバイスがオフラインです", fb.speech)
    }

    companion object {
        const val EXPECTED_SIGN = "EbpDdMwP/0yzP+eoJF/QvsF/QYkSSstGBlOa51/DHzU="
    }
}

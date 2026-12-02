package com.glassbot.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PairingTest {
    @Test fun roundTrip() {
        val c = Pairing.Credentials("tok123", "sec456")
        assertEquals(c, Pairing.decode(Pairing.encode(Pairing.Credentials(" tok123 ", "sec456\n"))))
    }

    @Test fun rejectsOtherQrCodes() {
        assertNull(Pairing.decode("https://example.com"))
        assertNull(Pairing.decode("glassbot:1\n\nsec"))
    }
}

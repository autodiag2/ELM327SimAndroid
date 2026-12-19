package com.github.autodiag2.elm327emu.sim.script.engine

import com.github.autodiag2.elm327emu.sim.script.block.misc.EcuAddressKind
import com.github.autodiag2.elm327emu.sim.script.block.misc.EcuRequestAddressContext
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class VehicleResponseFormatterTest {
    private val request = EcuRequestAddressContext(6, EcuAddressKind.CAN_11, 0x7E0, 0x7E8)
    private val payload = byteArrayOf(0x41, 0x0C, 0x12, 0x34)

    private fun format(formatter: VehicleResponseFormatter, data: ByteArray, address: Long? = null): String =
        formatter.format(data, formatter.frame(data), request, address).toString(Charsets.ISO_8859_1)

    @Test
    fun formatsCanWithAndWithoutHeaders() {
        val state = JSONObject("""{"isCan11Bits":true}""")
        assertEquals("410C1234\r\n>", format(VehicleResponseFormatter(6, state, false, false, "\r\n"), payload))
        assertEquals("7E804410C1234\r\n>", format(VehicleResponseFormatter(6, state, false, true, "\r\n"), payload))
        assertEquals("7E9 04 41 0C 12 34\r>", format(VehicleResponseFormatter(6, state, true, true, "\r"), payload, 0x7E9))
    }

    @Test
    fun formatsMultipleFramesAndLegacyChecksum() {
        val multi = byteArrayOf(0x41, 0x0C, 1, 2, 3, 4, 5, 6, 7)
        assertEquals(
            "009\r\n0:410C01020304\r\n1:050607\r\n>",
            format(VehicleResponseFormatter(0, JSONObject("""{"defaultProtocol":6}"""), false, false, "\r\n"), multi)
        )
        val legacyRequest = EcuRequestAddressContext(3, EcuAddressKind.K_LINE, 0x0C, 0xE8)
        val legacy = VehicleResponseFormatter(3, JSONObject(), true, true, "\r")
        assertEquals("41 0C E8 41 0C 12 34 C8\r>", legacy.format(
            payload, legacy.frame(payload), legacyRequest, null
        ).toString(Charsets.ISO_8859_1))
    }
}

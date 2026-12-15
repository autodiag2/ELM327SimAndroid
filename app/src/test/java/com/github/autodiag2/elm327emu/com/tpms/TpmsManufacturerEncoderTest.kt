package com.github.autodiag2.elm327emu.com.tpms

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TpmsManufacturerEncoderTest {

    @Test
    fun zeepinUsesWheelPositionForSensorNumberAndKeepsSensorAddressIndependent() {
        val encoder = ZeepinTp630Encoder()
        val sensorId = byteArrayOf(0x12, 0x34, 0x56)
        val reading = TpmsReading(
            pressurePsi = 34,
            temperatureC = 32,
            batteryPercent = 91,
            statusFlags = 0x20,
            pressureCentiPsi = 3400,
            temperatureCentiC = 3250
        )

        val frame = encoder.encode(reading, sensorId, "RR")
        val manufacturer = frame.advertisingData as TpmsAdvertisingData.ManufacturerData

        assertEquals(ZeepinTp630Encoder.COMPANY_ID, manufacturer.companyId)
        assertEquals(16, manufacturer.payload.size)
        assertEquals(0x83, manufacturer.payload[0].toInt() and 0xff)
        assertArrayEquals(byteArrayOf(0xEA.toByte(), 0xCA.toByte()), manufacturer.payload.copyOfRange(1, 3))
        assertArrayEquals(sensorId, manufacturer.payload.copyOfRange(3, 6))
        assertEquals(234422L, readUInt32Le(manufacturer.payload, 6))
        assertEquals(3250L, readUInt32Le(manufacturer.payload, 10))
        assertEquals(91, manufacturer.payload[14].toInt() and 0xff)
        assertEquals(1, manufacturer.payload[15].toInt() and 0xff)
    }

    @Test
    fun zeepinMapsEachWheelPositionToItsProtocolSensorNumber() {
        val encoder = ZeepinTp630Encoder()
        val reading = TpmsReading(34, 32)
        val expected = mapOf(
            "FL" to 0x80,
            "FR" to 0x81,
            "RL" to 0x82,
            "RR" to 0x83,
            "SP" to 0x84
        )

        expected.forEach { (position, sensorNumber) ->
            val frame = encoder.encode(reading, byteArrayOf(0xA1.toByte(), 0xB2.toByte(), 0xC3.toByte()), position)
            val payload = (frame.advertisingData as TpmsAdvertisingData.ManufacturerData).payload
            assertEquals(sensorNumber, payload[0].toInt() and 0xff)
        }
    }

    @Test
    fun aiTpmsTypeGUsesDynamicCompanyIdAndOnlyTheFiveByteFrame() {
        val encoder = TpmsBleTypeGEncoder()
        val reading = TpmsReading(
            pressurePsi = 0,
            temperatureC = 23,
            statusFlags = 0x0A,
            pressureCentiPsi = 0,
            temperatureCentiC = 2250,
            batteryVoltageTenths = 32
        )

        val frame = encoder.encode(reading, byteArrayOf(0x11, 0x22, 0x33))
        val composite = frame.advertisingData as TpmsAdvertisingData.Composite
        assertEquals(1, composite.items.size)
        val manufacturer = composite.items.single() as TpmsAdvertisingData.ManufacturerData

        assertEquals(0x200A, manufacturer.companyId)
        assertArrayEquals(byteArrayOf(23, 0, 0x93.toByte()), manufacturer.payload)
        assertEquals("AI-8000", encoder.advertisedLocalName)
    }

    private fun readUInt32Le(data: ByteArray, offset: Int): Long =
        (data[offset].toLong() and 0xff) or
            ((data[offset + 1].toLong() and 0xff) shl 8) or
            ((data[offset + 2].toLong() and 0xff) shl 16) or
            ((data[offset + 3].toLong() and 0xff) shl 24)
}

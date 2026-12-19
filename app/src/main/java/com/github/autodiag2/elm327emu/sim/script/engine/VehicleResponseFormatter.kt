package com.github.autodiag2.elm327emu.sim.script.engine

import com.github.autodiag2.elm327emu.sim.script.block.misc.EcuRequestAddressContext
import com.github.autodiag2.elm327emu.sim.script.block.misc.EcuRequestAddressing
import com.github.autodiag2.elm327emu.sim.script.block.network.send.VehicleCommandResponseFramer
import org.json.JSONObject

/** Formats a vehicle response using the current ELM protocol and display settings. */
internal class VehicleResponseFormatter(
    protocol: Int,
    state: JSONObject,
    private val spaces: Boolean,
    private val headers: Boolean,
    private val eol: String
) {
    val effectiveProtocol = if (protocol == 0) {
        state.optInt("defaultProtocol", 6).takeIf { it != 0 } ?: 6
    } else {
        protocol
    }

    private val ecuAddress = state.optInt("ecuAddress", 0xE8) and 0xFF
    private val testerAddress = state.optInt("testerAddress", 0xF1) and 0xFF
    private val can11Bits = (effectiveProtocol in setOf(6, 8, 11, 12)).let {
        if (protocol == 0) it else state.optBoolean("isCan11Bits", it)
    }
    private val can29Bits = (effectiveProtocol in setOf(7, 9, 10)).let {
        if (protocol == 0) it else state.optBoolean("isCan29Bits", it)
    }
    private val can = state.optJSONObject("can") ?: JSONObject()
    val canProtocol = can11Bits || can29Bits

    fun frame(payload: ByteArray): List<ByteArray> = VehicleCommandResponseFramer.split(payload, canProtocol)

    fun format(
        payload: ByteArray,
        frames: List<ByteArray>,
        request: EcuRequestAddressContext,
        responseAddress: Long?
    ): ByteArray {
        val headerBytes = when {
            can11Bits && responseAddress != null -> byteArrayOf(
                ((responseAddress shr 8) and 0x07).toByte(),
                responseAddress.toByte()
            )
            can29Bits && responseAddress != null -> byteArrayOf(
                ((responseAddress ushr 24) and 0xFF).toByte(),
                ((responseAddress ushr 16) and 0xFF).toByte(),
                ((responseAddress ushr 8) and 0xFF).toByte(),
                (responseAddress and 0xFF).toByte()
            )
            !canProtocol -> EcuRequestAddressing.responseHeader(
                request,
                (responseAddress ?: request.ecuAddress ?: ecuAddress.toLong()).toInt()
            )
            can11Bits -> byteArrayOf(0x07, ecuAddress.toByte())
            else -> byteArrayOf(
                (can.optInt("priority29Bits", 0x18) and 0xFF).toByte(),
                0xDA.toByte(), testerAddress.toByte(), ecuAddress.toByte()
            )
        } + if (can.optBoolean("extendedAddressing", false) && canProtocol) {
            byteArrayOf((can.optInt("extendedAddressingTargetAddress", 0) and 0xFF).toByte())
        } else {
            byteArrayOf()
        }

        val lines = mutableListOf<String>()
        if (!headers && frames.size > 1) lines.add("%03d".format(payload.size))
        frames.forEachIndexed { index, originalFrame ->
            var frame = originalFrame
            if (canProtocol && !headers && can.optBoolean("autoFormat", true)) {
                frame = VehicleCommandResponseFramer.removeProtocolControlInformation(frame)
            }
            if (!canProtocol && headers) {
                val dataWithChecksum = headerBytes + frame
                val checksum = if (effectiveProtocol in 1..2) {
                    j1850Checksum(dataWithChecksum)
                } else {
                    dataWithChecksum.fold(0) { total, byte -> (total + (byte.toInt() and 0xFF)) and 0xFF }.toByte()
                }
                frame += checksum
            }
            val prefix = if (!headers && frames.size > 1 && canProtocol) "$index:" else ""
            val header = if (headers) {
                val formatted = headerBytes.toHexString()
                if (can11Bits) formatted.removePrefix("0").replaceFirst(" ", "") else formatted
            } else {
                ""
            }
            lines.add(prefix + header + (if (headers && spaces) " " else "") + frame.toHexString())
        }
        return (lines.joinToString(eol) + eol + ">").toByteArray(Charsets.ISO_8859_1)
    }

    private fun ByteArray.toHexString(): String =
        joinToString(if (spaces) " " else "") { "%02X".format(it.toInt() and 0xFF) }

    private fun j1850Checksum(bytes: ByteArray): Byte {
        var crc = 0xFF
        for (byte in bytes) {
            crc = crc xor (byte.toInt() and 0xFF)
            repeat(8) {
                crc = if ((crc and 0x80) != 0) ((crc shl 1) xor 0x1D) and 0xFF else (crc shl 1) and 0xFF
            }
        }
        return (crc xor 0xFF).toByte()
    }
}

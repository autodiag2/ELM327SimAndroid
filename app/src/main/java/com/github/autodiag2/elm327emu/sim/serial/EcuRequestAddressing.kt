package com.github.autodiag2.elm327emu.sim.serial

import com.github.autodiag2.elm327emu.sim.serial.block.misc.EcuAddressKind

internal data class EcuRequestAddressContext(
    val protocol: Int,
    val addressKind: EcuAddressKind,
    val ecuAddress: Long,
    val testerAddress: Long?
)

internal object EcuRequestAddressing {
    fun fromElmState(
        protocol: Int,
        customHeader: String,
        testerAddress: Int,
        ecuAddress: Int,
        priority29Bits: Int
    ): EcuRequestAddressContext {
        val bytes = parseHexBytes(customHeader)
        return when {
            protocol in 1..5 -> {
                if (bytes.size == 3) {
                    EcuRequestAddressContext(
                        protocol,
                        EcuAddressKind.K_LINE,
                        bytes[1].toLong(),
                        bytes[2].toLong()
                    )
                } else {
                    EcuRequestAddressContext(
                        protocol,
                        EcuAddressKind.K_LINE,
                        0x6B,
                        testerAddress.toLong()
                    )
                }
            }
            protocol in listOf(6, 8, 11, 12) -> {
                val address = when {
                    bytes.size == 2 -> ((bytes[0] and 0x0F) shl 8) or bytes[1]
                    bytes.size == 3 -> ((bytes[1] and 0x0F) shl 8) or bytes[2]
                    else -> (0x7 shl 8) or testerAddress
                }
                EcuRequestAddressContext(
                    protocol,
                    EcuAddressKind.CAN_11,
                    address.toLong(),
                    address.toLong()
                )
            }
            protocol in listOf(7, 9, 10) -> {
                val header = when {
                    bytes.size == 4 -> bytes
                    bytes.size == 3 -> listOf(priority29Bits and 0xFF) + bytes
                    else -> listOf(priority29Bits and 0xFF, 0xDA, testerAddress and 0xFF, ecuAddress and 0xFF)
                }
                val address = header.fold(0L) { value, byte -> (value shl 8) or byte.toLong() }
                EcuRequestAddressContext(
                    protocol,
                    EcuAddressKind.CAN_29,
                    address,
                    address
                )
            }
            else -> EcuRequestAddressContext(
                protocol,
                EcuAddressKind.K_LINE,
                0x6B,
                testerAddress.toLong()
            )
        }
    }

    fun responseHeader(
        context: EcuRequestAddressContext,
        testerAddress: Int,
        ecuResponseAddress: Int
    ): ByteArray {
        require(testerAddress in 0..0xFF)
        require(ecuResponseAddress in 0..0xFF)
        return byteArrayOf(
            0x41,
            (context.testerAddress ?: testerAddress.toLong()).toByte(),
            ecuResponseAddress.toByte()
        )
    }

    private fun parseHexBytes(value: String): List<Int> {
        val compact = compactHex(value) ?: return emptyList()
        if (compact.length % 2 != 0) return emptyList()
        return compact.chunked(2).map { it.toInt(16) }
    }

    private fun compactHex(value: String): String? {
        val normalized = value
            .replace(Regex("(?i)0x"), "")
            .filterNot { it.isWhitespace() || it in ",;:_-" }
            .uppercase()
        return normalized.takeIf { it.isNotEmpty() && it.all(::isHex) }
    }

    private fun isHex(value: Char): Boolean = value in '0'..'9' || value in 'A'..'F'
}

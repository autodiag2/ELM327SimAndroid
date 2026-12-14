package com.github.autodiag2.elm327emu.sim.serial

import com.github.autodiag2.elm327emu.sim.serial.block.misc.EcuAddressKind
import com.github.autodiag2.elm327emu.sim.serial.block.misc.EcuAddressParser

internal data class EcuRequestAddressContext(
    val protocol: Int,
    val addressKind: EcuAddressKind,
    val queryAddress: Long,
    val ecuAddress: Long?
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
        val defaults = EcuAddressParser.defaultAddressesForProtocol(protocol)
        return when {
            protocol in 1..5 -> {
                val headerAddresses = when {
                    bytes.size >= 3 -> bytes.takeLast(2)
                    bytes.size == 2 -> bytes
                    else -> emptyList()
                }
                EcuRequestAddressContext(
                    protocol,
                    EcuAddressKind.K_LINE,
                    headerAddresses.getOrNull(1)?.toLong() ?: defaults?.query?.toLongOrNull(16) ?: testerAddress.toLong(),
                    headerAddresses.getOrNull(0)?.toLong() ?: defaults?.response?.toLongOrNull(16) ?: 0x6BL
                )
            }
            protocol in listOf(6, 8, 11, 12) -> {
                val address = when {
                    bytes.size == 2 -> ((bytes[0] and 0x0F) shl 8) or bytes[1]
                    bytes.size == 3 -> ((bytes[1] and 0x0F) shl 8) or bytes[2]
                    else -> defaults?.query?.toIntOrNull(16) ?: 0x7DF
                }
                EcuRequestAddressContext(
                    protocol,
                    EcuAddressKind.CAN_11,
                    address.toLong(),
                    null
                )
            }
            protocol in listOf(7, 9, 10) -> {
                val header = when {
                    bytes.size == 4 -> bytes
                    bytes.size == 3 -> listOf(priority29Bits and 0xFF) + bytes
                    else -> (defaults?.query ?: "18DB33F1").chunked(2).map { it.toInt(16) }
                }
                val address = header.fold(0L) { value, byte -> (value shl 8) or byte.toLong() }
                EcuRequestAddressContext(
                    protocol,
                    EcuAddressKind.CAN_29,
                    address,
                    null
                )
            }
            else -> EcuRequestAddressContext(
                protocol,
                EcuAddressKind.K_LINE,
                testerAddress.toLong(),
                0x6BL
            )
        }
    }

    fun responseHeader(
        context: EcuRequestAddressContext,
        ecuResponseAddress: Int
    ): ByteArray {
        require(context.queryAddress in 0L..0xFFL)
        require(ecuResponseAddress in 0..0xFF)
        return byteArrayOf(
            0x41,
            context.queryAddress.toByte(),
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

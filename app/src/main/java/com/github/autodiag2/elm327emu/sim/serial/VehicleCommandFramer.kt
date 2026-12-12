package com.github.autodiag2.elm327emu.sim.serial

internal object VehicleCommandFramer {
    fun split(payload: ByteArray, canProtocol: Boolean): List<ByteArray> {
        require(payload.isNotEmpty()) { "Vehicle command data cannot be empty" }

        if (!canProtocol) {
            val messages = mutableListOf<ByteArray>()
            var offset = 0
            while (offset < payload.size) {
                val count = minOf(7, payload.size - offset)
                messages.add(payload.copyOfRange(offset, offset + count))
                offset += count
            }
            return messages
        }

        if (payload.size <= 7) {
            return listOf(ByteArray(payload.size + 1).apply {
                this[0] = payload.size.toByte()
                payload.copyInto(this, 1)
            })
        }

        val extendedLength = payload.size > 0xFFF
        val firstFrameHeaderSize = if (extendedLength) 6 else 2
        val firstFramePayloadSize = 8 - firstFrameHeaderSize
        val firstFrame = ByteArray(8)

        if (extendedLength) {
            firstFrame[0] = 0x10.toByte()
            firstFrame[1] = 0
            firstFrame[2] = (payload.size ushr 24).toByte()
            firstFrame[3] = (payload.size ushr 16).toByte()
            firstFrame[4] = (payload.size ushr 8).toByte()
            firstFrame[5] = payload.size.toByte()
        } else {
            firstFrame[0] = (0x10 or ((payload.size shr 8) and 0x0F)).toByte()
            firstFrame[1] = payload.size.toByte()
        }

        payload.copyInto(firstFrame, firstFrameHeaderSize, 0, firstFramePayloadSize)
        val frames = mutableListOf(firstFrame)

        var offset = firstFramePayloadSize
        var sequence = 1
        while (offset < payload.size) {
            val count = minOf(7, payload.size - offset)
            val frame = ByteArray(count + 1)
            frame[0] = (0x20 or (sequence and 0x0F)).toByte()
            payload.copyInto(frame, 1, offset, offset + count)
            frames.add(frame)
            offset += count
            sequence = (sequence + 1) and 0x0F
        }

        return frames
    }

    fun removeProtocolControlInformation(frame: ByteArray): ByteArray {
        val firstByte = frame.firstOrNull()?.toInt()?.and(0xFF) ?: return frame
        return when (firstByte and 0xF0) {
            0x10 -> {
                val extendedLength = (firstByte and 0x0F) == 0 && frame.getOrNull(1) == 0.toByte()
                frame.copyOfRange(if (extendedLength) 6 else 2, frame.size)
            }
            0x20, 0x00 -> frame.copyOfRange(1, frame.size)
            else -> frame
        }
    }
}

internal object VehicleCommandFramer {
    fun split(payload: ByteArray, canProtocol: Boolean): List<ByteArray> =
        VehicleCommandFramer.split(payload, canProtocol)

    fun removeProtocolControlInformation(frame: ByteArray): ByteArray =
        VehicleCommandFramer.removeProtocolControlInformation(frame)
}

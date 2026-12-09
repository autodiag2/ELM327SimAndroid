package com.github.autodiag2.elm327emu.sim.serial

internal object ObdResponseFramer {
    fun split(payload: ByteArray, canProtocol: Boolean): List<ByteArray> {
        require(payload.isNotEmpty()) { "OBD data cannot be empty" }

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

        require(payload.size <= 0xFFF) { "ISO-TP payload exceeds 4095 bytes" }

        if (payload.size <= 7) {
            return listOf(ByteArray(payload.size + 1).apply {
                this[0] = payload.size.toByte()
                payload.copyInto(this, 1)
            })
        }

        val frames = mutableListOf<ByteArray>()
        val firstFrame = ByteArray(8)
        firstFrame[0] = (0x10 or ((payload.size shr 8) and 0x0F)).toByte()
        firstFrame[1] = payload.size.toByte()
        payload.copyInto(firstFrame, 2, 0, 6)
        frames.add(firstFrame)

        var offset = 6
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
}

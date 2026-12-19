package com.github.autodiag2.elm327emu.sim.script.engine

import java.io.ByteArrayOutputStream

/** Frames bridge input on carriage returns, retaining partial messages across chunks. */
internal class ScriptInputFramer {
    data class Message(val bytes: ByteArray, val onOutput: ((ByteArray) -> Unit)?)

    private val pending = ByteArrayOutputStream()
    private var pendingOutput: ((ByteArray) -> Unit)? = null
    private var skipLeadingLineFeed = false

    fun accept(bytes: ByteArray, onOutput: ((ByteArray) -> Unit)?): List<Message> {
        var offset = 0
        if (skipLeadingLineFeed) {
            skipLeadingLineFeed = false
            if (bytes.firstOrNull() == '\n'.code.toByte()) offset++
        }

        val messages = mutableListOf<Message>()
        while (offset < bytes.size) {
            if (pending.size() == 0) pendingOutput = onOutput
            var delimiter = offset
            while (delimiter < bytes.size && bytes[delimiter] != '\r'.code.toByte()) delimiter++
            if (delimiter == bytes.size) {
                pending.write(bytes, offset, bytes.size - offset)
                break
            }

            var end = delimiter + 1
            if (end < bytes.size && bytes[end] == '\n'.code.toByte()) end++
            pending.write(bytes, offset, end - offset)
            messages.add(Message(pending.toByteArray(), pendingOutput))
            pending.reset()
            pendingOutput = null
            skipLeadingLineFeed = delimiter == bytes.lastIndex
            offset = end
        }
        return messages
    }
}

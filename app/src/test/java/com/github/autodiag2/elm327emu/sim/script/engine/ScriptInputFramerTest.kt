package com.github.autodiag2.elm327emu.sim.script.engine

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class ScriptInputFramerTest {
    @Test
    fun framesChunksAndKeepsTheCallbackOfTheFirstByte() {
        val framer = ScriptInputFramer()
        val first: (ByteArray) -> Unit = {}
        val second: (ByteArray) -> Unit = {}
        assertEquals(0, framer.accept("01".toByteArray(), first).size)
        val messages = framer.accept("0C\r\n010D\rpartial".toByteArray(), second)

        assertEquals(2, messages.size)
        assertArrayEquals("010C\r\n".toByteArray(), messages[0].bytes)
        assertSame(first, messages[0].onOutput)
        assertArrayEquals("010D\r".toByteArray(), messages[1].bytes)
        assertSame(second, messages[1].onOutput)
        val last = framer.accept("\r".toByteArray(), null).single()
        assertArrayEquals("partial\r".toByteArray(), last.bytes)
        assertSame(second, last.onOutput)
    }

    @Test
    fun splitCrLfDoesNotCreateAnExtraMessage() {
        val framer = ScriptInputFramer()
        val first = framer.accept("A\r".toByteArray(), null).single()
        assertArrayEquals("A\r".toByteArray(), first.bytes)
        assertNull(first.onOutput)
        val next = framer.accept("\nB\r\r".toByteArray(), null)
        assertEquals(2, next.size)
        assertArrayEquals("B\r".toByteArray(), next[0].bytes)
        assertArrayEquals("\r".toByteArray(), next[1].bytes)
    }
}

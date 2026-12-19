package com.github.autodiag2.elm327emu.sim.script.engine

import com.github.autodiag2.elm327emu.log.LogLevel
import com.github.autodiag2.elm327emu.sim.script.block.BlockController
import com.github.autodiag2.elm327emu.sim.script.block.logic.StartBlockController
import com.github.autodiag2.elm327emu.sim.script.block.logic.VariableWriteBlockController
import com.github.autodiag2.elm327emu.sim.script.block.misc.LogBlockController
import com.github.autodiag2.elm327emu.sim.script.block.network.receive.ReceiveBlockController
import com.github.autodiag2.elm327emu.sim.script.block.network.send.SendBlockController
import com.github.autodiag2.elm327emu.sim.script.link.LinkController
import java.math.BigDecimal
import java.math.BigInteger
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ScriptExpressionAdditionalTest {

    @Test
    fun evaluateDoubleWithInputDoesNotLeakInputAcrossConcurrentEvaluations() {
        val engine = ScriptExpressionEngine(mutableMapOf(), { "\r\n" })
        val workers = Executors.newFixedThreadPool(4)
        val start = CountDownLatch(1)
        try {
            val results = (0 until 4).map { worker ->
                workers.submit<Boolean> {
                    assertTrue(start.await(2, TimeUnit.SECONDS))
                    repeat(10000) { iteration ->
                        val input = worker * 10000.0 + iteration
                        val result = engine.evaluateDoubleWithInput("\$input", input)
                        if (result != input) {
                            return@submit false
                        }
                    }
                    true
                }
            }

            start.countDown()
            results.forEach {
                assertTrue(it.get(10, TimeUnit.SECONDS))
            }
        } finally {
            workers.shutdownNow()
        }
    }

    @Test
    fun appliesArithmeticPrecedenceAndRightAssociativeExponentiation() {
        val engine = ScriptExpressionEngine(mutableMapOf(), { "\r\n" })

        assertEquals(BigDecimal("7"), engine.evaluate("1 + 2 * 3"))
        assertEquals(BigDecimal("512"), engine.evaluate("2 ** 3 ** 2"))
        assertEquals(BigDecimal("2.5"), engine.evaluate("10 / 4"))
        assertEquals(BigDecimal("1"), engine.evaluate("5 % 2"))
        assertEquals(BigDecimal("0.3"), engine.evaluate("0.1 + 0.2"))
    }

    @Test
    fun comparesCoercedNumbersAndStrings() {
        val engine = ScriptExpressionEngine(
            mutableMapOf("numericText" to "2.0", "number" to 2),
            { "\r\n" }
        )

        assertEquals(true, engine.evaluate("\$numericText == \$number"))
        assertEquals(true, engine.evaluate("alpha < beta"))
        assertEquals(false, engine.evaluate("\$numericText != 2"))
    }

    @Test
    fun evaluatesBooleanAndBitwiseOperators() {
        val engine = ScriptExpressionEngine(mutableMapOf(), { "\r\n" })

        assertEquals(true, engine.evaluate("!false && (0 || true)"))
        assertEquals(BigInteger.ONE, engine.evaluate("5 & 3"))
        assertEquals(BigInteger.valueOf(7), engine.evaluate("5 | 2"))
        assertEquals(BigInteger.valueOf(4), engine.evaluate("5 ^ 1"))
        assertEquals(true, engine.evaluate("true ^ false"))
    }

    @Test
    fun interpolatesValuesInsideStringLiteralsAndSupportsEscapes() {
        val engine = ScriptExpressionEngine(
            mutableMapOf("label" to "ELM", "speed" to 2500),
            { "\r\n" }
        )

        assertEquals("rpm=2500", engine.evaluate("'rpm=' + \$speed"))
        assertEquals("line\nELM", engine.evaluate("'line\\n\$label'"))
        assertEquals("ELM-2500", engine.evaluate("\$label + '-' + \$speed"))
    }

    @Test
    fun resolvesNestedBracedExpressionsAndBracesInsideQuotedStrings() {
        val engine = ScriptExpressionEngine(mutableMapOf("base" to 5), { "\r\n" })

        assertEquals("value=11", engine.interpolate("value=\${\${base} + (2 * 3)}"))
        assertEquals("x}y", engine.interpolate("\${'x}y'}"))
    }

    @Test
    fun resolvesEolDynamicallyAndCaseInsensitively() {
        var currentEol = "\r"
        val engine = ScriptExpressionEngine(mutableMapOf(), { currentEol })

        assertEquals("\r", engine.evaluate("\$eol"))
        assertEquals("\r", engine.interpolate("\$EOL"))
        currentEol = "\r\n"
        assertEquals("\r\n", engine.evaluate("\${eol}"))
        assertEquals("line\r\n", engine.interpolate("line\$eol"))
    }

    @Test
    fun writingEolOverridesTheDynamicProviderUntilVariablesAreCleared() {
        var currentEol = "\r"
        val engine = ScriptExpressionEngine(mutableMapOf(), { currentEol })

        engine.setVariable("\$EOL", "\n")
        currentEol = "\r\n"

        assertEquals("\n", engine.evaluate("\$eol"))
        assertEquals("line\n", engine.interpolate("line\$eol"))

        engine.clearVariables()

        assertEquals("\r\n", engine.evaluate("\$eol"))
    }

    @Test
    fun writingManagedProtocolVariableStopsAutomaticRefresh() {
        val engine = ScriptExpressionEngine(mutableMapOf(), { "\r\n" })

        engine.setManagedVariable("proto", 6)
        assertEquals(6, engine.evaluate("\$proto"))
        engine.setManagedVariable("proto", 7)
        assertEquals(7, engine.evaluate("\$proto"))

        engine.setVariable("\$PROTO", 11)
        engine.setManagedVariable("proto", 8)

        assertEquals(11, engine.evaluate("\$proto"))

        engine.clearVariables()
        engine.setManagedVariable("proto", 9)

        assertEquals(9, engine.evaluate("\$proto"))
    }

    @Test
    fun preservesEscapedDollarsAndConvertsSupportedValuesToText() {
        val engine = ScriptExpressionEngine(mutableMapOf("answer" to 42), { "\r\n" })

        assertEquals("\$answer", engine.interpolate("\$\$answer"))
        assertEquals("\$42", engine.interpolate("\$\$\$answer"))
        assertEquals("AB", engine.toText(byteArrayOf(65, 66)))
        assertEquals("12,rpm,null", engine.toText(listOf(12, "rpm", null)))
        assertEquals("1,rpm", engine.toText(arrayOf<Any?>(1, "rpm")))
    }

    @Test
    fun validatesVariableNamesAndFailsForUnknownVariables() {
        val engine = ScriptExpressionEngine(mutableMapOf(), { "\r\n" })

        engine.setVariable("_valid2", 10)
        assertEquals(BigDecimal("11"), engine.evaluate("\$_valid2 + 1"))
        assertThrows(IllegalArgumentException::class.java) {
            engine.setVariable("not valid", 1)
        }
        engine.setVariable("\$EOL", "custom")
        assertEquals("custom", engine.evaluate("\$eol"))
        assertThrows(IllegalArgumentException::class.java) {
            engine.evaluate("\$missing")
        }
        engine.clearVariables()
        assertThrows(IllegalArgumentException::class.java) {
            engine.evaluate("\$_valid2")
        }
    }
}

class ScriptEngineExpressionTest {

    private lateinit var host: TestHost
    private lateinit var scriptEngine: ScriptEngine

    @After
    fun tearDown() {
        if (::scriptEngine.isInitialized) {
            scriptEngine.destroy()
        }
    }

    @Test
    fun variableWriteCanOverrideEolForTheRestOfExecution() = runBlocking {
        host = TestHost()
        host.currentEol = "\r"

        val start = StartBlockController(id = 21)
        val write = VariableWriteBlockController(variableName = "\$eol",
            valueExpression = "'\\n'",
            id = 22
        )
        val send = sendBlock(id = 23, text = "DONE\$eol")

        host.blocks.addAll(listOf(start, write, send))
        host.links.addAll(listOf(LinkController(21, 22), LinkController(22, 23)))

        scriptEngine = ScriptEngine(host)
        scriptEngine.start()

        assertEquals("DONE\n", receiveReply())
        awaitCondition { !scriptEngine.isRunning() }
    }

    @Test
    fun variableWritesFeedTypedExpressionsIntoReceiveAndSendBlocks() = runBlocking {
        host = TestHost()
        host.currentEol = "\r\n"

        val start = StartBlockController(id = 1)
        val expected = VariableWriteBlockController(variableName = "expected",
            valueExpression = "'PING'",
            id = 2
        )
        val reply = VariableWriteBlockController(variableName = "reply",
            valueExpression = "\$expected + ' OK'",
            id = 3
        )
        val receive = receiveBlock(id = 4, text = "\$expected\$eol")
        val send = sendBlock(id = 5, text = "\$reply\$eol")

        host.blocks.addAll(listOf(start, expected, reply, receive, send))
        host.links.addAll(
            listOf(
                LinkController(1, 2),
                LinkController(2, 3),
                LinkController(3, 4),
                LinkController(4, 5)
            )
        )

        scriptEngine = ScriptEngine(host)
        scriptEngine.start()

        awaitReceive("PING\r\n")
        sendCommand("PING\r\n")

        assertEquals("PING OK\r\n", receiveReply())
        awaitCondition { !scriptEngine.isRunning() }
        assertEquals(BlockController.State.SUCCESS, expected.state)
        assertEquals(BlockController.State.SUCCESS, reply.state)
        assertEquals(BlockController.State.SUCCESS, receive.state)
        assertEquals(BlockController.State.SUCCESS, send.state)
    }

    @Test
    fun receiveMatcherUsesTheCurrentEolInsteadOfTheValueAtStartup() = runBlocking {
        host = TestHost()
        host.currentEol = "\r"

        val receive = receiveBlock(id = 1, text = "PING\$eol")
        val send = sendBlock(id = 2, text = "DONE\$eol")
        host.blocks.addAll(listOf(receive, send))
        host.links.add(LinkController(1, 2))

        scriptEngine = ScriptEngine(host)
        scriptEngine.start()

        awaitReceive("PING\r")
        host.currentEol = "\r\n"

        val oldCommand = "PING\r".toByteArray(Charsets.ISO_8859_1)
        assertFalse(scriptEngine.canHandle(oldCommand, oldCommand.size))

        awaitReceive("PING\r\n")
        sendCommand("PING\r\n")

        assertEquals("DONE\r\n", receiveReply())
    }

    @Test
    fun logBlocksInterpolateVariableValues() = runBlocking {
        host = TestHost()

        val start = StartBlockController(id = 10)
        val write = VariableWriteBlockController(variableName = "answer",
            valueExpression = "40 + 2",
            id = 11
        )
        val log = LogBlockController(text = "answer=\$answer",
            id = 12
        )

        host.blocks.addAll(listOf(start, write, log))
        host.links.addAll(
            listOf(
                LinkController(10, 11),
                LinkController(11, 12)
            )
        )

        scriptEngine = ScriptEngine(host)
        scriptEngine.start()

        awaitCondition { host.executionLogs.isNotEmpty() }

        assertEquals(listOf("answer=42"), host.executionLogs)
        assertEquals(BlockController.State.SUCCESS, log.state)
    }

    private fun receiveBlock(
        id: Int,
        text: String
    ) = ReceiveBlockController(timeoutMs = 5000,
        text = text,
        match = "exact",
        ignoreCase = false,
        id = id
    )

    private fun sendBlock(
        id: Int,
        text: String
    ) = SendBlockController(text = text,
        id = id
    )

    private fun sendCommand(command: String) {
        val bytes = command.toByteArray(Charsets.ISO_8859_1)
        scriptEngine.send(bytes, bytes.size)
    }

    private suspend fun awaitReceive(command: String) {
        val bytes = command.toByteArray(Charsets.ISO_8859_1)
        awaitCondition {
            scriptEngine.canHandle(bytes, bytes.size)
        }
    }

    private suspend fun receiveReply(): String = withTimeout(3000) {
        withContext(Dispatchers.IO) {
            val buffer = ByteArray(4096)
            val size = scriptEngine.recv(buffer, 2000)
            assertTrue("Expected a reply from a SEND block", size > 0)
            String(buffer, 0, size, Charsets.ISO_8859_1)
        }
    }

    private suspend fun awaitCondition(
        timeoutMs: Long = 3000,
        condition: () -> Boolean
    ) {
        withTimeout(timeoutMs) {
            while (!condition()) {
                delay(10)
            }
        }
    }

    private class TestHost : ScriptEngine.Host {
        override val blocks = mutableListOf<BlockController>()
        override val links = mutableListOf<LinkController>()

        var currentEol = "\r\n"
        val executionLogs = mutableListOf<String>()

        override fun getString(
            resId: Int,
            vararg formatArgs: Any?
        ): String = resId.toString()

        override fun getEol(): String = currentEol

        override fun appendLog(
            text: String,
            level: LogLevel
        ) {
        }

        override fun onExecutionLog(
            text: String,
            level: LogLevel
        ) {
            executionLogs.add(text)
        }

        override fun resetBlockStates() {
            blocks.forEach {
                it.resetState()
            }
        }

        override fun showNoExecutionEntryError() {
        }
    }
}

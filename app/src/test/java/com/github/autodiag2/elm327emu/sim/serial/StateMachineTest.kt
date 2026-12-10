package com.github.autodiag2.elm327emu.sim.serial

import com.github.autodiag2.elm327emu.log.LogLevel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StateMachineTest {

    private lateinit var host: TestHost
    private lateinit var stateMachine: StateMachine

    @After
    fun tearDown() {
        if (::stateMachine.isInitialized) {
            stateMachine.destroy()
        }
    }

    @Test
    fun containerLoopCanRepeatThroughBothReceiveSendSequences() = runBlocking {
        host = TestHost()

        val start = BlockController(
            type = BlockController.Type.START,
            id = 40
        )
        val containerSeq1 = BlockController(
            type = BlockController.Type.CONTAINER,
            children = mutableListOf(50),
            id = 41
        )
        val innerSeq1 = BlockController(
            type = BlockController.Type.CONTAINER,
            children = mutableListOf(51, 61),
            parent = containerSeq1,
            id = 50
        )
        val receiveSeq1 = receiveBlock(
            id = 51,
            parent = innerSeq1,
            text = "06AA011011031F 4\\r"
        )
        val sendSeq1 = sendBlock(
            id = 61,
            parent = innerSeq1,
            text = "5E81078000044448000\\r\\n" +
                "5E8116346534D483F29\\r\\n" +
                "5E80300000000000041\\r\\n" +
                "5E81F3C333100008F49\\r\\n>"
        )
        val containerSeq2 = BlockController(
            type = BlockController.Type.CONTAINER,
            children = mutableListOf(60),
            id = 42
        )
        val innerSeq2 = BlockController(
            type = BlockController.Type.CONTAINER,
            children = mutableListOf(52, 62),
            parent = containerSeq2,
            id = 60
        )
        val receiveSeq2 = receiveBlock(
            id = 52,
            parent = innerSeq2,
            text = "06AA01292A1C15 4\\r"
        )
        val sendSeq2 = sendBlock(
            id = 62,
            parent = innerSeq2,
            text = "5E82946070744448000\\r\\n" +
                "5E82A6346534D483700\\r\\n" +
                "5E81C000000008E1241\\r\\n" +
                "5E8153C333100008F49\\r\\n>"
        )

        host.blocks.addAll(
            listOf(
                start,
                containerSeq1,
                innerSeq1,
                receiveSeq1,
                sendSeq1,
                containerSeq2,
                innerSeq2,
                receiveSeq2,
                sendSeq2
            )
        )
        host.links.addAll(
            listOf(
                LinkController(40, 41),
                LinkController(41, 42),
                LinkController(42, 41),
                LinkController(51, 61),
                LinkController(52, 62)
            )
        )

        stateMachine = StateMachine(host)
        stateMachine.start()

        val commandSeq1 = "06AA011011031F 4\r"
        val commandSeq2 = "06AA01292A1C15 4\r"
        val responseSeq1 = "5E81078000044448000\r\n" +
            "5E8116346534D483F29\r\n" +
            "5E80300000000000041\r\n" +
            "5E81F3C333100008F49\r\n>"
        val responseSeq2 = "5E82946070744448000\r\n" +
            "5E82A6346534D483700\r\n" +
            "5E81C000000008E1241\r\n" +
            "5E8153C333100008F49\r\n>"

        awaitReceive(commandSeq1)
        sendCommand(commandSeq1)
        assertEquals(responseSeq1, receiveReply())

        awaitReceive(commandSeq2)
        sendCommand(commandSeq2)
        assertEquals(responseSeq2, receiveReply())

        awaitReceive(commandSeq1)
        sendCommand(commandSeq1)
        assertEquals(responseSeq1, receiveReply())

        awaitReceive(commandSeq2)
        sendCommand(commandSeq2)
        assertEquals(responseSeq2, receiveReply())

        awaitReceive(commandSeq1)

        assertTrue(stateMachine.isRunning())
        assertEquals(BlockController.State.IN_PROGRESS, containerSeq1.state)
        assertEquals(BlockController.State.IN_PROGRESS, innerSeq1.state)
        assertEquals(BlockController.State.IN_PROGRESS, receiveSeq1.state)
        assertEquals(BlockController.State.IDLE, sendSeq1.state)
        assertEquals(BlockController.State.SUCCESS, containerSeq2.state)
        assertEquals(BlockController.State.SUCCESS, innerSeq2.state)
        assertEquals(0, host.noExecutionEntryErrors)
    }

    @Test
    fun shadowBlocksAreNotExecutionRoots() {
        host = TestHost()
        val entry = BlockController(type = BlockController.Type.LOG, id = 1)
        val target = sendBlock(id = 2, text = "TARGET")
        val shadow = BlockController(
            type = BlockController.Type.SHADOW,
            shadowTargetId = target.id,
            id = 3
        )

        host.blocks.addAll(listOf(entry, target, shadow))
        host.links.add(LinkController(entry.id, target.id))

        stateMachine = StateMachine(host)

        assertEquals(listOf(entry), stateMachine.containerGetRootBlocks())
    }

    @Test
    fun pathRouterDoesNotExecuteDisabledOutgoingBranch() = runBlocking {
        host = TestHost()
        val start = BlockController(type = BlockController.Type.START, id = 1)
        val router = BlockController(type = BlockController.Type.PATH_ROUTER, id = 2).apply {
            disabledPathTargets.add(4)
        }
        val enabled = sendBlock(id = 3, text = "ENABLED")
        val disabled = sendBlock(id = 4, text = "DISABLED")

        host.blocks.addAll(listOf(start, router, enabled, disabled))
        host.links.addAll(
            listOf(
                LinkController(1, 2),
                LinkController(2, 3),
                LinkController(2, 4)
            )
        )

        stateMachine = StateMachine(host)
        stateMachine.start()

        assertEquals("ENABLED", receiveReply())
        awaitCondition { !stateMachine.isRunning() }

        assertEquals(BlockController.State.SUCCESS, router.state)
        assertEquals(BlockController.State.SUCCESS, enabled.state)
        assertEquals(BlockController.State.IDLE, disabled.state)
    }

    @Test
    fun cyclicContainerGraphWithoutStartBlockDoesNotRun() = runBlocking {
        host = TestHost()
        val container1 = BlockController(
            type = BlockController.Type.CONTAINER,
            children = mutableListOf(11),
            id = 1
        )
        val receive1 = receiveBlock(
            id = 11,
            parent = container1,
            text = "FIRST\\r"
        )
        val container2 = BlockController(
            type = BlockController.Type.CONTAINER,
            children = mutableListOf(21),
            id = 2
        )
        val receive2 = receiveBlock(
            id = 21,
            parent = container2,
            text = "SECOND\\r"
        )
        host.blocks.addAll(listOf(container1, receive1, container2, receive2))
        host.links.addAll(
            listOf(
                LinkController(1, 2),
                LinkController(2, 1)
            )
        )

        stateMachine = StateMachine(host)
        stateMachine.start()

        awaitCondition { host.noExecutionEntryErrors == 1 }

        assertFalse(stateMachine.isRunning())
        assertEquals(BlockController.State.IDLE, receive1.state)
        assertEquals(BlockController.State.IDLE, receive2.state)
    }

    @Test
    fun rootReceiveKeepsWaitingAfterUnmatchedInput() = runBlocking {
        host = TestHost()
        val receive = receiveBlock(
            id = 1,
            text = "0100\\r"
        )
        val send = sendBlock(
            id = 2,
            text = "OK\\r\\n>"
        )
        host.blocks.addAll(listOf(receive, send))
        host.links.add(LinkController(1, 2))

        stateMachine = StateMachine(host)
        stateMachine.start()

        val expected = "0100\r"
        awaitReceive(expected)

        sendCommand("UNRELATED\r")
        delay(100)

        assertTrue(stateMachine.isRunning())
        assertTrue(stateMachine.canHandle(expected.toByteArray(Charsets.ISO_8859_1), expected.length))
        assertEquals(BlockController.State.IN_PROGRESS, receive.state)

        sendCommand(expected)
        assertEquals("OK\r\n>", receiveReply())
        awaitCondition { !stateMachine.isRunning() }

        assertEquals(BlockController.State.SUCCESS, receive.state)
        assertEquals(BlockController.State.SUCCESS, send.state)
    }

    @Test
    fun modelChangeDoesNotRestartRootAndDuplicateLoopResponses() = runBlocking {
        host = TestHost()
        val start = BlockController(
            type = BlockController.Type.START,
            id = 70
        )
        val receive = receiveBlock(
            id = 71,
            text = "010C\\r"
        )
        val send = sendBlock(
            id = 72,
            text = "41 0C 12 34\\r\\n>"
        )
        host.blocks.addAll(listOf(start, receive, send))
        host.links.addAll(
            listOf(
                LinkController(70, 71),
                LinkController(71, 72),
                LinkController(72, 71)
            )
        )

        stateMachine = StateMachine(host)
        stateMachine.start()

        val command = "010C\r"
        val expected = "41 0C 12 34\r\n>"
        awaitReceive(command)
        sendCommand(command)
        assertEquals(expected, receiveReply())

        awaitReceive(command)
        stateMachine.customModelChanged()
        delay(100)

        sendCommand(command)
        assertEquals(expected, receiveReply())

        val buffer = ByteArray(4096)
        val extra = withContext(Dispatchers.IO) {
            stateMachine.recv(buffer, 100)
        }

        assertEquals(0, extra)
        assertTrue(stateMachine.isRunning())
    }

    @Test
    fun nonRootReceiveTimesOutAndFailsItsPath() = runBlocking {
        host = TestHost()
        val start = BlockController(
            type = BlockController.Type.START,
            id = 10
        )
        val receive = receiveBlock(
            id = 11,
            text = "WAIT\\r",
            timeoutMs = 80
        )
        val send = sendBlock(
            id = 12,
            text = "UNREACHED"
        )
        host.blocks.addAll(listOf(start, receive, send))
        host.links.addAll(
            listOf(
                LinkController(10, 11),
                LinkController(11, 12)
            )
        )

        stateMachine = StateMachine(host)
        stateMachine.start()

        awaitCondition { receive.state == BlockController.State.IN_PROGRESS }
        awaitCondition { !stateMachine.isRunning() }

        assertEquals(BlockController.State.FAILED, receive.state)
        assertEquals(BlockController.State.IDLE, send.state)
        assertEquals(1, host.logs.size)
    }

    @Test
    fun variableWriteInterpolatesSendTextAndCurrentEol() = runBlocking {
        host = TestHost()
        host.currentEol = "\r"

        val start = BlockController(
            type = BlockController.Type.START,
            id = 31
        )
        val write = BlockController(
            type = BlockController.Type.VARIABLE_WRITE,
            variableName = "answer",
            valueExpression = "40 + 2",
            id = 32
        )
        val send = sendBlock(
            id = 33,
            text = "answer=\$answer\$eol"
        )

        host.blocks.addAll(listOf(start, write, send))
        host.links.addAll(
            listOf(
                LinkController(31, 32),
                LinkController(32, 33)
            )
        )

        stateMachine = StateMachine(host)
        stateMachine.start()

        assertEquals("answer=42\r", receiveReply())
        awaitCondition { !stateMachine.isRunning() }

        assertEquals(BlockController.State.SUCCESS, write.state)
        assertEquals(BlockController.State.SUCCESS, send.state)
    }

    private fun receiveBlock(
        id: Int,
        parent: BlockController? = null,
        text: String,
        timeoutMs: Int = 0
    ) = BlockController(
        type = BlockController.Type.RECV,
        timeoutMs = timeoutMs,
        text = text,
        match = "exact",
        ignoreCase = true,
        parent = parent,
        id = id
    )

    private fun sendBlock(
        id: Int,
        parent: BlockController? = null,
        text: String
    ) = BlockController(
        type = BlockController.Type.SEND,
        text = text,
        parent = parent,
        id = id
    )

    private fun sendCommand(command: String) {
        val bytes = command.toByteArray(Charsets.ISO_8859_1)
        stateMachine.send(bytes, bytes.size)
    }

    private suspend fun awaitReceive(command: String) {
        val bytes = command.toByteArray(Charsets.ISO_8859_1)
        awaitCondition {
            stateMachine.canHandle(bytes, bytes.size)
        }
    }

    private suspend fun receiveReply(): String = withTimeout(3000) {
        withContext(Dispatchers.IO) {
            val buffer = ByteArray(4096)
            val size = stateMachine.recv(buffer, 2000)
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

    private class TestHost : StateMachine.Host {
        override val blocks = mutableListOf<BlockController>()
        override val links = mutableListOf<LinkController>()

        val logs = mutableListOf<String>()
        var noExecutionEntryErrors = 0
        var currentEol = "\r\n"

        override fun getEol(): String = currentEol

        override fun getString(
            resId: Int,
            vararg formatArgs: Any?
        ): String = resId.toString()

        override fun appendLog(
            text: String,
            level: LogLevel
        ) {
            logs.add(text)
        }

        override fun onExecutionLog(
            text: String,
            level: LogLevel
        ) {
        }

        override fun resetBlockStates() {
            blocks.forEach {
                it.resetState()
            }
        }

        override fun showNoExecutionEntryError() {
            noExecutionEntryErrors++
        }
    }
}

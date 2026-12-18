package com.github.autodiag2.elm327emu.sim.serial

import com.github.autodiag2.elm327emu.R
import com.github.autodiag2.elm327emu.log.LogLevel
import com.github.autodiag2.elm327emu.sim.EmuInterface
import com.github.autodiag2.elm327emu.sim.serial.block.misc.EcuContainerBlockController
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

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

        val start = StartBlockController(id = 40
        )
        val containerSeq1 = ContainerBlockController(children = mutableListOf(50),
            id = 41
        )
        val innerSeq1 = ContainerBlockController(children = mutableListOf(51, 61),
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
        val containerSeq2 = ContainerBlockController(children = mutableListOf(60),
            id = 42
        )
        val innerSeq2 = ContainerBlockController(children = mutableListOf(52, 62),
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
    fun embeddedStartRunsOnlyWhenItsContainerIsReached() = runBlocking {
        host = TestHost()
        val root = StartBlockController(id = 101)
        val delayBlock = DelayBlockController(timeoutMs = 180, id = 102)
        val container = ContainerBlockController(children = mutableListOf(104, 105), id = 103)
        val embeddedStart = StartBlockController(parent = container, id = 104)
        val send = sendBlock(id = 105, parent = container, text = "EMBEDDED")

        host.blocks.addAll(listOf(root, delayBlock, container, embeddedStart, send))
        host.links.addAll(
            listOf(
                LinkController(root.id, delayBlock.id),
                LinkController(delayBlock.id, container.id),
                LinkController(embeddedStart.id, send.id)
            )
        )

        stateMachine = StateMachine(host)
        stateMachine.start()

        awaitCondition { delayBlock.state == BlockController.State.IN_PROGRESS }
        assertEquals(BlockController.State.IDLE, embeddedStart.state)
        assertEquals(BlockController.State.IDLE, send.state)

        assertEquals("EMBEDDED", receiveReply())
        awaitCondition { !stateMachine.isRunning() }

        assertEquals(BlockController.State.SUCCESS, embeddedStart.state)
        assertEquals(BlockController.State.SUCCESS, send.state)
        assertEquals(0, host.noExecutionEntryErrors)
    }

    @Test
    fun ecuNestedThroughContainersFailsAndDoesNotExecuteChildStart() = runBlocking {
        host = TestHost()
        val root = StartBlockController(id = 2201)
        val outerEcu = EcuContainerBlockController(
            children = mutableListOf(2203),
            id = 2202
        )
        val intermediateContainer = ContainerBlockController(
            children = mutableListOf(2204),
            parent = outerEcu,
            id = 2203
        )
        val nestedEcu = EcuContainerBlockController(
            children = mutableListOf(2205),
            parent = intermediateContainer,
            id = 2204
        )
        val nestedStart = StartBlockController(parent = nestedEcu, id = 2205)

        host.blocks.addAll(listOf(root, outerEcu, intermediateContainer, nestedEcu, nestedStart))
        host.links.add(LinkController(root.id, outerEcu.id))

        stateMachine = StateMachine(host)
        stateMachine.start()
        awaitCondition { nestedEcu.state == BlockController.State.FAILED && !stateMachine.isRunning() }

        assertEquals(BlockController.State.FAILED, nestedEcu.state)
        assertEquals(BlockController.State.IDLE, nestedStart.state)
        assertTrue(
            nestedEcu.failureReason.orEmpty().contains(
                R.string.sim_custom_serial_script_failure_reason_ecu_nested.toString()
            )
        )
    }

    @Test
    fun ecuNestingViolationClearsWhenMovedOutsideTheEnclosingEcu() {
        val outerEcu = EcuContainerBlockController(id = 2210)
        val intermediateContainer = ContainerBlockController(parent = outerEcu, id = 2211)
        val nestedEcu = EcuContainerBlockController(parent = intermediateContainer, id = 2212)

        assertTrue(nestedEcu.hasEcuAncestor())
        val directlyNestedEcu = EcuContainerBlockController(parent = outerEcu, id = 2213)
        assertTrue(directlyNestedEcu.hasEcuAncestor())
        nestedEcu.markNestingViolation("test failure")
        assertEquals(BlockController.State.FAILED, nestedEcu.state)

        nestedEcu.parent = null
        nestedEcu.clearNestingViolation()

        assertFalse(nestedEcu.hasEcuAncestor())
        assertEquals(BlockController.State.IDLE, nestedEcu.state)
        assertEquals(null, nestedEcu.failureReason)
    }

    @Test
    fun ecuBlocksInSeparateContainerBranchesAreNotNested() {
        val rootContainer = ContainerBlockController(id = 2220)
        val nestedContainer = ContainerBlockController(parent = rootContainer, id = 2221)
        val nestedContainerEcu = EcuContainerBlockController(parent = nestedContainer, id = 2222)
        val siblingEcu = EcuContainerBlockController(parent = rootContainer, id = 2223)

        assertFalse(nestedContainerEcu.hasEcuAncestor())
        assertFalse(siblingEcu.hasEcuAncestor())
    }

    @Test
    fun logBlockWritesMessagesRegardlessOfApplicationLogLevel() = runBlocking {
        host = TestHost().apply {
            applicationLogLevel = LogLevel.INFO
        }
        val start = StartBlockController(id = 200)
        val log = LogBlockController(text = "debug message", logLevel = LogLevel.DEBUG, id = 201)
        host.blocks.addAll(listOf(start, log))
        host.links.add(LinkController(start.id, log.id))

        stateMachine = StateMachine(host)
        stateMachine.start()

        awaitCondition {
            host.executionStarts == 1 &&
                log.state == BlockController.State.SUCCESS &&
                !stateMachine.isRunning()
        }

        assertTrue(host.logs.none { it == "debug message" })
        assertEquals(listOf("debug message" to LogLevel.DEBUG), host.unfilteredLogs)
        assertTrue(host.statuses.any { it.message == "debug message" && it.level == LogLevel.DEBUG })
    }

    @Test
    fun scriptStartNotifiesHostToClearItsExecutionLog() = runBlocking {
        host = TestHost()
        val start = StartBlockController(id = 199)
        host.blocks.add(start)

        stateMachine = StateMachine(host)
        stateMachine.start()

        awaitCondition {
            host.executionStarts == 1 &&
                start.state == BlockController.State.SUCCESS &&
                !stateMachine.isRunning()
        }

        assertEquals(1, host.executionStarts)
    }

    @Test
    fun selfLoopingBlockStopsAtItsPerSecondExecutionLimit() = runBlocking {
        host = TestHost()
        val runStates = java.util.concurrent.CopyOnWriteArrayList<Boolean>()
        val listener = object : StateMachine.Listener {
            override fun onBlockStateChanged(
                block: BlockController,
                state: BlockController.State
            ) = Unit

            override fun onRunStateChanged(newState: Boolean) {
                runStates.add(newState)
            }
        }
        val start = StartBlockController(id = 201)
        val loop = LogBlockController(name = "Loop", text = "loop", id = 202)
        host.blocks.addAll(listOf(start, loop))
        host.links.addAll(listOf(LinkController(start.id, loop.id), LinkController(loop.id, loop.id)))

        stateMachine = StateMachine(host, listener, maxBlockExecutionsPerSecond = 4)
        stateMachine.start()

        awaitCondition {
            !stateMachine.isRunning() &&
                host.statuses.any { it.level == LogLevel.ERROR }
        }

        assertFalse(stateMachine.isRunning())
        assertEquals(listOf(true, false), runStates.toList())
        assertEquals(BlockController.State.FAILED, loop.state)
        assertEquals(1, host.statuses.count { it.level == LogLevel.ERROR })
        val status = host.statuses.last()
        assertEquals(LogLevel.ERROR, status.level)
        assertTrue(status.message.contains("Loop"))
        assertTrue(status.details.orEmpty().contains("202"))
        assertTrue(status.details.orEmpty().contains("4"))
        assertEquals(status.details, loop.failureReason)
    }

    @Test
    fun shadowBlocksAreNotExecutionRoots() {
        host = TestHost()
        val entry = LogBlockController(id = 1)
        val target = sendBlock(id = 2, text = "TARGET")
        val shadow = ShadowBlockController(targetId = target.id,
            id = 3
        )

        host.blocks.addAll(listOf(entry, target, shadow))
        host.links.add(LinkController(entry.id, target.id))

        stateMachine = StateMachine(host)

        assertEquals(listOf(entry), stateMachine.containerGetRootBlocks())
    }

    @Test
    fun containerRootSelectionIncludesUnlinkedBlocksAlongsideStartBlocks() {
        host = TestHost()
        val topLevelStart = StartBlockController(id = 1011)
        val topLevelRoot = LogBlockController(text = "top-level root", id = 1012)
        val container = ContainerBlockController(children = mutableListOf(1014, 1015, 1016), id = 1013)
        val nestedRoot = LogBlockController(text = "nested root", parent = container, id = 1014)
        val nestedStart = StartBlockController(parent = container, id = 1015)
        val nestedTarget = LogBlockController(text = "nested target", parent = container, id = 1016)
        host.blocks.addAll(listOf(topLevelStart, topLevelRoot, container, nestedRoot, nestedStart, nestedTarget))
        host.links.addAll(
            listOf(
                LinkController(nestedRoot.id, nestedStart.id),
                LinkController(nestedStart.id, nestedTarget.id)
            )
        )

        stateMachine = StateMachine(host)

        assertEquals(
            setOf(topLevelStart, topLevelRoot, container),
            stateMachine.containerGetRootBlocks().toSet()
        )
        assertEquals(
            setOf(nestedRoot, nestedStart),
            stateMachine.containerGetRootBlocks(container).toSet()
        )
    }

    @Test
    fun unlinkedContainerChildStartsOnlyAfterItsContainerIsReached() = runBlocking {
        host = TestHost()
        val start = StartBlockController(id = 1021)
        val delayBlock = DelayBlockController(timeoutMs = 250, id = 1022)
        val container = ContainerBlockController(children = mutableListOf(1024), id = 1023)
        val child = LogBlockController(text = "inside root", parent = container, id = 1024)
        val afterContainer = sendBlock(id = 1025, text = "DONE")
        host.blocks.addAll(listOf(start, delayBlock, container, child, afterContainer))
        host.links.addAll(
            listOf(
                LinkController(start.id, delayBlock.id),
                LinkController(delayBlock.id, container.id),
                LinkController(container.id, afterContainer.id)
            )
        )

        stateMachine = StateMachine(host)
        stateMachine.start()
        awaitCondition { delayBlock.state == BlockController.State.IN_PROGRESS }

        assertTrue(host.unfilteredLogs.none { it.first == "inside root" })
        assertEquals("DONE", receiveReply())
        awaitCondition { !stateMachine.isRunning() }

        assertEquals(1, host.unfilteredLogs.count { it.first == "inside root" })
        assertEquals(BlockController.State.SUCCESS, container.state)
    }


    @Test
    fun pathRouterDisabledBranchDoesNotBlockJoin() = runBlocking {
        host = TestHost()
        val start = StartBlockController(id = 2801)
        val router = PathRouterBlockController(id = 2802).apply {
            disabledPathTargets.add(2804)
        }
        val enabled = LogBlockController(text = "enabled", id = 2803)
        val disabled = LogBlockController(text = "disabled", id = 2804)
        val join = JoinBlockController(id = 2805)
        val send = sendBlock(id = 2806, text = "JOINED")

        host.blocks.addAll(listOf(start, router, enabled, disabled, join, send))
        host.links.addAll(
            listOf(
                LinkController(start.id, router.id),
                LinkController(router.id, enabled.id),
                LinkController(router.id, disabled.id),
                LinkController(enabled.id, join.id),
                LinkController(disabled.id, join.id),
                LinkController(join.id, send.id)
            )
        )

        stateMachine = StateMachine(host)
        stateMachine.start()

        assertEquals("JOINED", receiveReply())
        awaitCondition { !stateMachine.isRunning() }

        assertEquals(BlockController.State.SUCCESS, enabled.state)
        assertEquals(BlockController.State.IDLE, disabled.state)
        assertEquals(BlockController.State.SUCCESS, join.state)
        assertEquals(BlockController.State.SUCCESS, send.state)
    }

    @Test
    fun disabledPathRouterBranchIsExcludedFromJoinInputs() = runBlocking {
        host = TestHost()
        val start = StartBlockController(id = 3301)
        val router = PathRouterBlockController(id = 3302).apply {
            disabledPathTargets.add(3304)
        }
        val enabled = LogBlockController(text = "enabled", id = 3303)
        val disabled = LogBlockController(text = "disabled", id = 3304)
        val join = JoinBlockController(id = 3305)
        val send = sendBlock(id = 3306, text = "JOINED")

        host.blocks.addAll(listOf(start, router, enabled, disabled, join, send))
        host.links.addAll(
            listOf(
                LinkController(start.id, router.id),
                LinkController(router.id, enabled.id),
                LinkController(router.id, disabled.id),
                LinkController(enabled.id, join.id),
                LinkController(disabled.id, join.id),
                LinkController(join.id, send.id)
            )
        )

        stateMachine = StateMachine(host)
        stateMachine.start()

        assertEquals("JOINED", receiveReply())
        awaitCondition { !stateMachine.isRunning() }

        assertEquals(BlockController.State.SUCCESS, router.state)
        assertEquals(BlockController.State.SUCCESS, enabled.state)
        assertEquals(BlockController.State.IDLE, disabled.state)
        assertEquals(BlockController.State.SUCCESS, join.state)
        assertEquals(BlockController.State.SUCCESS, send.state)
    }




    @Test
    fun pathRouterDoesNotExecuteDisabledOutgoingBranch() = runBlocking {
        host = TestHost()
        val start = StartBlockController(id = 1)
        val router = PathRouterBlockController(id = 2).apply {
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
        val container1 = ContainerBlockController(children = mutableListOf(11),
            id = 1
        )
        val receive1 = receiveBlock(
            id = 11,
            parent = container1,
            text = "FIRST\\r"
        )
        val container2 = ContainerBlockController(children = mutableListOf(21),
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
    fun kwpReceiveUsesQueryAndResponseAddressesAndReturnsVehicleResponse() = runBlocking {
        host = TestHost()
        val root = StartBlockController(id = 2001)
        val ecu = EcuContainerBlockController(
            children = mutableListOf(2003, 2004, 2005),
            queryAddresses = "F1",
            responseAddress = "10",
            protocols = mutableListOf(5),
            id = 2002
        )
        val ecuStart = StartBlockController(parent = ecu, id = 2003)
        val receive = VehicleCommandsReceiveBlockController(
            id = 2004,
            parent = ecu,
            timeoutMs = 5000,
            commands = mutableListOf(VehicleCommandReceiveTrigger("221183", 2005))
        )
        val response = VehicleCommandSendBlockController(
            id = 2005,
            parent = ecu,
            text = "621183028E"
        )
        host.blocks.addAll(listOf(root, ecu, ecuStart, receive, response))
        host.links.addAll(
            listOf(
                LinkController(root.id, ecu.id),
                LinkController(ecuStart.id, receive.id),
                LinkController(receive.id, response.id)
            )
        )

        fun elmState(customHeader: String) = """
            {
              "content": {
                "ignition": true,
                "elm327": {
                  "protocol": 5,
                  "customHeader": "$customHeader",
                  "testerAddress": 241,
                  "ecuAddress": 232,
                  "spaces": false,
                  "headers": false
                }
              }
            }
        """.trimIndent()
        val simulatorState = java.util.concurrent.atomic.AtomicReference(elmState("81 10 F2"))
        stateMachine = StateMachine(host, simulatorStateProvider = { simulatorState.get() })
        stateMachine.start()

        awaitCondition { receive.state == BlockController.State.IN_PROGRESS }
        val request = "221183\r".toByteArray(Charsets.ISO_8859_1)
        assertFalse(stateMachine.canHandle(request, request.size))

        simulatorState.set(elmState("81 11 F1"))
        assertFalse(stateMachine.canHandle(request, request.size))

        simulatorState.set(elmState("81 10 F1"))
        awaitReceive("221183\r")
        sendCommand("221183\r")

        assertEquals("621183028E\r\n>", receiveReply())
        awaitCondition { !stateMachine.isRunning() }
        assertEquals(BlockController.State.SUCCESS, receive.state)
        assertEquals(BlockController.State.SUCCESS, response.state)
    }

    @Test
    fun ecuWaitsUntilAConfiguredProtocolBecomesActive() = runBlocking {
        host = TestHost()
        val root = StartBlockController(id = 2101)
        val ecu = EcuContainerBlockController(
            children = mutableListOf(2103),
            queryAddresses = "7E0",
            responseAddress = "7E8",
            protocols = mutableListOf(6),
            id = 2102,
            waitForProtocol = true
        )
        val childStart = StartBlockController(parent = ecu, id = 2103)
        host.blocks.addAll(listOf(root, ecu, childStart))
        host.links.add(LinkController(root.id, ecu.id))

        fun elmState(protocol: Int, header: String) = """
            {
              "content": {
                "ignition": true,
                "elm327": {
                  "protocol": $protocol,
                  "customHeader": "$header",
                  "spaces": false,
                  "headers": true,
                  "isCan11Bits": true
                }
              }
            }
        """.trimIndent()

        val simulatorState = java.util.concurrent.atomic.AtomicReference(
            elmState(7, "18 DA 10 F1")
        )
        stateMachine = StateMachine(host, simulatorStateProvider = { simulatorState.get() })
        stateMachine.start()

        awaitCondition { ecu.state == BlockController.State.IN_PROGRESS }
        assertTrue(stateMachine.isRunning())
        assertEquals(BlockController.State.IDLE, childStart.state)

        simulatorState.set(elmState(6, "07 E0"))
        awaitCondition { !stateMachine.isRunning() }

        assertEquals(BlockController.State.SUCCESS, ecu.state)
        assertEquals(BlockController.State.SUCCESS, childStart.state)
    }


    @Test
    fun ecuWaitDoesNotRestartChildStartWhileReceiveWaits() = runBlocking {
        host = TestHost()
        val root = StartBlockController(id = 2301)
        val ecu = EcuContainerBlockController(
            children = mutableListOf(2303, 2304, 2305),
            queryAddresses = "797",
            responseAddress = "79A",
            protocols = mutableListOf(6),
            id = 2302,
            waitForProtocol = true
        )
        val childStart = StartBlockController(parent = ecu, id = 2303)
        val receive = VehicleCommandsReceiveBlockController(
            id = 2304,
            parent = ecu,
            timeoutMs = 5000,
            commands = mutableListOf(VehicleCommandReceiveTrigger("010C", 2305))
        )
        val response = SendBlockController(text = "OK", parent = ecu, id = 2305)
        host.blocks.addAll(listOf(root, ecu, childStart, receive, response))
        host.links.addAll(
            listOf(
                LinkController(root.id, ecu.id),
                LinkController(childStart.id, receive.id),
                LinkController(receive.id, response.id)
            )
        )

        fun elmState(protocol: Int, header: String) = """
            {
              "content": {
                "ignition": true,
                "elm327": {
                  "protocol": $protocol,
                  "customHeader": "$header",
                  "spaces": false,
                  "headers": true,
                  "isCan11Bits": true,
                  "can": {
                    "autoFormat": true
                  }
                }
              }
            }
        """.trimIndent()

        val simulatorState = java.util.concurrent.atomic.AtomicReference(
            elmState(7, "18 DA 10 F1")
        )
        val childStartSuccesses = java.util.concurrent.atomic.AtomicInteger()
        val listener = object : StateMachine.Listener {
            override fun onBlockStateChanged(
                block: BlockController,
                state: BlockController.State
            ) {
                if (block === childStart && state == BlockController.State.SUCCESS) {
                    childStartSuccesses.incrementAndGet()
                }
            }

            override fun onRunStateChanged(newState: Boolean) {
            }
        }

        stateMachine = StateMachine(
            host,
            listener = listener,
            simulatorStateProvider = { simulatorState.get() }
        )
        stateMachine.start()

        awaitCondition { ecu.state == BlockController.State.IN_PROGRESS }
        assertEquals(BlockController.State.IDLE, childStart.state)
        assertEquals(BlockController.State.IDLE, receive.state)

        simulatorState.set(elmState(6, "07 97"))
        awaitCondition { receive.state == BlockController.State.IN_PROGRESS }
        delay(150)

        assertTrue(stateMachine.isRunning())
        assertEquals(1, childStartSuccesses.get())
        assertEquals(BlockController.State.SUCCESS, childStart.state)
        assertEquals(BlockController.State.IN_PROGRESS, receive.state)

        awaitReceive("010C\r")
        sendCommand("010C\r")
        assertEquals("OK", receiveReply())
        awaitCondition { !stateMachine.isRunning() }

        assertEquals(1, childStartSuccesses.get())
        assertEquals(BlockController.State.SUCCESS, receive.state)
        assertEquals(BlockController.State.SUCCESS, response.state)
    }

    @Test
    fun canReceiveUsesMixedProtocolAddressesAndShortCan29Address() = runBlocking {
        host = TestHost()
        val root = StartBlockController(id = 2201)
        val ecu = EcuContainerBlockController(
            children = mutableListOf(2203, 2204, 2205),
            queryAddresses = "797, F1",
            responseAddress = "79A, 10",
            protocols = mutableListOf(6, 7),
            id = 2202
        )
        val ecuStart = StartBlockController(parent = ecu, id = 2203)
        val receive = VehicleCommandsReceiveBlockController(
            id = 2204,
            parent = ecu,
            timeoutMs = 5000,
            commands = mutableListOf(VehicleCommandReceiveTrigger("010C", 2205))
        )
        val response = VehicleCommandSendBlockController(
            id = 2205,
            parent = ecu,
            text = "410C1234"
        )
        host.blocks.addAll(listOf(root, ecu, ecuStart, receive, response))
        host.links.addAll(
            listOf(
                LinkController(root.id, ecu.id),
                LinkController(ecuStart.id, receive.id),
                LinkController(receive.id, response.id)
            )
        )

        val simulatorState = """
            {
              "content": {
                "ignition": true,
                "elm327": {
                  "protocol": 7,
                  "customHeader": "18 DA 10 F1",
                  "spaces": false,
                  "headers": true,
                  "isCan29Bits": true,
                  "can": {
                    "autoFormat": true
                  }
                }
              }
            }
        """.trimIndent()
        stateMachine = StateMachine(host, simulatorStateProvider = { simulatorState })
        stateMachine.start()

        awaitCondition { receive.state == BlockController.State.IN_PROGRESS }
        awaitReceive("010C\r")
        sendCommand("010C\r")

        assertTrue(receiveReply().startsWith("18DAF110"))
        awaitCondition { !stateMachine.isRunning() }
        assertEquals(BlockController.State.SUCCESS, receive.state)
        assertEquals(BlockController.State.SUCCESS, response.state)
    }

    @Test
    fun canReceiveUsesConfiguredRequestAndResponseIdentifiers() = runBlocking {
        host = TestHost()
        val root = StartBlockController(id = 2011)
        val ecu = EcuContainerBlockController(
            children = mutableListOf(2013, 2014, 2015),
            queryAddresses = "7E0",
            responseAddress = "7E8",
            protocols = mutableListOf(6),
            id = 2012
        )
        val ecuStart = StartBlockController(parent = ecu, id = 2013)
        val receive = VehicleCommandsReceiveBlockController(
            id = 2014,
            parent = ecu,
            timeoutMs = 5000,
            commands = mutableListOf(VehicleCommandReceiveTrigger("010C", 2015))
        )
        val response = VehicleCommandSendBlockController(
            id = 2015,
            parent = ecu,
            text = "410C1234"
        )
        host.blocks.addAll(listOf(root, ecu, ecuStart, receive, response))
        host.links.addAll(
            listOf(
                LinkController(root.id, ecu.id),
                LinkController(ecuStart.id, receive.id),
                LinkController(receive.id, response.id)
            )
        )

        fun elmState(customHeader: String) = """
            {
              "content": {
                "ignition": true,
                "elm327": {
                  "protocol": 6,
                  "customHeader": "$customHeader",
                  "spaces": false,
                  "headers": true,
                  "isCan11Bits": true,
                  "can": {
                    "autoFormat": true
                  }
                }
              }
            }
        """.trimIndent()
        val simulatorState = java.util.concurrent.atomic.AtomicReference(elmState("07 E1"))
        stateMachine = StateMachine(host, simulatorStateProvider = { simulatorState.get() })
        stateMachine.start()

        awaitCondition { receive.state == BlockController.State.IN_PROGRESS }
        val request = "010C\r".toByteArray(Charsets.ISO_8859_1)
        assertFalse(stateMachine.canHandle(request, request.size))

        simulatorState.set(elmState("07 E0"))
        awaitReceive("010C\r")
        sendCommand("010C\r")

        assertEquals("7E804410C1234\r\n>", receiveReply())
        awaitCondition { !stateMachine.isRunning() }
        assertEquals(BlockController.State.SUCCESS, receive.state)
        assertEquals(BlockController.State.SUCCESS, response.state)
    }

    @Test
    fun canAutoFormatOffDoesNotSendDuplicateResponseFromParallelPathsInSameEcu() = runBlocking {
        host = TestHost()
        val root = StartBlockController(id = 2091)
        val ecu = EcuContainerBlockController(
            children = mutableListOf(2093, 2094, 2095, 2096),
            queryAddresses = "797",
            responseAddress = "79A",
            protocols = mutableListOf(6),
            id = 2092
        )
        val ecuStart = StartBlockController(parent = ecu, id = 2093)
        val receive = VehicleCommandsReceiveBlockController(
            id = 2094,
            parent = ecu,
            timeoutMs = 5000,
            commands = mutableListOf(VehicleCommandReceiveTrigger("221183"))
        )
        val firstResponse = VehicleCommandSendBlockController(
            id = 2095,
            parent = ecu,
            text = "621183028E"
        )
        val secondResponse = VehicleCommandSendBlockController(
            id = 2096,
            parent = ecu,
            text = "621183028E"
        )
        host.blocks.addAll(listOf(root, ecu, ecuStart, receive, firstResponse, secondResponse))
        host.links.addAll(
            listOf(
                LinkController(root.id, ecu.id),
                LinkController(ecuStart.id, receive.id),
                LinkController(receive.id, firstResponse.id),
                LinkController(receive.id, secondResponse.id)
            )
        )

        val simulatorState = """
            {
              "content": {
                "ignition": true,
                "elm327": {
                  "protocol": 6,
                  "customHeader": "07 97",
                  "spaces": true,
                  "headers": true,
                  "isCan11Bits": true,
                  "can": {
                    "autoFormat": false
                  }
                }
              }
            }
        """.trimIndent()
        stateMachine = StateMachine(host, simulatorStateProvider = { simulatorState })
        stateMachine.start()

        awaitReceive("03221183\r")
        sendCommand("03221183\r")

        assertEquals("79A 05 62 11 83 02 8E\r\n>", receiveReply())
        awaitCondition { !stateMachine.isRunning() }

        assertEquals(BlockController.State.SUCCESS, firstResponse.state)
        assertEquals(BlockController.State.SUCCESS, secondResponse.state)

        val buffer = ByteArray(4096)
        val extra = withContext(Dispatchers.IO) {
            stateMachine.recv(buffer, 100)
        }
        assertEquals(0, extra)
    }

    @Test
    fun vehicleCommandsReceiveRoutesToConfiguredOutgoingLink() = runBlocking {
        host = TestHost()
        val start = StartBlockController(id = 861)
        val first = sendBlock(id = 862, text = "FIRST")
        val second = sendBlock(id = 863, text = "SECOND")
        val receive = VehicleCommandsReceiveBlockController(
            id = 864,
            timeoutMs = 2000,
            commands = mutableListOf(
                VehicleCommandReceiveTrigger("010C", second.id),
                VehicleCommandReceiveTrigger("010D", first.id)
            )
        )
        host.blocks.addAll(listOf(start, receive, first, second))
        host.links.addAll(
            listOf(
                LinkController(start.id, receive.id),
                LinkController(receive.id, first.id),
                LinkController(receive.id, second.id)
            )
        )

        stateMachine = StateMachine(host)
        stateMachine.start()
        awaitReceive("010D\r")
        sendCommand("010D\r")

        assertEquals("FIRST", receiveReply())
        awaitCondition { !stateMachine.isRunning() }

        assertEquals(BlockController.State.SUCCESS, first.state)
        assertEquals(BlockController.State.IDLE, second.state)
        assertEquals(BlockController.State.SUCCESS, receive.state)
    }

    @Test
    fun vehicleCommandsReceiveSingleCommandContinuesToEveryLinkedPath() = runBlocking {
        host = TestHost()
        val start = StartBlockController(id = 851)
        val first = sendBlock(id = 852, text = "FIRST")
        val second = sendBlock(id = 853, text = "SECOND")
        val receive = VehicleCommandsReceiveBlockController(
            id = 854,
            timeoutMs = 2000,
            commands = mutableListOf(VehicleCommandReceiveTrigger("010C", first.id))
        )
        host.blocks.addAll(listOf(start, receive, first, second))
        host.links.addAll(listOf(
            LinkController(start.id, receive.id),
            LinkController(receive.id, first.id),
            LinkController(receive.id, second.id)
        ))

        stateMachine = StateMachine(host)
        stateMachine.start()
        awaitReceive("010C\r")
        sendCommand("010C\r")

        val replies = setOf(receiveReply(), receiveReply())
        awaitCondition { !stateMachine.isRunning() }

        assertEquals(setOf("FIRST", "SECOND"), replies)
        assertEquals(BlockController.State.SUCCESS, first.state)
        assertEquals(BlockController.State.SUCCESS, second.state)
    }

    @Test
    fun canProtocolFlagsTakePrecedenceOverScriptManagedProtocolVariable() {
        stateMachine = StateMachine(TestHost())
        assertTrue(stateMachine.isCanProtocolForVehicleCommandMatching(5, true, false))
        assertTrue(stateMachine.isCanProtocolForVehicleCommandMatching(5, false, true))
        assertTrue(stateMachine.isCanProtocolForVehicleCommandMatching(6, false, false))
        assertFalse(stateMachine.isCanProtocolForVehicleCommandMatching(5, false, false))
    }

    @Test
    fun canAutoFormatOffMatchesPciAndObdDataWithoutRequiringCanIdWhenHeadersAreEnabled() {
        stateMachine = StateMachine(TestHost())
        val rawRequest = "02010C"

        val normalized = stateMachine.normalizeVehicleCommandInputForMatching(
            rawRequest,
            canProtocol = true,
            autoFormat = false,
            extendedAddressing = false
        )

        assertEquals("010C", normalized)
        assertEquals(
            listOf("010C"),
            VehicleCommandQueryParser.parse(normalized!!, "\r")
        )
    }

    @Test
    fun canAutoFormatOnMatchesUnframedObdCommand() {
        stateMachine = StateMachine(TestHost())
        assertEquals(
            "010C",
            stateMachine.normalizeVehicleCommandInputForMatching(
                "010C",
                canProtocol = true,
                autoFormat = true,
                extendedAddressing = false
            )
        )
    }

    @Test
    fun canIsoTpSingleFrameParserExtractsVehiclePayloadAndIgnoresCanSpecificBytes() {
        stateMachine = StateMachine(TestHost())
        assertEquals("010C", stateMachine.extractCanIsoTpSingleFramePayload("02010C0000000000"))
        assertEquals("010C", stateMachine.extractCanIsoTpSingleFramePayload("F102010C00000000", true))
        assertEquals("010C", stateMachine.extractCanIsoTpSingleFramePayload("7E8 02 01 0C 00 00 00 00", canHeaderLength = 3))
        assertEquals("010C", stateMachine.extractCanIsoTpSingleFramePayload("7E802010C00000000", canHeaderLength = 3))
        assertEquals("010C", stateMachine.extractCanIsoTpSingleFramePayload("18DAF110 02 01 0C 00 00 00 00", canHeaderLength = 8))
        assertEquals("010C", stateMachine.extractCanIsoTpSingleFramePayload("18 DA F1 10 02 01 0C 00 00 00 00", canHeaderLength = 8))
        assertEquals("010C", stateMachine.extractCanIsoTpSingleFramePayload("F1 02 01 0C 00 00 00 00", extendedAddressing = true))
        assertEquals(null, stateMachine.extractCanIsoTpSingleFramePayload("1008010C00000000"))
        assertEquals(null, stateMachine.extractCanIsoTpSingleFramePayload("02010"))
        assertEquals(
            listOf("010C"),
            VehicleCommandQueryParser.parse(
                stateMachine.extractCanIsoTpSingleFramePayload("02010C0000000000")!!,
                "\r"
            )
        )
        assertEquals(
            "010C",
            stateMachine.extractCanIsoTpSingleFramePayload(
                "7E8 F1 02 01 0C 00 00 00 00",
                extendedAddressing = true,
                canHeaderLength = 3
            )
        )
    }

    @Test
    fun optimizedVehicleRequestTriggersAllMatchingCommandPaths() = runBlocking {
        host = TestHost()
        val start = StartBlockController(id = 871)
        val first = sendBlock(id = 872, text = "SPEED")
        val second = sendBlock(id = 873, text = "RPM")
        val receive = VehicleCommandsReceiveBlockController(
            id = 874,
            timeoutMs = 2000,
            commands = mutableListOf(
                VehicleCommandReceiveTrigger("010C", first.id),
                VehicleCommandReceiveTrigger("010D", second.id)
            )
        )
        host.blocks.addAll(listOf(start, receive, first, second))
        host.links.addAll(
            listOf(
                LinkController(start.id, receive.id),
                LinkController(receive.id, first.id),
                LinkController(receive.id, second.id)
            )
        )

        stateMachine = StateMachine(host)
        stateMachine.start()
        awaitReceive("010C0D4\r")
        sendCommand("010C0D4\r")

        val replies = setOf(receiveReply(), receiveReply())
        awaitCondition { !stateMachine.isRunning() }

        assertEquals(setOf("SPEED", "RPM"), replies)
        assertEquals(BlockController.State.SUCCESS, first.state)
        assertEquals(BlockController.State.SUCCESS, second.state)
        assertEquals(BlockController.State.SUCCESS, receive.state)
    }

    @Test
    fun vehicleCommandPatternCanUseElm327LineEndingVariable() = runBlocking {
        host = TestHost()
        host.currentEol = "\r"

        val start = StartBlockController(id = 881)
        val send = sendBlock(id = 882, text = "MATCHED")
        val receive = VehicleCommandsReceiveBlockController(
            id = 883,
            timeoutMs = 2000,
            commands = mutableListOf(
                VehicleCommandReceiveTrigger("010C\$eol", send.id)
            )
        )
        host.blocks.addAll(listOf(start, receive, send))
        host.links.addAll(
            listOf(
                LinkController(start.id, receive.id),
                LinkController(receive.id, send.id)
            )
        )

        stateMachine = StateMachine(host)
        stateMachine.start()
        awaitReceive("010C\r")
        sendCommand("010C\r")

        assertEquals("MATCHED", receiveReply())
        awaitCondition { !stateMachine.isRunning() }
        assertEquals(BlockController.State.SUCCESS, receive.state)
        assertEquals(BlockController.State.SUCCESS, send.state)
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
    fun nonRootReceiveRestartsAfterUnmatchedInput() = runBlocking {
        host = TestHost()
        val start = StartBlockController(id = 801)
        val receive = receiveBlock(id = 802, text = "MATCH\\r", timeoutMs = 2000)
        val send = sendBlock(id = 803, text = "OK")
        host.blocks.addAll(listOf(start, receive, send))
        host.links.addAll(listOf(LinkController(801, 802), LinkController(802, 803)))

        stateMachine = StateMachine(host)
        stateMachine.start()
        awaitCondition { receive.state == BlockController.State.IN_PROGRESS }

        sendCommand("UNRELATED\r")
        delay(100)

        assertTrue(stateMachine.isRunning())
        assertTrue(stateMachine.canHandle("MATCH\r".toByteArray(), 6))
        assertEquals(BlockController.State.IN_PROGRESS, receive.state)

        sendCommand("MATCH\r")
        assertEquals("OK", receiveReply())
        awaitCondition { !stateMachine.isRunning() }
        assertEquals(BlockController.State.SUCCESS, receive.state)
    }

    @Test
    fun receiveUnmatchExecutesNotGateAndKeepsRetryPath() = runBlocking {
        host = TestHost()
        val start = StartBlockController(id = 811)
        val receive = receiveBlock(id = 812, text = "MATCH\\r", timeoutMs = 2000)
        val not = NotBlockController(id = 813)
        val send = sendBlock(id = 814, text = "UNMATCHED")
        host.blocks.addAll(listOf(start, receive, not, send))
        host.links.addAll(
            listOf(
                LinkController(811, 812),
                LinkController(812, 813),
                LinkController(813, 814)
            )
        )

        stateMachine = StateMachine(host)
        stateMachine.start()
        awaitCondition { receive.state == BlockController.State.IN_PROGRESS }

        sendCommand("OTHER\r")
        assertEquals("UNMATCHED", receiveReply())
        awaitCondition { not.state == BlockController.State.SUCCESS }

        assertTrue(stateMachine.isRunning())
        assertTrue(stateMachine.canHandle("MATCH\r".toByteArray(), 6))
    }

    @Test
    fun receiveRestartStopsAtExecutionRateLimit() = runBlocking {
        host = TestHost()
        val start = StartBlockController(id = 821)
        val receive = receiveBlock(id = 822, text = "MATCH\\r", timeoutMs = 2000)
        host.blocks.addAll(listOf(start, receive))
        host.links.addAll(listOf(LinkController(821, 822)))

        stateMachine = StateMachine(host, maxBlockExecutionsPerSecond = 2)
        stateMachine.start()
        awaitCondition { receive.state == BlockController.State.IN_PROGRESS }

        sendCommand("OTHER\r")
        awaitCondition { receive.state == BlockController.State.IN_PROGRESS }
        sendCommand("OTHER\r")

        awaitCondition {
            !stateMachine.isRunning() &&
                host.statuses.any { it.level == LogLevel.ERROR }
        }

        assertEquals(1, host.statuses.count { it.level == LogLevel.ERROR })
        assertTrue(host.statuses.last().message.contains("822"))
    }

    @Test
    fun modelChangeDoesNotRestartRootAndDuplicateLoopResponses() = runBlocking {
        host = TestHost()
        val start = StartBlockController(id = 70
        )
        val receive = receiveBlock(
            id = 71,
            text = "010C\r"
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
        val start = StartBlockController(id = 10
        )
        val receive = receiveBlock(
            id = 11,
            text = "WAIT\\r",
            timeoutMs = 80,
            restartOnUnmatch = true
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
        assertTrue(receive.failureReason.orEmpty().contains("80"))
    }

    @Test
    fun nonRootReceiveMismatchExplainsExpectedAndReceivedPayload() = runBlocking {
        host = TestHost()
        val start = StartBlockController(id = 13)
        val receive = receiveBlock(
            id = 14,
            text = "WAIT\\r",
            timeoutMs = 2000,
            restartOnUnmatch = false
        )
        val send = sendBlock(id = 15, text = "UNREACHED")
        host.blocks.addAll(listOf(start, receive, send))
        host.links.addAll(
            listOf(
                LinkController(start.id, receive.id),
                LinkController(receive.id, send.id)
            )
        )

        stateMachine = StateMachine(host)
        stateMachine.start()
        awaitCondition { receive.state == BlockController.State.IN_PROGRESS }

        sendCommand("OTHER\r")
        awaitCondition { !stateMachine.isRunning() }

        assertEquals(BlockController.State.FAILED, receive.state)
        assertEquals(BlockController.State.IDLE, send.state)
        assertTrue(receive.failureReason.orEmpty().contains("WAIT\\r"))
        assertTrue(receive.failureReason.orEmpty().contains("OTHER\\r"))
    }

    @Test
    fun vehicleCommandsReceiveTimeoutDoesNotRestartWhenRestartOnUnmatchIsEnabled() = runBlocking {
        host = TestHost()
        val start = StartBlockController(id = 21)
        val receive = VehicleCommandsReceiveBlockController(
            id = 22,
            timeoutMs = 80,
            restartOnUnmatch = true,
            commands = mutableListOf(VehicleCommandReceiveTrigger("010C", 23))
        )
        val send = sendBlock(id = 23, text = "UNREACHED")
        host.blocks.addAll(listOf(start, receive, send))
        host.links.addAll(
            listOf(
                LinkController(21, 22),
                LinkController(22, 23)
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

        val start = StartBlockController(id = 31
        )
        val write = VariableWriteBlockController(variableName = "answer",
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

    @Test
    fun orGateWaitsForEveryIncomingPathBeforeContinuing() = runBlocking {
        host = TestHost()
        val start = StartBlockController(id = 1311)
        val fastBranch = LogBlockController(text = "fast", id = 1312)
        val slowDelay = DelayBlockController(timeoutMs = 300, id = 1313)
        val slowBranch = LogBlockController(text = "slow", id = 1314)
        val gate = OrBlockController(id = 1315)
        val send = sendBlock(id = 1316, text = "ALL_INPUTS_REACHED")
        host.blocks.addAll(listOf(start, fastBranch, slowDelay, slowBranch, gate, send))
        host.links.addAll(
            listOf(
                LinkController(start.id, fastBranch.id),
                LinkController(start.id, slowDelay.id),
                LinkController(slowDelay.id, slowBranch.id),
                LinkController(fastBranch.id, gate.id),
                LinkController(slowBranch.id, gate.id),
                LinkController(gate.id, send.id)
            )
        )

        stateMachine = StateMachine(host)
        stateMachine.start()
        awaitCondition {
            fastBranch.state == BlockController.State.SUCCESS &&
                slowDelay.state == BlockController.State.IN_PROGRESS &&
                gate.state == BlockController.State.IN_PROGRESS
        }

        assertEquals(BlockController.State.IDLE, send.state)
        assertTrue(stateMachine.isRunning())

        assertEquals("ALL_INPUTS_REACHED", receiveReply())
        awaitCondition { !stateMachine.isRunning() }

        assertEquals(BlockController.State.SUCCESS, slowBranch.state)
        assertEquals(BlockController.State.SUCCESS, gate.state)
        assertEquals(BlockController.State.SUCCESS, send.state)
    }

    @Test
    fun joinWaitsForEveryIncomingPathAndContinuesOnce() = runBlocking {
        host = TestHost()
        val start = StartBlockController(id = 901)
        val first = LogBlockController(text = "first", id = 902)
        val delay = DelayBlockController(timeoutMs = 150, id = 903)
        val second = LogBlockController(text = "second", id = 904)
        val join = JoinBlockController(id = 905)
        val send = sendBlock(id = 906, text = "JOINED")

        host.blocks.addAll(listOf(start, first, delay, second, join, send))
        host.links.addAll(
            listOf(
                LinkController(901, 902),
                LinkController(901, 903),
                LinkController(903, 904),
                LinkController(902, 905),
                LinkController(904, 905),
                LinkController(905, 906)
            )
        )

        stateMachine = StateMachine(host)
        stateMachine.start()

        awaitCondition {
            first.state == BlockController.State.SUCCESS &&
                join.state == BlockController.State.IN_PROGRESS
        }
        assertEquals(BlockController.State.IDLE, send.state)

        awaitCondition { send.state == BlockController.State.SUCCESS }
        assertEquals("JOINED", receiveReply())
        awaitCondition { !stateMachine.isRunning() }

        assertEquals(BlockController.State.SUCCESS, join.state)
    }

    @Test
    fun replayLogsToEditorAndSendsResponseWhenLogBlockWasAddedAfterRecording() = runBlocking {
        val editor = TestHost()
        host = TestHost().apply {
            onStatus = { error("The replay script has no attached log panel") }
        }
        val start = StartBlockController(id = 49)
        val receive = ReceiveBlockController(id = 50, text = "010C.*", match = "regex", timeoutMs = 0)
        val log = LogBlockController(id = 89, text = "Engine RPM requested", logLevel = LogLevel.INFO)
        val send = sendBlock(id = 51, text = "41 0C 1A F8\\r>")
        host.blocks.addAll(listOf(start, receive, log, send))
        host.links.addAll(listOf(
            LinkController(start.id, receive.id),
            LinkController(receive.id, log.id),
            LinkController(log.id, send.id),
            LinkController(send.id, receive.id)
        ))

        val clock = ReplayClock()
        stateMachine = StateMachine(host, replayClock = clock, executionOutput = editor)
        stateMachine.startAndWait()
        clock.start()
        val command = "010C\r".toByteArray()
        val responses = java.util.concurrent.CopyOnWriteArrayList<String>()
        repeat(2) {
            awaitReceive("010C\r")
            stateMachine.submit(command, command.size) { responses.add(it.toString(Charsets.ISO_8859_1)) }
            awaitCondition { responses.size == it + 1 }
        }
        awaitReceive("010C\r")
        stateMachine.close()

        assertEquals(1, editor.executionStarts)
        assertEquals(0, host.executionStarts)
        assertEquals(List(2) { "Engine RPM requested" to LogLevel.INFO }, host.unfilteredLogs)
        assertEquals(host.unfilteredLogs, editor.statuses.map { it.message to it.level })
        assertTrue(host.statuses.isEmpty())
        assertEquals(List(2) { "41 0C 1A F8\r>" }, responses)
        assertEquals(BlockController.State.SUCCESS, log.state)
        assertEquals(BlockController.State.SUCCESS, send.state)
    }

    @Test
    fun pausedReplayRetainsCurrentBlockAndContinuesWithQueuedInput() = runBlocking {
        host = TestHost()
        val receive = receiveBlock(id = 1, text = "PING\\r")
        val send = sendBlock(id = 2, text = "OK")
        host.blocks.addAll(listOf(receive, send))
        host.links.add(LinkController(receive.id, send.id))
        val clock = ReplayClock()
        val states = ReplayBlockStates()
        states.start()
        stateMachine = StateMachine(host, object : StateMachine.Listener {
            override fun onBlockStateChanged(block: BlockController, state: BlockController.State) {
                states.update(block.id, state)
            }
            override fun onRunStateChanged(newState: Boolean) = Unit
        }, replayClock = clock)
        clock.start()
        stateMachine.startAndWait()
        awaitReceive("PING\r")
        clock.pause()
        sendCommand("PING\r")
        val drained = withTimeoutOrNull(100) { stateMachine.awaitInputsDrained() }
        assertEquals(null, drained)
        assertEquals(BlockController.State.IN_PROGRESS, states.stateFor(receive.id))
        assertEquals(BlockController.State.IDLE, states.stateFor(send.id))

        clock.resume()
        assertEquals("OK", receiveReply())
        awaitCondition { states.stateFor(send.id) == BlockController.State.SUCCESS }
        assertEquals(1, host.executionStarts)
    }

    @Test
    fun stoppingPausedReplayReleasesWaitingEventsWithoutResumingPlayback() = runBlocking {
        host = TestHost()
        val receive = receiveBlock(id = 1, text = "PING\\r")
        host.blocks.add(receive)
        val clock = ReplayClock()
        stateMachine = StateMachine(host, replayClock = clock)
        clock.start()
        stateMachine.startAndWait()
        awaitReceive("PING\r")
        clock.pause()
        sendCommand("PING\r")
        withTimeout(1_000) { stateMachine.close() }
        assertFalse(stateMachine.isRunning())
        assertFalse(clock.isPaused)
        assertEquals(BlockController.State.IN_PROGRESS, receive.state)
    }

    @Test
    fun replayStopsLiveScriptAndRestoresManagedResponsesBeforePlayback() = runBlocking {
        host = TestHost()
        host.blocks.add(receiveBlock(id = 1, text = "PING\\r"))
        stateMachine = StateMachine(host)
        val bridges = TestBridgeProvider()
        val live = LiveSerialScript(stateMachine, bridges) {}

        for (overlay in listOf(false, true)) {
            live.start(overlay)
            awaitReceive("PING\r")
            if (overlay) assertTrue(bridges.current is SerialScriptOverlayEmu)
            else assertTrue(bridges.current === stateMachine)

            live.stopAndWait()
            assertFalse(stateMachine.isRunning())
            assertTrue(bridges.current === bridges.managed)

            live.updateOverlay(!overlay)
            assertTrue(bridges.current === bridges.managed)
        }
    }

    @Test
    fun scriptPlayWaitsForReplayCleanupBeforeAttachingToBridges() = runBlocking {
        host = TestHost()
        host.blocks.add(receiveBlock(id = 1, text = "PING\\r"))
        stateMachine = StateMachine(host)
        val bridges = TestBridgeProvider()
        val replayClosed = CompletableDeferred<Unit>()
        val live = LiveSerialScript(stateMachine, bridges) { replayClosed.await() }
        val starting = async(start = CoroutineStart.UNDISPATCHED) { live.start(overlay = false) }
        assertFalse(starting.isCompleted)
        assertTrue(bridges.current === bridges.managed)
        assertFalse(stateMachine.isRunning())

        replayClosed.complete(Unit)
        starting.await()
        awaitReceive("PING\r")
        assertTrue(bridges.current === stateMachine)
        live.stopAndWait()
    }

    @Test
    fun cancellingReplayDuringLiveShutdownStillRestoresTheBridge() = runBlocking {
        host = TestHost()
        host.blocks.add(receiveBlock(id = 1, text = "PING\\r"))
        val stopping = CountDownLatch(1)
        val release = CountDownLatch(1)
        stateMachine = StateMachine(host, object : StateMachine.Listener {
            override fun onBlockStateChanged(block: BlockController, state: BlockController.State) = Unit
            override fun onRunStateChanged(newState: Boolean) {
                if (!newState) {
                    stopping.countDown()
                    release.await(3, TimeUnit.SECONDS)
                }
            }
        })
        val bridges = TestBridgeProvider()
        val live = LiveSerialScript(stateMachine, bridges) {}
        live.start(overlay = false)
        awaitReceive("PING\r")

        val shutdown = async(Dispatchers.IO) { live.stopAndWait() }
        try {
            assertTrue(stopping.await(3, TimeUnit.SECONDS))
            assertFalse(shutdown.isCompleted)
            shutdown.cancel()
        } finally {
            release.countDown()
        }
        shutdown.join()
        assertTrue(bridges.current === bridges.managed)
        assertFalse(stateMachine.isRunning())
    }

    private class TestBridgeProvider : EmuInterface.Provider {
        val managed = object : EmuInterface() {
            override fun send(buffer: ByteArray, size: Int, timeoutMs: Long) = Unit
            override fun submit(buffer: ByteArray, size: Int, timeoutMs: Long, onOutput: (ByteArray) -> Unit) = Unit
            override fun recv(buffer: ByteArray, timeoutMs: Long) = 0
        }
        var current: EmuInterface = managed
        override fun getEmu() = current
        override fun setEmu(emu: EmuInterface) { current = emu }
        override fun resetEmu() { current = managed }
    }

    @Test
    fun inputReaderDoesNotRetainCancelledWorkerAcrossRestart() = runBlocking {
        host = TestHost()
        val receive = receiveBlock(id = 931, text = "PING\\r")
        val send = sendBlock(id = 932, text = "OK")
        host.blocks.addAll(listOf(receive, send))
        host.links.add(LinkController(receive.id, send.id))

        stateMachine = StateMachine(host)
        stateMachine.start()
        awaitCondition {
            host.executionStarts == 1 &&
                receive.state == BlockController.State.IN_PROGRESS
        }

        stateMachine.stopAndWait()
        stateMachine.start()
        awaitCondition {
            host.executionStarts == 2 &&
                receive.state == BlockController.State.IN_PROGRESS
        }

        val firstChunk = "PI".toByteArray(Charsets.ISO_8859_1)
        stateMachine.send(firstChunk, firstChunk.size)
        delay(50)

        val secondChunk = "NG\r".toByteArray(Charsets.ISO_8859_1)
        stateMachine.send(secondChunk, secondChunk.size)

        assertEquals("OK", receiveReply())
        awaitCondition { !stateMachine.isRunning() }
    }

    @Test
    fun repeatedModelChangesDoNotCreateAdditionalTickLoops() = runBlocking {
        host = TestHost()
        val start = StartBlockController(id = 941)
        val loop = LogBlockController(name = "Loop", text = "loop", id = 942)
        host.blocks.addAll(listOf(start, loop))
        host.links.addAll(
            listOf(
                LinkController(start.id, loop.id),
                LinkController(loop.id, loop.id)
            )
        )

        stateMachine = StateMachine(host, maxBlockExecutionsPerSecond = 200)
        stateMachine.start()
        repeat(8) {
            stateMachine.customModelChanged()
        }

        delay(450)

        assertTrue(stateMachine.isRunning())
        assertEquals(0, host.statuses.count { it.level == LogLevel.ERROR })
    }

    @Test
    fun staleTimeoutMustMatchBlockAndWaitGeneration() {
        host = TestHost()
        val first = receiveBlock(id = 951, text = "FIRST\\r")
        val second = receiveBlock(id = 952, text = "SECOND\\r")
        host.blocks.addAll(listOf(first, second))
        stateMachine = StateMachine(host)

        val path = StateMachine.Path(
            id = 1,
            origin = first,
            block = first,
            state = StateMachine.State.WAIT,
            waitGeneration = 4L
        )

        assertTrue(stateMachine.isCurrentTimeout(path, first.id, 4L))
        assertFalse(stateMachine.isCurrentTimeout(path, second.id, 4L))

        path.block = second
        path.state = StateMachine.State.READY
        assertFalse(stateMachine.isCurrentTimeout(path, first.id, 4L))
        assertFalse(stateMachine.isCurrentTimeout(path, second.id, 4L))

        path.waitGeneration = 5L
        path.state = StateMachine.State.WAIT
        assertFalse(stateMachine.isCurrentTimeout(path, second.id, 4L))
        assertTrue(stateMachine.isCurrentTimeout(path, second.id, 5L))

        path.state = StateMachine.State.READY
        assertFalse(stateMachine.isCurrentTimeout(path, second.id, 5L))
    }

    @Test
    fun oneConnectionEventWakesEveryMatchingConnectedAndDisconnectedBlock() = runBlocking {
        host = TestHost()
        val connectedFirst = ClientConnectedBlockController(timeoutMs = 0, id = 981)
        val connectedSecond = ClientConnectedBlockController(timeoutMs = 0, id = 982)
        val disconnectedFirst = ClientDisconnectedBlockController(timeoutMs = 0, id = 983)
        val disconnectedSecond = ClientDisconnectedBlockController(timeoutMs = 0, id = 984)
        val connectedReplyFirst = sendBlock(id = 985, text = "CONNECTED_1")
        val connectedReplySecond = sendBlock(id = 986, text = "CONNECTED_2")
        val disconnectedReplyFirst = sendBlock(id = 987, text = "DISCONNECTED_1")
        val disconnectedReplySecond = sendBlock(id = 988, text = "DISCONNECTED_2")
        host.blocks.addAll(
            listOf(
                connectedFirst,
                connectedSecond,
                disconnectedFirst,
                disconnectedSecond,
                connectedReplyFirst,
                connectedReplySecond,
                disconnectedReplyFirst,
                disconnectedReplySecond
            )
        )
        host.links.addAll(
            listOf(
                LinkController(connectedFirst.id, connectedReplyFirst.id),
                LinkController(connectedSecond.id, connectedReplySecond.id),
                LinkController(disconnectedFirst.id, disconnectedReplyFirst.id),
                LinkController(disconnectedSecond.id, disconnectedReplySecond.id)
            )
        )

        stateMachine = StateMachine(host)
        stateMachine.start()
        awaitCondition {
            connectedFirst.state == BlockController.State.IN_PROGRESS &&
                connectedSecond.state == BlockController.State.IN_PROGRESS &&
                disconnectedFirst.state == BlockController.State.IN_PROGRESS &&
                disconnectedSecond.state == BlockController.State.IN_PROGRESS
        }

        stateMachine.onClientConnected("client")
        assertEquals(setOf("CONNECTED_1", "CONNECTED_2"), setOf(receiveReply(), receiveReply()))
        awaitCondition {
            disconnectedFirst.state == BlockController.State.IN_PROGRESS &&
                disconnectedSecond.state == BlockController.State.IN_PROGRESS
        }

        stateMachine.onClientDisconnected("client")
        assertEquals(setOf("DISCONNECTED_1", "DISCONNECTED_2"), setOf(receiveReply(), receiveReply()))
        awaitCondition { !stateMachine.isRunning() }

        assertEquals(BlockController.State.SUCCESS, connectedReplyFirst.state)
        assertEquals(BlockController.State.SUCCESS, connectedReplySecond.state)
        assertEquals(BlockController.State.SUCCESS, disconnectedReplyFirst.state)
        assertEquals(BlockController.State.SUCCESS, disconnectedReplySecond.state)
    }

    @Test
    fun connectionEventsReceivedWhileStoppedAreIgnored() = runBlocking {
        host = TestHost()
        val connected = ClientConnectedBlockController(timeoutMs = 0, id = 961)
        val send = sendBlock(id = 962, text = "CONNECTED")
        host.blocks.addAll(listOf(connected, send))
        host.links.add(LinkController(connected.id, send.id))

        stateMachine = StateMachine(host)
        stateMachine.onClientConnected("inactive")
        stateMachine.start()

        awaitCondition {
            connected.state == BlockController.State.IN_PROGRESS ||
                connected.state == BlockController.State.SUCCESS
        }
        assertEquals(BlockController.State.IN_PROGRESS, connected.state)
        assertEquals(BlockController.State.IDLE, send.state)

        stateMachine.onClientConnected("active")
        assertEquals("CONNECTED", receiveReply())
        awaitCondition { !stateMachine.isRunning() }
    }

    @Test
    fun pendingConnectionEventsAreClearedWhenExecutionStops() = runBlocking {
        host = TestHost()
        val start = StartBlockController(id = 971)
        val delayBlock = DelayBlockController(timeoutMs = 100, id = 972)
        val connected = ClientConnectedBlockController(timeoutMs = 0, id = 973)
        val send = sendBlock(id = 974, text = "CONNECTED")
        host.blocks.addAll(listOf(start, delayBlock, connected, send))
        host.links.addAll(
            listOf(
                LinkController(start.id, delayBlock.id),
                LinkController(delayBlock.id, connected.id),
                LinkController(connected.id, send.id)
            )
        )

        stateMachine = StateMachine(host)
        stateMachine.start()
        awaitCondition {
            host.executionStarts == 1 &&
                delayBlock.state == BlockController.State.IN_PROGRESS
        }
        stateMachine.onClientConnected("pending")
        stateMachine.stopAndWait()

        stateMachine.start()
        awaitCondition { host.executionStarts == 2 }
        awaitCondition {
            connected.state == BlockController.State.IN_PROGRESS ||
                connected.state == BlockController.State.SUCCESS
        }

        assertEquals(BlockController.State.IN_PROGRESS, connected.state)
        assertEquals(BlockController.State.IDLE, send.state)

        stateMachine.onClientConnected("current")
        assertEquals("CONNECTED", receiveReply())
        awaitCondition { !stateMachine.isRunning() }
    }

    @Test
    fun receiveBlockMatchesCrlfSplitAcrossInputChunks() = runBlocking {
        host = TestHost()
        val firstReceive = receiveBlock(id = 981, text = "PING\\r")
        val firstSend = sendBlock(id = 982, text = "ONE")
        val secondReceive = receiveBlock(id = 983, text = "NEXT\\r")
        val secondSend = sendBlock(id = 984, text = "TWO")
        host.blocks.addAll(listOf(firstReceive, firstSend, secondReceive, secondSend))
        host.links.addAll(
            listOf(
                LinkController(firstReceive.id, firstSend.id),
                LinkController(firstSend.id, secondReceive.id),
                LinkController(secondReceive.id, secondSend.id)
            )
        )

        stateMachine = StateMachine(host)
        stateMachine.start()
        awaitCondition { firstReceive.state == BlockController.State.IN_PROGRESS }

        val firstChunk = "PING\r".toByteArray(Charsets.ISO_8859_1)
        stateMachine.send(firstChunk, firstChunk.size)
        assertEquals("ONE", receiveReply())
        awaitCondition { secondReceive.state == BlockController.State.IN_PROGRESS }

        val secondChunk = "\nNEXT\r".toByteArray(Charsets.ISO_8859_1)
        stateMachine.send(secondChunk, secondChunk.size)
        assertEquals("TWO", receiveReply())
        awaitCondition { !stateMachine.isRunning() }
    }

    @Test
    fun staleReceiveEventFromPreviousRunIsIgnoredAfterImmediateRestart() = runBlocking {
        host = TestHost()
        val receive = receiveBlock(id = 991, text = "PING\\r")
        val send = sendBlock(id = 992, text = "OK")
        val holdLog = LogBlockController(text = "hold", id = 993)
        host.blocks.addAll(listOf(receive, send, holdLog))
        host.links.add(LinkController(receive.id, send.id))

        val logEntered = CountDownLatch(1)
        val releaseLog = CountDownLatch(1)
        host.onStatus = { status ->
            if (status.message == "hold" && logEntered.count > 0) {
                logEntered.countDown()
                check(releaseLog.await(5, TimeUnit.SECONDS))
            }
        }

        stateMachine = StateMachine(host)
        stateMachine.start()
        assertTrue(logEntered.await(3, TimeUnit.SECONDS))
        assertEquals(BlockController.State.IN_PROGRESS, receive.state)

        stateMachine.stop()
        stateMachine.start()
        val staleInput = "PING\r".toByteArray(Charsets.ISO_8859_1)
        stateMachine.send(staleInput, staleInput.size)
        delay(100)
        releaseLog.countDown()

        awaitCondition {
            host.executionStarts == 2 &&
                receive.state == BlockController.State.IN_PROGRESS
        }
        delay(100)

        assertEquals(BlockController.State.IN_PROGRESS, receive.state)
        assertEquals(BlockController.State.IDLE, send.state)

        val currentInput = "PING\r".toByteArray(Charsets.ISO_8859_1)
        stateMachine.send(currentInput, currentInput.size)
        assertEquals("OK", receiveReply())
        awaitCondition { !stateMachine.isRunning() }
    }

    @Test
    fun staleClientConnectionEventFromPreviousRunIsIgnoredAfterImmediateRestart() = runBlocking {
        host = TestHost()
        val connected = ClientConnectedBlockController(timeoutMs = 0, id = 1001)
        val send = sendBlock(id = 1002, text = "CONNECTED")
        val holdLog = LogBlockController(text = "hold", id = 1003)
        host.blocks.addAll(listOf(connected, send, holdLog))
        host.links.add(LinkController(connected.id, send.id))

        val logEntered = CountDownLatch(1)
        val releaseLog = CountDownLatch(1)
        host.onStatus = { status ->
            if (status.message == "hold" && logEntered.count > 0) {
                logEntered.countDown()
                check(releaseLog.await(5, TimeUnit.SECONDS))
            }
        }

        stateMachine = StateMachine(host)
        stateMachine.start()
        assertTrue(logEntered.await(3, TimeUnit.SECONDS))
        assertEquals(BlockController.State.IN_PROGRESS, connected.state)

        stateMachine.stop()
        stateMachine.start()
        stateMachine.onClientConnected("previous-run")
        releaseLog.countDown()

        awaitCondition {
            host.executionStarts == 2 &&
                connected.state == BlockController.State.IN_PROGRESS
        }
        delay(100)

        assertEquals(BlockController.State.IN_PROGRESS, connected.state)
        assertEquals(BlockController.State.IDLE, send.state)

        stateMachine.onClientConnected("current-run")
        assertEquals("CONNECTED", receiveReply())
        awaitCondition { !stateMachine.isRunning() }
    }

    @Test
    fun modelChangesDoNotRestartCompletedContainerChildren() = runBlocking {
        host = TestHost()
        val start = StartBlockController(id = 1101)
        val container = ContainerBlockController(children = mutableListOf(1103, 1104), id = 1102)
        val log = LogBlockController(text = "once", parent = container, id = 1103)
        val delayBlock = DelayBlockController(timeoutMs = 250, parent = container, id = 1104)
        val send = sendBlock(id = 1105, text = "DONE")
        host.blocks.addAll(listOf(start, container, log, delayBlock, send))
        host.links.addAll(
            listOf(
                LinkController(start.id, container.id),
                LinkController(container.id, send.id)
            )
        )

        stateMachine = StateMachine(host)
        stateMachine.start()
        awaitCondition {
            log.state == BlockController.State.SUCCESS &&
                delayBlock.state == BlockController.State.IN_PROGRESS &&
                container.state == BlockController.State.IN_PROGRESS
        }

        stateMachine.customModelChanged()
        delay(100)

        assertEquals(BlockController.State.IN_PROGRESS, container.state)
        assertEquals(1, host.unfilteredLogs.count { it.first == "once" })

        assertEquals("DONE", receiveReply())
        awaitCondition { !stateMachine.isRunning() }
        assertEquals(1, host.unfilteredLogs.count { it.first == "once" })
    }

    @Test
    fun zeroDurationDelayCompletesWithoutWaiting() = runBlocking {
        host = TestHost()
        val start = StartBlockController(id = 1201)
        val delayBlock = DelayBlockController(timeoutMs = 0, id = 1202)
        val send = sendBlock(id = 1203, text = "DONE")
        host.blocks.addAll(listOf(start, delayBlock, send))
        host.links.addAll(
            listOf(
                LinkController(start.id, delayBlock.id),
                LinkController(delayBlock.id, send.id)
            )
        )

        stateMachine = StateMachine(host)
        stateMachine.start()

        assertEquals("DONE", receiveReply())
        awaitCondition { !stateMachine.isRunning() }
        assertEquals(BlockController.State.SUCCESS, delayBlock.state)
        assertEquals(BlockController.State.SUCCESS, send.state)
    }

    @Test
    fun failedChildDoesNotFailItsContainer() = runBlocking {
        host = TestHost()
        val start = StartBlockController(id = 1321)
        val container = ContainerBlockController(children = mutableListOf(1323), id = 1322)
        val failingWrite = VariableWriteBlockController(
            variableName = "value",
            valueExpression = "(",
            parent = container,
            id = 1323
        )
        val afterContainer = sendBlock(id = 1324, text = "DONE")
        host.blocks.addAll(listOf(start, container, failingWrite, afterContainer))
        host.links.addAll(
            listOf(
                LinkController(start.id, container.id),
                LinkController(container.id, afterContainer.id)
            )
        )

        stateMachine = StateMachine(host)
        stateMachine.start()

        assertEquals("DONE", receiveReply())
        awaitCondition { !stateMachine.isRunning() }

        assertEquals(BlockController.State.FAILED, failingWrite.state)
        assertEquals(BlockController.State.SUCCESS, container.state)
        assertEquals(BlockController.State.SUCCESS, afterContainer.state)
    }

    @Test
    fun containerWaitsForPendingSiblingThenSucceedsDespiteChildFailure() = runBlocking {
        host = TestHost()
        val start = StartBlockController(id = 1301)
        val container = ContainerBlockController(children = mutableListOf(1303, 1304), id = 1302)
        val failingWrite = VariableWriteBlockController(
            variableName = "value",
            valueExpression = "(",
            parent = container,
            id = 1303
        )
        val pendingDelay = DelayBlockController(timeoutMs = 350, parent = container, id = 1304)
        val afterContainer = sendBlock(id = 1305, text = "SHOULD_NOT_RUN")

        host.blocks.addAll(listOf(start, container, failingWrite, pendingDelay, afterContainer))
        host.links.addAll(
            listOf(
                LinkController(start.id, container.id),
                LinkController(container.id, afterContainer.id)
            )
        )

        stateMachine = StateMachine(host)
        stateMachine.start()

        awaitCondition {
            failingWrite.state == BlockController.State.FAILED &&
                pendingDelay.state == BlockController.State.IN_PROGRESS
        }
        delay(100)

        assertEquals(BlockController.State.IN_PROGRESS, container.state)
        assertEquals(BlockController.State.IDLE, afterContainer.state)
        assertTrue(stateMachine.isRunning())

        awaitCondition { pendingDelay.state == BlockController.State.SUCCESS }
        assertEquals("SHOULD_NOT_RUN", receiveReply())
        awaitCondition { !stateMachine.isRunning() }

        assertEquals(BlockController.State.SUCCESS, container.state)
        assertEquals(BlockController.State.SUCCESS, afterContainer.state)
    }

    @Test
    fun notGateWithoutInputsFailsInsteadOfWaitingForever() = runBlocking {
        host = TestHost()
        val not = NotBlockController(id = 1401)
        host.blocks.add(not)

        stateMachine = StateMachine(host)
        stateMachine.start()

        awaitCondition {
            not.state == BlockController.State.FAILED &&
                !stateMachine.isRunning()
        }

        assertEquals(BlockController.State.FAILED, not.state)
        assertTrue(not.failureReason.orEmpty().isNotBlank())
    }

    @Test
    fun exactReceiveBlockMatchesCrlfTerminatedInput() = runBlocking {
        host = TestHost()
        val receive = receiveBlock(id = 1501, text = "PING\\r")
        val send = sendBlock(id = 1502, text = "OK")
        host.blocks.addAll(listOf(receive, send))
        host.links.add(LinkController(receive.id, send.id))

        stateMachine = StateMachine(host)
        stateMachine.start()
        awaitCondition { receive.state == BlockController.State.IN_PROGRESS }

        val input = "PING\r\n".toByteArray(Charsets.ISO_8859_1)
        awaitCondition { stateMachine.canHandle(input, input.size) }
        assertTrue(stateMachine.canHandle(input, input.size))
        stateMachine.send(input, input.size)

        assertEquals("OK", receiveReply())
        awaitCondition { !stateMachine.isRunning() }
    }

    @Test
    fun invalidReceiveRegexIsReportedByStateMachineInsteadOfFallingBack() = runBlocking {
        host = TestHost()
        val receive = ReceiveBlockController(
            timeoutMs = 0,
            match = "regex",
            text = "(",
            id = 1601
        )
        host.blocks.add(receive)

        stateMachine = StateMachine(host)
        stateMachine.start()
        awaitCondition { receive.state == BlockController.State.IN_PROGRESS }

        val input = "PING\r".toByteArray(Charsets.ISO_8859_1)
        awaitCondition { stateMachine.canHandle(input, input.size) }
        assertTrue(stateMachine.canHandle(input, input.size))
        stateMachine.send(input, input.size)

        awaitCondition { !stateMachine.isRunning() }

        assertEquals(BlockController.State.FAILED, receive.state)
        assertTrue(receive.failureReason.orEmpty().isNotBlank())
    }

    @Test
    fun delayedStateLoopDoesNotAccumulateTickEvents() = runBlocking {
        host = TestHost()
        val start = StartBlockController(id = 1701)
        val loop = LogBlockController(text = "loop", id = 1702)
        host.blocks.addAll(listOf(start, loop))
        host.links.addAll(
            listOf(
                LinkController(start.id, loop.id),
                LinkController(loop.id, loop.id)
            )
        )

        val logEntered = CountDownLatch(1)
        val releaseLog = CountDownLatch(1)
        host.onStatus = { status ->
            if (status.message == "loop" && logEntered.count > 0) {
                logEntered.countDown()
                check(releaseLog.await(5, TimeUnit.SECONDS))
            }
        }

        stateMachine = StateMachine(host, maxBlockExecutionsPerSecond = 150)
        stateMachine.start()
        assertTrue(logEntered.await(3, TimeUnit.SECONDS))

        delay(2200)
        releaseLog.countDown()
        delay(250)

        assertTrue(stateMachine.isRunning())
        assertEquals(0, host.statuses.count { it.level == LogLevel.ERROR })
    }

    @Test
    fun stateLoopSurvivesUnexpectedEventHandlerException() = runBlocking {
        host = TestHost().apply {
            resetBlockStatesFailure = IllegalStateException("reset failure")
        }
        val start = StartBlockController(id = 1801)
        val send = sendBlock(id = 1802, text = "RECOVERED")
        host.blocks.addAll(listOf(start, send))
        host.links.add(LinkController(start.id, send.id))

        stateMachine = StateMachine(host)
        stateMachine.start()

        awaitCondition {
            host.statuses.any {
                it.level == LogLevel.ERROR &&
                    it.message.contains("State machine event Start failed")
            }
        }
        assertFalse(stateMachine.isRunning())

        stateMachine.start()
        assertEquals("RECOVERED", receiveReply())
        awaitCondition { !stateMachine.isRunning() }

        assertEquals(2, host.executionStarts)
        assertEquals(BlockController.State.SUCCESS, send.state)
    }

    @Test
    fun blockedReceiveReturnsWhenExecutionStops() = runBlocking {
        host = TestHost()
        val start = StartBlockController(id = 1901)
        val delayBlock = DelayBlockController(timeoutMs = 5000, id = 1902)
        val send = sendBlock(id = 1903, text = "NEXT RUN")
        host.blocks.addAll(listOf(start, delayBlock, send))
        host.links.addAll(
            listOf(
                LinkController(start.id, delayBlock.id),
                LinkController(delayBlock.id, send.id)
            )
        )

        stateMachine = StateMachine(host)
        stateMachine.start()
        awaitCondition {
            stateMachine.isRunning() &&
                delayBlock.state == BlockController.State.IN_PROGRESS
        }

        val receiveStarted = CountDownLatch(1)
        val pendingReceive = async(Dispatchers.IO) {
            receiveStarted.countDown()
            stateMachine.recv(ByteArray(64), 0)
        }
        assertTrue(receiveStarted.await(1, TimeUnit.SECONDS))
        delay(50)
        stateMachine.stopAndWait()

        val result = withTimeout(1000) { pendingReceive.await() }
        assertEquals("A stopped execution must wake a blocking receive", 0, result)
    }

    @Test
    fun blockedReceiveFromPreviousRunDoesNotConsumeRestartOutput() = runBlocking {
        host = TestHost()
        val start = StartBlockController(id = 1911)
        val delayBlock = DelayBlockController(timeoutMs = 5000, id = 1912)
        val send = sendBlock(id = 1913, text = "NEXT RUN")
        host.blocks.addAll(listOf(start, delayBlock, send))
        host.links.addAll(
            listOf(
                LinkController(start.id, delayBlock.id),
                LinkController(delayBlock.id, send.id)
            )
        )

        stateMachine = StateMachine(host)
        stateMachine.start()
        awaitCondition { delayBlock.state == BlockController.State.IN_PROGRESS }

        val receiveStarted = CountDownLatch(1)
        val pendingReceive = async(Dispatchers.IO) {
            receiveStarted.countDown()
            stateMachine.recv(ByteArray(64), 0)
        }
        assertTrue(receiveStarted.await(1, TimeUnit.SECONDS))
        delay(50)
        stateMachine.stopAndWait()
        assertEquals(0, withTimeout(1000) { pendingReceive.await() })

        delayBlock.timeoutMs = 0
        stateMachine.start()
        awaitCondition { send.state == BlockController.State.SUCCESS && !stateMachine.isRunning() }

        val buffer = ByteArray(64)
        val size = withContext(Dispatchers.IO) {
            stateMachine.recv(buffer, 1000)
        }
        assertTrue("Expected a reply from the new execution", size > 0)
        assertEquals("NEXT RUN", String(buffer, 0, size, Charsets.ISO_8859_1))
    }

    @Test
    fun removedSimulatorJsonFieldsDoNotRemainAsStaleVariables() = runBlocking {
        host = TestHost()
        val receive = receiveBlock(id = 2001, text = "MATCH\\r")
        host.blocks.add(receive)

        val simulatorState = java.util.concurrent.atomic.AtomicReference(
            """{"schema":"autodiag/sim/any","version":1,"content":{"ignition":true,"transient":123,"elm327":{"protocol":6,"spaces":false,"headers":false}}}"""
        )
        stateMachine = StateMachine(host, simulatorStateProvider = { simulatorState.get() })
        stateMachine.start()
        awaitCondition { receive.state == BlockController.State.IN_PROGRESS }

        assertEquals(123, stateMachine.getVariablesSnapshot()["sim_transient"])

        simulatorState.set(
            """{"schema":"autodiag/sim/any","version":1,"content":{"ignition":true,"elm327":{"protocol":6,"spaces":false,"headers":false}}}"""
        )
        val unmatched = "OTHER\r".toByteArray(Charsets.ISO_8859_1)
        assertFalse(stateMachine.canHandle(unmatched, unmatched.size))

        assertFalse(stateMachine.getVariablesSnapshot().containsKey("sim_transient"))
        stateMachine.stopAndWait()
    }

    @Test
    fun modelChangeDoesNotDuplicateAnActivePathThatBecomesARoot() = runBlocking {
        host = TestHost()
        val root = LogBlockController(text = "root", id = 2101)
        val delayBlock = DelayBlockController(timeoutMs = 250, id = 2102)
        val send = sendBlock(id = 2103, text = "DONE")
        host.blocks.addAll(listOf(root, delayBlock, send))
        val rootLink = LinkController(root.id, delayBlock.id)
        host.links.addAll(
            listOf(
                rootLink,
                LinkController(delayBlock.id, send.id)
            )
        )

        stateMachine = StateMachine(host)
        stateMachine.start()
        awaitCondition { delayBlock.state == BlockController.State.IN_PROGRESS }

        host.links.remove(rootLink)
        stateMachine.customModelChanged()

        assertEquals("DONE", receiveReply())
        awaitCondition { !stateMachine.isRunning() }

        val buffer = ByteArray(64)
        val extra = withContext(Dispatchers.IO) {
            stateMachine.recv(buffer, 150)
        }
        assertEquals(0, extra)
        assertEquals(1, host.unfilteredLogs.count { it.first == "root" })
        assertEquals(BlockController.State.SUCCESS, delayBlock.state)
        assertEquals(BlockController.State.SUCCESS, send.state)
    }

    @Test
    fun startWithoutExecutionRootsDoesNotLeaveBridgeReceiveBlocked() = runBlocking {
        host = TestHost()
        stateMachine = StateMachine(host)

        stateMachine.start()
        awaitCondition { host.noExecutionEntryErrors == 1 }

        val pendingReceive = async(Dispatchers.IO) {
            stateMachine.recv(ByteArray(64), 0)
        }
        assertEquals(0, withTimeout(500) { pendingReceive.await() })
    }

    @Test
    fun outputFromSupersededExecutionIsDiscarded() = runBlocking {
        host = TestHost().apply {
            currentEol = "\r"
        }
        val eolEntered = CountDownLatch(1)
        val releaseEol = CountDownLatch(1)
        val blockFirstEol = java.util.concurrent.atomic.AtomicBoolean(true)
        host.onGetEol = {
            if (blockFirstEol.compareAndSet(true, false)) {
                eolEntered.countDown()
                check(releaseEol.await(5, TimeUnit.SECONDS))
            }
        }

        val start = StartBlockController(id = 2301)
        val send = sendBlock(id = 2302, text = "OLD\$eol")
        host.blocks.addAll(listOf(start, send))
        host.links.add(LinkController(start.id, send.id))

        stateMachine = StateMachine(host)
        stateMachine.start()
        assertTrue(eolEntered.await(3, TimeUnit.SECONDS))

        stateMachine.start()
        send.text = "NEW\$eol"
        val response = async(Dispatchers.IO) {
            val buffer = ByteArray(64)
            val size = stateMachine.recv(buffer, 3000)
            if (size > 0) String(buffer, 0, size, Charsets.ISO_8859_1) else ""
        }

        releaseEol.countDown()

        assertEquals("NEW\r", withTimeout(4000) { response.await() })
        awaitCondition { !stateMachine.isRunning() }
        assertEquals(BlockController.State.SUCCESS, send.state)
    }

    @Test
    fun queuedReceiveFromPreviousRunIsIgnoredAfterImmediateRestart() = runBlocking {
        host = TestHost()
        val receive = receiveBlock(id = 2401, text = "PING\\r")
        val send = sendBlock(id = 2402, text = "OK")
        val holdLog = LogBlockController(text = "hold", id = 2403)
        host.blocks.addAll(listOf(receive, send, holdLog))
        host.links.add(LinkController(receive.id, send.id))

        val holdEntered = CountDownLatch(1)
        val releaseHold = CountDownLatch(1)
        val blockFirstHold = java.util.concurrent.atomic.AtomicBoolean(true)
        host.onStatus = { status ->
            if (status.message == "hold" && blockFirstHold.compareAndSet(true, false)) {
                holdEntered.countDown()
                check(releaseHold.await(5, TimeUnit.SECONDS))
            }
        }

        val receiveSuccesses = java.util.concurrent.CopyOnWriteArrayList<Int>()
        val listener = object : StateMachine.Listener {
            override fun onBlockStateChanged(
                block: BlockController,
                state: BlockController.State
            ) {
                if (block.id == receive.id && state == BlockController.State.SUCCESS) {
                    receiveSuccesses.add(block.id)
                }
            }

            override fun onRunStateChanged(newState: Boolean) = Unit
        }

        stateMachine = StateMachine(host, listener)
        stateMachine.start()
        assertTrue(holdEntered.await(3, TimeUnit.SECONDS))
        awaitCondition { receive.state == BlockController.State.IN_PROGRESS }

        val staleInput = "PING\r".toByteArray(Charsets.ISO_8859_1)
        stateMachine.send(staleInput, staleInput.size)
        delay(100)
        stateMachine.start()
        releaseHold.countDown()

        awaitCondition {
            host.executionStarts == 2 &&
                receive.state == BlockController.State.IN_PROGRESS
        }
        delay(100)

        assertTrue(receiveSuccesses.isEmpty())
        assertEquals(BlockController.State.IDLE, send.state)

        val currentInput = "PING\r".toByteArray(Charsets.ISO_8859_1)
        stateMachine.send(currentInput, currentInput.size)
        assertEquals("OK", receiveReply())
        awaitCondition { !stateMachine.isRunning() }

        assertEquals(listOf(receive.id), receiveSuccesses.toList())
    }

    @Test
    fun containerWithOnlyShadowChildrenCompletesAsEmpty() = runBlocking {
        host = TestHost()
        val start = StartBlockController(id = 3191)
        val container = ContainerBlockController(children = mutableListOf(3193), id = 3192)
        val shadow = ShadowBlockController(targetId = 9999, parent = container, id = 3193)
        val send = sendBlock(id = 3194, text = "DONE")
        host.blocks.addAll(listOf(start, container, shadow, send))
        host.links.addAll(
            listOf(
                LinkController(start.id, container.id),
                LinkController(container.id, send.id)
            )
        )

        stateMachine = StateMachine(host)
        stateMachine.start()

        assertEquals("DONE", receiveReply())
        awaitCondition { !stateMachine.isRunning() }

        assertEquals(BlockController.State.SUCCESS, container.state)
        assertEquals(BlockController.State.IDLE, shadow.state)
        assertEquals(BlockController.State.SUCCESS, send.state)
    }

    @Test
    fun emptyContainerExecutesItsSuccessorExactlyOnce() = runBlocking {
        host = TestHost()
        val start = StartBlockController(id = 3201)
        val emptyContainer = ContainerBlockController(children = mutableListOf(), id = 3202)
        val successorLog = LogBlockController(text = "after empty container", id = 3203)
        val send = sendBlock(id = 3204, text = "DONE")
        host.blocks.addAll(listOf(start, emptyContainer, successorLog, send))
        host.links.addAll(
            listOf(
                LinkController(start.id, emptyContainer.id),
                LinkController(emptyContainer.id, successorLog.id),
                LinkController(successorLog.id, send.id)
            )
        )

        stateMachine = StateMachine(host)
        stateMachine.start()

        assertEquals("DONE", receiveReply())
        awaitCondition { !stateMachine.isRunning() }

        assertEquals(1, host.unfilteredLogs.count { it.first == "after empty container" })
        assertEquals(BlockController.State.SUCCESS, emptyContainer.state)
        assertEquals(BlockController.State.SUCCESS, successorLog.state)
        assertEquals(BlockController.State.SUCCESS, send.state)
    }

    @Test
    fun emptyNestedContainerExecutesItsSuccessorAndCompletesParent() = runBlocking {
        host = TestHost()
        val start = StartBlockController(id = 3211)
        val parentContainer = ContainerBlockController(children = mutableListOf(3213, 3214), id = 3212)
        val emptyContainer = ContainerBlockController(
            children = mutableListOf(),
            parent = parentContainer,
            id = 3213
        )
        val successorLog = LogBlockController(
            text = "after nested empty container",
            parent = parentContainer,
            id = 3214
        )
        val send = sendBlock(id = 3215, text = "DONE")
        host.blocks.addAll(listOf(start, parentContainer, emptyContainer, successorLog, send))
        host.links.addAll(
            listOf(
                LinkController(start.id, parentContainer.id),
                LinkController(parentContainer.id, send.id),
                LinkController(emptyContainer.id, successorLog.id)
            )
        )

        stateMachine = StateMachine(host)
        stateMachine.start()

        assertEquals("DONE", receiveReply())
        awaitCondition { !stateMachine.isRunning() }

        assertEquals(1, host.unfilteredLogs.count { it.first == "after nested empty container" })
        assertEquals(BlockController.State.SUCCESS, emptyContainer.state)
        assertEquals(BlockController.State.SUCCESS, successorLog.state)
        assertEquals(BlockController.State.SUCCESS, parentContainer.state)
        assertEquals(BlockController.State.SUCCESS, send.state)
    }

    @Test
    fun failedContainerChildWithOnlyNonGateSuccessorDoesNotFailItsContainer() = runBlocking {
        host = TestHost()
        val start = StartBlockController(id = 2601)
        val container = ContainerBlockController(children = mutableListOf(2603, 2604), id = 2602)
        val failingWrite = VariableWriteBlockController(
            variableName = "value",
            valueExpression = "(",
            parent = container,
            id = 2603
        )
        val unreachableChild = sendBlock(id = 2604, parent = container, text = "CHILD")
        val afterContainer = sendBlock(id = 2605, text = "PARENT")

        host.blocks.addAll(listOf(start, container, failingWrite, unreachableChild, afterContainer))
        host.links.addAll(
            listOf(
                LinkController(start.id, container.id),
                LinkController(failingWrite.id, unreachableChild.id),
                LinkController(container.id, afterContainer.id)
            )
        )

        stateMachine = StateMachine(host)
        stateMachine.start()

        assertEquals("PARENT", receiveReply())
        awaitCondition { !stateMachine.isRunning() }

        assertEquals(BlockController.State.FAILED, failingWrite.state)
        assertEquals(BlockController.State.IDLE, unreachableChild.state)
        assertEquals(BlockController.State.SUCCESS, container.state)
        assertEquals(BlockController.State.SUCCESS, afterContainer.state)
    }

    @Test
    fun modelChangesStartNewRootsInsideAnActiveContainer() = runBlocking {
        host = TestHost()
        val start = StartBlockController(id = 2701)
        val container = ContainerBlockController(children = mutableListOf(2703), id = 2702)
        val firstDelay = DelayBlockController(timeoutMs = 350, parent = container, id = 2703)
        val send = sendBlock(id = 2705, text = "DONE")
        host.blocks.addAll(listOf(start, container, firstDelay, send))
        host.links.addAll(
            listOf(
                LinkController(start.id, container.id),
                LinkController(container.id, send.id)
            )
        )

        stateMachine = StateMachine(host)
        stateMachine.start()
        awaitCondition {
            container.state == BlockController.State.IN_PROGRESS &&
                firstDelay.state == BlockController.State.IN_PROGRESS
        }

        val addedLog = LogBlockController(text = "added child", parent = container, id = 2704)
        container.children.add(addedLog.id)
        host.blocks.add(addedLog)
        stateMachine.customModelChanged()

        awaitCondition { addedLog.state == BlockController.State.SUCCESS }
        assertEquals(BlockController.State.IN_PROGRESS, container.state)
        assertEquals(BlockController.State.IDLE, send.state)

        assertEquals("DONE", receiveReply())
        awaitCondition { !stateMachine.isRunning() }

        assertEquals(1, host.unfilteredLogs.count { it.first == "added child" })
        assertEquals(BlockController.State.SUCCESS, container.state)
    }

    @Test
    fun unrelatedModelChangeDoesNotRestartAnActiveDelay() = runBlocking {
        host = TestHost()
        val start = StartBlockController(id = 2801)
        val delayBlock = DelayBlockController(timeoutMs = 700, id = 2802)
        val send = sendBlock(id = 2803, text = "DONE")
        host.blocks.addAll(listOf(start, delayBlock, send))
        host.links.addAll(
            listOf(
                LinkController(start.id, delayBlock.id),
                LinkController(delayBlock.id, send.id)
            )
        )

        stateMachine = StateMachine(host)
        stateMachine.start()
        awaitCondition { delayBlock.state == BlockController.State.IN_PROGRESS }

        delay(350)
        val changeTime = System.nanoTime()
        stateMachine.customModelChanged()
        delay(100)

        assertEquals(BlockController.State.IN_PROGRESS, delayBlock.state)
        assertEquals(BlockController.State.IDLE, send.state)

        assertEquals("DONE", receiveReply())
        val elapsedAfterChangeMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - changeTime)
        assertTrue(
            "An unrelated model change restarted the delay: ${elapsedAfterChangeMs}ms",
            elapsedAfterChangeMs < 550
        )
        awaitCondition { !stateMachine.isRunning() }
    }

    @Test
    fun executionRateFailureDoesNotFailParentContainerAfterPathsAreCleared() = runBlocking {
        host = TestHost()
        val start = StartBlockController(id = 2901)
        val container = ContainerBlockController(children = mutableListOf(2903, 2904), id = 2902)
        val childStart = StartBlockController(parent = container, id = 2903)
        val loop = LogBlockController(name = "Loop", text = "loop", parent = container, id = 2904)
        host.blocks.addAll(listOf(start, container, childStart, loop))
        host.links.addAll(
            listOf(
                LinkController(start.id, container.id),
                LinkController(childStart.id, loop.id),
                LinkController(loop.id, loop.id)
            )
        )

        stateMachine = StateMachine(host, maxBlockExecutionsPerSecond = 4)
        stateMachine.start()

        awaitCondition {
            loop.state == BlockController.State.FAILED &&
                container.state == BlockController.State.SUCCESS &&
                !stateMachine.isRunning()
        }

        assertEquals(BlockController.State.SUCCESS, container.state)
        assertEquals(BlockController.State.FAILED, loop.state)
    }

    @Test
    fun blockingBridgeReceiveReturnsAfterFinalOutputIsDrained() = runBlocking {
        host = TestHost()
        val start = StartBlockController(id = 3001)
        val send = sendBlock(id = 3002, text = "DONE")
        host.blocks.addAll(listOf(start, send))
        host.links.add(LinkController(start.id, send.id))

        stateMachine = StateMachine(host)
        stateMachine.start()

        assertEquals("DONE", receiveReply())
        awaitCondition { !stateMachine.isRunning() }

        val buffer = ByteArray(64)
        val pendingReceive = async(Dispatchers.IO) {
            stateMachine.recv(buffer, 0)
        }
        assertEquals(
            "A completed script must not leave the bridge blocked waiting for another response",
            0,
            withTimeout(1000) { pendingReceive.await() }
        )
    }

    @Test
    fun parentContainerStateChangesAreReportedAfterChildCompletion() = runBlocking {
        host = TestHost()
        val start = StartBlockController(id = 3101)
        val container = ContainerBlockController(children = mutableListOf(3103), id = 3102)
        val child = LogBlockController(text = "child", parent = container, id = 3103)
        val afterContainer = sendBlock(id = 3104, text = "DONE")
        host.blocks.addAll(listOf(start, container, child, afterContainer))
        host.links.addAll(
            listOf(
                LinkController(start.id, container.id),
                LinkController(container.id, afterContainer.id)
            )
        )

        val containerStates = java.util.concurrent.CopyOnWriteArrayList<BlockController.State>()
        val listener = object : StateMachine.Listener {
            override fun onBlockStateChanged(
                block: BlockController,
                state: BlockController.State
            ) {
                if (block.id == container.id) {
                    containerStates.add(state)
                }
            }

            override fun onRunStateChanged(newState: Boolean) = Unit
        }

        stateMachine = StateMachine(host, listener)
        stateMachine.start()
        assertEquals("DONE", receiveReply())
        awaitCondition { !stateMachine.isRunning() }

        assertTrue(containerStates.contains(BlockController.State.IN_PROGRESS))
        assertTrue(containerStates.contains(BlockController.State.SUCCESS))
        assertEquals(BlockController.State.SUCCESS, container.state)
    }

    private fun receiveBlock(
        id: Int,
        parent: BlockController? = null,
        text: String,
        timeoutMs: Int = 0,
        restartOnUnmatch: Boolean = true
    ) = ReceiveBlockController(timeoutMs = timeoutMs,
        text = text,
        match = "exact",
        ignoreCase = true,
        parent = parent,
        id = id,
        restartOnUnmatch = restartOnUnmatch
    )

    private fun sendBlock(
        id: Int,
        parent: BlockController? = null,
        text: String
    ) = SendBlockController(text = text,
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
        val unfilteredLogs = java.util.concurrent.CopyOnWriteArrayList<Pair<String, LogLevel>>()
        var applicationLogLevel = LogLevel.INFO
        data class Status(val title: String, val message: String, val details: String?, val level: LogLevel)
        val statuses = java.util.concurrent.CopyOnWriteArrayList<Status>()
        var onStatus: ((Status) -> Unit)? = null
        var noExecutionEntryErrors = 0
        var executionStarts = 0
        var resetBlockStatesFailure: RuntimeException? = null
        var currentEol = "\r\n"
        var onGetEol: (() -> Unit)? = null

        override fun getEol(): String {
            onGetEol?.invoke()
            return currentEol
        }

        override fun onExecutionStarted() {
            executionStarts++
        }

        override fun getString(
            resId: Int,
            vararg formatArgs: Any?
        ): String = if (formatArgs.isEmpty()) resId.toString() else "$resId ${formatArgs.joinToString()}"

        override fun appendLog(
            text: String,
            level: LogLevel
        ) {
            if (applicationLogLevel.ordinal >= level.ordinal) {
                logs.add(text)
            }
        }

        override fun appendLogUnfiltered(text: String, level: LogLevel) {
            unfilteredLogs.add(text to level)
        }

        override fun onExecutionLog(
            text: String,
            level: LogLevel
        ) {
        }

        override fun onExecutionStatus(
            title: String,
            message: String,
            details: String?,
            level: LogLevel
        ) {
            val status = Status(title, message, details, level)
            statuses.add(status)
            onStatus?.invoke(status)
        }

        override fun resetBlockStates() {
            resetBlockStatesFailure?.let {
                resetBlockStatesFailure = null
                throw it
            }
            blocks.forEach {
                it.resetState()
            }
        }

        override fun showNoExecutionEntryError() {
            noExecutionEntryErrors++
        }
    }
}

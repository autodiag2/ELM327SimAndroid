package com.github.autodiag2.elm327emu.sim.script.block.logic

import com.github.autodiag2.elm327emu.sim.script.block.BlockController
import com.github.autodiag2.elm327emu.sim.script.block.ShadowBlockController
import com.github.autodiag2.elm327emu.sim.script.block.network.receive.VehicleCommandReceiveTrigger
import com.github.autodiag2.elm327emu.sim.script.block.network.receive.VehicleCommandsReceiveBlockController
import com.github.autodiag2.elm327emu.sim.script.block.network.send.CustomSignalConfig
import com.github.autodiag2.elm327emu.sim.script.block.network.send.SignalMultiplexerBlockController
import com.github.autodiag2.elm327emu.sim.script.block.network.send.VehicleCommandSendBlockController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PathRouterGraphTest {
    @Test
    fun outgoingPathsAreEnabledByDefault() {
        val nodes = listOf(
            PathRouterGraph.Node(1, null, isStart = true),
            PathRouterGraph.Node(2, null),
            PathRouterGraph.Node(3, null)
        )
        val edges = listOf(
            PathRouterGraph.Edge(1, 2),
            PathRouterGraph.Edge(1, 3)
        )

        val state = PathRouterGraph.evaluate(nodes, edges)

        assertTrue(state.inactiveBlocks.isEmpty())
        assertTrue(state.inactiveLinks.isEmpty())
    }

    @Test
    fun disablingBranchDimsItsUnreachableSubtreeAndInternalCycle() {
        val nodes = listOf(
            PathRouterGraph.Node(1, null, isStart = true),
            PathRouterGraph.Node(2, null),
            PathRouterGraph.Node(3, null),
            PathRouterGraph.Node(4, null),
            PathRouterGraph.Node(5, null)
        )
        val edges = listOf(
            PathRouterGraph.Edge(1, 2),
            PathRouterGraph.Edge(2, 4),
            PathRouterGraph.Edge(1, 3, disabled = true),
            PathRouterGraph.Edge(3, 5),
            PathRouterGraph.Edge(5, 3)
        )

        val state = PathRouterGraph.evaluate(nodes, edges)

        assertEquals(setOf(3, 5), state.inactiveBlocks)
        assertEquals(
            setOf(Pair(1, 3), Pair(3, 5), Pair(5, 3)),
            state.inactiveLinks
        )
        assertFalse(state.isBlockInactive(2))
        assertFalse(state.isBlockInactive(4))
    }

    @Test
    fun alternateIncomingPathKeepsTheWholeCycleActive() {
        val nodes = listOf(
            PathRouterGraph.Node(1, null, isStart = true),
            PathRouterGraph.Node(2, null),
            PathRouterGraph.Node(3, null),
            PathRouterGraph.Node(4, null),
            PathRouterGraph.Node(5, null),
            PathRouterGraph.Node(6, null)
        )
        val edges = listOf(
            PathRouterGraph.Edge(1, 2),
            PathRouterGraph.Edge(1, 3, disabled = true),
            PathRouterGraph.Edge(3, 5),
            PathRouterGraph.Edge(5, 3),
            PathRouterGraph.Edge(1, 6),
            PathRouterGraph.Edge(6, 5)
        )

        val state = PathRouterGraph.evaluate(nodes, edges)

        assertTrue(state.inactiveBlocks.isEmpty())
        assertEquals(setOf(Pair(1, 3)), state.inactiveLinks)
    }

    @Test
    fun aDisabledSubtreeDoesNotBecomeASeparateRoot() {
        val nodes = listOf(
            PathRouterGraph.Node(1, null, isStart = true),
            PathRouterGraph.Node(2, null),
            PathRouterGraph.Node(3, null),
            PathRouterGraph.Node(4, null)
        )
        val edges = listOf(
            PathRouterGraph.Edge(1, 2, disabled = true),
            PathRouterGraph.Edge(2, 3),
            PathRouterGraph.Edge(3, 4),
            PathRouterGraph.Edge(4, 3)
        )

        val state = PathRouterGraph.evaluate(nodes, edges)

        assertEquals(setOf(2, 3, 4), state.inactiveBlocks)
    }

    @Test
    fun startBlocksAndUnlinkedRootsAreActiveInEachReachedScope() {
        val nodes = listOf(
            PathRouterGraph.Node(1, null, isStart = true),
            PathRouterGraph.Node(2, null),
            PathRouterGraph.Node(3, null, isContainer = true),
            PathRouterGraph.Node(4, 3),
            PathRouterGraph.Node(5, 3, isStart = true),
            PathRouterGraph.Node(6, 3)
        )
        val edges = listOf(
            PathRouterGraph.Edge(1, 3),
            PathRouterGraph.Edge(4, 5),
            PathRouterGraph.Edge(5, 6)
        )

        val state = PathRouterGraph.evaluate(nodes, edges)

        assertTrue(state.inactiveBlocks.isEmpty())
        nodes.forEach { assertFalse(state.isBlockInactive(it.id)) }
    }

    @Test
    fun inactiveContainerDimsAllDescendants() {
        val nodes = listOf(
            PathRouterGraph.Node(1, null, isStart = true),
            PathRouterGraph.Node(2, null, isContainer = true),
            PathRouterGraph.Node(3, 2, isStart = true),
            PathRouterGraph.Node(4, 2),
            PathRouterGraph.Node(5, 2, isContainer = true),
            PathRouterGraph.Node(6, 5)
        )
        val edges = listOf(
            PathRouterGraph.Edge(1, 2, disabled = true),
            PathRouterGraph.Edge(3, 4),
            PathRouterGraph.Edge(4, 5),
            PathRouterGraph.Edge(5, 6)
        )

        val state = PathRouterGraph.evaluate(nodes, edges)

        assertEquals(setOf(2, 3, 4, 5, 6), state.inactiveBlocks)
    }

    @Test
    fun disabledReceiveVehicleCommandDimsOnlyItsUnreachableBranch() {
        val nodes = listOf(
            PathRouterGraph.Node(1, null, isStart = true),
            PathRouterGraph.Node(2, null),
            PathRouterGraph.Node(3, null),
            PathRouterGraph.Node(4, null)
        )
        val edges = listOf(
            PathRouterGraph.Edge(1, 2),
            PathRouterGraph.Edge(2, 3, disabled = true),
            PathRouterGraph.Edge(3, 4)
        )

        val state = PathRouterGraph.evaluate(nodes, edges)

        assertEquals(setOf(3, 4), state.inactiveBlocks)
        assertTrue(state.isLinkInactive(2, 3))
        assertTrue(state.isLinkInactive(3, 4))
    }

    @Test
    fun anotherIncomingPathKeepsReceiveCommandTargetActive() {
        val nodes = listOf(
            PathRouterGraph.Node(1, null, isStart = true),
            PathRouterGraph.Node(2, null),
            PathRouterGraph.Node(3, null),
            PathRouterGraph.Node(4, null),
            PathRouterGraph.Node(5, null)
        )
        val edges = listOf(
            PathRouterGraph.Edge(1, 2),
            PathRouterGraph.Edge(2, 4, disabled = true),
            PathRouterGraph.Edge(1, 3),
            PathRouterGraph.Edge(3, 4),
            PathRouterGraph.Edge(4, 5)
        )

        val state = PathRouterGraph.evaluate(nodes, edges)

        assertTrue(state.inactiveBlocks.isEmpty())
        assertTrue(state.isLinkInactive(2, 4))
        assertFalse(state.isBlockInactive(4))
        assertFalse(state.isBlockInactive(5))
    }

    @Test
    fun receiveVehicleCommandButtonLabelsSurviveJsonRoundTrip() {
        val block = VehicleCommandsReceiveBlockController(
            commands = mutableListOf(
                VehicleCommandReceiveTrigger("010C", 12, true, "Engine RPM"),
                VehicleCommandReceiveTrigger("010D", 13, false, "Vehicle speed")
            ),
            id = 10
        )

        val restored = BlockController.fromJson(block.toJson(), 10, null)

        assertTrue(restored is VehicleCommandsReceiveBlockController)
        val commands = (restored as VehicleCommandsReceiveBlockController).commands
        assertEquals("Engine RPM", commands[0].buttonLabel)
        assertEquals("Vehicle speed", commands[1].buttonLabel)
        assertFalse(commands[1].enabled)
    }

    @Test
    fun shadowBlocksDoNotCreateExecutionRootsOrPaths() {
        val nodes = listOf(
            PathRouterGraph.Node(1, null, isStart = true),
            PathRouterGraph.Node(2, null),
            PathRouterGraph.Node(3, null, isShadow = true),
            PathRouterGraph.Node(4, null)
        )
        val edges = listOf(
            PathRouterGraph.Edge(1, 2),
            PathRouterGraph.Edge(3, 4)
        )

        val state = PathRouterGraph.evaluate(nodes, edges)

        assertTrue(state.inactiveBlocks.isEmpty())
        assertFalse(state.isBlockInactive(2))
        assertFalse(state.isBlockInactive(4))
    }

    @Test
    fun shadowTargetSurvivesJsonRoundTripAndCloning() {
        val shadow = ShadowBlockController(targetId = 12,
            id = 10
        )

        val json = shadow.toJson()
        assertEquals("shadow", json.optString("type"))
        assertEquals(12, json.getJSONObject("content").getInt("targetId"))

        val restored = BlockController.fromJson(json, 10, null)
        assertTrue(restored != null)
        assertEquals(BlockController.Type.SHADOW, restored!!.type)
        assertEquals(12, (restored as ShadowBlockController).shadowTargetId)

        val clone = BlockController.fromJson(json, 20, null)
        assertTrue(clone != null)
        assertEquals(12, (clone as ShadowBlockController).shadowTargetId)
    }

    @Test
    fun customObdSignalConfigurationAndSliderValueSurviveJsonRoundTrip() {
        val config = CustomSignalConfig(
            name = "Engine load",
            unit = "%",
            min = 0.0,
            max = 100.0,
            step = 0.5,
            byteOffset = 3,
            bitOffset = 2,
            bitLength = 6
        )
        val block = VehicleCommandSendBlockController(
            name = "Custom OBD",
            text = "41 0C 00 00",
            customSignal = config,
            signalValue = 42.5,
            id = 10
        )

        val restored = BlockController.fromJson(block.toJson(), 10, null)
        assertTrue(restored is VehicleCommandSendBlockController)
        val restoredVehicleCommand = restored as VehicleCommandSendBlockController

        assertEquals(config, restoredVehicleCommand.customSignal)
        assertEquals(42.5, restoredVehicleCommand.signalValue, 0.0)
    }

    @Test
    fun signalMultiplexerTypeSurvivesJsonRoundTrip() {
        val block = SignalMultiplexerBlockController(
            name = "Combined response",
            id = 10
        )

        val restored = BlockController.fromJson(block.toJson(), 10, null)

        assertTrue(restored is SignalMultiplexerBlockController)
        assertEquals(BlockController.Type.SIGNAL_MULTIPLEXER, restored!!.type)
    }

    @Test
    fun pathRouterDisabledTargetsSurviveJsonRoundTrip() {
        val router = PathRouterBlockController(
            name = "Routes",
            disabledPathTargets = mutableSetOf(12, 14),
            pathButtonLabels = mutableMapOf(12 to "init", 14 to "stop"),
            id = 10
        )

        assertEquals(BlockController.Type.PATH_ROUTER, router.type)
        val json = router.toJson()
        assertEquals(
            "router type=${router.type}, json=$json",
            "path_router",
            json.optString("type")
        )
        assertEquals(
            listOf(12, 14),
            (0 until json.getJSONObject("content").getJSONArray("disabledPaths").length())
                .map { json.getJSONObject("content").getJSONArray("disabledPaths").getInt(it) }
        )

        val restored = BlockController.fromJson(json, 10, null)

        assertTrue(restored != null)
        assertEquals(BlockController.Type.PATH_ROUTER, restored!!.type)
        assertEquals(setOf(12, 14), (restored as PathRouterBlockController).disabledPathTargets)
        assertEquals(mapOf(12 to "init", 14 to "stop"), (restored as PathRouterBlockController).pathButtonLabels)
    }
}

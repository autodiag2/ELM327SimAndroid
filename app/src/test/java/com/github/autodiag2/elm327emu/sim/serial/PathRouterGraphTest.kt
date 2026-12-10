package com.github.autodiag2.elm327emu.sim.serial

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

        assertEquals(setOf(4), state.inactiveBlocks)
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

        assertEquals(setOf(4), state.inactiveBlocks)
        assertFalse(state.isBlockInactive(2))
    }

    @Test
    fun shadowTargetSurvivesJsonRoundTripAndCloning() {
        val shadow = BlockController(
            type = BlockController.Type.SHADOW,
            shadowTargetId = 12,
            id = 10
        )

        val json = shadow.toJson()
        assertEquals("shadow", json.optString("type"))
        assertEquals(12, json.getJSONObject("content").getInt("targetId"))

        val restored = BlockController.fromJson(json, 10, null)
        assertTrue(restored != null)
        assertEquals(BlockController.Type.SHADOW, restored!!.type)
        assertEquals(12, restored.shadowTargetId)

        val clone = BlockController.fromJson(json, 20, null)
        assertTrue(clone != null)
        assertEquals(12, clone!!.shadowTargetId)
    }

    @Test
    fun pathRouterDisabledTargetsSurviveJsonRoundTrip() {
        val router = BlockController(
            type = BlockController.Type.PATH_ROUTER,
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

        val restored = BlockController.fromJson(json, 10) {
            throw IllegalStateException(it)
        }

        assertTrue(restored != null)
        assertEquals(BlockController.Type.PATH_ROUTER, restored!!.type)
        assertEquals(setOf(12, 14), restored.disabledPathTargets)
        assertEquals(mapOf(12 to "init", 14 to "stop"), restored.pathButtonLabels)
    }
}

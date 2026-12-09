package com.github.autodiag2.elm327emu.sim.serial

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LinkRouterTest {
    @Test
    fun sequentialBlocksUseVerticalTopToBottomRoute() {
        val nodes = listOf(
            LinkRouter.Node(1, 100f, 0f, 200f, 80f),
            LinkRouter.Node(2, 100f, 240f, 200f, 80f)
        )

        val route = LinkRouter.route(
            nodes,
            listOf(LinkRouter.Edge(1, 2))
        ).getValue(Pair(1, 2))

        assertEquals(2, route.size)
        assertEquals(route[0].x, route[1].x)
        assertTrue(route[0].y < route[1].y)
    }

    @Test
    fun backwardJumpUsesSelectedLeftLaneAndAvoidsIntermediateBlock() {
        val nodes = listOf(
            LinkRouter.Node(1, 100f, 400f, 200f, 80f),
            LinkRouter.Node(2, 100f, 180f, 200f, 80f),
            LinkRouter.Node(3, 100f, 280f, 200f, 80f)
        )

        val route = LinkRouter.route(
            nodes,
            listOf(LinkRouter.Edge(1, 2, LinkRouter.Side.LEFT))
        ).getValue(Pair(1, 2))

        assertTrue(route.all { it.x < 100f || it.x in 100f..300f })
        assertTrue(route.any { it.x < 100f })
        assertTrue(route.zipWithNext().all { (a, b) ->
            a.x == b.x || a.y == b.y
        })
    }

    @Test
    fun longerJumpGetsFartherOutsideLane() {
        val nodes = listOf(
            LinkRouter.Node(1, 100f, 600f, 200f, 80f),
            LinkRouter.Node(2, 100f, 500f, 200f, 80f),
            LinkRouter.Node(3, 100f, 100f, 200f, 80f),
            LinkRouter.Node(4, 100f, 0f, 200f, 80f)
        )
        val routes = LinkRouter.route(
            nodes,
            listOf(
                LinkRouter.Edge(1, 2, LinkRouter.Side.LEFT),
                LinkRouter.Edge(2, 4, LinkRouter.Side.LEFT)
            )
        )

        val shortLane = routes.getValue(Pair(1, 2)).minOf { it.x }
        val longLane = routes.getValue(Pair(2, 4)).minOf { it.x }

        assertTrue(longLane < shortLane)
    }

    @Test
    fun addingALeftLaneDisplacesPreviouslyRoutedEdges() {
        val nodes = listOf(
            LinkRouter.Node(1, 100f, 500f, 200f, 80f),
            LinkRouter.Node(2, 100f, 400f, 200f, 80f),
            LinkRouter.Node(3, 100f, 0f, 200f, 80f),
            LinkRouter.Node(4, 100f, 350f, 200f, 80f)
        )
        val single = LinkRouter.route(
            nodes,
            listOf(LinkRouter.Edge(1, 3, LinkRouter.Side.LEFT))
        ).getValue(Pair(1, 3))
        val before = single.minOf { it.x }

        val withNewEdge = LinkRouter.route(
            nodes,
            listOf(
                LinkRouter.Edge(1, 3, LinkRouter.Side.LEFT),
                LinkRouter.Edge(2, 4, LinkRouter.Side.LEFT)
            )
        ).getValue(Pair(1, 3))
        val after = withNewEdge.minOf { it.x }

        assertTrue(after < before)
    }

    @Test
    fun siblingBranchesThatWouldCrossAreSeparated() {
        val nodes = listOf(
            LinkRouter.Node(1, 100f, 0f, 200f, 80f),
            LinkRouter.Node(2, 300f, 300f, 200f, 80f),
            LinkRouter.Node(3, 500f, 300f, 200f, 80f)
        )

        val routes = LinkRouter.route(
            nodes,
            listOf(
                LinkRouter.Edge(1, 2),
                LinkRouter.Edge(1, 3)
            )
        )
        val first = routes.getValue(Pair(1, 2))
        val second = routes.getValue(Pair(1, 3))

        assertTrue(second.any { it.x > 700f })
        assertTrue(second.zipWithNext().all { (a, b) ->
            a.x == b.x || a.y == b.y
        })
        assertTrue(first.none { it.x > 700f })
    }

    @Test
    fun higherForceIncreasesLaneClearance() {
        val nodes = listOf(
            LinkRouter.Node(1, 100f, 400f, 200f, 80f),
            LinkRouter.Node(2, 100f, 100f, 200f, 80f)
        )
        val lowForce = LinkRouter.route(
            nodes,
            listOf(LinkRouter.Edge(1, 2, LinkRouter.Side.RIGHT, 0.5f))
        ).getValue(Pair(1, 2)).maxOf { it.x }
        val highForce = LinkRouter.route(
            nodes,
            listOf(LinkRouter.Edge(1, 2, LinkRouter.Side.RIGHT, 2f))
        ).getValue(Pair(1, 2)).maxOf { it.x }

        assertTrue(highForce > lowForce)
    }
}

package com.github.autodiag2.elm327emu.sim.serial

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LinkRouterTest {
    @Test
    fun sequentialBlocksUseDirectVerticalRoute() {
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
    fun offsetSequentialBlocksKeepAStableVerticalFirstRoute() {
        val nodes = listOf(
            LinkRouter.Node(1, 100f, 0f, 200f, 80f),
            LinkRouter.Node(2, 120f, 240f, 200f, 80f)
        )
        val edges = listOf(LinkRouter.Edge(1, 2))

        val routes = (0 until 20).map {
            LinkRouter.route(nodes, edges).getValue(Pair(1, 2))
        }
        val route = routes.first()

        assertEquals(4, route.size)
        assertEquals(LinkRouter.Point(200f, 80f), route.first())
        assertEquals(LinkRouter.Point(220f, 240f), route.last())
        assertEquals(route[0].x, route[1].x)
        assertEquals(route[1].y, route[2].y)
        assertEquals(route[2].x, route[3].x)
        assertTrue(routes.all { it == route })
    }

    @Test
    fun routeUsesNearestLocalDetourAroundAnIntermediateBlock() {
        val nodes = listOf(
            LinkRouter.Node(1, 100f, 0f, 200f, 80f),
            LinkRouter.Node(2, 100f, 400f, 200f, 80f),
            LinkRouter.Node(3, 100f, 150f, 200f, 80f)
        )

        val route = LinkRouter.route(
            nodes,
            listOf(LinkRouter.Edge(1, 2))
        ).getValue(Pair(1, 2))

        assertTrue(route.any { it.x == 82f || it.x == 318f })
        assertTrue(route.all { it.x in 82f..318f })
        assertTrue(route.zipWithNext().all { (a, b) ->
            a.x == b.x || a.y == b.y
        })
    }

    @Test
    fun backwardConnectionUsesLocalDetourAndAvoidsIntermediateBlock() {
        val nodes = listOf(
            LinkRouter.Node(1, 100f, 400f, 200f, 80f),
            LinkRouter.Node(2, 100f, 180f, 200f, 80f),
            LinkRouter.Node(3, 100f, 280f, 200f, 80f)
        )

        val route = LinkRouter.route(
            nodes,
            listOf(LinkRouter.Edge(1, 2))
        ).getValue(Pair(1, 2))

        assertTrue(route.any { it.x == 82f || it.x == 318f })
        assertTrue(route.zipWithNext().all { (a, b) ->
            a.x == b.x || a.y == b.y
        })
    }

    @Test
    fun routeAvoidsContainerBoundsAsAnIntermediateObstacle() {
        val container = LinkRouter.Node(3, 100f, 150f, 200f, 100f)
        val nodes = listOf(
            LinkRouter.Node(1, 100f, 0f, 200f, 80f),
            LinkRouter.Node(2, 100f, 400f, 200f, 80f),
            container
        )

        val route = LinkRouter.route(
            nodes,
            listOf(LinkRouter.Edge(1, 2))
        ).getValue(Pair(1, 2))

        assertTrue(route.any { it.x == 82f || it.x == 318f })
        assertTrue(route.zipWithNext().all { (a, b) ->
            a.x == b.x || a.y == b.y
        })
    }

    @Test
    fun routeIgnoresAncestorContainersOfSourceAndDestination() {
        val nodes = listOf(
            LinkRouter.Node(1, 100f, 0f, 200f, 80f, parentId = 10),
            LinkRouter.Node(2, 100f, 400f, 200f, 80f, parentId = 10),
            LinkRouter.Node(10, 50f, -20f, 300f, 500f, isContainer = true)
        )

        val route = LinkRouter.route(
            nodes,
            listOf(LinkRouter.Edge(1, 2))
        ).getValue(Pair(1, 2))

        assertTrue(route.size >= 2)
        assertTrue(route.all { it.x in 50f..350f })
    }

    @Test
    fun routeStillAvoidsUnrelatedContainers() {
        val nodes = listOf(
            LinkRouter.Node(1, 100f, 0f, 200f, 80f),
            LinkRouter.Node(2, 100f, 400f, 200f, 80f),
            LinkRouter.Node(10, 100f, 150f, 200f, 100f, isContainer = true)
        )

        val route = LinkRouter.route(
            nodes,
            listOf(LinkRouter.Edge(1, 2))
        ).getValue(Pair(1, 2))

        assertTrue(route.any { it.x == 82f || it.x == 318f })
    }

    @Test
    fun nestedContainerAncestorsAreIgnoredForMemberLinks() {
        val nodes = listOf(
            LinkRouter.Node(1, 100f, 0f, 200f, 80f, parentId = 11),
            LinkRouter.Node(2, 100f, 400f, 200f, 80f, parentId = 11),
            LinkRouter.Node(11, 70f, -10f, 260f, 460f, parentId = 10, isContainer = true),
            LinkRouter.Node(10, 40f, -30f, 320f, 500f, isContainer = true)
        )

        val route = LinkRouter.route(
            nodes,
            listOf(LinkRouter.Edge(1, 2))
        ).getValue(Pair(1, 2))

        assertTrue(route.size >= 2)
    }

    @Test
    fun containerCanBeSourceOrDestinationWithoutRoutingFailure() {
        val nodes = listOf(
            LinkRouter.Node(1, 100f, 0f, 200f, 80f),
            LinkRouter.Node(2, 100f, 200f, 200f, 100f)
        )

        val route = LinkRouter.route(
            nodes,
            listOf(LinkRouter.Edge(1, 2), LinkRouter.Edge(2, 1))
        )

        assertEquals(2, route.size)
        assertTrue(route.values.all { it.size >= 2 })
    }

    @Test
    fun independentEdgesNoLongerRequireDifferentUserConfiguredLanes() {
        val nodes = listOf(
            LinkRouter.Node(1, 100f, 0f, 200f, 80f),
            LinkRouter.Node(2, 100f, 240f, 200f, 80f),
            LinkRouter.Node(3, 400f, 240f, 200f, 80f)
        )

        val routes = LinkRouter.route(
            nodes,
            listOf(
                LinkRouter.Edge(1, 2),
                LinkRouter.Edge(1, 3)
            )
        )

        assertEquals(2, routes.size)
        assertTrue(routes.values.all { route ->
            route.size >= 2 && route.zipWithNext().all { (a, b) ->
                a.x == b.x || a.y == b.y
            }
        })
    }
}

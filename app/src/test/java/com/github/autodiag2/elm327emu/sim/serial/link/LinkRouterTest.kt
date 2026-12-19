package com.github.autodiag2.elm327emu.sim.serial.link

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LinkRouterTest {

    @Test
    fun leafSizedScriptRoutesAllLinksWithoutNonOrthogonalSegments() {
        val nodes = mutableListOf<LinkRouter.Node>()
        val edges = mutableListOf<LinkRouter.Edge>()
        nodes.add(LinkRouter.Node(1, -420f, 100f, 260f, 100f))

        fun addEcu(
            containerId: Int,
            x: Float,
            y: Float,
            startId: Int,
            pairCount: Int
        ) {
            val rowCount = (pairCount + 1) / 2
            val containerHeight = 90f + (rowCount - 1).coerceAtLeast(0) * 190f + 250f
            nodes.add(
                LinkRouter.Node(
                    containerId,
                    x,
                    y,
                    1640f,
                    containerHeight,
                    isContainer = true
                )
            )
            nodes.add(
                LinkRouter.Node(
                    startId,
                    x + 30f,
                    y + 90f,
                    260f,
                    100f,
                    parentId = containerId
                )
            )
            for (index in 0 until pairCount) {
                val receiveId = startId + 1 + index * 2
                val sendId = receiveId + 1
                val receiveX = x + if (index % 2 == 0) 330f else 970f
                val receiveY = y + 90f + (index / 2) * 190f
                val sendX = receiveX + 330f
                nodes.add(
                    LinkRouter.Node(
                        receiveId,
                        receiveX,
                        receiveY,
                        300f,
                        150f,
                        parentId = containerId
                    )
                )
                nodes.add(
                    LinkRouter.Node(
                        sendId,
                        sendX,
                        receiveY,
                        300f,
                        150f,
                        parentId = containerId
                    )
                )
                edges.add(LinkRouter.Edge(startId, receiveId))
                edges.add(LinkRouter.Edge(receiveId, sendId))
                edges.add(LinkRouter.Edge(sendId, receiveId))
            }
            edges.add(LinkRouter.Edge(1, containerId))
        }

        addEcu(100, 0f, 0f, 1001, 25)
        addEcu(152, 1800f, 0f, 2001, 4)
        addEcu(160, 0f, 3000f, 3001, 7)
        addEcu(176, 1800f, 1800f, 4001, 2)

        assertEquals(85, nodes.size)
        assertEquals(118, edges.size)

        val routes = LinkRouter.route(nodes, edges)

        assertEquals(edges.size, routes.size)
        assertTrue(routes.values.all { route ->
            route.size >= 2 && route.zipWithNext().all { (first, second) ->
                first.x == second.x || first.y == second.y
            }
        })
    }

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

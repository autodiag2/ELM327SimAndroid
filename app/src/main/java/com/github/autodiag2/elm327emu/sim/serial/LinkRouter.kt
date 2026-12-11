package com.github.autodiag2.elm327emu.sim.serial

import java.util.PriorityQueue
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

object LinkRouter {
    data class Point(val x: Float, val y: Float)

    data class Node(
        val id: Int,
        val x: Float,
        val y: Float,
        val width: Float,
        val height: Float,
        val obstacle: Boolean = true,
        val parentId: Int? = null,
        val isContainer: Boolean = false
    )

    data class Edge(
        val from: Int,
        val to: Int
    )

    private data class Obstacle(
        val left: Float,
        val top: Float,
        val right: Float,
        val bottom: Float
    )

    private data class Neighbor(
        val index: Int,
        val direction: Int,
        val length: Double
    )

    private data class QueueEntry(
        val state: Int,
        val cost: Double
    )

    private const val CLEARANCE = 18f
    private const val PORT_STUB = 18f
    private const val TURN_COST = 24.0
    private const val FIRST_HORIZONTAL_PENALTY = 0.1

    fun route(
        nodes: List<Node>,
        edges: List<Edge>
    ): Map<Pair<Int, Int>, List<Point>> {
        if (nodes.isEmpty() || edges.isEmpty()) return emptyMap()
        val nodesById = nodes.associateBy { it.id }
        return edges.mapNotNull { edge ->
            val source = nodesById[edge.from] ?: return@mapNotNull null
            val target = nodesById[edge.to] ?: return@mapNotNull null
            val start = Point(source.x + source.width / 2f, source.y + source.height)
            val end = Point(target.x + target.width / 2f, target.y)
            val ignoredIds = ancestorContainerIds(source, nodes) + ancestorContainerIds(target, nodes)
            val points = findRoute(start, end, nodes, ignoredIds)
            if (points.size < 2) null else Pair(edge.from to edge.to, points)
        }.toMap()
    }

    fun preview(
        start: Point,
        end: Point,
        nodes: List<Node>,
        ignoredIds: Set<Int> = emptySet()
    ): List<Point> = findRoute(start, end, nodes, ignoredIds)

    fun ancestorContainerIds(node: Node, nodes: List<Node>): Set<Int> {
        val nodesById = nodes.associateBy { it.id }
        val containers = mutableSetOf<Int>()
        var parentId = node.parentId
        while (parentId != null) {
            val parent = nodesById[parentId] ?: break
            if (parent.isContainer) containers.add(parent.id)
            parentId = parent.parentId
        }
        return containers
    }

    private fun findRoute(
        start: Point,
        end: Point,
        nodes: List<Node>,
        ignoredIds: Set<Int>
    ): List<Point> {
        val obstacles = nodes
            .filter { it.obstacle && it.id !in ignoredIds }
            .map {
                Obstacle(
                    it.x - CLEARANCE,
                    it.y - CLEARANCE,
                    it.x + it.width + CLEARANCE,
                    it.y + it.height + CLEARANCE
                )
            }
        val startStub = Point(start.x, start.y + PORT_STUB)
        val endStub = Point(end.x, end.y - PORT_STUB)
        val obstacleLeft = obstacles.minOfOrNull { it.left } ?: min(startStub.x, endStub.x)
        val obstacleRight = obstacles.maxOfOrNull { it.right } ?: max(startStub.x, endStub.x)
        val obstacleTop = obstacles.minOfOrNull { it.top } ?: min(startStub.y, endStub.y)
        val obstacleBottom = obstacles.maxOfOrNull { it.bottom } ?: max(startStub.y, endStub.y)
        val xs = (
            listOf(startStub.x, endStub.x, obstacleLeft - CLEARANCE, obstacleRight + CLEARANCE) +
                obstacles.flatMap { listOf(it.left, it.right) }
            ).distinct().sorted()
        val ys = (
            listOf(startStub.y, endStub.y, obstacleTop - CLEARANCE, obstacleBottom + CLEARANCE) +
                obstacles.flatMap { listOf(it.top, it.bottom) }
            ).distinct().sorted()
        val columns = xs.size
        val pointCount = columns * ys.size
        if (pointCount == 0) return emptyList()

        fun pointIndex(x: Int, y: Int) = y * columns + x
        fun pointAt(index: Int) = Point(xs[index % columns], ys[index / columns])
        fun isBlocked(point: Point) = obstacles.any {
            point.x > it.left && point.x < it.right &&
                point.y > it.top && point.y < it.bottom
        }
        fun segmentBlocked(a: Point, b: Point): Boolean {
            for (obstacle in obstacles) {
                if (abs(a.y - b.y) < 0.01f) {
                    if (a.y > obstacle.top && a.y < obstacle.bottom &&
                        max(min(a.x, b.x), obstacle.left) < min(max(a.x, b.x), obstacle.right)
                    ) return true
                } else if (abs(a.x - b.x) < 0.01f) {
                    if (a.x > obstacle.left && a.x < obstacle.right &&
                        max(min(a.y, b.y), obstacle.top) < min(max(a.y, b.y), obstacle.bottom)
                    ) return true
                }
            }
            return false
        }

        val startX = xs.indexOf(startStub.x)
        val startY = ys.indexOf(startStub.y)
        val endX = xs.indexOf(endStub.x)
        val endY = ys.indexOf(endStub.y)
        if (startX < 0 || startY < 0 || endX < 0 || endY < 0) return emptyList()

        val startIndex = pointIndex(startX, startY)
        val endIndex = pointIndex(endX, endY)
        val adjacency = Array(pointCount) { mutableListOf<Neighbor>() }

        for (y in ys.indices) {
            for (x in 0 until columns - 1) {
                val first = pointIndex(x, y)
                val second = pointIndex(x + 1, y)
                val a = pointAt(first)
                val b = pointAt(second)
                if (!isBlocked(a) && !isBlocked(b) && !segmentBlocked(a, b)) {
                    val length = abs(b.x - a.x).toDouble()
                    adjacency[first].add(Neighbor(second, 1, length))
                    adjacency[second].add(Neighbor(first, 1, length))
                }
            }
        }

        for (x in xs.indices) {
            for (y in 0 until ys.size - 1) {
                val first = pointIndex(x, y)
                val second = pointIndex(x, y + 1)
                val a = pointAt(first)
                val b = pointAt(second)
                if (!isBlocked(a) && !isBlocked(b) && !segmentBlocked(a, b)) {
                    val length = abs(b.y - a.y).toDouble()
                    adjacency[first].add(Neighbor(second, 2, length))
                    adjacency[second].add(Neighbor(first, 2, length))
                }
            }
        }

        val stateCount = pointCount * 3
        val distances = DoubleArray(stateCount) { Double.POSITIVE_INFINITY }
        val previous = IntArray(stateCount) { -1 }
        val queue = PriorityQueue(
            compareBy<QueueEntry> { it.cost }
                .thenBy { it.state }
        )
        val initialState = startIndex * 3
        distances[initialState] = 0.0
        queue.add(QueueEntry(initialState, 0.0))
        var bestState = -1
        var bestCost = Double.POSITIVE_INFINITY

        while (queue.isNotEmpty()) {
            val current = queue.poll() ?: break
            val currentPoint = current.state / 3
            val previousDirection = current.state % 3
            if (currentPoint == endIndex) {
                bestState = current.state
                bestCost = current.cost
                break
            }
            for (neighbor in adjacency[currentPoint]) {
                val turnCost = if (previousDirection == 0 || previousDirection == neighbor.direction) 0.0 else TURN_COST
                val initialDirectionPenalty = if (
                    previousDirection == 0 && neighbor.direction == 1
                ) FIRST_HORIZONTAL_PENALTY else 0.0
                val nextCost = current.cost + neighbor.length + turnCost + initialDirectionPenalty
                val nextState = neighbor.index * 3 + neighbor.direction
                if (nextCost < distances[nextState]) {
                    distances[nextState] = nextCost
                    previous[nextState] = current.state
                    queue.add(QueueEntry(nextState, nextCost))
                }
            }
        }

        if (bestState < 0 || bestCost.isInfinite()) return emptyList()

        val indices = mutableListOf<Int>()
        var state = bestState
        while (state >= 0) {
            indices.add(state / 3)
            state = previous[state]
        }
        indices.reverse()
        val path = indices.map(::pointAt)
        return simplify(listOf(start, startStub) + path.drop(1).dropLast(1) + listOf(endStub, end))
    }

    private fun simplify(points: List<Point>): List<Point> {
        val result = mutableListOf<Point>()
        for (point in points) {
            if (result.lastOrNull() == point) continue
            while (result.size >= 2) {
                val previous = result[result.lastIndex - 1]
                val current = result.last()
                val collinear = (
                    abs(previous.x - current.x) < 0.01f &&
                        abs(current.x - point.x) < 0.01f
                    ) || (
                    abs(previous.y - current.y) < 0.01f &&
                        abs(current.y - point.y) < 0.01f
                    )
                if (!collinear) break
                result.removeAt(result.lastIndex)
            }
            result.add(point)
        }
        return result
    }
}

package com.github.autodiag2.elm327emu.sim.serial

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

object LinkRouter {
    enum class Side {
        LEFT,
        RIGHT;

        companion object {
            fun from(value: String?): Side =
                if (value.equals("left", ignoreCase = true)) LEFT else RIGHT
        }
    }

    data class Point(val x: Float, val y: Float)

    data class Node(
        val id: Int,
        val x: Float,
        val y: Float,
        val width: Float,
        val height: Float,
        val obstacle: Boolean = true
    )

    data class Edge(
        val from: Int,
        val to: Int,
        val side: Side = Side.RIGHT,
        val force: Float = 1f
    )

    private data class PlacedEdge(
        val edge: Edge,
        val points: List<Point>
    )

    fun route(
        nodes: List<Node>,
        edges: List<Edge>
    ): Map<Pair<Int, Int>, List<Point>> {
        if (nodes.isEmpty() || edges.isEmpty()) return emptyMap()

        val nodesById = nodes.associateBy { it.id }
        val obstacleNodes = nodes.filter { it.obstacle }.ifEmpty { nodes }
        val leftBound = obstacleNodes.minOf { it.x }
        val rightBound = obstacleNodes.maxOf { it.x + it.width }
        val outgoing = edges.groupBy { it.from }.mapValues { entry ->
            entry.value.sortedWith(
                compareBy<Edge> { nodesById[it.to]?.let { node -> node.x + node.width / 2f } ?: 0f }
                    .thenBy { it.to }
            )
        }
        val output = linkedMapOf<Pair<Int, Int>, List<Point>>()
        val placed = mutableListOf<PlacedEdge>()
        val detours = mutableListOf<Triple<Edge, Point, Point>>()

        val orderedEdges = edges.sortedWith(
            compareBy<Edge> { nodesById[it.from]?.let { node -> node.y + node.height } ?: 0f }
                .thenBy { it.from }
                .thenBy { it.to }
        )

        for (edge in orderedEdges) {
            val source = nodesById[edge.from] ?: continue
            val target = nodesById[edge.to] ?: continue
            val start = Point(source.x + source.width / 2f, source.y + source.height)
            val end = Point(target.x + target.width / 2f, target.y)
            val force = edge.force.coerceIn(0.1f, 8f)
            val clearance = 16f + force * 10f
            val verticalGap = end.y - start.y
            val branchIndex = outgoing[edge.from]?.indexOf(edge)?.coerceAtLeast(0) ?: 0
            val branchOffset = branchIndex * (8f + force * 6f)
            val routeY = min(start.y + clearance + branchOffset, end.y - clearance)

            val direct = if (verticalGap > clearance * 2f && routeY > start.y && routeY < end.y) {
                simplify(
                    listOf(
                        start,
                        Point(start.x, routeY),
                        Point(end.x, routeY),
                        end
                    )
                )
            } else {
                emptyList()
            }

            val blocked = direct.isEmpty() ||
                pathHitsNodes(direct, obstacleNodes, edge.from, edge.to, clearance * 0.35f) ||
                pathConflicts(direct, edge, placed, clearance * 0.75f)

            if (blocked) {
                detours.add(Triple(edge, start, end))
            } else {
                output[Pair(edge.from, edge.to)] = direct
                placed.add(PlacedEdge(edge, direct))
            }
        }

        for (side in Side.values()) {
            val sideDetours = detours
                .filter { it.first.side == side }
                .sortedWith(
                    compareByDescending<Triple<Edge, Point, Point>> {
                        abs(it.third.y - it.second.y)
                    }.thenBy { it.first.from }.thenBy { it.first.to }
                )

            sideDetours.forEachIndexed { index, item ->
                val edge = item.first
                val start = item.second
                val end = item.third
                val force = edge.force.coerceIn(0.1f, 8f)
                val clearance = 18f + force * 12f
                val laneSpacing = 72f
                val laneOffset = 28f + force * 2f + (sideDetours.size - index) * laneSpacing
                val laneX = if (side == Side.LEFT) {
                    leftBound - laneOffset
                } else {
                    rightBound + laneOffset
                }
                val source = nodesById[edge.from] ?: return@forEachIndexed
                val target = nodesById[edge.to] ?: return@forEachIndexed
                val routingNodes = nodes.filter { it.obstacle }.ifEmpty { nodes }
                val exitY = clearExitY(start, source, laneX, routingNodes, clearance)
                val entryY = clearEntryY(end, target, laneX, routingNodes, clearance)
                val points = simplify(
                    listOf(
                        start,
                        Point(start.x, exitY),
                        Point(laneX, exitY),
                        Point(laneX, entryY),
                        Point(end.x, entryY),
                        end
                    )
                )
                output[Pair(edge.from, edge.to)] = points
            }
        }

        return output
    }

    fun preview(
        start: Point,
        end: Point,
        nodes: List<Node>,
        side: Side,
        force: Float = 1f
    ): List<Point> {
        val safeForce = force.coerceIn(0.1f, 8f)
        val clearance = 18f + safeForce * 12f
        val obstacleNodes = nodes.filter { it.obstacle }.ifEmpty { nodes }
        val leftBound = obstacleNodes.minOfOrNull { it.x } ?: min(start.x, end.x)
        val rightBound = obstacleNodes.maxOfOrNull { it.x + it.width } ?: max(start.x, end.x)
        val laneOffset = 42f + safeForce * 20f
        val laneX = if (side == Side.LEFT) {
            leftBound - laneOffset
        } else {
            rightBound + laneOffset
        }
        return simplify(
            listOf(
                start,
                Point(start.x, start.y + clearance),
                Point(laneX, start.y + clearance),
                Point(laneX, end.y - clearance),
                Point(end.x, end.y - clearance),
                end
            )
        )
    }

    private fun clearExitY(
        start: Point,
        source: Node,
        laneX: Float,
        nodes: List<Node>,
        clearance: Float
    ): Float {
        val corridorLeft = min(start.x, laneX)
        val corridorRight = max(start.x, laneX)
        val sourceBottom = source.y + source.height
        val rowBottom = nodes
            .filter { node ->
                node.obstacle &&
                    node.id != source.id &&
                    node.y < sourceBottom &&
                    node.y + node.height > source.y &&
                    node.x <= corridorRight &&
                    node.x + node.width >= corridorLeft
            }
            .maxOfOrNull { it.y + it.height } ?: start.y
        return max(start.y, rowBottom) + clearance
    }

    private fun clearEntryY(
        end: Point,
        target: Node,
        laneX: Float,
        nodes: List<Node>,
        clearance: Float
    ): Float {
        val corridorLeft = min(end.x, laneX)
        val corridorRight = max(end.x, laneX)
        val targetBottom = target.y + target.height
        val rowTop = nodes
            .filter { node ->
                node.obstacle &&
                    node.id != target.id &&
                    node.y < targetBottom &&
                    node.y + node.height > target.y &&
                    node.x <= corridorRight &&
                    node.x + node.width >= corridorLeft
            }
            .minOfOrNull { it.y } ?: end.y
        return min(end.y, rowTop) - clearance
    }

    private fun pathHitsNodes(
        points: List<Point>,
        nodes: List<Node>,
        sourceId: Int,
        targetId: Int,
        margin: Float
    ): Boolean {
        for (node in nodes) {
            if (!node.obstacle || node.id == sourceId || node.id == targetId) continue
            for (index in 0 until points.lastIndex) {
                if (segmentHitsNode(points[index], points[index + 1], node, margin)) {
                    return true
                }
            }
        }
        return false
    }

    private fun segmentHitsNode(
        start: Point,
        end: Point,
        node: Node,
        margin: Float
    ): Boolean {
        val left = node.x - margin
        val right = node.x + node.width + margin
        val top = node.y - margin
        val bottom = node.y + node.height + margin
        return if (abs(start.x - end.x) < 0.01f) {
            start.x in left..right &&
                max(start.y, end.y) >= top &&
                min(start.y, end.y) <= bottom
        } else {
            start.y in top..bottom &&
                max(start.x, end.x) >= left &&
                min(start.x, end.x) <= right
        }
    }

    private fun pathConflicts(
        points: List<Point>,
        edge: Edge,
        placed: List<PlacedEdge>,
        separation: Float
    ): Boolean {
        for (other in placed) {
            for (index in 0 until points.lastIndex) {
                for (otherIndex in 0 until other.points.lastIndex) {
                    if (
                        edge.from == other.edge.from &&
                        index == 0 &&
                        otherIndex == 0
                    ) {
                        continue
                    }
                    if (
                        edge.to == other.edge.to &&
                        index == points.lastIndex - 1 &&
                        otherIndex == other.points.lastIndex - 1
                    ) {
                        continue
                    }
                    if (
                        edge.from == other.edge.from &&
                        isSharedBranchJunction(
                            points[index],
                            points[index + 1],
                            other.points[otherIndex],
                            other.points[otherIndex + 1]
                        )
                    ) {
                        continue
                    }
                    if (segmentsConflict(
                            points[index],
                            points[index + 1],
                            other.points[otherIndex],
                            other.points[otherIndex + 1],
                            separation
                        )
                    ) {
                        return true
                    }
                }
            }
        }
        return false
    }

    private fun isSharedBranchJunction(
        firstStart: Point,
        firstEnd: Point,
        secondStart: Point,
        secondEnd: Point
    ): Boolean {
        val firstHorizontal = abs(firstStart.y - firstEnd.y) < 0.01f
        val secondHorizontal = abs(secondStart.y - secondEnd.y) < 0.01f
        if (firstHorizontal == secondHorizontal) return false
        val horizontalStart = if (firstHorizontal) firstStart else secondStart
        val verticalStart = if (firstHorizontal) secondStart else firstStart
        val verticalEnd = if (firstHorizontal) secondEnd else firstEnd
        val verticalX = verticalStart.x
        val horizontalY = horizontalStart.y
        return abs(horizontalStart.x - verticalX) < 0.01f &&
            horizontalY >= min(verticalStart.y, verticalEnd.y) &&
            horizontalY <= max(verticalStart.y, verticalEnd.y)
    }

    private fun segmentsConflict(
        a: Point,
        b: Point,
        c: Point,
        d: Point,
        separation: Float
    ): Boolean {
        val firstHorizontal = abs(a.y - b.y) < 0.01f
        val secondHorizontal = abs(c.y - d.y) < 0.01f
        if (firstHorizontal && secondHorizontal) {
            val overlap = max(min(a.x, b.x), min(c.x, d.x)) <=
                min(max(a.x, b.x), max(c.x, d.x))
            return overlap && abs(a.y - c.y) < separation
        }
        if (!firstHorizontal && !secondHorizontal) {
            val overlap = max(min(a.y, b.y), min(c.y, d.y)) <=
                min(max(a.y, b.y), max(c.y, d.y))
            return overlap && abs(a.x - c.x) < separation
        }

        val horizontalStart = if (firstHorizontal) a else c
        val horizontalEnd = if (firstHorizontal) b else d
        val verticalStart = if (firstHorizontal) c else a
        val verticalEnd = if (firstHorizontal) d else b
        val horizontalY = horizontalStart.y
        val verticalX = verticalStart.x
        return horizontalY >= min(verticalStart.y, verticalEnd.y) - separation &&
            horizontalY <= max(verticalStart.y, verticalEnd.y) + separation &&
            verticalX >= min(horizontalStart.x, horizontalEnd.x) - separation &&
            verticalX <= max(horizontalStart.x, horizontalEnd.x) + separation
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

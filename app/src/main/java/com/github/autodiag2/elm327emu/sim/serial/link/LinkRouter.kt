package com.github.autodiag2.elm327emu.sim.serial.link

import kotlin.math.abs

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

    private data class IndexedObstacle(
        val left: Float,
        val top: Float,
        val right: Float,
        val bottom: Float,
        val leftIndex: Int,
        val topIndex: Int,
        val rightIndex: Int,
        val bottomIndex: Int
    )

    private class RouteQueue(initialCapacity: Int) {
        private var states = IntArray(initialCapacity.coerceAtLeast(16))
        private var costs = DoubleArray(initialCapacity.coerceAtLeast(16))
        private var estimates = DoubleArray(initialCapacity.coerceAtLeast(16))
        private var size = 0

        var state: Int = -1
            private set
        var cost: Double = Double.POSITIVE_INFINITY
            private set

        fun clear() {
            size = 0
        }

        fun add(state: Int, cost: Double, estimate: Double) {
            if (size == states.size) {
                val newSize = states.size * 2
                states = states.copyOf(newSize)
                costs = costs.copyOf(newSize)
                estimates = estimates.copyOf(newSize)
            }

            var index = size++
            while (index > 0) {
                val parent = (index - 1) / 2
                if (!comesBefore(
                        estimate,
                        cost,
                        state,
                        estimates[parent],
                        costs[parent],
                        states[parent]
                    )
                ) {
                    break
                }
                states[index] = states[parent]
                costs[index] = costs[parent]
                estimates[index] = estimates[parent]
                index = parent
            }
            states[index] = state
            costs[index] = cost
            estimates[index] = estimate
        }

        fun poll(): Boolean {
            if (size == 0) return false

            state = states[0]
            cost = costs[0]
            val lastIndex = --size
            if (lastIndex == 0) return true

            val lastState = states[lastIndex]
            val lastCost = costs[lastIndex]
            val lastEstimate = estimates[lastIndex]
            var index = 0
            while (true) {
                val left = index * 2 + 1
                if (left >= size) break
                val right = left + 1
                val child = if (
                    right < size && comesBefore(
                        estimates[right],
                        costs[right],
                        states[right],
                        estimates[left],
                        costs[left],
                        states[left]
                    )
                ) right else left
                if (!comesBefore(
                        estimates[child],
                        costs[child],
                        states[child],
                        lastEstimate,
                        lastCost,
                        lastState
                    )
                ) {
                    break
                }
                states[index] = states[child]
                costs[index] = costs[child]
                estimates[index] = estimates[child]
                index = child
            }
            states[index] = lastState
            costs[index] = lastCost
            estimates[index] = lastEstimate
            return true
        }

        private fun comesBefore(
            firstEstimate: Double,
            firstCost: Double,
            firstState: Int,
            secondEstimate: Double,
            secondCost: Double,
            secondState: Int
        ): Boolean =
            firstEstimate < secondEstimate ||
                (firstEstimate == secondEstimate && (
                    firstCost < secondCost ||
                        (firstCost == secondCost && firstState < secondState)
                    ))
    }

    private const val CLEARANCE = 18f
    private const val PORT_STUB = 18f
    private const val TURN_COST = 24.0
    private const val FIRST_HORIZONTAL_PENALTY = 0.1

    private class RouteContext(
        nodes: List<Node>,
        ignoredIds: Set<Int>,
        extraPortXs: List<Float> = emptyList(),
        extraPortYs: List<Float> = emptyList()
    ) {
        private val nodesById = nodes.associateBy { it.id }
        private val xs: FloatArray
        private val ys: FloatArray
        private val columns: Int
        private val rows: Int
        private val pointBlocked: BooleanArray
        private val horizontalBlocked: BooleanArray
        private val verticalBlocked: BooleanArray
        private val left: IntArray
        private val right: IntArray
        private val above: IntArray
        private val below: IntArray
        private val distances: DoubleArray
        private val previous: IntArray
        private val queue: RouteQueue

        init {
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
            val portXs = nodes.map { it.x + it.width / 2f } + extraPortXs
            val portYs = nodes.flatMap {
                listOf(it.y - PORT_STUB, it.y + it.height + PORT_STUB)
            } + extraPortYs
            val obstacleLeft = obstacles.minOfOrNull { it.left } ?: (portXs.minOrNull() ?: 0f)
            val obstacleRight = obstacles.maxOfOrNull { it.right } ?: (portXs.maxOrNull() ?: 0f)
            val obstacleTop = obstacles.minOfOrNull { it.top } ?: (portYs.minOrNull() ?: 0f)
            val obstacleBottom = obstacles.maxOfOrNull { it.bottom } ?: (portYs.maxOrNull() ?: 0f)
            xs = (
                portXs +
                    obstacles.flatMap { listOf(it.left, it.right) } +
                    listOf(obstacleLeft - CLEARANCE, obstacleRight + CLEARANCE)
                ).distinct().sorted().toFloatArray()
            ys = (
                portYs +
                    obstacles.flatMap { listOf(it.top, it.bottom) } +
                    listOf(obstacleTop - CLEARANCE, obstacleBottom + CLEARANCE)
                ).distinct().sorted().toFloatArray()
            columns = xs.size
            rows = ys.size
            val indexedObstacles = obstacles.map {
                IndexedObstacle(
                    it.left,
                    it.top,
                    it.right,
                    it.bottom,
                    lowerBound(xs, it.left),
                    lowerBound(ys, it.top),
                    lowerBound(xs, it.right),
                    lowerBound(ys, it.bottom)
                )
            }
            val pointCount = columns * rows
            pointBlocked = BooleanArray(pointCount)
            distances = DoubleArray(pointCount * 3)
            previous = IntArray(pointCount * 3)
            queue = RouteQueue(128)
            horizontalBlocked = BooleanArray(rows * (columns - 1).coerceAtLeast(0))
            verticalBlocked = BooleanArray((rows - 1).coerceAtLeast(0) * columns)

            for (yIndex in 0 until rows) {
                val y = ys[yIndex]
                val horizontalDiff = IntArray(columns + 1)
                val pointDiff = IntArray(columns + 1)
                for (obstacle in indexedObstacles) {
                    if (y > obstacle.top && y < obstacle.bottom) {
                        horizontalDiff[obstacle.leftIndex]++
                        horizontalDiff[obstacle.rightIndex]--
                        pointDiff[obstacle.leftIndex + 1]++
                        pointDiff[obstacle.rightIndex]--
                    }
                }
                var horizontalCount = 0
                var pointCountOnRow = 0
                for (xIndex in 0 until columns) {
                    horizontalCount += horizontalDiff[xIndex]
                    pointCountOnRow += pointDiff[xIndex]
                    val index = yIndex * columns + xIndex
                    if (pointCountOnRow > 0) pointBlocked[index] = true
                    if (xIndex < columns - 1 && horizontalCount > 0) {
                        horizontalBlocked[yIndex * (columns - 1) + xIndex] = true
                    }
                }
            }

            for (xIndex in 0 until columns) {
                val x = xs[xIndex]
                val verticalDiff = IntArray(rows + 1)
                for (obstacle in indexedObstacles) {
                    if (x > obstacle.left && x < obstacle.right) {
                        verticalDiff[obstacle.topIndex]++
                        verticalDiff[obstacle.bottomIndex]--
                    }
                }
                var verticalCount = 0
                for (yIndex in 0 until rows - 1) {
                    verticalCount += verticalDiff[yIndex]
                    if (verticalCount > 0) {
                        verticalBlocked[yIndex * columns + xIndex] = true
                    }
                }
            }

            val pointCountForLinks = columns * rows
            left = IntArray(pointCountForLinks) { -1 }
            right = IntArray(pointCountForLinks) { -1 }
            above = IntArray(pointCountForLinks) { -1 }
            below = IntArray(pointCountForLinks) { -1 }
            for (yIndex in 0 until rows) {
                for (xIndex in 0 until columns) {
                    val index = yIndex * columns + xIndex
                    if (pointBlocked[index]) continue
                    if (xIndex > 0) {
                        val neighbor = index - 1
                        if (!pointBlocked[neighbor] &&
                            !horizontalBlocked[yIndex * (columns - 1) + xIndex - 1]
                        ) {
                            left[index] = neighbor
                        }
                    }
                    if (xIndex < columns - 1) {
                        val neighbor = index + 1
                        if (!pointBlocked[neighbor] &&
                            !horizontalBlocked[yIndex * (columns - 1) + xIndex]
                        ) {
                            right[index] = neighbor
                        }
                    }
                    if (yIndex > 0) {
                        val neighbor = index - columns
                        if (!pointBlocked[neighbor] &&
                            !verticalBlocked[(yIndex - 1) * columns + xIndex]
                        ) {
                            above[index] = neighbor
                        }
                    }
                    if (yIndex < rows - 1) {
                        val neighbor = index + columns
                        if (!pointBlocked[neighbor] &&
                            !verticalBlocked[yIndex * columns + xIndex]
                        ) {
                            below[index] = neighbor
                        }
                    }
                }
            }
        }

        fun route(start: Point, end: Point): List<Point> = findRoute(start, end)

        fun route(edge: Edge): List<Point> {
            val source = nodesById[edge.from] ?: return emptyList()
            val target = nodesById[edge.to] ?: return emptyList()
            val start = Point(source.x + source.width / 2f, source.y + source.height)
            val end = Point(target.x + target.width / 2f, target.y)
            return findRoute(start, end)
        }

        private fun findRoute(start: Point, end: Point): List<Point> {
            val startStub = Point(start.x, start.y + PORT_STUB)
            val endStub = Point(end.x, end.y - PORT_STUB)
            val startX = xs.binarySearch(startStub.x)
            val startY = ys.binarySearch(startStub.y)
            val endX = xs.binarySearch(endStub.x)
            val endY = ys.binarySearch(endStub.y)
            if (startX < 0 || startY < 0 || endX < 0 || endY < 0) return emptyList()

            val startIndex = startY * columns + startX
            val endIndex = endY * columns + endX
            if (pointBlocked[startIndex] || pointBlocked[endIndex]) return emptyList()

            distances.fill(Double.POSITIVE_INFINITY)
            previous.fill(-1)
            queue.clear()
            val initialState = startIndex * 3
            distances[initialState] = 0.0

            fun heuristic(pointIndex: Int): Double {
                val x = pointIndex % columns
                val y = pointIndex / columns
                return abs(xs[x] - endStub.x).toDouble() +
                    abs(ys[y] - endStub.y).toDouble()
            }

            fun visitNeighbor(
                currentState: Int,
                currentCost: Double,
                neighborIndex: Int,
                direction: Int
            ) {
                if (neighborIndex < 0) return
                val previousDirection = currentState % 3
                val turnCost = if (previousDirection == 0 || previousDirection == direction) {
                    0.0
                } else {
                    TURN_COST
                }
                val initialDirectionPenalty = if (
                    previousDirection == 0 && direction == 1
                ) FIRST_HORIZONTAL_PENALTY else 0.0
                val currentPoint = currentState / 3
                val segmentLength = if (direction == 1) {
                    abs(xs[neighborIndex % columns] - xs[currentPoint % columns]).toDouble()
                } else {
                    abs(ys[neighborIndex / columns] - ys[currentPoint / columns]).toDouble()
                }
                val nextCost = currentCost + segmentLength + turnCost + initialDirectionPenalty
                val nextState = neighborIndex * 3 + direction
                if (nextCost < distances[nextState]) {
                    distances[nextState] = nextCost
                    previous[nextState] = currentState
                    queue.add(
                        nextState,
                        nextCost,
                        nextCost + heuristic(neighborIndex)
                    )
                }
            }

            queue.add(initialState, 0.0, heuristic(startIndex))
            var bestState = -1
            while (queue.poll()) {
                val currentState = queue.state
                val currentCost = queue.cost
                if (currentCost != distances[currentState]) continue
                val currentPoint = currentState / 3
                if (currentPoint == endIndex) {
                    bestState = currentState
                    break
                }
                visitNeighbor(currentState, currentCost, left[currentPoint], 1)
                visitNeighbor(currentState, currentCost, right[currentPoint], 1)
                visitNeighbor(currentState, currentCost, above[currentPoint], 2)
                visitNeighbor(currentState, currentCost, below[currentPoint], 2)
            }

            if (bestState < 0) return emptyList()
            val indices = mutableListOf<Int>()
            var state = bestState
            while (state >= 0) {
                indices.add(state / 3)
                state = previous[state]
            }
            indices.reverse()
            val path = ArrayList<Point>(indices.size + 3)
            path.add(start)
            path.add(startStub)
            for (index in 1 until indices.lastIndex) {
                val pointIndex = indices[index]
                path.add(Point(xs[pointIndex % columns], ys[pointIndex / columns]))
            }
            path.add(endStub)
            path.add(end)
            return simplify(path)
        }
    }

    fun route(
        nodes: List<Node>,
        edges: List<Edge>
    ): Map<Pair<Int, Int>, List<Point>> {
        if (nodes.isEmpty() || edges.isEmpty()) return emptyMap()
        val nodesById = nodes.associateBy { it.id }
        val groupedEdges = LinkedHashMap<Set<Int>, MutableList<Edge>>()
        for (edge in edges) {
            val source = nodesById[edge.from] ?: continue
            val target = nodesById[edge.to] ?: continue
            val ignoredIds = ancestorContainerIds(source, nodesById) +
                ancestorContainerIds(target, nodesById)
            groupedEdges.getOrPut(ignoredIds) { mutableListOf() }.add(edge)
        }

        val routes = LinkedHashMap<Pair<Int, Int>, List<Point>>()
        for ((ignoredIds, groupEdges) in groupedEdges) {
            val context = RouteContext(nodes, ignoredIds)
            for (edge in groupEdges) {
                val points = context.route(edge)
                if (points.size >= 2) routes[edge.from to edge.to] = points
            }
        }
        return routes
    }

    fun preview(
        start: Point,
        end: Point,
        nodes: List<Node>,
        ignoredIds: Set<Int> = emptySet()
    ): List<Point> = RouteContext(
        nodes,
        ignoredIds,
        extraPortXs = listOf(start.x, end.x),
        extraPortYs = listOf(start.y + PORT_STUB, end.y - PORT_STUB)
    ).route(start, end)

    fun ancestorContainerIds(node: Node, nodes: List<Node>): Set<Int> =
        ancestorContainerIds(node, nodes.associateBy { it.id })

    private fun ancestorContainerIds(
        node: Node,
        nodesById: Map<Int, Node>
    ): Set<Int> {
        val containers = mutableSetOf<Int>()
        var parentId = node.parentId
        while (parentId != null) {
            val parent = nodesById[parentId] ?: break
            if (parent.isContainer) containers.add(parent.id)
            parentId = parent.parentId
        }
        return containers
    }

    private fun lowerBound(values: FloatArray, value: Float): Int {
        var low = 0
        var high = values.size
        while (low < high) {
            val middle = (low + high) ushr 1
            if (values[middle] < value) {
                low = middle + 1
            } else {
                high = middle
            }
        }
        return low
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

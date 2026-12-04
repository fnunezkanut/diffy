package com.github.fnunezkanut.bbcloud.git.view

/**
 * A line segment in one half of a graph row: from lane [fromLane] at the outer edge of the row to lane [toLane] at the
 * row's vertical middle (top half), or from [fromLane] at the middle to [toLane] at the outer edge (bottom half).
 * A line that passes by the row has `fromLane == toLane` in both halves. [dashed] is used for the working tree row.
 */
data class GraphEdge(val fromLane: Int, val toLane: Int, val colorIndex: Int, val dashed: Boolean = false)

/**
 * The drawing of one commit row of the graph. [laneCount] is the number of lanes the row uses, so the caller can size
 * the graph column. [isWorkingTree] marks the "Uncommitted changes" row, drawn with a hollow node.
 */
data class GraphRow(
    val commitHash: String,
    val nodeLane: Int,
    val colorIndex: Int,
    val edgesTop: List<GraphEdge>,
    val edgesBottom: List<GraphEdge>,
    val laneCount: Int,
    val isWorkingTree: Boolean = false
)

/**
 * Assigns commits to lanes the way `git log --graph` and SourceTree do. Each lane waits for one commit hash; a commit
 * takes the first lane that waits for it, its first parent continues that lane, and every further parent joins a lane
 * that already waits for it or opens a new one. Lanes freed by a merge are reused, and trailing free lanes are dropped
 * so the graph does not grow wider than needed.
 *
 * The layout is resumable: [append] continues from the lanes left open by the previous page, so loading more commits
 * never changes the rows or colors already shown. Parents that were not loaded yet keep their lane open.
 */
class GraphLayoutState(private val paletteSize: Int = DEFAULT_PALETTE_SIZE) {
    private data class Lane(val waitingFor: String, val colorIndex: Int)

    private val lanes = ArrayList<Lane?>()
    private var nextColor = 0

    fun append(commits: List<GitLogCommit>): List<GraphRow> {
        return commits.map { commit -> layoutRow(hash = commit.hash, parents = commit.parents) }
    }

    private fun layoutRow(hash: String, parents: List<String>): GraphRow {
        val incoming = lanes.toList()
        val matching = incoming.indices.filter { index -> incoming[index]?.waitingFor == hash }
        val nodeLane = matching.firstOrNull() ?: firstFreeLane(excluding = emptySet())
        val nodeColor = incoming.getOrNull(nodeLane)?.takeIf { lane -> lane.waitingFor == hash }?.colorIndex ?: takeColor()

        val edgesTop = incoming.mapIndexedNotNull { index, lane ->
            when {
                lane == null -> null
                lane.waitingFor == hash -> GraphEdge(fromLane = index, toLane = nodeLane, colorIndex = lane.colorIndex)
                else -> GraphEdge(fromLane = index, toLane = index, colorIndex = lane.colorIndex)
            }
        }

        for (index in matching) {
            lanes[index] = null
        }
        ensureSize(size = nodeLane + 1)
        val firstParent = parents.firstOrNull()
        lanes[nodeLane] = firstParent?.let { parent -> Lane(waitingFor = parent, colorIndex = nodeColor) }

        // Extra parents either join a lane that already waits for them, or open a new lane that starts at the node.
        val createdLanes = HashSet<Int>()
        val joinEdges = ArrayList<GraphEdge>()
        for (parent in parents.drop(1)) {
            val existing = lanes.indices.firstOrNull { index -> index != nodeLane && lanes[index]?.waitingFor == parent }
            if (existing != null) {
                joinEdges += GraphEdge(fromLane = nodeLane, toLane = existing, colorIndex = lanes[existing]!!.colorIndex)
            } else {
                val lane = firstFreeLane(excluding = setOf(nodeLane))
                ensureSize(size = lane + 1)
                lanes[lane] = Lane(waitingFor = parent, colorIndex = takeColor())
                createdLanes += lane
            }
        }
        val edgesBottom = lanes.mapIndexedNotNull { index, lane ->
            when {
                lane == null -> null
                index == nodeLane -> GraphEdge(fromLane = nodeLane, toLane = nodeLane, colorIndex = lane.colorIndex)
                index in createdLanes -> GraphEdge(fromLane = nodeLane, toLane = index, colorIndex = lane.colorIndex)
                else -> GraphEdge(fromLane = index, toLane = index, colorIndex = lane.colorIndex)
            }
        } + joinEdges
        trimTrailingFreeLanes()

        val widest = (edgesTop + edgesBottom).maxOfOrNull { edge -> maxOf(edge.fromLane, edge.toLane) } ?: 0
        return GraphRow(
            commitHash = hash,
            nodeLane = nodeLane,
            colorIndex = nodeColor,
            edgesTop = edgesTop,
            edgesBottom = edgesBottom,
            laneCount = maxOf(widest, nodeLane) + 1
        )
    }

    private fun firstFreeLane(excluding: Set<Int>): Int {
        val free = lanes.indices.firstOrNull { index -> lanes[index] == null && index !in excluding }
        return free ?: maxOf(lanes.size, (excluding.maxOrNull() ?: -1) + 1)
    }

    private fun ensureSize(size: Int) {
        while (lanes.size < size) {
            lanes += null
        }
    }

    private fun trimTrailingFreeLanes() {
        while (lanes.isNotEmpty() && lanes.last() == null) {
            lanes.removeAt(lanes.lastIndex)
        }
    }

    private fun takeColor(): Int {
        val color = nextColor % paletteSize
        nextColor++
        return color
    }

    companion object {
        const val DEFAULT_PALETTE_SIZE = 8
    }
}
package com.github.fnunezkanut.bbcloud.git.view

import com.github.fnunezkanut.bbcloud.git.MainBranchChooser

/** The stroke of a graph edge: solid for ordinary local commits, long dashed for remote-only commits, short dotted for uncommitted changes. */
enum class GraphEdgeLineStyle {
    SOLID,
    DASHED,
    DOTTED
}

/**
 * A line segment in one half of a graph row: from lane [fromLane] at the outer edge of the row to lane [toLane] at the
 * row's vertical middle (top half), or from [fromLane] at the middle to [toLane] at the outer edge (bottom half).
 * A line that passes by the row has `fromLane == toLane` in both halves. [lineStyle] is dotted for the working tree
 * lead and dashed for commits that are only on remote-tracking branches. [isTrunk] marks a segment of the
 * `main` / `master` line itself, which is drawn as a double line. [isHeadLead] marks the dotted line from the
 * "Uncommitted changes" row down to the checked-out commit; the table removes these edges when the working tree is
 * clean. [segmentId] identifies the lane run of the edge, so the table can color a selected branch.
 */
data class GraphEdge(
    val fromLane: Int,
    val toLane: Int,
    val colorIndex: Int,
    val lineStyle: GraphEdgeLineStyle = GraphEdgeLineStyle.SOLID,
    val isTrunk: Boolean = false,
    val isHeadLead: Boolean = false,
    val segmentId: Int = GraphLayoutState.NO_SEGMENT
)

/** How the node of a commit row is drawn. */
enum class GraphNodeKind {
    /** A commit with at most one parent: a solid dot. */
    COMMIT,

    /** A pull request merge commit on the first-parent history of `main` or `master`: a circle with a check mark. */
    PULL_REQUEST_MERGE,

    /** Any other merge commit, such as `main` merged into a feature branch: a circle with a plus sign. */
    BRANCH_MERGE
}

/**
 * The drawing of one commit row of the graph. [laneCount] is the number of lanes the row uses, so the caller can size
 * the graph column. [nodeKind] selects the node glyph. [isWorkingTree] marks the "Uncommitted changes" row, drawn
 * with a hollow node. [isUnpushed] marks a commit that is on no remote branch yet, drawn as a hollow node; the layout
 * never sets it, the table rows do.
 */
data class GraphRow(
    val commitHash: String,
    val nodeLane: Int,
    val colorIndex: Int,
    val edgesTop: List<GraphEdge>,
    val edgesBottom: List<GraphEdge>,
    val laneCount: Int,
    val nodeKind: GraphNodeKind = GraphNodeKind.COMMIT,
    val isWorkingTree: Boolean = false,
    val isUnpushed: Boolean = false,
    /** The lane run of the node; the table uses it to color the selected branch. */
    val segmentId: Int = GraphLayoutState.NO_SEGMENT
)

/** The lane the layout opened above the HEAD commit for the "Uncommitted changes" row, its color, and its lane run. */
data class GraphHeadLead(val lane: Int, val colorIndex: Int, val segmentId: Int)

/**
 * Assigns commits to lanes the way `git log --graph` and SourceTree do. Each lane waits for one commit hash; a commit
 * takes the first lane that waits for it, its first parent continues that lane, and every further parent joins a lane
 * that already waits for it or opens a new one. Lanes freed by a merge are reused, and trailing free lanes are dropped
 * so the graph does not grow wider than needed.
 *
 * The layout is resumable: [append] continues from the lanes left open by the previous page, so loading more commits
 * never changes the rows or colors already shown. Parents that were not loaded yet keep their lane open.
 *
 * Lanes also remember whether they continue the first-parent history of `main` / `master`. That history is kept in
 * lane 0 when [reserveTrunkLane] is true (by default when [trunk] knows any main line commit), so it reads as a
 * straight line down the left side. Both the flag and the pinning continue across pages.
 *
 * The main line has its own color, [TRUNK_COLOR_INDEX], and its edges have [GraphEdge.isTrunk] set. Trunk lanes never
 * consume a palette color, so every other lane has a color index in `0 until paletteSize`.
 *
 * The layout also knows the checked-out commit [headHash]. On the first [append] whose batch contains HEAD it opens a
 * lead lane before any row: lane 0 when HEAD is the newest main line commit, otherwise the first free lane next to the
 * reserved main line. Every row above HEAD passes through that lane with a dotted [GraphEdge.isHeadLead] edge, and
 * HEAD consumes the lane through the normal matching rule. When the main line is already ahead of HEAD, the lead
 * lane ends at HEAD with an elbow into lane 0. The lead lane stays open across pages; when HEAD is not in the first
 * batch no lead is opened at all.
 *
 * [remoteOnlyHashes] contains the commits that are reachable from a remote-tracking ref but from no local branch.
 * Lanes created for those commits carry [GraphEdgeLineStyle.DASHED]; the style ends when the lane reaches a shared
 * local commit. The set is supplied by the caller and is preserved across pages.
 */
class GraphLayoutState(
    private val paletteSize: Int = DEFAULT_PALETTE_SIZE,
    private val trunk: GraphTrunk = GraphTrunk.NONE,
    private val reserveTrunkLane: Boolean = trunk.isKnown,
    private val headHash: String? = null,
    private val remoteOnlyHashes: Set<String> = emptySet()
) {
    private data class Lane(
        val waitingFor: String,
        val colorIndex: Int,
        val onTrunk: Boolean,
        val segmentId: Int,
        val isHeadLead: Boolean = false,
        val remoteOnly: Boolean = false
    )

    private val lanes = ArrayList<Lane?>()
    private var nextColor = 0
    private var nextSegment = 0
    private var leadDecided = false

    /** The lead lane opened above HEAD, or null when HEAD was not in the first batch. */
    var headLead: GraphHeadLead? = null
        private set

    fun append(commits: List<GitLogCommit>): List<GraphRow> {
        if (!leadDecided) {
            openHeadLead(commits = commits)
            leadDecided = true
        }
        return commits.map { commit -> layoutRow(commit = commit) }
    }

    /**
     * Opens the lane that keeps the checked-out branch next to the main line before any row is laid out. The lane
     * waits for HEAD, so unrelated commits above HEAD pass through it and HEAD takes it by the normal first-match rule.
     */
    private fun openHeadLead(commits: List<GitLogCommit>) {
        val head = headHash ?: return
        val headIndex = commits.indexOfFirst { commit -> commit.hash == head }
        if (headIndex < 0) {
            return
        }
        val headCommit = commits[headIndex]
        val headOnTrunk = trunk.contains(hash = head) || hasTrunkDecoration(commit = headCommit)
        val trunkAboveHead = commits.take(headIndex).any { commit ->
            trunk.contains(hash = commit.hash) || hasTrunkDecoration(commit = commit)
        }
        val lane = if (headOnTrunk && reserveTrunkLane && !trunkAboveHead) {
            0
        } else {
            firstFreeLane(excluding = reservedLanes())
        }
        val color = if (lane == 0 && headOnTrunk) TRUNK_COLOR_INDEX else takeColor()
        val segment = takeSegment()
        ensureSize(size = lane + 1)
        lanes[lane] = Lane(
            waitingFor = head,
            colorIndex = color,
            onTrunk = headOnTrunk && lane == 0,
            segmentId = segment,
            isHeadLead = true
        )
        headLead = GraphHeadLead(lane = lane, colorIndex = color, segmentId = segment)
    }

    private fun layoutRow(commit: GitLogCommit): GraphRow {
        val hash = commit.hash
        val parents = commit.parents
        val incoming = lanes.toList()
        val matching = incoming.indices.filter { index -> incoming[index]?.waitingFor == hash }
        val onTrunk = hasTrunkDecoration(commit = commit) ||
            trunk.contains(hash = hash) ||
            matching.any { index -> incoming[index]?.onTrunk == true }
        val matchingLane = matching.firstOrNull { index -> incoming[index]?.onTrunk == true } ?: matching.firstOrNull()
        val nodeLane = chooseNodeLane(incoming = incoming, matchingLane = matchingLane, hash = hash, onTrunk = onTrunk)
        val nodeColor = if (onTrunk) {
            TRUNK_COLOR_INDEX
        } else {
            nodeColorOf(incoming = incoming, nodeLane = nodeLane, matchingLane = matchingLane, hash = hash)
        }
        val nodeSegment = nodeSegmentOf(
            incoming = incoming,
            matchingLane = matchingLane,
            nodeLane = nodeLane,
            onTrunk = onTrunk,
            hash = hash
        )

        val edgesTop = incoming.mapIndexedNotNull { index, lane ->
            when {
                lane == null -> {
                    null
                }
                lane.waitingFor == hash -> {
                    GraphEdge(
                        fromLane = index,
                        toLane = nodeLane,
                        colorIndex = lane.colorIndex,
                        lineStyle = edgeLineStyle(lane),
                        isTrunk = lane.onTrunk && !lane.isHeadLead,
                        isHeadLead = lane.isHeadLead,
                        segmentId = lane.segmentId
                    )
                }
                else -> {
                    GraphEdge(
                        fromLane = index,
                        toLane = index,
                        colorIndex = lane.colorIndex,
                        lineStyle = edgeLineStyle(lane),
                        isTrunk = lane.onTrunk && !lane.isHeadLead,
                        isHeadLead = lane.isHeadLead,
                        segmentId = lane.segmentId
                    )
                }
            }
        }

        for (index in matching) {
            lanes[index] = null
        }
        ensureSize(size = nodeLane + 1)
        val firstParent = parents.firstOrNull()
        lanes[nodeLane] = firstParent?.let { parent ->
            Lane(
                waitingFor = parent,
                colorIndex = nodeColor,
                onTrunk = onTrunk,
                segmentId = nodeSegment,
                isHeadLead = false,
                remoteOnly = hash in remoteOnlyHashes
            )
        }

        // Extra parents either join a lane that already waits for them, or open a new lane that starts at the node.
        val createdLanes = HashSet<Int>()
        val joinEdges = ArrayList<GraphEdge>()
        for (parent in parents.drop(1)) {
            val existing = lanes.indices.firstOrNull { index -> index != nodeLane && lanes[index]?.waitingFor == parent }
            if (existing != null) {
                val existingLane = lanes[existing]!!
                joinEdges += GraphEdge(
                    fromLane = nodeLane,
                    toLane = existing,
                    colorIndex = existingLane.colorIndex,
                    lineStyle = edgeLineStyle(existingLane),
                    segmentId = existingLane.segmentId
                )
            } else {
                val lane = firstFreeLane(excluding = setOf(nodeLane) + reservedLanes())
                ensureSize(size = lane + 1)
                lanes[lane] = Lane(
                    waitingFor = parent,
                    colorIndex = takeColor(),
                    onTrunk = false,
                    segmentId = takeSegment(),
                    isHeadLead = false,
                    remoteOnly = parent in remoteOnlyHashes
                )
                createdLanes += lane
            }
        }
        val edgesBottom = lanes.mapIndexedNotNull { index, lane ->
            when {
                lane == null -> {
                    null
                }
                index == nodeLane -> {
                    GraphEdge(
                        fromLane = nodeLane,
                        toLane = nodeLane,
                        colorIndex = lane.colorIndex,
                        lineStyle = edgeLineStyle(lane),
                        isTrunk = lane.onTrunk && !lane.isHeadLead,
                        isHeadLead = lane.isHeadLead,
                        segmentId = lane.segmentId
                    )
                }
                index in createdLanes -> {
                    GraphEdge(
                        fromLane = nodeLane,
                        toLane = index,
                        colorIndex = lane.colorIndex,
                        lineStyle = edgeLineStyle(lane),
                        segmentId = lane.segmentId
                    )
                }
                else -> {
                    GraphEdge(
                        fromLane = index,
                        toLane = index,
                        colorIndex = lane.colorIndex,
                        lineStyle = edgeLineStyle(lane),
                        isTrunk = lane.onTrunk && !lane.isHeadLead,
                        isHeadLead = lane.isHeadLead,
                        segmentId = lane.segmentId
                    )
                }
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
            laneCount = maxOf(widest, nodeLane) + 1,
            nodeKind = nodeKindOf(commit = commit, onTrunk = onTrunk),
            segmentId = nodeSegment
        )
    }

    /** The head lead stays dotted even if its lane is ever marked remote-only; ordinary remote-only lanes are dashed. */
    private fun edgeLineStyle(lane: Lane): GraphEdgeLineStyle {
        return when {
            lane.isHeadLead -> GraphEdgeLineStyle.DOTTED
            lane.remoteOnly -> GraphEdgeLineStyle.DASHED
            else -> GraphEdgeLineStyle.SOLID
        }
    }

    /**
     * The main line takes lane 0 when it is reserved and free (or already waiting for this commit). Otherwise the node
     * takes the lane that waits for it (preferring a main line lane), or the first free lane that is not reserved.
     */
    private fun chooseNodeLane(incoming: List<Lane?>, matchingLane: Int?, hash: String, onTrunk: Boolean): Int {
        val laneZero = incoming.getOrNull(0)
        if (onTrunk && reserveTrunkLane && (laneZero == null || laneZero.waitingFor == hash)) {
            return 0
        }
        return matchingLane ?: firstFreeLane(excluding = reservedLanes())
    }

    private fun nodeColorOf(incoming: List<Lane?>, nodeLane: Int, matchingLane: Int?, hash: String): Int {
        val atNode = incoming.getOrNull(nodeLane)?.takeIf { lane -> lane.waitingFor == hash }
        val source = atNode ?: matchingLane?.let { index -> incoming[index] }
        return source?.colorIndex ?: takeColor()
    }

    /**
     * A node continues the lane run of the lane it takes. At a fork point where several lanes reach the same commit,
     * the node keeps the segment of the continuing lane; the other lanes end with their top edge into the node. A
     * branch tip that no lane waits for starts a new run.
     */
    private fun nodeSegmentOf(incoming: List<Lane?>, matchingLane: Int?, nodeLane: Int, onTrunk: Boolean, hash: String): Int {
        if (matchingLane == null) {
            return takeSegment()
        }
        if (onTrunk && nodeLane == 0) {
            val laneZero = incoming.getOrNull(0)?.takeIf { lane -> lane.waitingFor == hash }
            if (laneZero != null) {
                return laneZero.segmentId
            }
        }
        return incoming[matchingLane]?.segmentId ?: takeSegment()
    }

    private fun reservedLanes(): Set<Int> {
        return if (reserveTrunkLane) setOf(0) else emptySet()
    }

    private fun hasTrunkDecoration(commit: GitLogCommit): Boolean {
        return commit.decorations.any { decoration ->
            when (decoration) {
                is GitRefDecoration.LocalBranch -> MainBranchChooser.isMainBranchName(branchName = decoration.name)
                is GitRefDecoration.RemoteBranch -> MainBranchChooser.isMainBranchName(branchName = decoration.name)
                else -> false
            }
        }
    }

    private fun nodeKindOf(commit: GitLogCommit, onTrunk: Boolean): GraphNodeKind {
        return when {
            commit.parents.size >= 2 && onTrunk && PullRequestMergeSubjects.isPullRequestMerge(subject = commit.subject) -> {
                GraphNodeKind.PULL_REQUEST_MERGE
            }
            commit.parents.size >= 2 -> {
                GraphNodeKind.BRANCH_MERGE
            }
            else -> {
                GraphNodeKind.COMMIT
            }
        }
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

    private fun takeSegment(): Int {
        val segment = nextSegment
        nextSegment++
        return segment
    }

    companion object {
        /** The lane palette size. The palette has no green and no purple: those colors are kept for the main line and the selected branch. */
        const val DEFAULT_PALETTE_SIZE = 7

        /** The color index of the `main` / `master` line, drawn green. [takeColor] never produces it. */
        const val TRUNK_COLOR_INDEX = -1

        /**
         * The color index of the selected branch, the Uncommitted changes node, and its dotted line while the
         * checked-out branch is selected. The layout never produces it; only the table rows set it.
         */
        const val SELECTED_COLOR_INDEX = -2

        /** The segment id of edges and rows built outside the layout. */
        const val NO_SEGMENT = -1
    }
}
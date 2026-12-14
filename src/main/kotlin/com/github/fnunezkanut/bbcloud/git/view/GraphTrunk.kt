package com.github.fnunezkanut.bbcloud.git.view

import com.github.fnunezkanut.bbcloud.git.MainBranchChooser

/**
 * What the graph layout knows in advance about the first-parent history of `main` / `master`: [tipHashes] are the
 * commits the branches point at, [historyHashes] come from `git rev-list --first-parent` (capped, may be empty).
 */
data class GraphTrunk(val tipHashes: Set<String>, val historyHashes: Set<String>) {
    /** True when the layout knows at least one main line commit. */
    val isKnown: Boolean
        get() = tipHashes.isNotEmpty() || historyHashes.isNotEmpty()

    fun contains(hash: String): Boolean {
        return hash in tipHashes || hash in historyHashes
    }

    companion object {
        val NONE = GraphTrunk(tipHashes = emptySet(), historyHashes = emptySet())

        /** The local and remote-tracking `main` / `master` branches among [refs]. Tags and `<remote>/HEAD` are excluded. */
        fun trunkRefs(refs: List<GitRefEntry>): List<GitRefEntry> {
            return refs.filter { ref ->
                when (ref.kind) {
                    GitRefKind.LOCAL -> {
                        MainBranchChooser.isMainBranchName(branchName = ref.shortName)
                    }
                    GitRefKind.REMOTE -> {
                        ref.remote != null &&
                            MainBranchChooser.isMainBranchName(branchName = ref.shortName.removePrefix("${ref.remote}/"))
                    }
                    GitRefKind.TAG -> {
                        false
                    }
                }
            }
        }
    }
}
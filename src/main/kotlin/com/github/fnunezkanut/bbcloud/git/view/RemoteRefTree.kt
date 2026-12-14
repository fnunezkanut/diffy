package com.github.fnunezkanut.bbcloud.git.view

/** A node of the Remotes tree in the sidebar: a folder of branch name segments, or a remote branch. */
sealed interface RemoteRefNode {
    val name: String

    data class Folder(override val name: String, val path: String, val children: List<RemoteRefNode>) : RemoteRefNode

    data class Leaf(override val name: String, val ref: GitRefEntry) : RemoteRefNode
}

/** The branch name on its remote: `feature/x` for the `origin/feature/x` remote-tracking ref. */
fun remoteBranchName(ref: GitRefEntry): String {
    val remote = ref.remote ?: return ref.shortName
    return ref.shortName.removePrefix("$remote/")
}

/** True for the symbolic `refs/remotes/<remote>/HEAD` pointer, which is not a branch to check out or delete. */
fun isRemoteHead(ref: GitRefEntry): Boolean {
    val remote = ref.remote ?: return false
    return ref.shortName == "$remote/HEAD"
}

/**
 * Builds the Remotes tree: one top-level folder per remote, then one folder per `/` segment of the branch name
 * (`origin` > `dependabot` > `gradle` > `org.jetbrains.compose-1.12.2`). Folders come before branches, and each level
 * is sorted case-insensitively.
 */
object RemoteRefTree {
    fun build(remoteRefs: List<GitRefEntry>): List<RemoteRefNode> {
        val byRemote = remoteRefs
            .filter { ref -> ref.kind == GitRefKind.REMOTE && ref.remote != null }
            .groupBy { ref -> ref.remote.orEmpty() }
        return byRemote.keys.sortedWith(String.CASE_INSENSITIVE_ORDER).map { remote ->
            val refs = byRemote.getValue(remote)
            RemoteRefNode.Folder(
                name = remote,
                path = remote,
                children = buildLevel(
                    entries = refs.map { ref -> ref.shortName.removePrefix("$remote/").split('/') to ref },
                    parentPath = remote
                )
            )
        }
    }

    private fun buildLevel(entries: List<Pair<List<String>, GitRefEntry>>, parentPath: String): List<RemoteRefNode> {
        val leaves = entries
            .filter { (segments, _) -> segments.size == 1 }
            .map { (segments, ref) -> RemoteRefNode.Leaf(name = segments.first(), ref = ref) }
        val folders = entries
            .filter { (segments, _) -> segments.size > 1 }
            .groupBy { (segments, _) -> segments.first() }
            .map { (folderName, children) ->
                val path = "$parentPath/$folderName"
                RemoteRefNode.Folder(
                    name = folderName,
                    path = path,
                    children = buildLevel(entries = children.map { (segments, ref) -> segments.drop(1) to ref }, parentPath = path)
                )
            }
        return folders.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { folder -> folder.name }) +
            leaves.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { leaf -> leaf.name })
    }
}
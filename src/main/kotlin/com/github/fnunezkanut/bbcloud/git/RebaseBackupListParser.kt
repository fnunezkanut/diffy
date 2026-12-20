package com.github.fnunezkanut.bbcloud.git

/**
 * Parses `git for-each-ref --format='%(refname)%00%(objectname)'` over `refs/diffy/backups/` into
 * [RebaseBackupEntry] snapshots. Refs Diffy did not write and `-wip` refs whose head is missing are ignored.
 */
internal object RebaseBackupListParser {
    private val OBJECT_ID = Regex("^[0-9a-f]{40}([0-9a-f]{24})?$")

    fun parse(output: String): List<RebaseBackupEntry> {
        val refs = output.lineSequence()
            .map { line -> line.trim() }
            .filter { line -> line.isNotEmpty() }
            .mapNotNull { line -> parseLine(line = line) }
            .toList()
        val wipByHeadRef = refs.filter { (ref, _) -> ref.endsWith(RebaseBackupRefs.WIP_SUFFIX) }
            .associate { (ref, hash) -> ref.removeSuffix(RebaseBackupRefs.WIP_SUFFIX) to (ref to hash) }
        return refs.filter { (ref, _) -> !ref.endsWith(RebaseBackupRefs.WIP_SUFFIX) }
            .mapNotNull { (headRef, headHash) -> toEntry(headRef = headRef, headHash = headHash, wipByHeadRef = wipByHeadRef) }
            .sortedWith(compareByDescending<RebaseBackupEntry> { entry -> entry.createdAt }.thenByDescending { entry -> entry.pullRequestId })
    }

    private fun parseLine(line: String): Pair<String, String>? {
        val fields = line.split('\u0000')
        if (fields.size != 2) {
            return null
        }
        val ref = fields[0].trim()
        val hash = fields[1].trim()
        if (!RebaseBackupRefs.isBackupRefName(ref = ref) || !OBJECT_ID.matches(hash)) {
            return null
        }
        return ref to hash
    }

    private fun toEntry(headRef: String, headHash: String, wipByHeadRef: Map<String, Pair<String, String>>): RebaseBackupEntry? {
        val pullRequestId = RebaseBackupRefs.pullRequestIdOf(ref = headRef) ?: return null
        val createdAt = RebaseBackupRefs.createdAtOf(ref = headRef) ?: return null
        val wip = wipByHeadRef[headRef]
        return RebaseBackupEntry(
            pullRequestId = pullRequestId,
            createdAt = createdAt,
            headRef = headRef,
            headHash = headHash,
            wipRef = wip?.first,
            wipHash = wip?.second
        )
    }
}
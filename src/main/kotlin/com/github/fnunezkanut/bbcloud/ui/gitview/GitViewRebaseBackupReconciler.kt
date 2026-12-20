package com.github.fnunezkanut.bbcloud.ui.gitview

import com.github.fnunezkanut.bbcloud.git.RebaseBackupEntry
import com.github.fnunezkanut.bbcloud.git.RebaseBackupPruneOutcome

/**
 * Prunes the backups of merged or declined pull requests using the list Visual Git already read. Production routes to
 * the application-wide service, so the PR throttle and the notification are shared with its background loop.
 */
fun interface GitViewRebaseBackupReconciler {
    suspend fun reconcile(backups: List<RebaseBackupEntry>): RebaseBackupPruneOutcome
}

/** No pruning: used for repositories without a Bitbucket remote and as the default in tests. */
internal object NoGitViewRebaseBackupReconciler : GitViewRebaseBackupReconciler {
    override suspend fun reconcile(backups: List<RebaseBackupEntry>): RebaseBackupPruneOutcome {
        return RebaseBackupPruneOutcome.EMPTY
    }
}
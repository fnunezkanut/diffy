package com.github.fnunezkanut.bbcloud.git

/** Why "Sync now" did not start. */
enum class SyncNowBlockReason {
    NoRepository,
    OperationInProgress,
    DetachedHead,
    UncommittedChanges,
    UnsavedDocuments,
    BranchNotInSyncWithRemote,
    Busy
}
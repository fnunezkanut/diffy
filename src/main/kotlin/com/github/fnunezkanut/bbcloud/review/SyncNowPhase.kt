package com.github.fnunezkanut.bbcloud.review

/** Where "Sync now" is. */
enum class SyncNowPhase {
    /** No sync is running or waiting for Bitbucket. */
    Idle,

    /** The merge and push run. */
    Running,

    /** The merge was pushed; Bitbucket has not counted the commits behind again yet. */
    Synced
}
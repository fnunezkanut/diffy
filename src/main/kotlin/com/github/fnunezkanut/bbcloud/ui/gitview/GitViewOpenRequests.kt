package com.github.fnunezkanut.bbcloud.ui.gitview

import java.util.concurrent.atomic.AtomicBoolean

/**
 * The one-shot Visual Git open requests raised by entry points outside Visual Git, such as the orange bar of a pull
 * request work tree. The editor or the newly created pane that fulfills a request consumes it, so it runs at most once.
 */
internal class GitViewOpenRequests {
    private val commitViewRequested = AtomicBoolean(false)
    private val pushRequested = AtomicBoolean(false)

    fun requestCommitView() {
        commitViewRequested.set(true)
    }

    fun requestPush() {
        pushRequested.set(true)
    }

    fun consumeCommitView(): Boolean {
        return commitViewRequested.getAndSet(false)
    }

    fun consumePush(): Boolean {
        return pushRequested.getAndSet(false)
    }
}
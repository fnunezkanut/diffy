package com.github.fnunezkanut.bbcloud.project

import com.intellij.util.messages.Topic

/**
 * Published on the application message bus after a repository was cloned and registered in Watched Projects without
 * the Watched Projects tab starting it (a browser "Clone in IntelliJ" request), so every open tool window reloads its list.
 */
fun interface DiffyWatchedProjectsListener {
    fun projectCheckedOut(repoSlug: String)

    companion object {
        @Topic.AppLevel
        val TOPIC: Topic<DiffyWatchedProjectsListener> =
            Topic.create("Diffy watched projects", DiffyWatchedProjectsListener::class.java)
    }
}
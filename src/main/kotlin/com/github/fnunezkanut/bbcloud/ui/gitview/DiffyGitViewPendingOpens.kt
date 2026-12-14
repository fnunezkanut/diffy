package com.github.fnunezkanut.bbcloud.ui.gitview

import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap
import kotlin.io.path.invariantSeparatorsPathString

/**
 * Paths of work trees that were just opened and should show a `visual.git` tab once their project starts.
 *
 * The key is an absolute, normalized path with forward slashes. [consume] removes the entry, so a tab is opened at most
 * once even when startup activities run again.
 */
@Service(Service.Level.APP)
class DiffyGitViewPendingOpens {
    private val pendingPaths: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** Marks [worktreePath] as needing a `visual.git` tab when its project opens. */
    fun add(worktreePath: Path) {
        pendingPaths.add(key(path = worktreePath))
    }

    /** Returns true and clears the mark when [projectBasePath] was waiting for a `visual.git` tab. */
    fun consume(projectBasePath: Path): Boolean {
        return pendingPaths.remove(key(path = projectBasePath))
    }

    private fun key(path: Path): String {
        return path.toAbsolutePath().normalize().invariantSeparatorsPathString
    }

    companion object {
        fun getInstance(): DiffyGitViewPendingOpens {
            return service()
        }
    }
}
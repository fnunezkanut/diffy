package com.github.fnunezkanut.bbcloud.kiro

import com.github.fnunezkanut.bbcloud.settings.DiffySettings
import java.nio.file.Path

/**
 * Reads, writes and autodetects the `kiro-cli` path. The production instance reads [DiffySettings] only when a method
 * is called, so building it touches no service.
 */
class KiroCliSettings(private val readPath: () -> String, private val writePath: (String) -> Unit, private val detect: () -> Path?) {
    /** The stored path when it is set, else the detected path, else null. Call it off the EDT. */
    fun resolvedPath(): String? {
        val stored = readPath().trim()
        if (stored.isNotEmpty()) {
            return stored
        }
        return detect()?.toString()
    }

    /** Stores and returns the detected path when no path is stored and one is found; returns null otherwise. */
    fun autodetectIfUnset(): String? {
        if (readPath().isNotBlank()) {
            return null
        }
        val detected = detect()?.toString() ?: return null
        writePath(detected)
        return detected
    }

    /** The stored path, trimmed. */
    fun storedPath(): String {
        return readPath().trim()
    }

    /** Stores [path], trimmed. */
    fun store(path: String) {
        writePath(path.trim())
    }

    companion object {
        fun production(): KiroCliSettings {
            return KiroCliSettings(
                readPath = { DiffySettings.getInstance().kiroCliPath },
                writePath = { path -> DiffySettings.getInstance().kiroCliPath = path },
                detect = { KiroCliLocator.detectInstalled() }
            )
        }
    }
}
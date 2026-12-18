package com.github.fnunezkanut.bbcloud.git

import com.intellij.openapi.project.Project
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.types.shouldBeSameInstanceAs
import io.mockk.every
import io.mockk.mockk
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("unit")
class WorktreeIncludeProjectChooserTest {
    @Test
    fun `choose - should return the source project when it is open`() {
        // GIVEN
        val source = project(disposed = false)
        val other = project(disposed = false)

        // WHEN
        val result = WorktreeIncludeProjectChooser.choose(sourceProject = source, openProjects = listOf(other))

        // THEN
        result shouldBeSameInstanceAs source
    }

    @Test
    fun `choose - should fall back to the first open project when the source is null or disposed`() {
        // GIVEN
        val fallback = project(disposed = false)
        val disposedSource = project(disposed = true)

        // WHEN
        val fromNull = WorktreeIncludeProjectChooser.choose(sourceProject = null, openProjects = listOf(fallback))
        val fromDisposed = WorktreeIncludeProjectChooser.choose(
            sourceProject = disposedSource,
            openProjects = listOf(fallback)
        )

        // THEN
        fromNull shouldBeSameInstanceAs fallback
        fromDisposed shouldBeSameInstanceAs fallback
    }

    @Test
    fun `choose - should skip disposed and default projects`() {
        // GIVEN
        val disposed = project(disposed = true)
        val default = project(disposed = false, default = true)
        val usable = project(disposed = false)

        // WHEN
        val result = WorktreeIncludeProjectChooser.choose(
            sourceProject = null,
            openProjects = listOf(disposed, default, usable)
        )

        // THEN
        result shouldBeSameInstanceAs usable
    }

    @Test
    fun `choose - should return null when no project is usable`() {
        // GIVEN
        val disposed = project(disposed = true)
        val default = project(disposed = false, default = true)

        // WHEN
        val result = WorktreeIncludeProjectChooser.choose(
            sourceProject = null,
            openProjects = listOf(disposed, default)
        )

        // THEN
        result.shouldBeNull()
    }

    private fun project(disposed: Boolean, default: Boolean = false): Project {
        return mockk {
            every { isDisposed } returns disposed
            every { isDefault } returns default
        }
    }
}
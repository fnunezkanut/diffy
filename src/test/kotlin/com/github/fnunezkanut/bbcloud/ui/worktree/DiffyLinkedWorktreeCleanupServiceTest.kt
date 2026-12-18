package com.github.fnunezkanut.bbcloud.ui.worktree

import io.kotest.assertions.assertSoftly
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.nio.file.Path

@Tag("unit")
class DiffyLinkedWorktreeCleanupServiceTest {
    private val root: Path = Path.of("/tmp/.worktrees")

    private fun target(name: String, isCurrent: Boolean = false): LinkedWorktreeCleanupTarget {
        return LinkedWorktreeCleanupTarget(path = root.resolve(name), label = name, isCurrent = isCurrent)
    }

    /** A progress runner whose task is cancelled after its first item, like a status bar cancel or a closed window. */
    private fun cancelAfterFirstItem(): suspend (
        Int,
        suspend (LinkedWorktreeCleanupStep) -> LinkedWorktreeCleanupSummary
    ) -> LinkedWorktreeCleanupSummary {
        return { _, block ->
            coroutineScope {
                lateinit var task: Deferred<LinkedWorktreeCleanupSummary>
                task = async {
                    block { index, _, action ->
                        val itemSummary = action()
                        if (index == 0) {
                            task.cancel()
                        }
                        itemSummary
                    }
                }
                task.await()
            }
        }
    }

    private val current = target(name = "repo--pr-1", isCurrent = true)
    private val targets = listOf(current, target(name = "repo--feat"), target(name = "repo--pr-2"))

    @Test
    fun `runLinkedWorktreeCleanup - should remove the hosting work tree last`() {
        // GIVEN
        val calls = mutableListOf<String>()

        // WHEN
        val summary = runBlocking {
            runLinkedWorktreeCleanup(
                targets = targets,
                isProjectDisposed = { false },
                runWithProgress = { _, block -> block { _, _, action -> action() } },
                removeOne = { target ->
                    calls += target.label
                    LinkedWorktreeCleanupSummary(removed = 1)
                }
            )
        }

        // THEN
        assertSoftly {
            summary shouldBe LinkedWorktreeCleanupSummary(removed = 3)
            calls shouldBe listOf("repo--feat", "repo--pr-2", "repo--pr-1")
        }
    }

    @Test
    fun `runLinkedWorktreeCleanup - should remove every work tree when no current one is in the list`() {
        // GIVEN
        val calls = mutableListOf<String>()

        // WHEN
        val summary = runBlocking {
            runLinkedWorktreeCleanup(
                targets = targets.filterNot { target -> target.isCurrent },
                isProjectDisposed = { false },
                runWithProgress = { _, block -> block { _, _, action -> action() } },
                removeOne = { target ->
                    calls += target.label
                    LinkedWorktreeCleanupSummary(removed = 1)
                }
            )
        }

        // THEN
        assertSoftly {
            summary shouldBe LinkedWorktreeCleanupSummary(removed = 2)
            calls shouldBe listOf("repo--feat", "repo--pr-2")
        }
    }

    @Test
    fun `runLinkedWorktreeCleanup - should continue without progress when the hosting window was closed by hand`() {
        // GIVEN
        val calls = mutableListOf<String>()

        // WHEN
        val summary = runBlocking {
            runLinkedWorktreeCleanup(
                targets = targets,
                isProjectDisposed = { true },
                runWithProgress = cancelAfterFirstItem(),
                removeOne = { target ->
                    calls += target.label
                    LinkedWorktreeCleanupSummary(removed = 1)
                }
            )
        }

        // THEN
        assertSoftly {
            summary shouldBe LinkedWorktreeCleanupSummary(removed = 3)
            calls shouldBe listOf("repo--feat", "repo--pr-2", "repo--pr-1")
        }
    }

    @Test
    fun `runLinkedWorktreeCleanup - should stop and count not processed items on a user cancel`() {
        // GIVEN
        val calls = mutableListOf<String>()

        // WHEN
        val summary = runBlocking {
            runLinkedWorktreeCleanup(
                targets = targets,
                isProjectDisposed = { false },
                runWithProgress = cancelAfterFirstItem(),
                removeOne = { target ->
                    calls += target.label
                    LinkedWorktreeCleanupSummary(removed = 1)
                }
            )
        }

        // THEN
        assertSoftly {
            summary shouldBe LinkedWorktreeCleanupSummary(removed = 1, notProcessed = 2)
            calls shouldBe listOf("repo--feat")
        }
    }
}
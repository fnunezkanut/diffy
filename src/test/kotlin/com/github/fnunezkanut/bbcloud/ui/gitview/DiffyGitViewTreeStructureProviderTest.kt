package com.github.fnunezkanut.bbcloud.ui.gitview

import com.intellij.ide.projectView.ProjectViewNode
import com.intellij.ide.util.treeView.AbstractTreeNode
import com.intellij.openapi.vfs.VirtualFile
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("unit")
class DiffyGitViewTreeStructureProviderTest {
    @Test
    fun `injectVisualGitNode - appends a node when no child is the Visual Git file`() {
        // GIVEN
        val existingChild = childFor(file = mockk<VirtualFile>())
        val visualGitNode = dummyNode()
        var factoryInvocations = 0

        // WHEN
        val result = DiffyGitViewTreeStructureProvider.injectVisualGitNode(
            children = listOf(existingChild),
            nodeFactory = {
                factoryInvocations += 1
                visualGitNode
            }
        )

        // THEN
        result shouldHaveSize 2
        result shouldContain existingChild
        result shouldContain visualGitNode
        factoryInvocations shouldBe 1
    }

    @Test
    fun `injectVisualGitNode - leaves children unchanged when the Visual Git file is already present`() {
        // GIVEN
        val existingVisualGitChild = childFor(file = mockk<DiffyGitViewVirtualFile>())
        var factoryInvocations = 0

        // WHEN
        val result = DiffyGitViewTreeStructureProvider.injectVisualGitNode(
            children = listOf(existingVisualGitChild),
            nodeFactory = {
                factoryInvocations += 1
                dummyNode()
            }
        )

        // THEN
        result shouldHaveSize 1
        result shouldContain existingVisualGitChild
        factoryInvocations shouldBe 0
    }

    private fun childFor(file: VirtualFile): AbstractTreeNode<*> {
        return mockk<ProjectViewNode<*>> {
            every { virtualFile } returns file
        }
    }

    private fun dummyNode(): AbstractTreeNode<*> {
        return mockk<AbstractTreeNode<*>>()
    }
}
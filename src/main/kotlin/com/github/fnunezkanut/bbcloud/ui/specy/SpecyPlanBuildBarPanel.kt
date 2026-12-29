package com.github.fnunezkanut.bbcloud.ui.specy

import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.awt.ComposePanel
import com.github.fnunezkanut.bbcloud.ui.pullrequest.editor.WorktreeBarWeights
import com.github.fnunezkanut.bbcloud.workthread.SpecyPlanBuildBanner
import com.intellij.openapi.Disposable
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Weighted
import kotlinx.coroutines.flow.MutableStateFlow
import org.jetbrains.jewel.bridge.compose
import java.awt.BorderLayout
import java.nio.file.Path
import javax.swing.JPanel

/**
 * The build stripe of an open Specy plan file, hosted as a Swing component by the editor notification provider.
 * Its weight places it between the orange work tree bar and the pull request review bar.
 */
@OptIn(ExperimentalComposeUiApi::class)
internal class SpecyPlanBuildBarPanel private constructor(private val banner: MutableStateFlow<SpecyPlanBuildBanner>, private val onDelete: () -> Unit) :
    JPanel(BorderLayout()),
    Disposable,
    Weighted {
        private var composePanel: ComposePanel? = null
        private var disposed = false

        init {
            isOpaque = false
        }

        override fun getWeight(): Double {
            return WorktreeBarWeights.SPECY_PLAN
        }

        fun show(value: SpecyPlanBuildBanner) {
            banner.value = value
        }

        override fun dispose() {
            if (disposed) {
                return
            }
            disposed = true
            composePanel?.dispose()
        }

        companion object {
            fun create(project: Project, planFile: Path): SpecyPlanBuildBarPanel {
                val banner = MutableStateFlow<SpecyPlanBuildBanner>(SpecyPlanBuildBanner.None)
                val bar = SpecyPlanBuildBarPanel(
                    banner = banner,
                    onDelete = {
                        DiffySpecyService.getInstance(project = project)
                            .deletePlanFile(path = planFile, source = "plan build stripe")
                    }
                )
                var panel: ComposePanel? = null
                val content = compose(config = { panel = this }) {
                    val value by banner.collectAsState()
                    SpecyPlanBuildBar(banner = value, onDelete = bar.onDelete)
                }
                bar.composePanel = panel
                bar.add(content, BorderLayout.CENTER)
                return bar
            }
        }
    }
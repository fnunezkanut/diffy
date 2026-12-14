@file:Suppress("ktlint:standard:function-naming")
@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.github.fnunezkanut.bbcloud.ui.gitview

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.github.fnunezkanut.bbcloud.DiffyBundle
import com.github.fnunezkanut.bbcloud.ui.components.DiffyTooltip
import org.jetbrains.jewel.ui.component.ListComboBox
import org.jetbrains.jewel.ui.component.Text

/**
 * The dropdown at the top of the Visual Git sidebar tool window that switches between the git repositories of the
 * project. It shows only the combo, without a label. Hidden unless the project has more than one repository.
 */
@Composable
internal fun GitViewRepositorySelector(choices: GitViewRepositoryChoices, modifier: Modifier = Modifier) {
    if (choices.labels.isEmpty()) {
        return
    }
    DiffyTooltip(tooltip = { Text(text = DiffyBundle.message("gitView.repository.tooltip")) }) {
        ListComboBox(
            items = choices.labels,
            selectedIndex = choices.selectedIndex.coerceIn(minimumValue = 0, maximumValue = choices.labels.lastIndex),
            onSelectedItemChange = choices.onSelected,
            modifier = modifier.size(width = REPOSITORY_COMBO_WIDTH, height = 28.dp)
        )
    }
}

private val REPOSITORY_COMBO_WIDTH = 240.dp
@file:Suppress("ktlint:standard:function-naming")

package com.github.fnunezkanut.bbcloud.ui.specy

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.github.fnunezkanut.bbcloud.DiffyBundle
import org.jetbrains.jewel.foundation.theme.JewelTheme
import org.jetbrains.jewel.ui.component.CircularProgressIndicator
import org.jetbrains.jewel.ui.component.Text

/** The Specy panel: a spinner until the plan page is ready, the plan page, or a message when there is no project. */
@Composable
internal fun SpecyScreen(service: DiffySpecyService) {
    val state by service.state.collectAsState()
    Column(modifier = Modifier.fillMaxSize().padding(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        when (val mode = state.mode) {
            SpecyMode.Loading -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            }
            SpecyMode.NoProject -> {
                Text(text = DiffyBundle.message("specy.noProject"), color = JewelTheme.globalColors.text.info)
            }
            is SpecyMode.WorkThread -> {
                val planState by mode.session.viewModel.state.collectAsState()
                SpecyPlanPage(state = planState, session = mode.session)
            }
        }
    }
}
@file:Suppress("ktlint:standard:function-naming")

package com.github.fnunezkanut.bbcloud.ui.workthread

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.github.fnunezkanut.bbcloud.DiffyBundle
import com.github.fnunezkanut.bbcloud.kiro.KiroSkill
import com.github.fnunezkanut.bbcloud.ui.components.pluginPurple
import com.github.fnunezkanut.bbcloud.ui.components.selectionBackground
import org.jetbrains.jewel.foundation.theme.JewelTheme
import org.jetbrains.jewel.ui.component.Icon
import org.jetbrains.jewel.ui.component.Text
import org.jetbrains.jewel.ui.component.VerticallyScrollableContainer
import org.jetbrains.jewel.ui.icons.AllIconsKeys

/** The most rows the skill popup shows before it scrolls. */
internal const val SKILL_POPUP_MAX_VISIBLE_ROWS = 8

/** The height of the header and of the footer of the skill popup, in logical pixels. */
internal const val SKILL_POPUP_HEADER_HEIGHT = 24

/** The height of one skill row, in logical pixels. */
internal const val SKILL_POPUP_ROW_HEIGHT = 26

private const val MATCH_HIGHLIGHT_ALPHA = 0.35f

/** The popup height for [rowCount] skills, capped at [SKILL_POPUP_MAX_VISIBLE_ROWS] rows, in logical pixels. */
internal fun skillPopupHeight(rowCount: Int): Int {
    val rows = rowCount.coerceIn(1, SKILL_POPUP_MAX_VISIBLE_ROWS)
    return SKILL_POPUP_HEADER_HEIGHT * 2 + rows * SKILL_POPUP_ROW_HEIGHT
}

/**
 * The stateless list inside the Kiro skill popup, like the JetBrains Air "Add Context" popup: a gray "Kiro skills"
 * header, one row per skill (icon, name, gray description, with the typed query highlighted) and a gray
 * "⏎ to choose an item" footer. Rows pick on pointer press, before the non-focusable popup loses the click.
 */
@Composable
internal fun SkillSuggestionList(state: SkillSuggestionsUiState, chooseShortcut: String, onPick: (KiroSkill) -> Unit) {
    val info = JewelTheme.globalColors.text.info
    val query = state.query?.query.orEmpty()
    val listState = rememberLazyListState()
    LaunchedEffect(state.selectedIndex, state.items) {
        val visible = listState.layoutInfo.visibleItemsInfo
        val first = visible.firstOrNull()?.index ?: 0
        val lastFullyVisible = first + SKILL_POPUP_MAX_VISIBLE_ROWS - 1
        if (state.selectedIndex < first) {
            listState.scrollToItem(index = state.selectedIndex)
        } else if (state.selectedIndex > lastFullyVisible) {
            listState.scrollToItem(index = state.selectedIndex - SKILL_POPUP_MAX_VISIBLE_ROWS + 1)
        }
    }
    Column(modifier = Modifier.fillMaxSize()) {
        Text(
            text = DiffyBundle.message("workThread.plan.skills.header"),
            color = info,
            maxLines = 1,
            modifier = Modifier.height(SKILL_POPUP_HEADER_HEIGHT.dp).padding(horizontal = 8.dp, vertical = 4.dp)
        )
        val rows = state.items.size.coerceIn(1, SKILL_POPUP_MAX_VISIBLE_ROWS)
        VerticallyScrollableContainer(
            scrollState = listState,
            modifier = Modifier.fillMaxWidth().height((rows * SKILL_POPUP_ROW_HEIGHT).dp)
        ) {
            LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                itemsIndexed(items = state.items, key = { _, skill -> skill.name }) { index, skill ->
                    SkillRow(skill = skill, query = query, isSelected = index == state.selectedIndex, onPick = onPick)
                }
            }
        }
        Text(
            text = DiffyBundle.message("workThread.plan.skills.chooseHint", chooseShortcut),
            color = info,
            maxLines = 1,
            modifier = Modifier.height(SKILL_POPUP_HEADER_HEIGHT.dp).padding(horizontal = 8.dp, vertical = 4.dp)
        )
    }
}

@Composable
private fun SkillRow(skill: KiroSkill, query: String, isSelected: Boolean, onPick: (KiroSkill) -> Unit) {
    val info = JewelTheme.globalColors.text.info
    val highlight = pluginPurple().copy(alpha = MATCH_HIGHLIGHT_ALPHA)
    val name = remember(skill.name, query, highlight) { highlighted(text = "/${skill.name}", query = query, highlight = highlight) }
    val description = remember(skill.description, query, highlight) {
        highlighted(text = skill.description, query = query, highlight = highlight)
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(SKILL_POPUP_ROW_HEIGHT.dp)
            .background(color = if (isSelected) selectionBackground() else Color.Unspecified)
            .pointerHoverIcon(PointerIcon.Hand)
            .pointerInput(skill) {
                detectTapGestures(onPress = { onPick(skill) })
            }
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Icon(key = AllIconsKeys.Actions.Lightning, contentDescription = null)
        Text(text = name, maxLines = 1)
        Box(modifier = Modifier.weight(1f)) {
            Text(text = description, color = info, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** [text] with the parts that match [query] drawn on a [highlight] background. */
private fun highlighted(text: String, query: String, highlight: Color): AnnotatedString {
    val ranges = SkillSuggestionRanker.matchRanges(text = text, query = query)
    return buildAnnotatedString {
        append(text)
        ranges.forEach { range ->
            addStyle(style = SpanStyle(background = highlight), start = range.first, end = range.last + 1)
        }
    }
}
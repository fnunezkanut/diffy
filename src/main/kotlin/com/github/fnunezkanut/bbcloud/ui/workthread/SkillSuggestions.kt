package com.github.fnunezkanut.bbcloud.ui.workthread

import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import com.github.fnunezkanut.bbcloud.kiro.KiroSkill
import com.intellij.openapi.diagnostic.logger
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The state of the Kiro skill suggestion list under the Specy prompt. [hasSkills] is true once a scan found at least
 * one skill (the placeholder then mentions `/`).
 */
internal data class SkillSuggestionsUiState(
    val isOpen: Boolean = false,
    val query: SkillSlashQuery? = null,
    val items: List<KiroSkill> = emptyList(),
    val selectedIndex: Int = 0,
    val hasSkills: Boolean = false
)

/**
 * Drives the Kiro skill suggestion list of the Specy prompt: finds the leading `/` query under the caret, ranks the
 * skills for it, and re-reads the skills from disk through [loadSkills] (on [ioDispatcher]) each time a new `/` is
 * typed, keeping the last list meanwhile so the popup opens at once. The list never opens when there are no skills.
 * Call it from the UI thread; the scope passed in must run there too.
 */
internal class SkillSuggestions(private val loadSkills: suspend () -> List<KiroSkill>, private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO) {
    val state: MutableState<SkillSuggestionsUiState> = mutableStateOf(SkillSuggestionsUiState())

    private var cachedSkills: List<KiroSkill> = emptyList()

    private var lastAnchor: Int? = null

    private var dismissedAnchor: Int? = null

    private var reloadJob: Job? = null

    /** Reads the skills once, without opening the list (for the placeholder hint when the page opens). */
    fun refresh(coroutineScope: CoroutineScope) {
        reload(coroutineScope = coroutineScope)
    }

    /** Re-evaluates the suggestion list after the prompt text or selection changed. */
    fun onEditorChanged(text: String, selectionStart: Int, selectionEnd: Int, coroutineScope: CoroutineScope) {
        val query = SkillSlashQueryDetector.find(text = text, selectionStart = selectionStart, selectionEnd = selectionEnd)
        if (query == null) {
            lastAnchor = null
            dismissedAnchor = null
            closeWith(query = null)
            return
        }
        if (query.anchorStart != lastAnchor) {
            lastAnchor = query.anchorStart
            dismissedAnchor = null
            reload(coroutineScope = coroutineScope)
        }
        if (query.anchorStart == dismissedAnchor) {
            closeWith(query = query)
            return
        }
        applyQuery(query = query)
    }

    /** Moves the selection by [delta], wrapping around within the items. */
    fun moveSelection(delta: Int) {
        val current = state.value
        if (current.items.isEmpty()) {
            return
        }
        val size = current.items.size
        val next = ((current.selectedIndex + delta) % size + size) % size
        state.value = current.copy(selectedIndex = next)
    }

    /** The selected skill, or null when the list is empty. */
    fun selected(): KiroSkill? {
        val current = state.value
        return current.items.getOrNull(current.selectedIndex)
    }

    /** Closes the list. When [byUser], the current `/` is remembered so the list does not reopen for it. */
    fun dismiss(byUser: Boolean) {
        if (byUser) {
            dismissedAnchor = state.value.query?.anchorStart
            LOG.info("User dismissed Kiro skill suggestions in the Specy prompt")
        }
        closeWith(query = state.value.query)
    }

    /** A silent close for focus loss, sending and disposal. */
    fun close() {
        closeWith(query = state.value.query)
    }

    /** Logs the pick (the scope only, no name) and closes the list. */
    fun onPicked(skill: KiroSkill, via: String) {
        LOG.info("User picked a ${skill.scope.name} Kiro skill via $via in the Specy prompt")
        dismissedAnchor = state.value.query?.anchorStart
        closeWith(query = state.value.query)
    }

    /** The skills found by the last scan, used when the prompt is sent. */
    fun skills(): List<KiroSkill> {
        return cachedSkills
    }

    private fun reload(coroutineScope: CoroutineScope) {
        reloadJob?.cancel()
        reloadJob = coroutineScope.launch {
            val skills = withContext(ioDispatcher) { loadSkills() }
            cachedSkills = skills
            state.value = state.value.copy(hasSkills = skills.isNotEmpty())
            val query = state.value.query
            if (query != null && query.anchorStart == lastAnchor && query.anchorStart != dismissedAnchor) {
                applyQuery(query = query)
            }
        }
    }

    private fun applyQuery(query: SkillSlashQuery) {
        val items = SkillSuggestionRanker.rank(skills = cachedSkills, query = query.query)
        val wasOpen = state.value.isOpen
        val isOpen = items.isNotEmpty()
        if (isOpen && !wasOpen) {
            LOG.info("User opened Kiro skill suggestions in the Specy prompt")
        }
        val previous = state.value
        val keepSelection = previous.query?.query == query.query && previous.items == items
        state.value = previous.copy(
            isOpen = isOpen,
            query = query,
            items = items,
            selectedIndex = if (keepSelection) previous.selectedIndex else 0
        )
    }

    private fun closeWith(query: SkillSlashQuery?) {
        val current = state.value
        if (!current.isOpen && current.query == query) {
            return
        }
        state.value = current.copy(isOpen = false, query = query)
    }

    companion object {
        private val LOG = logger<SkillSuggestions>()
    }
}
package com.github.fnunezkanut.bbcloud.ui.main

import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.github.fnunezkanut.bbcloud.DiffyBundle
import com.github.fnunezkanut.bbcloud.bitbucket.CommentChange
import com.github.fnunezkanut.bbcloud.bitbucket.CommentImageUploadResult
import com.github.fnunezkanut.bbcloud.bitbucket.PullRequestComment
import com.github.fnunezkanut.bbcloud.bitbucket.PullRequestCommentOptimisticChange
import com.github.fnunezkanut.bbcloud.bitbucket.PullRequestConversation
import com.github.fnunezkanut.bbcloud.bitbucket.PullRequestTask
import com.github.fnunezkanut.bbcloud.bitbucket.TimelineEntry
import com.github.fnunezkanut.bbcloud.config.DiffyConfigurationService
import com.github.fnunezkanut.bbcloud.review.DiffyPullRequestViewedThreads
import com.github.fnunezkanut.bbcloud.review.PullRequestThreadFingerprint
import com.github.fnunezkanut.bbcloud.review.PullRequestViewedThreadKey
import com.intellij.collaboration.ui.codereview.comment.CommentInputActionsComponentFactory
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.ide.CopyPasteManager
import com.intellij.openapi.project.Project
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.nio.file.Path
import javax.swing.Icon

/**
 * Drives the comment threads and the top-level composer of the Activity card of the pull-request page. The editor session
 * pushes the conversation through [showConversation]; the Activity timeline reads the threads from [state] and interleaves
 * them with the activity entries that [PullRequestHistoryViewModel] owns.
 *
 * The avatars come from the shared [AuthorAvatarCache]; the cache is prefetched when the conversation arrives and the
 * [PullRequestConversationUiState.avatarRevision] is bumped once the images are ready, so the composable redraws them.
 */
class PullRequestConversationViewModel(
    private val pullRequestId: () -> Long?,
    private val commentEditor: CommentEditor,
    taskEditor: CommentTaskEditor? = null,
    private val isPullRequestOpen: () -> Boolean = { false },
    override val mentionSource: CommentMentionSource? = null,
    private val avatarCache: AuthorAvatarCache = AuthorAvatarCache(avatarSize = CONVERSATION_AVATAR_SIZE),
    private val isLocalFile: (Project, String) -> Boolean = { project, path ->
        PullRequestCommentFileOpener.resolve(project = project, inlinePath = path) != null
    }
) : CommentThreadCardHost {
    val state: MutableState<PullRequestConversationUiState> = mutableStateOf(initialState())

    /** Whether each inline comment path of the rendered conversation still exists locally; filled off the UI thread. */
    private val fileExistence = mutableStateMapOf<String, Boolean>()
    private var fileExistenceRequestId = 0
    private val resolvedThreadExpansion = ResolvedThreadExpansion()

    /** The tasks shown under the comments; null when no task editor is wired, which turns the task UI off. */
    private val taskModel: CommentTasksModel? = taskEditor?.let { editor ->
        CommentTasksModel(editor = editor, logContext = { "pull request #${pullRequestId()}" })
    }
    private var taskInputValue: TaskInputState? by mutableStateOf(null)
    private var revealRequestId = 0

    override val currentUserUuid: String?
        get() = state.value.currentUserUuid
    override val currentUserAvatarUrl: String?
        get() = state.value.currentUserAvatarUrl
    override val avatarRevision: Int
        get() = state.value.avatarRevision
    override val openComposer: ConversationComposerTarget?
        get() = state.value.openComposer
    override val mentions: Map<String, String>
        get() = state.value.mentions
    override val mentionsPending: Boolean
        get() = state.value.mentionsPending

    private val viewedThreads by lazy { DiffyPullRequestViewedThreads.getInstance() }

    /**
     * Keeps the composer drafts of the Activity card alive across recompositions when the card list is re-created. The
     * PR page shows each card once, so the scope is a constant; access is on the EDT.
     */
    private val draftCache = ComposerDraftCache { target, comment ->
        val input = when (target.kind) {
            ConversationComposerKind.Reply -> {
                replyInput(commentId = target.commentId)
            }
            ConversationComposerKind.Edit -> {
                editInput(comment = comment)
            }
            ConversationComposerKind.AddTask, ConversationComposerKind.EditTask -> {
                LOG.warn("Task targets use the task field; not building a comment composer for $target")
                CommentInput.unusedTaskInput()
            }
        }
        CommentComposerViewModel(input = input, startsExpanded = true, mentionSource = mentionSource, initialMentionNames = mentions)
    }

    /** Builds the top-level Activity comment composer, wired with the mention source and the known token names. */
    fun newTopLevelComposer(): CommentComposerViewModel {
        return CommentComposerViewModel(input = topLevelCommentInput(), mentionSource = mentionSource, initialMentionNames = mentions)
    }

    private var coroutineScope: CoroutineScope? = null
    private var displayedPullRequestId: Long? = null
    private var scrollRequestId = 0

    /** Counts every shown conversation, so a mention lookup started for an older one can tell it is stale. */
    private var conversationRevision = 0

    fun bind(coroutineScope: CoroutineScope) {
        this.coroutineScope = coroutineScope
    }

    fun showConversation(
        conversation: PullRequestConversation?,
        coroutineScope: CoroutineScope,
        inPlaceRefresh: Boolean = false,
        forceScrollToTop: Boolean = false,
        tasks: List<PullRequestTask>? = null
    ) {
        bind(coroutineScope = coroutineScope)
        // The tasks go first, so the first recomposition with the new threads already shows them.
        taskModel?.show(tasks)
        if (tasks != null) {
            closeOrphanedTaskInput()
        }
        conversationRevision++
        val currentPullRequestId = pullRequestId()
        val isSamePullRequest = displayedPullRequestId != null && displayedPullRequestId == currentPullRequestId
        displayedPullRequestId = currentPullRequestId
        if (conversation == null) {
            LOG.info("Could not load the conversation of pull request #$currentPullRequestId")
            state.value = state.value.copy(
                loadState = PullRequestConversationLoadState.Error,
                isTruncated = false,
                threads = emptyList(),
                mentions = emptyMap(),
                mentionsPending = false
            )
            return
        }
        state.value = state.value.copy(
            loadState = PullRequestConversationLoadState.Loaded,
            isTruncated = conversation.isTruncated,
            threads = conversation.threads,
            currentUserUuid = conversation.currentUserUuid,
            currentUserAvatarUrl = conversation.currentUserAvatarUrl,
            mentions = conversation.mentions,
            mentionsPending = conversation.mentionsPending,
            scrollRequest = newScrollRequest(force = forceScrollToTop || (!inPlaceRefresh && !isSamePullRequest))
        )
        LOG.debug("Rendered ${conversation.threads.size} conversation threads for pull request #$currentPullRequestId")
        avatarCache.prefetch(
            urls = conversation.threads.flatMap { thread -> avatarUrls(thread) } + listOfNotNull(conversation.currentUserAvatarUrl),
            coroutineScope = coroutineScope,
            onLoaded = { bumpAvatarRevision() }
        )
        refreshFileExistence(conversation = conversation, coroutineScope = coroutineScope)
    }

    /**
     * Resolves which inline comment files still exist, off the UI thread, and publishes the result on the UI thread. The
     * composable only reads the published map, so it never runs a read action while it draws. Results of an older call
     * are dropped, so a slower refresh cannot overwrite a newer one.
     */
    private fun refreshFileExistence(conversation: PullRequestConversation, coroutineScope: CoroutineScope) {
        val currentProject = project()
        val paths = conversation.threads
            .flatMap { thread -> listOf(thread.root) + thread.replies }
            .mapNotNull { comment -> comment.inlinePath }
            .distinct()
        fileExistenceRequestId++
        val requestId = fileExistenceRequestId
        if (currentProject == null || paths.isEmpty()) {
            fileExistence.clear()
            return
        }
        coroutineScope.launch {
            val existence = withContext(Dispatchers.IO) {
                paths.associateWith { path -> isLocalFile(currentProject, path) }
            }
            ApplicationManager.getApplication().invokeLater {
                if (requestId != fileExistenceRequestId) {
                    return@invokeLater
                }
                LOG.debug("Pull request #${pullRequestId()} has ${existence.count { entry -> !entry.value }} inline comment file(s) missing locally")
                fileExistence.clear()
                fileExistence.putAll(existence)
            }
        }
    }

    fun reset() {
        taskModel?.reset()
        taskInputValue = null
        coroutineScope = null
        displayedPullRequestId = null
        conversationRevision++
        fileExistenceRequestId++
        fileExistence.clear()
        state.value = initialState()
    }

    /** The revision of the conversation shown last; pass it back to [applyMentionNames]. */
    fun conversationRevision(): Int {
        return conversationRevision
    }

    /**
     * Applies the mention names looked up after [revision] was shown. A result for an older conversation is dropped, so
     * a slow lookup cannot overwrite a newer load. Only the mention state changes, so the scroll position, open composers
     * and drafts are kept.
     */
    fun applyMentionNames(revision: Int, names: Map<String, String>) {
        if (revision != conversationRevision) {
            LOG.debug("Ignoring mention names for conversation revision $revision; showing revision $conversationRevision")
            return
        }
        state.value = state.value.copy(mentions = state.value.mentions + names, mentionsPending = false)
        LOG.debug("Applied ${names.size} mention name(s) to the conversation of pull request #${pullRequestId()}")
    }

    override val embeddedInEditor: Boolean
        get() = false

    override fun avatarIconFor(url: String?): Icon {
        return avatarCache.iconFor(url)
    }

    override fun currentPullRequestId(): Long? {
        return pullRequestId()
    }

    override fun isThreadViewed(thread: TimelineEntry.CommentThread): Boolean {
        val currentPullRequestId = pullRequestId() ?: return false
        return viewedThreads.isViewed(
            workspaceSlug = workspaceSlug(),
            pullRequestId = currentPullRequestId,
            relativePath = threadPath(thread = thread),
            rootCommentId = thread.root.id,
            fingerprint = PullRequestThreadFingerprint.of(thread = thread)
        )
    }

    override fun setThreadViewed(thread: TimelineEntry.CommentThread, viewed: Boolean) {
        val currentPullRequestId = pullRequestId() ?: return
        LOG.info("User set thread-viewed=$viewed for thread ${thread.root.id} in pull request #$currentPullRequestId")
        viewedThreads.setViewed(
            workspaceSlug = workspaceSlug(),
            pullRequestId = currentPullRequestId,
            relativePath = threadPath(thread = thread),
            rootCommentId = thread.root.id,
            fingerprint = PullRequestThreadFingerprint.of(thread = thread),
            viewed = viewed
        )
    }

    /** The project the pull request is opened in; null when the view is not bound to one. */
    override fun project(): Project? {
        val project = commentEditor.project()
        return if (project == null || project.isDisposed) null else project
    }

    private fun workspaceSlug(): String {
        return DiffyConfigurationService.getInstance().workspaceSlugOrNull().orEmpty()
    }

    private fun threadPath(thread: TimelineEntry.CommentThread): String {
        return thread.root.inlinePath ?: PullRequestViewedThreadKey.PR_LEVEL_PATH_SENTINEL
    }

    override fun openFile(path: String, line: Int?) {
        LOG.info("User opened $path from the conversation of pull request #${currentPullRequestId()}")
        val currentProject = project() ?: return
        val file = PullRequestCommentFileOpener.resolve(project = currentProject, inlinePath = path) ?: return
        PullRequestCommentFileOpener.open(project = currentProject, file = file, fileLine = line)
    }

    /** Paths that are not resolved yet count as existing, so the file link does not flicker to the PR icon on load. */
    override fun fileExists(path: String): Boolean {
        return fileExistence[path] ?: true
    }

    override fun isResolvedThreadExpanded(rootCommentId: Long): Boolean {
        return resolvedThreadExpansion[rootCommentId]
    }

    override fun setResolvedThreadExpanded(rootCommentId: Long, expanded: Boolean) {
        LOG.info("User set resolved-thread-expanded=$expanded for thread $rootCommentId in the conversation of pull request #${currentPullRequestId()}")
        resolvedThreadExpansion[rootCommentId] = expanded
    }

    override fun copyPath(path: String) {
        LOG.info("User copied the file location $path in the conversation of pull request #${currentPullRequestId()}")
        CopyPasteManager.getInstance().setContents(java.awt.datatransfer.StringSelection(path))
    }

    /** Opens the reply editor of a comment. */
    override fun openReply(commentId: Long) {
        LOG.info("User opened the reply editor on comment $commentId in the conversation of pull request #${pullRequestId()}")
        switchComposerTarget(target = ConversationComposerTarget(commentId = commentId, kind = ConversationComposerKind.Reply))
    }

    /** Opens the edit editor of a comment. */
    override fun openEdit(commentId: Long) {
        LOG.info("User opened the edit editor on comment $commentId in the conversation of pull request #${pullRequestId()}")
        switchComposerTarget(target = ConversationComposerTarget(commentId = commentId, kind = ConversationComposerKind.Edit))
    }

    /** Only one composer is open at a time, so moving to another target drops the drafts of the previous one. */
    private fun switchComposerTarget(target: ConversationComposerTarget) {
        if (state.value.openComposer != target) {
            draftCache.clear()
        }
        if (taskInputValue?.target != target) {
            taskInputValue = null
        }
        state.value = state.value.copy(openComposer = target)
    }

    /** Closes the open reply, edit or task editor and hands the row back. */
    override fun closeComposer() {
        state.value = state.value.copy(openComposer = null)
        taskInputValue = null
        draftCache.clear()
        draftCache.clearFocusRestore()
    }

    override val tasksVisible: Boolean
        get() = taskModel != null && isPullRequestOpen()

    override val tasksEditable: Boolean
        get() = tasksVisible && currentUserUuid != null

    override val tasksBusy: Boolean
        get() = taskModel?.isBusy ?: false

    override val taskInput: TaskInputState?
        get() = taskInputValue

    override fun tasksFor(commentId: Long): List<PullRequestTask> {
        val model = taskModel
        if (model == null || !tasksVisible) {
            return emptyList()
        }
        return model.tasksFor(commentId = commentId)
    }

    override fun isTaskResolvedShown(task: PullRequestTask): Boolean {
        return taskModel?.isResolvedShown(task = task) ?: task.isResolved
    }

    override fun openAddTask(rootCommentId: Long) {
        LOG.info("User opened the add-task field on comment $rootCommentId in the conversation of pull request #${pullRequestId()}")
        openTaskInput(target = ConversationComposerTarget(commentId = rootCommentId, kind = ConversationComposerKind.AddTask), initialText = "")
    }

    override fun openEditTask(task: PullRequestTask) {
        val commentId = task.commentId ?: return
        if (isTaskResolvedShown(task = task)) {
            return
        }
        LOG.info("User opened the edit field of task ${task.id} in the conversation of pull request #${pullRequestId()}")
        openTaskInput(
            target = ConversationComposerTarget(commentId = commentId, kind = ConversationComposerKind.EditTask, taskId = task.id),
            initialText = task.content
        )
    }

    /** A second click on the same target keeps the typed text. */
    private fun openTaskInput(target: ConversationComposerTarget, initialText: String) {
        switchComposerTarget(target = target)
        if (taskInputValue?.target != target) {
            taskInputValue = TaskInputState(target = target, initialText = initialText)
        }
    }

    override fun submitTaskInput() {
        val input = taskInputValue ?: return
        val model = taskModel ?: return
        LOG.info("User saved the ${input.target.kind} field on comment ${input.target.commentId} in the conversation of pull request #${pullRequestId()}")
        input.submit(model = model) {
            if (taskInputValue === input) {
                closeComposer()
            }
        }
    }

    override fun setTaskResolved(task: PullRequestTask, resolved: Boolean) {
        taskModel?.setResolved(task = task, resolved = resolved)
    }

    override fun deleteTask(task: PullRequestTask) {
        taskModel?.delete(task = task)
    }

    /** Closes an edit-task field whose task was deleted or resolved since it opened. */
    private fun closeOrphanedTaskInput() {
        val input = taskInputValue ?: return
        if (input.target.kind != ConversationComposerKind.EditTask) {
            return
        }
        val task = input.target.taskId?.let { taskId -> taskModel?.taskById(taskId = taskId) }
        if (task == null || task.isResolved) {
            LOG.info("Closing the edit field of task ${input.target.taskId} in pull request #${pullRequestId()}; the task was deleted or resolved")
            closeComposer()
        }
    }

    override val revealRequest: ThreadRevealRequest?
        get() = state.value.revealRequest

    override fun onRevealConsumed(requestId: Int) {
        if (state.value.revealRequest?.id == requestId) {
            state.value = state.value.copy(revealRequest = null)
        }
    }

    /**
     * Scrolls the Activity timeline to the thread that holds [commentId], expanding it first when it is resolved. The
     * Viewed state is left alone. Does nothing when the comment is not in the shown conversation.
     */
    fun revealComment(commentId: Long) {
        val thread = state.value.threads.firstOrNull { candidate ->
            candidate.root.id == commentId || candidate.replies.any { reply -> reply.id == commentId }
        }
        if (thread == null) {
            LOG.info("Cannot show comment $commentId of pull request #${pullRequestId()}; it is not in the shown conversation")
            return
        }
        if (!ConversationThreadRules.showsThreadBody(thread)) {
            setResolvedThreadExpanded(rootCommentId = thread.root.id, expanded = true)
        }
        revealRequestId += 1
        state.value = state.value.copy(revealRequest = ThreadRevealRequest(id = revealRequestId, rootCommentId = thread.root.id))
    }

    /** The ids of every root comment and reply in the shown conversation. */
    fun shownCommentIds(): Set<Long> {
        return state.value.threads.flatMap { thread -> listOf(thread.root.id) + thread.replies.map { reply -> reply.id } }.toSet()
    }

    override fun composerViewModel(target: ConversationComposerTarget, comment: PullRequestComment, scope: Any): CommentComposerViewModel {
        return draftCache.composerViewModel(target = target, comment = comment, scope = scope)
    }

    /** True while a change of that comment is still in flight, so its actions stay disabled. */
    override fun isUpdating(commentId: Long): Boolean {
        return commentId in state.value.updatingCommentIds
    }

    /** Applies a change that needs no editor, such as resolving a comment. */
    fun applyCommentChange(change: CommentChange) {
        applyCommentChange(change = change, onResult = {})
    }

    override fun applyCommentChange(change: CommentChange, onResult: (Boolean) -> Unit) {
        LOG.info("User applied ${change::class.simpleName} on comment ${change.commentId} in pull request #${currentPullRequestId()}")
        val commentId = change.commentId ?: return
        if (isUpdating(commentId = commentId)) {
            LOG.debug("Ignoring ${change::class.simpleName} on comment $commentId; another change on this comment is still in progress")
            onResult(false)
            return
        }
        setUpdating(commentId = commentId, isUpdating = true)
        val optimistic = showOptimisticChange(change = change)
        commentEditor.applyCommentChange(change = change) { isAccepted ->
            setUpdating(commentId = commentId, isUpdating = false)
            if (!isAccepted) {
                LOG.info("The ${change::class.simpleName} action was rejected on comment $commentId of pull request #${pullRequestId()}")
                if (optimistic != null) {
                    rollBackOptimisticChange(optimistic = optimistic)
                }
            }
            onResult(isAccepted)
        }
    }

    /** The threads before an optimistic change and the threads it showed; the latter is compared by reference on rollback. */
    private class OptimisticChange(val previous: List<TimelineEntry.CommentThread>, val shown: List<TimelineEntry.CommentThread>)

    /** Shows a resolve or unresolve at once, before Bitbucket answers. Returns null when the change is not optimistic. */
    private fun showOptimisticChange(change: CommentChange): OptimisticChange? {
        if (!PullRequestCommentOptimisticChange.isOptimistic(change = change)) {
            return null
        }
        val previous = state.value.threads
        val shown = PullRequestCommentOptimisticChange.applyToThreads(threads = previous, change = change)
        if (shown === previous) {
            return null
        }
        LOG.info("Showing ${change::class.simpleName} on comment ${change.commentId} before Bitbucket confirms it")
        state.value = state.value.copy(threads = shown)
        return OptimisticChange(previous = previous, shown = shown)
    }

    /** Restores the threads from before the change, unless a newer conversation replaced the optimistic one meanwhile. */
    private fun rollBackOptimisticChange(optimistic: OptimisticChange) {
        if (state.value.threads !== optimistic.shown) {
            LOG.debug("Not rolling back the optimistic change; a newer conversation is shown")
            return
        }
        LOG.info("Rolling back the optimistic change in pull request #${pullRequestId()}")
        state.value = state.value.copy(threads = optimistic.previous)
    }

    /** Returns a root or reply from the currently rendered conversation. */
    fun commentById(commentId: Long): PullRequestComment? {
        return state.value.threads.asSequence()
            .flatMap { thread -> sequenceOf(thread.root) + thread.replies.asSequence() }
            .firstOrNull { comment -> comment.id == commentId }
    }

    /** Deletes a comment after the UI has confirmed the operation. */
    override fun deleteComment(commentId: Long) {
        applyCommentChange(change = CommentChange.Delete(commentId = commentId))
    }

    /** The input of the comment composer at the top of the Activity card. */
    fun topLevelCommentInput(): CommentInput {
        return CommentInput(
            label = "comment",
            placeholder = DiffyBundle.message("main.branch.comments.placeholder"),
            submitLabel = DiffyBundle.message("main.branch.comments.submit"),
            submitHint = DiffyBundle.message("main.branch.comments.submitHint", SUBMIT_SHORTCUT_HINT),
            failureMessage = DiffyBundle.message("main.branch.comments.failed.inline"),
            submit = { content, onResult -> commentEditor.addComment(content = content, onResult = onResult) },
            uploadImage = ::uploadImage
        )
    }

    /** The input of the reply composer of a comment. */
    override fun replyInput(commentId: Long): CommentInput {
        return CommentInput(
            label = "reply",
            placeholder = DiffyBundle.message("main.branch.comments.reply.placeholder"),
            submitLabel = DiffyBundle.message("main.branch.comments.reply.submit"),
            submitHint = DiffyBundle.message("main.branch.comments.reply.submitHint", SUBMIT_SHORTCUT_HINT),
            failureMessage = DiffyBundle.message("main.branch.comments.failed.inline"),
            submit = { content, onResult ->
                applyCommentChange(change = CommentChange.Reply(commentId = commentId, content = content), onResult = onResult)
            },
            uploadImage = ::uploadImage
        )
    }

    /** The input of the edit composer of a comment. */
    override fun editInput(comment: PullRequestComment): CommentInput {
        return CommentInput(
            label = "comment edit",
            placeholder = DiffyBundle.message("main.branch.comments.edit.placeholder"),
            submitLabel = DiffyBundle.message("main.branch.comments.edit.submit"),
            submitHint = DiffyBundle.message("main.branch.comments.edit.submitHint", SUBMIT_SHORTCUT_HINT),
            failureMessage = DiffyBundle.message("main.branch.comments.failed.inline"),
            initialText = comment.raw.orEmpty(),
            submit = { content, onResult ->
                applyCommentChange(change = CommentChange.Edit(commentId = comment.id, content = content), onResult = onResult)
            },
            uploadImage = ::uploadImage
        )
    }

    private fun uploadImage(file: Path, onResult: (CommentImageUploadResult) -> Unit) {
        commentEditor.uploadCommentImage(file = file, onResult = onResult)
    }

    private fun avatarUrls(thread: TimelineEntry.CommentThread): List<String> {
        // Resolved threads render no replies, so fetching their avatars would be wasted HTTP traffic.
        val replyAvatarUrls = if (ConversationThreadRules.showsThreadBody(thread)) {
            thread.replies.mapNotNull { reply -> reply.author?.avatarUrl }
        } else {
            emptyList()
        }
        return listOfNotNull(thread.actor?.avatarUrl) + replyAvatarUrls
    }

    private fun setUpdating(commentId: Long, isUpdating: Boolean) {
        val updatingCommentIds = if (isUpdating) {
            state.value.updatingCommentIds + commentId
        } else {
            state.value.updatingCommentIds - commentId
        }
        state.value = state.value.copy(updatingCommentIds = updatingCommentIds)
    }

    private fun bumpAvatarRevision() {
        state.value = state.value.copy(avatarRevision = state.value.avatarRevision + 1)
    }

    private fun newScrollRequest(force: Boolean): ConversationScrollRequest {
        scrollRequestId += 1
        return ConversationScrollRequest(id = scrollRequestId, force = force)
    }

    private fun initialState(): PullRequestConversationUiState {
        return PullRequestConversationUiState(loadState = PullRequestConversationLoadState.Loading)
    }

    companion object {
        private val LOG = logger<PullRequestConversationViewModel>()

        // The avatar pixel size the cache fetches for conversation thread comments, replies, and the in-thread reply/edit
        // composer. It must stay equal to the CARD_AVATAR_SIZE display size in PullRequestCommentThreadCard.kt, so
        // AuthorAvatarCache scales the fetched image to the size the Image actually draws.
        private const val CONVERSATION_AVATAR_SIZE = 16

        /**
         * The platform shortcut of the collaboration comment editor; the Jewel composer wires the same key itself, so the
         * hint stays accurate.
         */
        private val SUBMIT_SHORTCUT_HINT: String = CommentInputActionsComponentFactory.submitShortcutText
    }
}
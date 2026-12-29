package com.github.fnunezkanut.bbcloud.ui.workthread

import com.github.fnunezkanut.bbcloud.DiffyBundle
import com.github.fnunezkanut.bbcloud.ui.diffmain.DiffAgainstMainOpener
import com.github.fnunezkanut.bbcloud.workthread.BuildChangedFile
import com.github.fnunezkanut.bbcloud.workthread.BuildChanges
import com.github.fnunezkanut.bbcloud.workthread.BuildChangesRecorder
import com.github.fnunezkanut.bbcloud.workthread.BuildFileStatus
import com.intellij.diff.DiffContentFactory
import com.intellij.diff.DiffDialogHints
import com.intellij.diff.DiffManager
import com.intellij.diff.chains.DiffRequestProducer
import com.intellij.diff.chains.DiffRequestProducerException
import com.intellij.diff.chains.SimpleDiffRequestChain
import com.intellij.diff.contents.DiffContent
import com.intellij.diff.requests.DiffRequest
import com.intellij.diff.requests.SimpleDiffRequest
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.UserDataHolder
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.vcsUtil.VcsUtil

/**
 * Opens the diff of a file a Specy build changed: its content before the build on the left, the current file on the
 * right, in a chain over every changed file so the diff window's next and previous arrows walk through the build.
 */
internal object BuildChangesDiffOpener {
    private val LOG = logger<BuildChangesDiffOpener>()

    /** Shows the diff of the [index]th file of [changes]; hops to the EDT when needed. */
    fun open(project: Project, changes: BuildChanges, index: Int) {
        if (changes.files.isEmpty()) {
            return
        }
        val recorder = BuildChangesRecorder.production()
        val producers = changes.files.map { file -> BuildChangeProducer(project = project, changes = changes, file = file, recorder = recorder) }
        val chain = SimpleDiffRequestChain.fromProducers(producers, index.coerceIn(0, producers.size - 1))
        chain.putUserData(DiffAgainstMainOpener.DIFF_AGAINST_MAIN_KEY, true)
        ApplicationManager.getApplication().invokeLater(
            {
                if (!project.isDisposed) {
                    DiffManager.getInstance().showDiff(project, chain, DiffDialogHints.DEFAULT)
                    LOG.debug("Opened the diff chain of a build's changed files")
                }
            },
            project.disposed
        )
    }

    private class BuildChangeProducer(
        private val project: Project,
        private val changes: BuildChanges,
        private val file: BuildChangedFile,
        private val recorder: BuildChangesRecorder
    ) : DiffRequestProducer {
        override fun getName(): String {
            return file.displayPath
        }

        override fun process(context: UserDataHolder, indicator: ProgressIndicator): DiffRequest {
            val baseline = changes.baselineFor(repositoryRoot = file.repositoryRoot)
                ?: throw DiffRequestProducerException(DiffyBundle.message("workThread.buildChanges.diff.noBaseline"))
            val absolutePath = file.repositoryRoot.resolve(file.path).normalize()
            val factory = DiffContentFactory.getInstance()
            val before = if (file.status == BuildFileStatus.Added) null else recorder.readBefore(baseline = baseline, path = file.path)
            if (before == null && file.status != BuildFileStatus.Added) {
                LOG.debug("Could not read the content of a changed file before the build")
            }
            indicator.checkCanceled()
            val left: DiffContent = if (before == null) {
                factory.createEmpty()
            } else {
                factory.createFromBytes(project, before, VcsUtil.getFilePath(absolutePath.toString(), false))
            }
            val current = if (file.status == BuildFileStatus.Deleted) {
                null
            } else {
                LocalFileSystem.getInstance().refreshAndFindFileByNioFile(absolutePath)
            }
            if (current == null && file.status != BuildFileStatus.Deleted) {
                LOG.debug("A file the build changed is no longer on disk")
            }
            val right: DiffContent = if (current == null) factory.createEmpty() else factory.create(project, current)
            val request = SimpleDiffRequest(
                DiffyBundle.message("workThread.buildChanges.diff.title", file.fileName),
                left,
                right,
                DiffyBundle.message("workThread.buildChanges.diff.before"),
                DiffyBundle.message("workThread.buildChanges.diff.current")
            )
            request.putUserData(DiffAgainstMainOpener.DIFF_AGAINST_MAIN_KEY, true)
            return request
        }
    }
}
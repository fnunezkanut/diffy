package com.github.fnunezkanut.bbcloud.ui.gitview

import com.github.fnunezkanut.bbcloud.DiffyBundle
import com.github.fnunezkanut.bbcloud.git.view.GitViewDataSource
import com.github.fnunezkanut.bbcloud.git.view.GitViewResult
import com.intellij.diff.DiffContentFactory
import com.intellij.diff.DiffManager
import com.intellij.diff.contents.DiffContent
import com.intellij.diff.requests.DiffRequest
import com.intellij.diff.requests.MessageDiffRequest
import com.intellij.diff.requests.SimpleDiffRequest
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.fileTypes.FileTypeManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.encoding.EncodingProjectManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.awt.BorderLayout
import java.io.IOException
import java.nio.charset.Charset
import java.nio.file.Files
import java.nio.file.Path
import javax.swing.JPanel

/**
 * The right pane of the `<project>.bitbucket` tab: the IntelliJ diff viewer comparing `HEAD` with the working tree file
 * of the selected pending file. The working tree side is the live document, so the file can be edited in the diff.
 * Binary, large and submodule changes show a message instead (see [diffPaneMessageFor]).
 */
class GitViewDiffPane(
    private val project: Project,
    private val root: Path,
    private val dataSource: GitViewDataSource,
    private val coroutineScope: CoroutineScope
) : JPanel(BorderLayout()),
    Disposable {
    private val requestPanel = DiffManager.getInstance().createRequestPanel(project, this, null)
    private var loadJob: Job? = null
    private var serial = 0
    private var shownTarget: GitViewDiffTarget? = null

    init {
        add(requestPanel.component, BorderLayout.CENTER)
        requestPanel.setRequest(MessageDiffRequest(DiffyBundle.message("gitView.diff.noSelection")))
    }

    /** Shows [target]. Must be called on the EDT. A newer call cancels the load of an older one. */
    fun show(target: GitViewDiffTarget?, force: Boolean = false) {
        if (!force && target == shownTarget) {
            return
        }
        shownTarget = target
        loadJob?.cancel()
        val requestSerial = ++serial
        if (target == null) {
            requestPanel.setRequest(MessageDiffRequest(DiffyBundle.message("gitView.diff.noSelection")))
            return
        }
        loadJob = coroutineScope.launch {
            val loaded = load(target = target)
            ApplicationManager.getApplication().invokeLater {
                if (requestSerial == serial && !project.isDisposed) {
                    requestPanel.setRequest(buildRequest(target = target, loaded = loaded))
                }
            }
        }
    }

    private class LoadedSides(
        val headBytes: ByteArray?,
        val headFailure: String?,
        val workTreeFile: VirtualFile?,
        val workTreeSample: ByteArray?,
        val workTreeSize: Long
    )

    private suspend fun load(target: GitViewDiffTarget): LoadedSides {
        val headResult = if (target.isAdded || target.isUntracked) {
            GitViewResult.Success(value = null)
        } else {
            dataSource.loadFileContent(revision = "HEAD", path = target.originalPath ?: target.path)
        }
        val workTreePath = root.resolve(target.path)
        val exists = !target.isDeleted && Files.isRegularFile(workTreePath)
        val size = if (exists) sizeOf(path = workTreePath) else 0L
        return LoadedSides(
            headBytes = (headResult as? GitViewResult.Success)?.value,
            headFailure = (headResult as? GitViewResult.Failure)?.message,
            workTreeFile = if (exists) LocalFileSystem.getInstance().refreshAndFindFileByNioFile(workTreePath) else null,
            workTreeSample = if (exists) sampleOf(path = workTreePath) else null,
            workTreeSize = size
        )
    }

    private fun buildRequest(target: GitViewDiffTarget, loaded: LoadedSides): DiffRequest {
        val fileName = target.path.substringAfterLast('/')
        if (loaded.headFailure != null) {
            LOG.warn("Could not read the HEAD version of a file for the Bitbucket git view diff")
            return MessageDiffRequest(fileName, DiffyBundle.message("gitView.diff.loadFailed", loaded.headFailure))
        }
        val fileType = FileTypeManager.getInstance().getFileTypeByFileName(fileName)
        val message = diffPaneMessageFor(
            isBinaryFileType = fileType.isBinary,
            isSubmodule = target.isSubmodule,
            headBytes = loaded.headBytes,
            workTreeSample = loaded.workTreeSample,
            workTreeSize = loaded.workTreeSize
        )
        if (message != null) {
            val key = when (message) {
                DiffPaneMessage.BINARY -> "gitView.diff.binary"
                DiffPaneMessage.TOO_LARGE -> "gitView.diff.tooLarge"
                DiffPaneMessage.SUBMODULE -> "gitView.diff.submodule"
            }
            return MessageDiffRequest(fileName, DiffyBundle.message(key))
        }
        val contentFactory = DiffContentFactory.getInstance()
        val headContent: DiffContent = loaded.headBytes?.let { bytes ->
            contentFactory.create(project, decode(bytes = bytes, workTreeFile = loaded.workTreeFile), fileType)
        } ?: contentFactory.createEmpty()
        val workTreeContent: DiffContent = loaded.workTreeFile?.let { file -> contentFactory.create(project, file) }
            ?: contentFactory.createEmpty()
        return SimpleDiffRequest(
            target.path,
            headContent,
            workTreeContent,
            DiffyBundle.message("gitView.diff.headTitle"),
            DiffyBundle.message("gitView.diff.workTreeTitle")
        )
    }

    /** Decodes the `HEAD` bytes with the working tree file's charset (or the project default), dropping a UTF-8 BOM. */
    private fun decode(bytes: ByteArray, workTreeFile: VirtualFile?): String {
        val charset: Charset = workTreeFile?.charset ?: EncodingProjectManager.getInstance(project).defaultCharset
        val hasUtf8Bom = bytes.size >= UTF8_BOM.size && UTF8_BOM.indices.all { index -> bytes[index] == UTF8_BOM[index] }
        val body = if (hasUtf8Bom) bytes.copyOfRange(UTF8_BOM.size, bytes.size) else bytes
        return String(body, charset).replace("\r\n", "\n")
    }

    private fun sizeOf(path: Path): Long {
        return try {
            Files.size(path)
        } catch (_: IOException) {
            0L
        }
    }

    private fun sampleOf(path: Path): ByteArray? {
        return try {
            Files.newInputStream(path).use { stream -> stream.readNBytes(BINARY_SNIFF_BYTES) }
        } catch (exception: IOException) {
            LOG.debug("Could not read the start of a working tree file", exception)
            null
        }
    }

    override fun dispose() {
        loadJob?.cancel()
    }

    companion object {
        private val LOG = logger<GitViewDiffPane>()
        private val UTF8_BOM = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
    }
}
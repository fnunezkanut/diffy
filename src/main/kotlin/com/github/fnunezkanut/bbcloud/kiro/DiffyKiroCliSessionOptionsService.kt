package com.github.fnunezkanut.bbcloud.kiro

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.util.io.FileUtil
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.nio.file.Path

/**
 * The models, effort levels and memory reflection default that `kiro-cli` offers, read once per IDE session. The
 * models belong to the signed-in account, not to a folder, so the probe session runs in the IDE temp folder and loads
 * no project's workspace configuration.
 */
@Service(Service.Level.APP)
class DiffyKiroCliSessionOptionsService(private val coroutineScope: CoroutineScope) {
    private val mutableState = MutableStateFlow<KiroCliSessionOptionsState>(KiroCliSessionOptionsState.Loading)
    private val lock = Any()
    private var started = false
    private val reader: KiroCliSessionOptionsReader by lazy { ProcessKiroCliSessionOptionsReader() }

    val state: StateFlow<KiroCliSessionOptionsState> = mutableState.asStateFlow()

    /**
     * Reads the options in the background unless they were read already or a read is running. Options that are the
     * `auto` fallback (kiro-cli sent no models in time) are read again.
     */
    fun ensureLoaded() {
        synchronized(lock) {
            val current = mutableState.value
            val isFallback = (current as? KiroCliSessionOptionsState.Loaded)?.options?.isFallback == true
            val canRetry = current is KiroCliSessionOptionsState.Unavailable ||
                current is KiroCliSessionOptionsState.NeedsUpdate ||
                current is KiroCliSessionOptionsState.NotLoggedIn ||
                isFallback
            if (started && !canRetry) {
                return
            }
            started = true
            mutableState.value = KiroCliSessionOptionsState.Loading
        }
        coroutineScope.launch(Dispatchers.IO) {
            val result = try {
                readOptions()
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                LOG.warn("Reading the kiro-cli session options failed", exception)
                KiroCliSessionOptionsState.Unavailable
            }
            if (result is KiroCliSessionOptionsState.NotLoggedIn) {
                DiffyKiroCliStatusService.getInstance().reportNotLoggedIn()
            }
            mutableState.value = result
        }
    }

    private fun readOptions(): KiroCliSessionOptionsState {
        val path = KiroCliSettings.production().resolvedPath()
        if (path == null) {
            LOG.info("kiro-cli session options were not read: kiro-cli is not set up")
            return KiroCliSessionOptionsState.Unavailable
        }
        return reader.read(path = path, cwd = Path.of(FileUtil.getTempDirectory()))
    }

    companion object {
        private val LOG = logger<DiffyKiroCliSessionOptionsService>()

        fun getInstance(): DiffyKiroCliSessionOptionsService {
            return ApplicationManager.getApplication().service()
        }
    }
}
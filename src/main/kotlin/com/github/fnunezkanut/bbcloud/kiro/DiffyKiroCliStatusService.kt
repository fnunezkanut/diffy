package com.github.fnunezkanut.bbcloud.kiro

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/**
 * The cached `kiro-cli` status. Specy reads [status] to decide whether it is offered, so nothing runs a process or reads
 * the shell environment on the UI thread. Every change of the path calls [refresh]. It also caches in [login] whether
 * kiro-cli is logged in to Kiro, read with `kiro-cli whoami --format json`.
 */
@Service(Service.Level.APP)
class DiffyKiroCliStatusService(private val coroutineScope: CoroutineScope) {
    private val mutableStatus = MutableStateFlow<KiroCliStatus>(KiroCliStatus.Checking)
    private val refreshStarted = AtomicBoolean(false)
    private val refresher: KiroCliStatusRefresher by lazy {
        KiroCliStatusRefresher(settings = KiroCliSettings.production(), probe = ProcessKiroCliProbe())
    }

    private val mutableLogin = MutableStateFlow<KiroCliLoginStatus>(KiroCliLoginStatus.Unknown)
    private val loginProbe: KiroCliLoginProbe by lazy { ProcessKiroCliLoginProbe() }
    private val loginLock = Any()

    @Volatile
    private var refreshJob: Job? = null

    @Volatile
    private var loginJob: Job? = null

    @Volatile
    private var lastLoginCheck: TimeMark? = null

    @Volatile
    private var lastReportedLoggedIn: Boolean? = null

    val status: StateFlow<KiroCliStatus> = mutableStatus.asStateFlow()

    /** Whether the configured kiro-cli is logged in to Kiro; [KiroCliLoginStatus.Unknown] until a supported kiro-cli is found. */
    val login: StateFlow<KiroCliLoginStatus> = mutableLogin.asStateFlow()

    /** Checks the configured path again in the background and publishes the result. */
    fun refresh() {
        refreshStarted.set(true)
        refreshJob?.cancel()
        refreshJob = coroutineScope.launch(Dispatchers.IO) {
            try {
                val result = refresher.refresh()
                LOG.debug("kiro-cli status refreshed: ${result.javaClass.simpleName}")
                mutableStatus.value = result
                if (result is KiroCliStatus.Found && KiroCliMinimumVersion.isSupported(status = result)) {
                    checkLogin(path = result.path)
                } else {
                    publishLogin(status = KiroCliLoginStatus.Unknown)
                }
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                LOG.warn("Checking kiro-cli failed", exception)
                mutableStatus.value = KiroCliStatus.Failed(path = "", exitCode = null)
                publishLogin(status = KiroCliLoginStatus.Unknown)
            }
        }
    }

    /**
     * Checks the Kiro login again in the background when a supported kiro-cli is set up. A call less than 2 seconds after
     * the previous check finished is ignored unless [force] is true. A known login state stays visible during the check.
     */
    fun refreshLogin(force: Boolean = false) {
        val current = mutableStatus.value
        if (current !is KiroCliStatus.Found || !KiroCliMinimumVersion.isSupported(status = current)) {
            return
        }
        val last = lastLoginCheck
        if (!force && last != null && last.elapsedNow() < LOGIN_THROTTLE) {
            return
        }
        synchronized(loginLock) {
            loginJob?.cancel()
            loginJob = coroutineScope.launch(Dispatchers.IO) {
                checkLogin(path = current.path)
            }
        }
    }

    /** Records that kiro-cli refused a session because it is not logged in to Kiro. */
    fun reportNotLoggedIn() {
        publishLogin(status = KiroCliLoginStatus.NotLoggedIn)
    }

    private fun checkLogin(path: String) {
        val previous = mutableLogin.value
        if (previous == KiroCliLoginStatus.Unknown || previous == KiroCliLoginStatus.CheckFailed) {
            mutableLogin.value = KiroCliLoginStatus.Checking
        }
        val result = try {
            loginProbe.probe(path = path)
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: Exception) {
            LOG.warn("Checking the Kiro login failed", exception)
            KiroCliLoginStatus.CheckFailed
        }
        lastLoginCheck = TimeSource.Monotonic.markNow()
        publishLogin(status = result)
    }

    private fun publishLogin(status: KiroCliLoginStatus) {
        mutableLogin.value = status
        val loggedIn = when (status) {
            is KiroCliLoginStatus.LoggedIn -> true
            KiroCliLoginStatus.NotLoggedIn -> false
            else -> return
        }
        if (lastReportedLoggedIn != loggedIn) {
            lastReportedLoggedIn = loggedIn
            LOG.info("Kiro login changed: loggedIn=$loggedIn")
        }
    }

    /**
     * True when the last check found a working `kiro-cli` at [KiroCliMinimumVersion.VERSION] or newer. The first call
     * starts the first check.
     */
    fun isConfigured(): Boolean {
        if (!refreshStarted.get()) {
            refresh()
            return false
        }
        return KiroCliMinimumVersion.isSupported(status = mutableStatus.value)
    }

    companion object {
        private val LOG = logger<DiffyKiroCliStatusService>()
        private val LOGIN_THROTTLE = 2.seconds

        fun getInstance(): DiffyKiroCliStatusService {
            return ApplicationManager.getApplication().service()
        }
    }
}
package com.github.fnunezkanut.bbcloud.external

import com.github.fnunezkanut.bbcloud.config.DiffyConfigurationService
import com.github.fnunezkanut.bbcloud.ui.worktree.BrowserRepositoryCloner
import com.google.gson.JsonObject
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.progress.ProcessCanceledException
import com.intellij.util.io.origin
import io.netty.buffer.Unpooled
import io.netty.channel.ChannelHandlerContext
import io.netty.handler.codec.http.FullHttpRequest
import io.netty.handler.codec.http.HttpMethod
import io.netty.handler.codec.http.HttpRequest
import io.netty.handler.codec.http.QueryStringDecoder
import org.jetbrains.ide.RestService
import org.jetbrains.io.response
import kotlin.coroutines.cancellation.CancellationException

/**
 * The browser entry point of the "Clone in IntelliJ" button on bitbucket.org, served at `/api/diffy/clone`.
 *
 * `POST {"workspace": "...", "repo": "..."}` clones the repository over SSH into the Projects Directory, adds it to
 * Watched Projects and opens it. Only the Diffy browser extensions may send it. The reply is `accepted` or `rejected`
 * and the clone runs in the background; its outcome is reported only as IDE notifications.
 *
 * Requests run on a Netty I/O thread, so this class only validates and hands off.
 */
class DiffyCloneRepositoryRestService : RestService() {
    override fun getServiceName(): String {
        return SERVICE_NAME
    }

    override fun isMethodSupported(method: HttpMethod): Boolean {
        return method == HttpMethod.POST
    }

    /**
     * Lets requests from any Chrome or Firefox extension reach [execute], so the extension can read why it was
     * rejected instead of a bare 404. [execute] keeps the real gate: only the Diffy extension origins are accepted.
     */
    override fun isOriginAllowed(request: HttpRequest): OriginCheckResult {
        if (isBrowserExtensionOrigin(request = request)) {
            return OriginCheckResult.ALLOW
        }
        val result = super.isOriginAllowed(request)
        if (result != OriginCheckResult.ALLOW) {
            LOG.debug("Origin check denied a clone request: origin=${request.origin}, result=${result.name}")
        }
        return result
    }

    override fun execute(urlDecoder: QueryStringDecoder, request: FullHttpRequest, context: ChannelHandlerContext): String? {
        val startedAt = System.nanoTime()
        try {
            handleClone(request = request, context = context)
        } catch (exception: ProcessCanceledException) {
            throw exception
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: Exception) {
            LOG.warn("Could not handle the clone request", exception)
            sendJson(body = statusBody(status = STATUS_REJECTED, message = PROCESSING_FAILED), request = request, context = context)
        }
        LOG.debug("Handled POST $SERVICE_PATH in ${(System.nanoTime() - startedAt) / NANOS_PER_MILLI} ms")
        return null
    }

    private fun handleClone(request: FullHttpRequest, context: ChannelHandlerContext) {
        if (!isDiffyExtensionOrigin(origin = request.origin)) {
            LOG.info(
                "Rejected a clone request from origin ${request.origin}; expected ${DiffyExternalOrigins.expectedOriginsDescription()}"
            )
            reject(message = FORBIDDEN_ORIGIN, request = request, context = context)
            return
        }

        val configuration = DiffyConfigurationService.getInstance()
        val body = request.content().toString(Charsets.UTF_8)
        val validation = DiffyCloneRequestValidator.validate(body = body, configuredWorkspace = configuration.workspaceSlugOrNull())
        if (validation is DiffyCloneRequestValidation.Rejected) {
            LOG.info("Rejected a clone request: ${validation.message}")
            reject(message = validation.message, request = request, context = context)
            return
        }
        val clone = (validation as DiffyCloneRequestValidation.Valid).request

        if (configuration.projectsDirectoryOrNull() == null) {
            LOG.info("Rejected a clone request: no Projects Directory is set")
            reject(message = NO_PROJECTS_DIRECTORY, request = request, context = context)
            return
        }
        if (!BrowserRepositoryCloner.getInstance().tryStartClone(workspace = clone.workspace, repoSlug = clone.repoSlug)) {
            LOG.info("Rejected a clone request for ${clone.workspace}/${clone.repoSlug}: already being cloned")
            reject(message = ALREADY_CLONING, request = request, context = context)
            return
        }
        LOG.info("Accepted a clone request for ${clone.workspace}/${clone.repoSlug}")
        sendJson(
            body = statusBody(status = STATUS_ACCEPTED, message = "Cloning ${clone.repoSlug} in IntelliJ."),
            request = request,
            context = context
        )
    }

    private fun reject(message: String, request: FullHttpRequest, context: ChannelHandlerContext) {
        sendJson(body = statusBody(status = STATUS_REJECTED, message = message), request = request, context = context)
    }

    private fun statusBody(status: String, message: String): String {
        val body = JsonObject()
        body.addProperty("status", status)
        body.addProperty("message", message)
        return body.toString()
    }

    private fun sendJson(body: String, request: FullHttpRequest, context: ChannelHandlerContext) {
        val httpResponse = response(JSON_CONTENT_TYPE, Unpooled.copiedBuffer(body, Charsets.UTF_8))
        sendResponse(request, context, httpResponse)
    }

    companion object {
        private val LOG = logger<DiffyCloneRepositoryRestService>()

        private const val SERVICE_NAME = "diffy/clone"
        private const val SERVICE_PATH = "/api/diffy/clone"
        private const val JSON_CONTENT_TYPE = "application/json"
        private const val STATUS_ACCEPTED = "accepted"
        private const val STATUS_REJECTED = "rejected"
        private const val PROCESSING_FAILED = "The request could not be processed."
        private const val FORBIDDEN_ORIGIN = "This browser extension is not allowed to clone repositories."
        private const val NO_PROJECTS_DIRECTORY = "No Projects Directory is set in Diffy."
        private const val ALREADY_CLONING = "This repository is already being cloned."
        private const val NANOS_PER_MILLI = 1_000_000L
    }
}
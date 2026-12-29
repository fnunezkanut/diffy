package com.github.fnunezkanut.bbcloud.workthread

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.BaseState
import com.intellij.openapi.components.RoamingType
import com.intellij.openapi.components.SimplePersistentStateComponent
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage
import com.intellij.openapi.components.service
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * The persisted list of Plan -> PR work threads, one JSON row per thread (see [WorkThreadRecordCodec]). The paths are
 * machine-specific, so settings sync never roams this file. Registered as an `applicationService` in `plugin.xml`.
 */
@State(
    name = "DiffyWorkThreads",
    storages = [Storage(value = "bbcloud-work-threads.xml", roamingType = RoamingType.DISABLED)]
)
class DiffyWorkThreadRegistryState : SimplePersistentStateComponent<DiffyWorkThreadRegistryState.State>(State()) {
    class State : BaseState() {
        var threads by list<String>()
    }

    private val mutableRevision = MutableStateFlow(0L)

    /** Increases after every write through [WorkThreadRegistry], so open Specy panels re-read their work thread. */
    val revision: StateFlow<Long> = mutableRevision.asStateFlow()

    fun markChanged() {
        mutableRevision.update { value -> value + 1 }
    }

    companion object {
        fun getInstance(): DiffyWorkThreadRegistryState {
            return ApplicationManager.getApplication().service()
        }
    }
}
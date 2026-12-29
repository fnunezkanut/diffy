package com.github.fnunezkanut.bbcloud.kiro

/**
 * A model that `kiro-cli` offers for new sessions. [effortLevels] lists the reasoning effort levels in the order
 * `kiro-cli` gives them, and is empty when the model has no effort setting.
 */
data class KiroCliModel(val id: String, val name: String, val description: String, val effortLevels: List<String>, val defaultEffort: String?)

/**
 * What a new `kiro-cli` session offers: its models and the model it starts on, and the default of memory reflection.
 * [memoryReflection] is null when this `kiro-cli` has no memory reflection option. [isFallback] is true when kiro-cli
 * sent no models in time and only `auto` is offered; the options are read again next time.
 */
data class KiroCliSessionOptions(val models: List<KiroCliModel>, val defaultModelId: String?, val memoryReflection: Boolean?, val isFallback: Boolean = false)

/** The state of reading [KiroCliSessionOptions] from `kiro-cli`. */
sealed interface KiroCliSessionOptionsState {
    data object Loading : KiroCliSessionOptionsState

    data class Loaded(val options: KiroCliSessionOptions) : KiroCliSessionOptionsState

    /** `kiro-cli` is not set up, could not be started, or did not answer. */
    data object Unavailable : KiroCliSessionOptionsState

    /** `kiro-cli` answered but does not run the v3 engine. */
    data object NeedsUpdate : KiroCliSessionOptionsState

    /** `kiro-cli` refused the session because it is not logged in to Kiro. */
    data object NotLoggedIn : KiroCliSessionOptionsState
}
package com.github.fnunezkanut.bbcloud.kiro

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/**
 * Reads [KiroCliSessionOptions] from the `configOptions` of an ACP `session/new` result or of a `session/update`
 * `config_option_update` (the same shape). The `model` option lists the models; each model's `_meta.kiro` says whether
 * it has an effort setting (`hasEffort`), its `effortLevels` and its `defaultEffortLevel`. The `memoryReflection`
 * option is `on` or `off`.
 */
internal object KiroCliSessionOptionsParser {
    /** kiro-cli's default model, which picks a model by task; the only model of [autoFallback]. */
    const val AUTO_MODEL_ID = "auto"

    private const val MODEL_OPTION_ID = "model"
    private const val MEMORY_REFLECTION_OPTION_ID = "memoryReflection"
    private const val ON = "on"
    private const val OFF = "off"

    /** Returns the options, or null when [result] has no model option with at least one model. */
    fun parse(result: JsonObject): KiroCliSessionOptions? {
        val configOptions = configOptionsOf(result = result)
        val modelOption = configOptions.firstOrNull { option -> option.string(key = "id") == MODEL_OPTION_ID } ?: return null
        val models = (modelOption["options"] as? JsonArray)
            ?.mapNotNull { element -> (element as? JsonObject)?.let { model -> parseModel(model = model) } }
            .orEmpty()
        if (models.isEmpty()) {
            return null
        }
        val currentModel = modelOption.string(key = "currentValue")
        return KiroCliSessionOptions(
            models = models,
            defaultModelId = currentModel?.takeIf { id -> models.any { model -> model.id == id } },
            memoryReflection = memoryReflectionOf(configOptions = configOptions)
        )
    }

    /**
     * The options used when kiro-cli sent no models in time: only [AUTO_MODEL_ID], with the memory reflection default
     * of [result] (null when [result] is null or has no such option).
     */
    fun autoFallback(result: JsonObject?): KiroCliSessionOptions {
        val configOptions = result?.let { value -> configOptionsOf(result = value) }.orEmpty()
        return KiroCliSessionOptions(
            models = listOf(
                KiroCliModel(id = AUTO_MODEL_ID, name = AUTO_MODEL_ID, description = "", effortLevels = emptyList(), defaultEffort = null)
            ),
            defaultModelId = AUTO_MODEL_ID,
            memoryReflection = memoryReflectionOf(configOptions = configOptions),
            isFallback = true
        )
    }

    private fun configOptionsOf(result: JsonObject): List<JsonObject> {
        return (result["configOptions"] as? JsonArray)?.mapNotNull { element -> element as? JsonObject }.orEmpty()
    }

    private fun memoryReflectionOf(configOptions: List<JsonObject>): Boolean? {
        val memoryOption = configOptions.firstOrNull { option -> option.string(key = "id") == MEMORY_REFLECTION_OPTION_ID }
        return memoryOption?.let { option -> parseOnOff(value = option.string(key = "currentValue")) }
    }

    private fun parseModel(model: JsonObject): KiroCliModel? {
        val id = model.string(key = "value")?.takeIf { value -> value.isNotBlank() } ?: return null
        val kiroMeta = ((model["_meta"] as? JsonObject)?.get("kiro") as? JsonObject)
        val hasEffort = (kiroMeta?.get("hasEffort") as? JsonPrimitive)?.booleanOrNull == true
        val effortLevels = if (hasEffort) {
            (kiroMeta.get("effortLevels") as? JsonArray)
                ?.mapNotNull { level -> (level as? JsonPrimitive)?.takeIf { primitive -> primitive.isString }?.content }
                ?.filter { level -> level.isNotBlank() }
                .orEmpty()
        } else {
            emptyList()
        }
        val defaultEffort = kiroMeta?.string(key = "defaultEffortLevel")?.takeIf { level -> level in effortLevels }
        return KiroCliModel(
            id = id,
            name = model.string(key = "name")?.takeIf { name -> name.isNotBlank() } ?: id,
            description = model.string(key = "description").orEmpty(),
            effortLevels = effortLevels,
            defaultEffort = defaultEffort
        )
    }

    private fun parseOnOff(value: String?): Boolean? {
        return when (value) {
            ON -> true
            OFF -> false
            else -> null
        }
    }

    private fun JsonObject.string(key: String): String? {
        val element: JsonElement = this[key] ?: return null
        return (element as? JsonPrimitive)?.takeIf { primitive -> primitive.isString }?.content
    }
}
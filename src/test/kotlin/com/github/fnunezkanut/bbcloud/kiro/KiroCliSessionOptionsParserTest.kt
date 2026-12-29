package com.github.fnunezkanut.bbcloud.kiro

import io.kotest.assertions.assertSoftly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("unit")
class KiroCliSessionOptionsParserTest {
    private fun result(json: String): JsonObject {
        return Json.parseToJsonElement(json).jsonObject
    }

    @Test
    fun `parse - should read models with their effort levels and the memory reflection default`() {
        // GIVEN
        val json =
            """
            {"sessionId":"sess_1","configOptions":[
              {"type":"select","id":"mode","currentValue":"vibe","options":[{"value":"vibe","name":"Default"}]},
              {"type":"select","id":"model","currentValue":"opus","options":[
                {"value":"auto","name":"auto","description":"Chosen by task","_meta":{"kiro":{"hasEffort":false}}},
                {"value":"opus","name":"opus","description":"Opus","_meta":{"kiro":{"hasEffort":true,
                  "effortLevels":["low","medium","high"],"defaultEffortLevel":"medium"}}}
              ]},
              {"type":"select","id":"memoryReflection","currentValue":"off","options":[{"value":"on"},{"value":"off"}]}
            ]}
            """.trimIndent()

        // WHEN
        val options = KiroCliSessionOptionsParser.parse(result = result(json = json))

        // THEN
        assertSoftly {
            options?.defaultModelId shouldBe "opus"
            options?.memoryReflection shouldBe false
            options?.models shouldBe listOf(
                KiroCliModel(id = "auto", name = "auto", description = "Chosen by task", effortLevels = emptyList(), defaultEffort = null),
                KiroCliModel(
                    id = "opus",
                    name = "opus",
                    description = "Opus",
                    effortLevels = listOf("low", "medium", "high"),
                    defaultEffort = "medium"
                )
            )
        }
    }

    @Test
    fun `parse - should drop an unknown default model or effort and report no memory option`() {
        // GIVEN
        val json =
            """
            {"configOptions":[
              {"id":"model","currentValue":"gone","options":[
                {"value":"opus","_meta":{"kiro":{"hasEffort":true,"effortLevels":["low"],"defaultEffortLevel":"max"}}}
              ]}
            ]}
            """.trimIndent()

        // WHEN
        val options = KiroCliSessionOptionsParser.parse(result = result(json = json))

        // THEN
        assertSoftly {
            options?.defaultModelId.shouldBeNull()
            options?.memoryReflection.shouldBeNull()
            options?.models?.single()?.name shouldBe "opus"
            options?.models?.single()?.defaultEffort.shouldBeNull()
        }
    }

    @Test
    fun `parse - should return null without a model option or models`() {
        // GIVEN
        val noModelOption = """{"configOptions":[{"id":"mode","options":[]}]}"""
        val noModels = """{"configOptions":[{"id":"model","options":[]}]}"""

        // WHEN
        val first = KiroCliSessionOptionsParser.parse(result = result(json = noModelOption))
        val second = KiroCliSessionOptionsParser.parse(result = result(json = noModels))

        // THEN
        assertSoftly {
            first.shouldBeNull()
            second.shouldBeNull()
        }
    }

    @Test
    fun `autoFallback - should offer only auto and keep the memory reflection default`() {
        // GIVEN
        val json =
            """
            {"sessionId":"sess_1","configOptions":[
              {"type":"select","id":"memoryReflection","currentValue":"off","options":[{"value":"on"},{"value":"off"}]}
            ]}
            """.trimIndent()

        // WHEN
        val fromResult = KiroCliSessionOptionsParser.autoFallback(result = result(json = json))
        val withoutResult = KiroCliSessionOptionsParser.autoFallback(result = null)

        // THEN
        assertSoftly {
            fromResult.models.map { model -> model.id } shouldBe listOf("auto")
            fromResult.models.single().effortLevels shouldBe emptyList()
            fromResult.defaultModelId shouldBe "auto"
            fromResult.memoryReflection shouldBe false
            fromResult.isFallback shouldBe true
            withoutResult.memoryReflection.shouldBeNull()
            withoutResult.isFallback shouldBe true
        }
    }
}
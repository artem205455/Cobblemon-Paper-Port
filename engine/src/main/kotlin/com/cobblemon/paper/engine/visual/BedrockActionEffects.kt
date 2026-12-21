package com.cobblemon.paper.engine.visual

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import java.util.Locale

/**
 * Parser for the original Cobblemon action effect timelines under
 * `data/cobblemon/action_effects`. Move and status visuals use these JSON
 * timelines to schedule particle effects and sounds at the same delays as the
 * client mod.
 */
object BedrockActionEffects {
    sealed interface Step {
        val condition: String?

        data class Pause(
            val seconds: String,
            override val condition: String? = null,
        ) : Step

        data class Animation(
            val animation: List<String>,
            val delay: String,
            override val condition: String? = null,
        ) : Step

        data class EntityParticles(
            val effect: String,
            val locators: List<String>,
            val targetLocators: List<String>,
            val entityCondition: String?,
            val delay: String,
            override val condition: String? = null,
        ) : Step

        data class EntitySound(
            val sound: String?,
            val delay: String,
            val entityCondition: String?,
            override val condition: String? = null,
        ) : Step

        data class EntityMolang(
            val expressions: List<String>,
            val delay: String,
            val entityCondition: String?,
            override val condition: String? = null,
        ) : Step

        data class Sequence(
            val keyframes: List<Step>,
            override val condition: String? = null,
        ) : Step

        data class Parallel(
            val keyframes: List<Step>,
            override val condition: String? = null,
        ) : Step

        data class Fork(
            val ifTrue: List<Step>,
            val ifFalse: List<Step>,
            override val condition: String? = null,
        ) : Step

        data class Run(
            val actionEffect: String?,
            val wait: Boolean,
            override val condition: String? = null,
        ) : Step

        data class Other(
            val delay: String = "0",
            override val condition: String? = null,
        ) : Step
    }

    data class Timeline(
        val steps: List<Step>,
        val condition: String? = null,
    ) {
        fun entityParticleEffects(): List<Step.EntityParticles> {
            val result = mutableListOf<Step.EntityParticles>()
            fun visit(step: Step) {
                when (step) {
                    is Step.EntityParticles -> result.add(step)
                    is Step.Sequence -> step.keyframes.forEach(::visit)
                    is Step.Parallel -> step.keyframes.forEach(::visit)
                    is Step.Fork -> {
                        step.ifTrue.forEach(::visit)
                        step.ifFalse.forEach(::visit)
                    }
                    else -> {}
                }
            }
            steps.forEach(::visit)
            return result
        }
    }

    fun parse(json: JsonObject): Timeline? {
        val timeline = json.get("timeline") ?: return null
        val condition = timelineCondition(json)
        val steps = when {
            timeline.isJsonArray -> timeline.asJsonArray.mapNotNull(::parseStep)
            timeline.isJsonObject -> listOfNotNull(parseStep(timeline))
            else -> return null
        }
        return Timeline(steps, condition)
    }

    private fun timelineCondition(json: JsonObject): String? =
        json.get("condition")?.exprString()?.takeIf { it.isNotBlank() }

    private fun parseSteps(element: JsonElement?): List<Step> {
        if (element == null || element.isJsonNull) return emptyList()
        if (element.isJsonArray) return element.asJsonArray.mapNotNull(::parseStep)
        return listOfNotNull(parseStep(element))
    }

    private fun parseStep(element: JsonElement): Step? {
        if (!element.isJsonObject) return null
        val json = element.asJsonObject
        val type = json.get("type")?.exprString()?.lowercase(Locale.ROOT) ?: return null
        val condition = json.get("condition")?.exprString()?.takeIf { it.isNotBlank() }
        val delay = json.get("delay")?.exprString() ?: "0"
        return when (type) {
            "pause" -> Step.Pause(
                seconds = json.get("pause")?.exprString() ?: "1",
                condition = condition,
            )
            "animation" -> Step.Animation(
                animation = stringList(json.get("animation"), default = listOf("physical")),
                delay = delay,
                condition = condition,
            )
            "entity_particles" -> Step.EntityParticles(
                effect = json.get("effect")?.exprString() ?: "",
                locators = stringList(json.get("locators"), default = listOf("target")),
                targetLocators = stringList(json.get("targetLocators"), default = emptyList()),
                entityCondition = json.get("entityCondition")?.exprString()?.takeIf { it.isNotBlank() }
                    ?: "q.entity.is_user",
                delay = delay,
                condition = condition,
            )
            "entity_sound" -> Step.EntitySound(
                sound = json.get("sound")?.exprString(),
                delay = delay,
                entityCondition = json.get("entityCondition")?.exprString()?.takeIf { it.isNotBlank() }
                    ?: "q.entity.is_user",
                condition = condition,
            )
            "entity_molang" -> Step.EntityMolang(
                expressions = stringList(json.get("expressions"), default = emptyList()),
                delay = delay,
                entityCondition = json.get("entityCondition")?.exprString()?.takeIf { it.isNotBlank() }
                    ?: "q.entity.is_user",
                condition = condition,
            )
            "sequence" -> Step.Sequence(
                keyframes = parseSteps(json.get("keyframes")),
                condition = condition,
            )
            "parallel" -> Step.Parallel(
                keyframes = parseSteps(json.get("keyframes")),
                condition = condition,
            )
            "fork" -> Step.Fork(
                ifTrue = parseSteps(json.get("ifTrue")),
                ifFalse = parseSteps(json.get("ifFalse")),
                condition = condition,
            )
            "run_action_effect" -> Step.Run(
                actionEffect = json.get("actionEffect")?.exprString(),
                wait = json.get("waitForActionEffect")?.exprBool() ?: true,
                condition = condition,
            )
            else -> Step.Other(delay = delay, condition = condition)
        }
    }

    private fun stringList(element: JsonElement?, default: List<String>): List<String> {
        if (element == null || element.isJsonNull) return default
        if (element.isJsonArray) {
            val values = element.asJsonArray.mapNotNull { it.exprString() }.filter { it.isNotBlank() }
            return values.ifEmpty { default }
        }
        return element.exprString()?.takeIf { it.isNotBlank() }?.let { listOf(it) } ?: default
    }

    private fun JsonElement?.exprString(): String? = when {
        this == null || isJsonNull -> null
        isJsonPrimitive -> asString
        else -> null
    }

    private fun JsonElement?.exprBool(): Boolean? {
        if (this == null || isJsonNull) return null
        if (!isJsonPrimitive) return null
        val primitive = asJsonPrimitive
        return when {
            primitive.isBoolean -> asBoolean
            primitive.isNumber -> asDouble > 0.5
            primitive.isString -> when (asString.trim().lowercase(Locale.ROOT)) {
                "true", "1" -> true
                "false", "0", "" -> false
                else -> null
            }
            else -> null
        }
    }
}

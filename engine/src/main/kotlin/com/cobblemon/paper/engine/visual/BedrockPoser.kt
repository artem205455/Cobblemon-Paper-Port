package com.cobblemon.paper.engine.visual

import com.google.gson.JsonElement
import com.google.gson.JsonObject

enum class PoseState {
    IDLE,
    WALK,
    RUN,
    SLEEP,
    ATTACK,
    FAINT,
}

data class PoserPose(
    val name: String,
    val poseTypes: Set<String>,
    val condition: String?,
    val animations: List<String>,
    val quirks: List<String>,
    val lookBones: List<String> = emptyList(),
)

/** Active animation clips, look-at bones and quirk clips selected by an original poser pose. */
data class PoseSelection(
    val clips: List<String>,
    val lookBones: List<String> = emptyList(),
    val quirkClips: List<String> = emptyList(),
)

/**
 * Original Cobblemon poser (animation controller) JSON under
 * `bedrock/pokemon/posers/...` (JSON files). Poses are selected by pose type,
 * name and Molang condition; `q.bedrock(...)`/`q.bedrock_primary(...)`
 * expressions are resolved to the original `animation.<species>.<name>` clips.
 */
class BedrockPoser(
    val rootBone: String?,
    val topAnimations: Map<String, List<String>>,
    val poses: List<PoserPose>,
) {
    fun clipsFor(state: PoseState, variables: Map<String, Double> = emptyMap()): List<String> =
        selectionFor(state, variables).clips

    /**
     * Selects the original pose clips and the bones driven by the original
     * `q.look('bone')` animation controller for a pose state.
     */
    fun selectionFor(state: PoseState, variables: Map<String, Double> = emptyMap()): PoseSelection {
        val vars = variables + defaultStateVariables(state)
        if (state == PoseState.ATTACK) {
            topAnimation("physical", vars)?.let {
                if (it.isNotEmpty()) {
                    return PoseSelection(it, lookBonesFor(PoseState.ATTACK, vars), quirksFor(PoseState.ATTACK, vars))
                }
            }
            topAnimation("special", vars)?.let {
                if (it.isNotEmpty()) {
                    return PoseSelection(it, lookBonesFor(PoseState.ATTACK, vars), quirksFor(PoseState.ATTACK, vars))
                }
            }
        }
        if (state == PoseState.FAINT) {
            topAnimation("faint", vars)?.let {
                if (it.isNotEmpty()) {
                    return PoseSelection(it, lookBonesFor(PoseState.FAINT, vars), quirksFor(PoseState.FAINT, vars))
                }
            }
        }
        var chosen = choosePose(state, vars)
        if (state == PoseState.RUN && chosen == null) {
            chosen = choosePose(PoseState.WALK, vars)
        }
        val clips = linkedSetOf<String>()
        val lookBones = linkedSetOf<String>()
        val quirks = linkedSetOf<String>()
        if (chosen != null) {
            clips.addAll(chosen.animations)
            lookBones.addAll(chosen.lookBones)
            quirks.addAll(chosen.quirks)
        }
        if (quirks.isEmpty()) {
            quirks.addAll(quirksFor(state, vars))
        }
        if (state == PoseState.ATTACK && clips.isEmpty()) {
            topAnimation("attack", vars)?.let(clips::addAll)
        }
        if (state == PoseState.FAINT && clips.isEmpty()) {
            clips.addAll(topAnimations.values.flatten().filter { it.contains("faint", ignoreCase = true) })
        }
        if (state == PoseState.SLEEP && clips.isEmpty()) {
            clips.addAll(topAnimations.values.flatten().filter { it.contains("sleep", ignoreCase = true) })
        }
        if (lookBones.isEmpty()) {
            lookBones.addAll(poses.flatMap { it.lookBones })
        }
        return PoseSelection(clips.toList(), lookBones.toList(), quirks.toList())
    }

    private fun quirksFor(state: PoseState, vars: Map<String, Double>): List<String> {
        val pose = choosePose(state, vars)
            ?: choosePose(PoseState.IDLE, vars)
            ?: return emptyList()
        return pose.quirks
    }

    private fun lookBonesFor(state: PoseState, vars: Map<String, Double>): List<String> {
        val pose = choosePose(state, vars) ?: return poses.flatMap { it.lookBones }.distinct()
        return pose.lookBones
    }

    fun allClipIds(): Set<String> {
        val result = linkedSetOf<String>()
        topAnimations.values.forEach(result::addAll)
        poses.forEach { pose ->
            result.addAll(pose.animations)
            result.addAll(pose.quirks)
        }
        return result
    }

    private fun choosePose(state: PoseState, vars: Map<String, Double>): PoserPose? {
        val preferredNames = when (state) {
            PoseState.IDLE -> listOf("standing", "idle", "ground_idle", "battle_idle")
            PoseState.WALK -> listOf("walking", "walk", "ground_walk")
            PoseState.RUN -> listOf("running", "run", "ground_run", "sprinting")
            PoseState.SLEEP -> listOf("sleep", "sleeping", "battle_sleep")
            PoseState.ATTACK -> listOf("attack", "physical", "special", "battle_attack")
            PoseState.FAINT -> listOf("faint", "fainted", "battle_faint")
        }
        val preferredTypes = when (state) {
            PoseState.IDLE -> setOf("STAND", "NONE", "PORTRAIT", "PROFILE")
            PoseState.WALK, PoseState.RUN -> setOf("WALK")
            PoseState.SLEEP -> setOf("SLEEP")
            else -> emptySet()
        }
        val matching = poses.filter { pose ->
            val condition = pose.condition
            condition.isNullOrBlank() || Molang.boolean(condition, vars)
        }
        matching.firstOrNull { pose ->
            pose.name.equals(state.name, ignoreCase = true) ||
                pose.name in preferredNames
        }?.let { return it }
        if (preferredTypes.isNotEmpty()) {
            matching.firstOrNull { pose ->
                pose.poseTypes.any { it.uppercase() in preferredTypes } &&
                    (state != PoseState.RUN || pose.name.contains("run", ignoreCase = true) ||
                        pose.condition?.contains("sprinting", ignoreCase = true) == true)
            }?.let { return it }
        }
        return matching.firstOrNull { pose ->
            pose.name.contains(state.name, ignoreCase = true)
        }
    }

    private fun topAnimation(key: String, vars: Map<String, Double>): List<String>? {
        val value = topAnimations[key] ?: return null
        return value
    }

    private fun defaultStateVariables(state: PoseState): Map<String, Double> = mapOf(
        "q.is_sprinting" to if (state == PoseState.RUN) 1.0 else 0.0,
        "query.is_sprinting" to if (state == PoseState.RUN) 1.0 else 0.0,
        "q.in_air" to 0.0,
        "query.in_air" to 0.0,
        "q.is_on_ground" to 1.0,
        "query.is_on_ground" to 1.0,
        "q.is_ridden" to if (state == PoseState.WALK || state == PoseState.RUN) 0.0 else 0.0,
        "query.is_ridden" to 0.0,
        "q.ground_speed" to if (state == PoseState.RUN) 0.4 else if (state == PoseState.WALK) 0.15 else 0.0,
        "query.ground_speed" to if (state == PoseState.RUN) 0.4 else if (state == PoseState.WALK) 0.15 else 0.0,
        "q.vertical_speed" to 0.0,
        "query.vertical_speed" to 0.0,
        "q.is_sleeping" to if (state == PoseState.SLEEP) 1.0 else 0.0,
        "query.is_sleeping" to if (state == PoseState.SLEEP) 1.0 else 0.0,
    )

    companion object {
        private const val PREFIX = "q.bedrock"
        private val CALL = Regex(
            """q\.bedrock(?:_stateful|_primary|_quirk|_primary_quirk)?\s*\(\s*['"]([^'"]+)['"]\s*,\s*['"]([^'"]+)['"]""",
            RegexOption.IGNORE_CASE,
        )
        private val LOOK = Regex(
            """q(?:uery)?\.look\s*\(\s*['"]([^'"]+)['"]\s*\)""",
            RegexOption.IGNORE_CASE,
        )

        private fun lookBones(expression: String?): List<String> {
            if (expression.isNullOrBlank()) return emptyList()
            return LOOK.findAll(expression).map { it.groupValues[1].trim() }.distinct().toList()
        }

        fun parse(json: JsonObject): BedrockPoser {
            val rootBone = json.string("rootBone")
            val topAnimations = linkedMapOf<String, List<String>>()
            val animationsObj = json.get("animations")?.takeIf { it.isJsonObject }?.asJsonObject
            if (animationsObj != null) {
                for ((key, value) in animationsObj.entrySet()) {
                    val clips = when {
                        value.isJsonPrimitive && value.asJsonPrimitive.isString ->
                            resolveExpression(value.asString)
                        value.isJsonArray -> value.asJsonArray.flatMap { element ->
                            if (element.isJsonPrimitive && element.asJsonPrimitive.isString) {
                                resolveExpression(element.asString)
                            } else {
                                emptyList()
                            }
                        }
                        value.isJsonObject -> value.asJsonObject.get("animation")
                            ?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }
                            ?.let { resolveExpression(it.asString) }
                            ?: emptyList()
                        else -> emptyList()
                    }
                    if (clips.isNotEmpty()) topAnimations[key] = clips
                }
            }
            val poses = mutableListOf<PoserPose>()
            val posesObj = json.get("poses")?.takeIf { it.isJsonObject }?.asJsonObject
            if (posesObj != null) {
                for ((name, value) in posesObj.entrySet()) {
                    if (!value.isJsonObject) continue
                    val obj = value.asJsonObject
                    val poseTypes = obj.get("poseTypes")?.takeIf { it.isJsonArray }?.asJsonArray
                        ?.mapNotNull { e -> if (e.isJsonPrimitive && e.asJsonPrimitive.isString) e.asString else null }
                        ?.toSet() ?: emptySet()
                    val animations = mutableListOf<String>()
                    val poseAnimations = obj.get("animations")?.takeIf { it.isJsonArray }?.asJsonArray
                    val look = linkedSetOf<String>()
                    if (poseAnimations != null) {
                        for (element in poseAnimations) {
                            if (element.isJsonPrimitive && element.asJsonPrimitive.isString) {
                                val expression = element.asString
                                look.addAll(lookBones(expression))
                                animations.addAll(resolveExpression(expression))
                            } else if (element.isJsonObject) {
                                val animObj = element.asJsonObject
                                animObj.get("animation")?.takeIf {
                                    it.isJsonPrimitive && it.asJsonPrimitive.isString
                                }?.let { animations.addAll(resolveExpression(it.asString)) }
                                animObj.get("condition")?.takeIf {
                                    it.isJsonPrimitive && it.asJsonPrimitive.isString
                                }?.let { look.addAll(lookBones(it.asString)) }
                            }
                        }
                    }
                    val quirks = mutableListOf<String>()
                    val poseQuirks = obj.get("quirks")?.takeIf { it.isJsonArray }?.asJsonArray
                    if (poseQuirks != null) {
                        for (element in poseQuirks) {
                            if (element.isJsonPrimitive && element.asJsonPrimitive.isString) {
                                quirks.addAll(resolveExpression(element.asString))
                            }
                        }
                    }
                    poses.add(
                        PoserPose(
                            name = name,
                            poseTypes = poseTypes,
                            condition = obj.string("condition"),
                            animations = animations.distinct(),
                            quirks = quirks.distinct(),
                            lookBones = look.distinct(),
                        )
                    )
                }
            }
            return BedrockPoser(rootBone, topAnimations, poses)
        }

        fun resolveExpression(expression: String): List<String> {
            if (!expression.contains(PREFIX, ignoreCase = true)) return emptyList()
            return CALL.findAll(expression).map { match ->
                val species = match.groupValues[1].trim().lowercase()
                val animation = match.groupValues[2].trim().lowercase()
                "animation.$species.$animation"
            }.distinct().toList()
        }
    }
}

private fun JsonObject.string(name: String): String? {
    val element: JsonElement = get(name) ?: return null
    return if (element.isJsonPrimitive && element.asJsonPrimitive.isString) element.asString else null
}

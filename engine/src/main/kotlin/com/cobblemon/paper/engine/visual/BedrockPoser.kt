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
    SWIM,
    FLOAT,
    FLY,
    HOVER,
}

data class PoserPose(
    val name: String,
    val poseTypes: Set<String>,
    val condition: String?,
    val animations: List<String>,
    val quirks: List<String>,
    val lookBones: List<String> = emptyList(),
    /** Pose-specific named animation expressions (for example `cry`). */
    val namedAnimations: Map<String, List<String>> = emptyMap(),
    /** Additional Molang conditions (the `conditions` array, ORed together). */
    val conditions: List<String> = emptyList(),
    /** Original pose boolean requirements (`isTouchingWater`, `isBattle`, ...). */
    val requirements: Map<String, Boolean> = emptyMap(),
)

/** Active animation clips, look-at bones and quirk clips selected by an original poser pose. */
data class PoseSelection(
    val clips: List<String>,
    val lookBones: List<String> = emptyList(),
    val quirkClips: List<String> = emptyList(),
    val namedAnimations: Map<String, List<String>> = emptyMap(),
)

/**
 * Original Cobblemon poser (animation controller) JSON under
 * `bedrock/pokemon/posers/...` (JSON files). Poses are selected by pose type,
 * name, original `isBattle`/`isTouchingWater`/... flags and Molang
 * conditions; `q.bedrock(...)`/`q.bedrock_primary(...)` expressions are
 * resolved to the original `animation.<species>.<name>` clips.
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
        val vars = defaultStateVariables(state) + variables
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
        return PoseSelection(
            clips = clips.toList(),
            lookBones = lookBones.toList(),
            quirkClips = quirks.toList(),
            namedAnimations = chosen?.namedAnimations ?: emptyMap(),
        )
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
            pose.namedAnimations.values.forEach(result::addAll)
        }
        return result
    }

    private fun choosePose(state: PoseState, vars: Map<String, Double>): PoserPose? {
        val preferredNames = when (state) {
            PoseState.IDLE -> listOf(
                "standing", "idle", "ground_idle", "battle_idle", "battle-standing", "battle_standing",
            )
            PoseState.WALK -> listOf("walking", "walk", "ground_walk")
            PoseState.RUN -> listOf("running", "run", "ground_run", "sprinting")
            PoseState.SWIM -> listOf(
                "surface-swim", "surface_swim", "swim", "swimming", "water_swim", "water_idle",
            )
            PoseState.FLOAT -> listOf(
                "surface-float", "surface_float", "float", "floating", "water_float",
            )
            PoseState.FLY -> listOf("fly", "flying", "air_fly", "flight")
            PoseState.HOVER -> listOf("hover", "hovering", "air_hover")
            PoseState.SLEEP -> listOf("sleep", "sleeping", "battle_sleep")
            PoseState.ATTACK -> listOf("attack", "physical", "special", "battle_attack", "battle-attack")
            PoseState.FAINT -> listOf("faint", "fainted", "battle_faint", "battle-faint")
        }
        val preferredTypes = when (state) {
            PoseState.IDLE -> setOf("STAND", "NONE", "PORTRAIT", "PROFILE")
            PoseState.WALK, PoseState.RUN -> setOf("WALK")
            PoseState.SWIM -> setOf("SWIM")
            PoseState.FLOAT -> setOf("FLOAT")
            PoseState.FLY -> setOf("FLY")
            PoseState.HOVER -> setOf("HOVER")
            PoseState.SLEEP -> setOf("SLEEP")
            else -> emptySet()
        }
        val matching = poses.filter { pose -> poseMatches(pose, vars) }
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

    private fun poseMatches(pose: PoserPose, vars: Map<String, Double>): Boolean {
        if (!pose.condition.isNullOrBlank() && !Molang.boolean(pose.condition, vars)) return false
        if (pose.conditions.isNotEmpty() && pose.conditions.none { Molang.boolean(it, vars) }) return false
        for ((key, expected) in pose.requirements) {
            val actual = when (key) {
                "isTouchingWater" -> variable(vars, "q.is_touching_water") > 0.5
                "isInWaterOrRain" -> variable(vars, "q.is_in_water_or_rain") > 0.5
                "isUnderWater" -> variable(vars, "q.is_underwater") > 0.5
                "isStandingOnSand" -> variable(vars, "q.is_standing_on_sand") > 0.5
                "isStandingOnRedSand" -> variable(vars, "q.is_standing_on_red_sand") > 0.5
                "isStandingOnSandOrRedSand" -> variable(vars, "q.is_standing_on_sand_or_red_sand") > 0.5
                "isDusk" -> variable(vars, "q.is_dusk") > 0.5
                "isBattle" -> variable(vars, "q.is_battle") > 0.5
                else -> true
            }
            if (actual != expected) return false
        }
        return true
    }

    private fun variable(vars: Map<String, Double>, key: String): Double {
        vars[key]?.let { return it }
        if (key.startsWith("q.")) {
            vars["query." + key.removePrefix("q.")]?.let { return it }
        }
        return 0.0
    }

    private fun topAnimation(key: String, vars: Map<String, Double>): List<String>? {
        val value = topAnimations[key] ?: return null
        return value
    }

    private fun defaultStateVariables(state: PoseState): Map<String, Double> {
        val moving = state == PoseState.WALK || state == PoseState.RUN ||
            state == PoseState.SWIM || state == PoseState.FLY
        val inWater = state == PoseState.SWIM || state == PoseState.FLOAT
        val flying = state == PoseState.FLY || state == PoseState.HOVER
        val onGround = !inWater && !flying
        val groundSpeed = when (state) {
            PoseState.RUN -> 0.4
            PoseState.WALK, PoseState.SWIM -> 0.15
            PoseState.FLY -> 0.35
            else -> 0.0
        }
        val values = linkedMapOf<String, Double>()
        fun put(name: String, value: Double) {
            values["q.$name"] = value
            values["query.$name"] = value
        }
        put("is_sprinting", if (state == PoseState.RUN) 1.0 else 0.0)
        put("in_air", if (flying) 1.0 else 0.0)
        put("is_on_ground", if (onGround) 1.0 else 0.0)
        put("is_ridden", 0.0)
        put("ground_speed", groundSpeed)
        put("vertical_speed", 0.0)
        put("is_sleeping", if (state == PoseState.SLEEP) 1.0 else 0.0)
        put("is_touching_water", if (inWater) 1.0 else 0.0)
        put("is_in_water", if (inWater) 1.0 else 0.0)
        put("is_underwater", 0.0)
        put("is_swimming", if (state == PoseState.SWIM) 1.0 else 0.0)
        put("is_flying", if (flying) 1.0 else 0.0)
        put("is_in_water_or_rain", if (inWater) 1.0 else 0.0)
        put("is_battle", 0.0)
        put("is_dusk", 0.0)
        put("is_standing_on_sand", 0.0)
        put("is_standing_on_red_sand", 0.0)
        put("is_standing_on_sand_or_red_sand", 0.0)
        if (moving && !inWater && !flying) {
            // Ground movement speed is already above; kept explicit for clarity.
        }
        return values
    }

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
        private val REQUIREMENT_KEYS = listOf(
            "isTouchingWater",
            "isInWaterOrRain",
            "isUnderWater",
            "isStandingOnRedSand",
            "isStandingOnSand",
            "isStandingOnSandOrRedSand",
            "isDusk",
            "isBattle",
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
                    val namedAnimations = linkedMapOf<String, List<String>>()
                    val namedObj = obj.get("namedAnimations")?.takeIf { it.isJsonObject }?.asJsonObject
                    if (namedObj != null) {
                        for ((key, namedValue) in namedObj.entrySet()) {
                            val clips = when {
                                namedValue.isJsonPrimitive && namedValue.asJsonPrimitive.isString ->
                                    resolveExpression(namedValue.asString)
                                namedValue.isJsonArray -> namedValue.asJsonArray.flatMap { element ->
                                    if (element.isJsonPrimitive && element.asJsonPrimitive.isString) {
                                        resolveExpression(element.asString)
                                    } else {
                                        emptyList()
                                    }
                                }
                                else -> emptyList()
                            }
                            if (clips.isNotEmpty()) namedAnimations[key] = clips
                        }
                    }
                    val conditions = mutableListOf<String>()
                    val conditionsJson = obj.get("conditions")?.takeIf { it.isJsonArray }?.asJsonArray
                    if (conditionsJson != null) {
                        for (element in conditionsJson) {
                            if (element.isJsonPrimitive && element.asJsonPrimitive.isString) {
                                conditions.add(element.asString)
                            }
                        }
                    }
                    val requirements = linkedMapOf<String, Boolean>()
                    for (key in REQUIREMENT_KEYS) {
                        obj.bool(key)?.let { requirements[key] = it }
                    }
                    poses.add(
                        PoserPose(
                            name = name,
                            poseTypes = poseTypes,
                            condition = obj.string("condition"),
                            animations = animations.distinct(),
                            quirks = quirks.distinct(),
                            lookBones = look.distinct(),
                            namedAnimations = namedAnimations,
                            conditions = conditions,
                            requirements = requirements,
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

private fun JsonObject.bool(name: String): Boolean? {
    val element: JsonElement = get(name) ?: return null
    if (!element.isJsonPrimitive) return null
    val primitive = element.asJsonPrimitive
    return when {
        primitive.isBoolean -> primitive.asBoolean
        primitive.isString -> primitive.asString.trim().lowercase() == "true"
        primitive.isNumber -> primitive.asInt > 0
        else -> null
    }
}

package com.cobblemon.paper.engine.visual

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject

data class BonePose(
    val rotation: DoubleArray = doubleArrayOf(0.0, 0.0, 0.0),
    val position: DoubleArray = doubleArrayOf(0.0, 0.0, 0.0),
    val scale: DoubleArray = doubleArrayOf(1.0, 1.0, 1.0),
)

data class AnimationClip(
    val name: String,
    val loop: Boolean,
    val length: Double,
    val bones: Map<String, BoneChannels>,
)

data class BoneChannels(
    val rotation: AnimationChannel? = null,
    val position: AnimationChannel? = null,
    val scale: AnimationChannel? = null,
)

data class AnimationChannel(
    val constant: List<ChannelValue>? = null,
    val keyframes: List<AnimationKeyframe> = emptyList(),
)

data class AnimationKeyframe(
    val time: Double,
    val pre: List<ChannelValue>,
    val post: List<ChannelValue>,
    val lerpMode: String = "linear",
)

sealed interface ChannelValue {
    data class Constant(val value: Double) : ChannelValue
    data class Expression(val source: String) : ChannelValue
}

/**
 * Parser and sampler for the original Cobblemon bedrock animation JSON
 * under `bedrock/pokemon/animations/...` (`.animation.json` files). All original clip
 * names and bone channels are preserved; numeric channels contain Molang
 * expressions evaluated with [Molang] at the current animation time.
 */
object BedrockAnimation {
    fun parse(json: JsonObject): Map<String, AnimationClip> {
        val animations = json.get("animations")?.takeIf { it.isJsonObject }?.asJsonObject
            ?: return emptyMap()
        val result = linkedMapOf<String, AnimationClip>()
        for ((name, element) in animations.entrySet()) {
            if (!element.isJsonObject) continue
            val obj = element.asJsonObject
            val loop = obj.bool("loop") ?: false
            val length = obj.number("animation_length") ?: 0.0
            val bones = linkedMapOf<String, BoneChannels>()
            val bonesObj = obj.get("bones")?.takeIf { it.isJsonObject }?.asJsonObject
            if (bonesObj != null) {
                for ((boneName, boneElement) in bonesObj.entrySet()) {
                    if (!boneElement.isJsonObject) continue
                    val boneObj = boneElement.asJsonObject
                    val channels = BoneChannels(
                        rotation = parseChannel(boneObj.get("rotation"), 0.0),
                        position = parseChannel(boneObj.get("position"), 0.0),
                        scale = parseChannel(boneObj.get("scale"), 1.0),
                    )
                    if (channels.rotation != null || channels.position != null || channels.scale != null) {
                        bones[boneName] = channels
                    }
                }
            }
            result[name] = AnimationClip(name, loop, length.coerceAtLeast(0.0), bones)
        }
        return result
    }

    fun sample(
        clip: AnimationClip,
        seconds: Double,
        variables: Map<String, Double> = emptyMap(),
    ): Map<String, BonePose> {
        val time = when {
            clip.loop && clip.length > 0.0 -> ((seconds % clip.length) + clip.length) % clip.length
            clip.length > 0.0 -> seconds.coerceIn(0.0, clip.length)
            else -> seconds.coerceAtLeast(0.0)
        }
        val vars = variables + mapOf(
            "q.anim_time" to time,
            "query.anim_time" to time,
        )
        val poses = linkedMapOf<String, BonePose>()
        for ((boneName, channels) in clip.bones) {
            poses[boneName] = BonePose(
                rotation = evaluateChannel(channels.rotation, time, vars, doubleArrayOf(0.0, 0.0, 0.0)),
                position = evaluateChannel(channels.position, time, vars, doubleArrayOf(0.0, 0.0, 0.0)),
                scale = evaluateChannel(channels.scale, time, vars, doubleArrayOf(1.0, 1.0, 1.0)),
            )
        }
        return poses
    }

    /**
     * Samples several original clips on the same timeline and combines them the
     * way the original model applies active animations: rotations and positions
     * add, scales multiply. This is used for a pose clip plus its quirks.
     */
    fun sampleAll(
        clips: List<AnimationClip>,
        seconds: Double,
        variables: Map<String, Double> = emptyMap(),
    ): Map<String, BonePose> = sampleEach(clips.map { it to seconds }, variables)

    /**
     * Samples clips that have their own local timeline (for example a looping
     * pose clip plus an independently started original quirk clip).
     */
    fun sampleEach(
        clips: List<Pair<AnimationClip, Double>>,
        variables: Map<String, Double> = emptyMap(),
    ): Map<String, BonePose> {
        val result = linkedMapOf<String, MutableBonePose>()
        for ((clip, time) in clips) {
            for ((bone, pose) in sample(clip, time, variables)) {
                val target = result.getOrPut(bone) { MutableBonePose() }
                for (axis in 0..2) {
                    target.rotation[axis] += pose.rotation[axis]
                    target.position[axis] += pose.position[axis]
                    target.scale[axis] *= pose.scale[axis]
                }
            }
        }
        return result.mapValues { (_, pose) ->
            BonePose(pose.rotation.copyOf(), pose.position.copyOf(), pose.scale.copyOf())
        }
    }

    private class MutableBonePose(
        val rotation: DoubleArray = doubleArrayOf(0.0, 0.0, 0.0),
        val position: DoubleArray = doubleArrayOf(0.0, 0.0, 0.0),
        val scale: DoubleArray = doubleArrayOf(1.0, 1.0, 1.0),
    )

    private fun parseChannel(element: JsonElement?, defaultValue: Double): AnimationChannel? {
        if (element == null || element.isJsonNull) return null
        if (element.isJsonPrimitive) {
            val value = when {
                element.asJsonPrimitive.isNumber -> ChannelValue.Constant(element.asDouble)
                element.asJsonPrimitive.isString -> ChannelValue.Expression(element.asString)
                else -> ChannelValue.Constant(defaultValue)
            }
            return AnimationChannel(constant = List(3) { value })
        }
        if (element.isJsonArray) {
            return AnimationChannel(constant = parseValueArray(element.asJsonArray, defaultValue))
        }
        if (element.isJsonObject) {
            val keyframes = mutableListOf<AnimationKeyframe>()
            for ((key, value) in element.asJsonObject.entrySet()) {
                val time = key.toDoubleOrNull() ?: continue
                if (value.isJsonArray) {
                    val array = parseValueArray(value.asJsonArray, defaultValue)
                    keyframes.add(AnimationKeyframe(time, array, array))
                } else if (value.isJsonPrimitive) {
                    val single = when {
                        value.asJsonPrimitive.isNumber -> ChannelValue.Constant(value.asDouble)
                        value.asJsonPrimitive.isString -> ChannelValue.Expression(value.asString)
                        else -> ChannelValue.Constant(defaultValue)
                    }
                    val array = List(3) { single }
                    keyframes.add(AnimationKeyframe(time, array, array))
                } else if (value.isJsonObject) {
                    val obj = value.asJsonObject
                    val pre = obj.get("pre")?.takeIf { it.isJsonArray }
                        ?.let { parseValueArray(it.asJsonArray, defaultValue) }
                    val post = obj.get("post")?.takeIf { it.isJsonArray }
                        ?.let { parseValueArray(it.asJsonArray, defaultValue) }
                    val values = post ?: pre ?: continue
                    keyframes.add(
                        AnimationKeyframe(
                            time = time,
                            pre = pre ?: values,
                            post = post ?: values,
                            lerpMode = obj.string("lerp_mode") ?: "linear",
                        )
                    )
                }
            }
            keyframes.sortBy { it.time }
            return if (keyframes.isEmpty()) null else AnimationChannel(keyframes = keyframes)
        }
        return null
    }

    private fun parseValueArray(array: JsonArray, defaultValue: Double): List<ChannelValue> =
        List(3) { index ->
            val element = if (index < array.size()) array.get(index) else null
            when {
                element == null || element.isJsonNull ->
                    ChannelValue.Constant(defaultValue)
                element.isJsonPrimitive && element.asJsonPrimitive.isNumber ->
                    ChannelValue.Constant(element.asDouble)
                element.isJsonPrimitive && element.asJsonPrimitive.isString ->
                    ChannelValue.Expression(element.asString)
                else -> ChannelValue.Constant(defaultValue)
            }
        }

    private fun evaluateChannel(
        channel: AnimationChannel?,
        time: Double,
        variables: Map<String, Double>,
        fallback: DoubleArray,
    ): DoubleArray {
        if (channel == null) return fallback
        channel.constant?.let { return evaluateValues(it, variables, fallback) }
        val frames = channel.keyframes
        if (frames.isEmpty()) return fallback
        if (time <= frames.first().time) return evaluateValues(frames.first().pre, variables, fallback)
        if (time >= frames.last().time) return evaluateValues(frames.last().post, variables, fallback)
        var index = 0
        while (index + 1 < frames.size && frames[index + 1].time <= time) index++
        val from = frames[index]
        val to = frames[index + 1]
        val fromValues = evaluateValues(from.post, variables, fallback)
        if (from.lerpMode == "step") return fromValues
        val toValues = evaluateValues(to.pre, variables, fallback)
        val span = (to.time - from.time).coerceAtLeast(1e-9)
        val t = ((time - from.time) / span).coerceIn(0.0, 1.0)
        return DoubleArray(3) { i -> fromValues[i] + (toValues[i] - fromValues[i]) * t }
    }

    private fun evaluateValues(
        values: List<ChannelValue>,
        variables: Map<String, Double>,
        fallback: DoubleArray,
    ): DoubleArray = DoubleArray(3) { index ->
        when (val value = values.getOrNull(index)) {
            null -> fallback[index]
            is ChannelValue.Constant -> value.value
            is ChannelValue.Expression -> Molang.eval(value.source, variables)
        }
    }

    private fun JsonObject.bool(name: String): Boolean? {
        val element = get(name) ?: return null
        return if (element.isJsonPrimitive && element.asJsonPrimitive.isBoolean) element.asBoolean else null
    }

    private fun JsonObject.number(name: String): Double? {
        val element = get(name) ?: return null
        return if (element.isJsonPrimitive && element.asJsonPrimitive.isNumber) element.asDouble else null
    }

    private fun JsonObject.string(name: String): String? {
        val element = get(name) ?: return null
        return if (element.isJsonPrimitive && element.asJsonPrimitive.isString) element.asString else null
    }
}

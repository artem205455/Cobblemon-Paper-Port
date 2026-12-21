package com.cobblemon.paper.engine.visual

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import java.util.Locale
import java.util.Random
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Parser and server-side evaluation model for the original Cobblemon Snowstorm
 * particle effects under `assets/cobblemon/bedrock/particles`.
 *
 * Every expression is kept as raw Molang text and evaluated with [Molang]. The
 * JSON component names follow the original [SnowstormParticleReader] so a
 * component supported by the client mod has the same meaning here.
 */
object SnowstormParticles {
    const val NAMESPACE = "cobblemon"
    const val DEFAULT_TEXTURE_WIDTH = 128
    const val DEFAULT_TEXTURE_HEIGHT = 128
    const val FALLBACK_TEXTURE = "cobblemon:particle/vanilla/generic"
    const val VANILLA_WHITE_WOOL = "minecraft:block/white_wool"
    private val MAX_FLIPBOOK_FRAMES = 64

    enum class Material { ALPHA, OPAQUE, BLEND, ADD }
    enum class Attachment { POSITION, ROTATION, SCALE }
    enum class CameraMode {
        ROTATE_XYZ, ROTATE_Y, LOOKAT_XYZ, LOOKAT_Y, LOOKAT_DIRECTION,
        DIRECTION_X, DIRECTION_Y, DIRECTION_Z,
        EMITTER_TRANSFORM_XY, EMITTER_TRANSFORM_XZ, EMITTER_TRANSFORM_YZ,
    }
    enum class RateMode { INSTANT, STEADY }
    enum class LifetimeMode { ONCE, LOOPING, EXPRESSION }
    enum class EmitterAction { NOTHING, GO, STOP, RESET }
    enum class DirectionMode { INWARDS, OUTWARDS, CUSTOM }
    enum class MotionMode { STATIC, DYNAMIC, PARAMETRIC }
    enum class ShapeType { POINT, SPHERE, DISC, BOX, ENTITY_BOUNDING_BOX }
    enum class CurveType { LINEAR, BEZIER, CATMULL_ROM, BEZIER_CHAIN }
    enum class UVMode { STATIC, ANIMATED }
    enum class TintMode { EXPRESSION, GRADIENT }

    data class VecExpr(val x: String, val y: String, val z: String) {
        fun resolve(variables: Map<String, Double>, random: Random?): DoubleArray = doubleArrayOf(
            Molang.tryEval(x, variables, random),
            Molang.tryEval(y, variables, random),
            Molang.tryEval(z, variables, random),
        )

        companion object {
            val ZERO = VecExpr("0", "0", "0")
        }
    }

    data class DirectionSpec(
        val mode: DirectionMode,
        val custom: VecExpr? = null,
    )

    data class Curve(
        val name: String,
        val type: CurveType,
        val input: String,
        val horizontalRange: String,
        val nodes: List<Double> = emptyList(),
        val v0: Double = 0.0,
        val v1: Double = 0.0,
        val v2: Double = 0.0,
        val v3: Double = 0.0,
        val chainNodes: Map<Double, ChainNode> = emptyMap(),
    ) {
        data class ChainNode(val value: Double, val slope: Double)

        fun resolve(variables: Map<String, Double>, random: Random?): Double {
            val inputValue = Molang.tryEval(input, variables, random)
            return when (type) {
                CurveType.LINEAR -> {
                    if (nodes.size < 2) {
                        nodes.firstOrNull() ?: 0.0
                    } else {
                        val range = Molang.tryEval(horizontalRange, variables, random)
                            .let { if (abs(it) < 1e-9) 1.0 else it }
                        val spaceBetweenNodes = range / (nodes.size - 1)
                        if (abs(spaceBetweenNodes) < 1e-9) return nodes.first()
                        val rangeIndex = floor(inputValue / spaceBetweenNodes).toInt()
                        when {
                            rangeIndex < 0 -> nodes.first()
                            rangeIndex + 1 >= nodes.size -> nodes.last()
                            else -> {
                                val leftNode = nodes[rangeIndex]
                                val rightNode = nodes[rangeIndex + 1]
                                val t = (inputValue % spaceBetweenNodes) / spaceBetweenNodes
                                leftNode + (rightNode - leftNode) * t
                            }
                        }
                    }
                }
                CurveType.CATMULL_ROM -> {
                    if (nodes.size < 4) {
                        nodes.firstOrNull() ?: 0.0
                    } else {
                        val range = Molang.tryEval(horizontalRange, variables, random)
                            .let { if (abs(it) < 1e-9) 1.0 else it }
                        val segments = nodes.size - 3
                        val position = (inputValue / range) * segments
                        val pso = (position + 1) / (segments + 2)
                        catmullRom(nodes, pso)
                    }
                }
                CurveType.BEZIER -> {
                    val range = Molang.tryEval(horizontalRange, variables, random)
                        .let { if (abs(it) < 1e-9) 1.0 else it }
                    val position = inputValue / range
                    cubicBezier(v0, v1, v2, v3, position)
                }
                CurveType.BEZIER_CHAIN -> {
                    if (chainNodes.size < 2) {
                        chainNodes.values.firstOrNull()?.value ?: 0.0
                    } else {
                        val position = inputValue.coerceIn(0.0, 1.0)
                        val sorted = chainNodes.entries.sortedBy { it.key }
                        var pairIndex = 0
                        for (i in 1 until sorted.size) {
                            if (position >= sorted[i - 1].key) pairIndex = i - 1
                        }
                        pairIndex = pairIndex.coerceIn(0, sorted.size - 2)
                        val start = sorted[pairIndex]
                        val end = sorted[pairIndex + 1]
                        val span = (end.key - start.key).let { if (abs(it) < 1e-9) 1.0 else it }
                        val t = (position - start.key) / span
                        val n1 = start.value.value
                        val n2 = start.value.value + start.value.slope / 3.0
                        val n3 = end.value.value - end.value.slope / 3.0
                        val n4 = end.value.value
                        cubicBezier(n1, n2, n3, n4, t)
                    }
                }
            }
        }

        fun apply(variables: MutableMap<String, Double>, random: Random?) {
            val key = name
            val value = resolve(variables, random)
            variables[key] = value
            if (key.startsWith("variable.")) {
                variables["v." + key.removePrefix("variable.")] = value
                variables[key.removePrefix("variable.")] = value
            } else if (key.startsWith("v.")) {
                variables["variable." + key.removePrefix("v.")] = value
                variables[key.removePrefix("v.")] = value
            } else {
                variables["variable.$key"] = value
                variables["v.$key"] = value
            }
        }

        private fun catmullRom(points: List<Double>, t: Double): Double {
            val p = (points.size - 1) * t
            val intPoint = floor(p).toInt()
            val weight = p - intPoint
            val p0 = points[if (intPoint <= 0) 0 else intPoint - 1]
            val p1 = points[if (intPoint < 0) 0 else min(intPoint, points.size - 1)]
            val p2 = points[if (intPoint > points.size - 2) points.size - 1 else intPoint + 1]
            val p3 = points[if (intPoint > points.size - 3) points.size - 1 else intPoint + 2]
            val v0 = (p2 - p0) * 0.5
            val v1 = (p3 - p1) * 0.5
            val t2 = weight * weight
            val t3 = weight * t2
            return (2 * p1 - 2 * p2 + v0 + v1) * t3 +
                (-3 * p1 + 3 * p2 - 2 * v0 - v1) * t2 + v0 * weight + p1
        }

        private fun cubicBezier(a0: Double, a1: Double, a2: Double, a3: Double, t: Double): Double {
            val k = 1.0 - t
            return k * k * k * a0 + 3 * k * k * t * a1 + 3 * k * t * t * a2 + t * t * t * a3
        }
    }

    data class Shape(
        val type: ShapeType,
        val offset: VecExpr = VecExpr.ZERO,
        val radius: String = "0",
        val normal: VecExpr = VecExpr("0", "1", "0"),
        val halfDimensions: VecExpr = VecExpr("0", "0", "0"),
        val surfaceOnly: Boolean = false,
        val attachments: Map<Attachment, Boolean> = emptyMap(),
        val direction: DirectionSpec = DirectionSpec(DirectionMode.OUTWARDS),
    ) {
        fun attachment(value: Attachment, default: Boolean): Boolean = attachments[value] ?: default

        fun center(variables: Map<String, Double>, random: Random?): DoubleArray {
            val resolved = offset.resolve(variables, random)
            return doubleArrayOf(-resolved[0], resolved[1], resolved[2])
        }

        fun sample(
            variables: Map<String, Double>,
            random: Random?,
            entityWidth: Double = 1.0,
            entityHeight: Double = 1.0,
        ): DoubleArray {
            val source = random ?: Random(0)
            val center = center(variables, random)
            return when (type) {
                ShapeType.POINT -> center
                ShapeType.SPHERE -> {
                    val radius = Molang.tryEval(radius, variables, random)
                    val distance = if (surfaceOnly) radius else radius * source.nextDouble()
                    val theta = Math.PI * 2.0 * source.nextDouble()
                    val psi = Math.PI * 2.0 * source.nextDouble()
                    doubleArrayOf(
                        center[0] + distance * cos(theta) * sin(psi),
                        center[1] + distance * sin(theta) * sin(psi),
                        center[2] + distance * cos(psi),
                    )
                }
                ShapeType.DISC -> {
                    val normalVec = normal.resolve(variables, random).let {
                        if (abs(it[0]) < 1e-9 && abs(it[1]) < 1e-9 && abs(it[2]) < 1e-9) {
                            doubleArrayOf(0.0, 1.0, 0.0)
                        } else {
                            normalize(it)
                        }
                    }
                    val radiusValue = Molang.tryEval(radius, variables, random)
                    val distance = if (surfaceOnly) radiusValue else radiusValue * source.nextDouble()
                    val theta = source.nextDouble() * 2.0 * Math.PI
                    val x = distance * cos(theta)
                    val z = distance * sin(theta)
                    val displacement = rotateFromY(normalVec, x, 0.0, z)
                    doubleArrayOf(
                        center[0] + displacement[0],
                        center[1] + displacement[1],
                        center[2] + displacement[2],
                    )
                }
                ShapeType.BOX -> {
                    val half = halfDimensions.resolve(variables, random)
                        .let { doubleArrayOf(abs(it[0]) * 2.0, abs(it[1]) * 2.0, abs(it[2]) * 2.0) }
                    boxSample(center, half, surfaceOnly, source)
                }
                ShapeType.ENTITY_BOUNDING_BOX -> {
                    val half = doubleArrayOf(max(entityWidth, 1e-4), max(entityHeight, 1e-4), max(entityWidth, 1e-4))
                    boxSample(center, half, surfaceOnly, source)
                }
            }
        }

        private fun boxSample(
            center: DoubleArray,
            sizes: DoubleArray,
            surfaceOnly: Boolean,
            source: Random,
        ): DoubleArray {
            val sx = sizes[0] + 0.0001
            val sy = sizes[1] + 0.0001
            val sz = sizes[2] + 0.0001
            val disposition = if (surfaceOnly) {
                when (source.nextInt(6)) {
                    0 -> doubleArrayOf(-0.5 * sx, source.nextDouble() * sy - sy / 2.0, source.nextDouble() * sz - sz / 2.0)
                    1 -> doubleArrayOf(0.5 * sx, source.nextDouble() * sy - sy / 2.0, source.nextDouble() * sz - sz / 2.0)
                    2 -> doubleArrayOf(source.nextDouble() * sx - sx / 2.0, -0.5 * sy, source.nextDouble() * sz - sz / 2.0)
                    3 -> doubleArrayOf(source.nextDouble() * sx - sx / 2.0, 0.5 * sy, source.nextDouble() * sz - sz / 2.0)
                    4 -> doubleArrayOf(source.nextDouble() * sx - sx / 2.0, source.nextDouble() * sy - sy / 2.0, -0.5 * sz)
                    else -> doubleArrayOf(source.nextDouble() * sx - sx / 2.0, source.nextDouble() * sy - sy / 2.0, 0.5 * sz)
                }
            } else {
                doubleArrayOf(
                    source.nextDouble() * sx - sx / 2.0,
                    source.nextDouble() * sy - sy / 2.0,
                    source.nextDouble() * sz - sz / 2.0,
                )
            }
            return doubleArrayOf(center[0] + disposition[0], center[1] + disposition[1], center[2] + disposition[2])
        }

        private fun normalize(value: DoubleArray): DoubleArray {
            val length = kotlin.math.sqrt(value[0] * value[0] + value[1] * value[1] + value[2] * value[2])
            if (length < 1e-9) return doubleArrayOf(0.0, 1.0, 0.0)
            return doubleArrayOf(value[0] / length, value[1] / length, value[2] / length)
        }

        /** Rotation that takes the Y axis to [normal], matching the original disc shape. */
        private fun rotateFromY(normal: DoubleArray, x: Double, y: Double, z: Double): DoubleArray {
            if (abs(normal[0]) < 1e-9 && abs(normal[1] - 1.0) < 1e-9 && abs(normal[2]) < 1e-9) {
                return doubleArrayOf(x, y, z)
            }
            val from = doubleArrayOf(0.0, 1.0, 0.0)
            val axis = doubleArrayOf(
                from[1] * normal[2] - from[2] * normal[1],
                from[2] * normal[0] - from[0] * normal[2],
                from[0] * normal[1] - from[1] * normal[0],
            )
            val axisLength = kotlin.math.sqrt(axis[0] * axis[0] + axis[1] * axis[1] + axis[2] * axis[2])
            val dot = (from[0] * normal[0] + from[1] * normal[1] + from[2] * normal[2]).coerceIn(-1.0, 1.0)
            val v = doubleArrayOf(x, y, z)
            if (axisLength < 1e-9) {
                if (dot > 0.0) return v
                return doubleArrayOf(v[0], -v[1], -v[2])
            }
            val kx = axis[0] / axisLength
            val ky = axis[1] / axisLength
            val kz = axis[2] / axisLength
            val angle = kotlin.math.acos(dot)
            val c = cos(angle)
            val s = sin(angle)
            val cross = doubleArrayOf(
                ky * v[2] - kz * v[1],
                kz * v[0] - kx * v[2],
                kx * v[1] - ky * v[0],
            )
            val dotKV = kx * v[0] + ky * v[1] + kz * v[2]
            return doubleArrayOf(
                v[0] * c + cross[0] * s + kx * dotKV * (1.0 - c),
                v[1] * c + cross[1] * s + ky * dotKV * (1.0 - c),
                v[2] * c + cross[2] * s + kz * dotKV * (1.0 - c),
            )
        }
    }

    data class Rate(
        val mode: RateMode,
        val amount: String = "1",
        val rate: String = "1",
        val maximum: String = "1",
    ) {
        fun emitCount(
            started: Boolean,
            currentlyActive: Int,
            overflow: Double,
            variables: Map<String, Double>,
            random: Random?,
        ): Pair<Int, Double> {
            return when (mode) {
                RateMode.INSTANT -> {
                    val count = if (started) 0 else Molang.tryEval(amount, variables, random).roundToInt().coerceAtLeast(0)
                    count to overflow
                }
                RateMode.STEADY -> {
                    val maximum = Molang.tryEval(maximum, variables, random).roundToInt().coerceAtLeast(0)
                    if (currentlyActive >= maximum) return 0 to overflow
                    val perSecond = Molang.tryEval(rate, variables, random)
                    val trySpawn = perSecond / 20.0 + overflow
                    val intComponent = trySpawn.toInt()
                    val doubleComponent = trySpawn - intComponent
                    val count = min(intComponent.coerceAtLeast(0), (maximum - currentlyActive).coerceAtLeast(0))
                    count to doubleComponent
                }
            }
        }
    }

    data class Lifetime(
        val mode: LifetimeMode,
        val activeTime: String = "1",
        val sleepTime: String = "0",
        val activation: String = "0",
        val expiration: String = "0",
    ) {
        fun variableValue(variables: Map<String, Double>, random: Random?): Double? =
            if (mode == LifetimeMode.EXPRESSION) null else Molang.tryEval(activeTime, variables, random)

        fun action(
            started: Boolean,
            emitterAgeSeconds: Double,
            variables: Map<String, Double>,
            random: Random?,
        ): EmitterAction {
            return when (mode) {
                LifetimeMode.ONCE -> {
                    val active = Molang.tryEval(activeTime, variables, random)
                    if (emitterAgeSeconds > active) EmitterAction.STOP else EmitterAction.GO
                }
                LifetimeMode.LOOPING -> {
                    val active = Molang.tryEval(activeTime, variables, random)
                    val sleep = Molang.tryEval(sleepTime, variables, random)
                    val interval = active + sleep
                    val displacement = if (abs(interval) < 1e-9) 0.0 else emitterAgeSeconds % interval
                    if (emitterAgeSeconds > active && sleep == 0.0) {
                        EmitterAction.STOP
                    } else if (displacement < active) {
                        EmitterAction.GO
                    } else {
                        EmitterAction.RESET
                    }
                }
                LifetimeMode.EXPRESSION -> {
                    if (started) {
                        if (Molang.boolean(expiration, variables, random)) EmitterAction.STOP
                        else EmitterAction.GO
                    } else {
                        if (Molang.boolean(activation, variables, random)) EmitterAction.GO
                        else EmitterAction.NOTHING
                    }
                }
            }
        }
    }

    data class UVStatic(
        val startU: String = "0",
        val startV: String = "0",
        val uSize: String = "128",
        val vSize: String = "128",
        val textureWidth: Int = DEFAULT_TEXTURE_WIDTH,
        val textureHeight: Int = DEFAULT_TEXTURE_HEIGHT,
    )

    data class UVAnimated(
        val startU: String = "0",
        val startV: String = "0",
        val uSize: String = "8",
        val vSize: String = "8",
        val stepU: String = "8",
        val stepV: String = "0",
        val textureWidth: Int = DEFAULT_TEXTURE_WIDTH,
        val textureHeight: Int = DEFAULT_TEXTURE_HEIGHT,
        val maxFrame: String = "0",
        val fps: String = "1",
        val stretchToLifetime: Boolean = false,
        val loop: Boolean = false,
    )

    data class Tint(
        val mode: TintMode = TintMode.EXPRESSION,
        val interpolant: String = "0",
        val stops: List<Pair<Double, DoubleArray>> = emptyList(),
        val red: String = "1",
        val green: String = "1",
        val blue: String = "1",
        val alpha: String = "1",
    ) {
        fun color(variables: Map<String, Double>, random: Random?): DoubleArray {
            if (mode == TintMode.GRADIENT) {
                if (stops.isEmpty()) return doubleArrayOf(1.0, 1.0, 1.0, 1.0)
                val sorted = stops.sortedBy { it.first }
                val value = Molang.tryEval(interpolant, variables, random)
                val below = sorted.lastOrNull { it.first <= value }
                val above = sorted.firstOrNull { it.first >= value }
                if (below == null) return above!!.second.copyOf()
                if (above == null) return below.second.copyOf()
                val span = (above.first - below.first).let { if (abs(it) < 1e-9) 1.0 else it }
                val t = ((value - below.first) / span).coerceIn(0.0, 1.0)
                return DoubleArray(4) { i -> below.second[i] + (above.second[i] - below.second[i]) * t }
            }
            return doubleArrayOf(
                Molang.tryEval(red, variables, random).coerceIn(0.0, 1.0),
                Molang.tryEval(green, variables, random).coerceIn(0.0, 1.0),
                Molang.tryEval(blue, variables, random).coerceIn(0.0, 1.0),
                Molang.tryEval(alpha, variables, random).coerceIn(0.0, 1.0),
            )
        }
    }

    data class Collision(
        val enabled: String = "0",
        val radius: String = "0.1",
        val friction: String = "10",
        val bounciness: String = "0",
        val expiresOnContact: Boolean = false,
    )

    data class EventParticle(
        val effect: String,
        val type: String,
        val preExpression: String?,
    )

    data class Event(
        val particle: EventParticle? = null,
        val sound: String? = null,
        val expression: String? = null,
    )

    data class TimedEvents(val time: Double, val events: List<String>)
    data class LoopingTravelEvents(val distance: Double, val events: List<String>)

    data class Particle(
        val texture: String,
        val material: Material,
        val sizeX: String,
        val sizeY: String,
        val maxAge: String,
        val killExpression: String,
        val initialSpeed: String,
        val updateExpressions: String,
        val renderExpressions: String,
        val motion: Motion,
        val rotation: Rotation,
        val cameraMode: CameraMode,
        val uv: UV,
        val tinting: Tint,
        val collision: Collision,
        val environmentLighting: Boolean,
        val creationEvents: List<String>,
        val expirationEvents: List<String>,
        val timeline: List<TimedEvents>,
    )

    sealed interface UV {
        data class Static(val value: UVStatic) : UV
        data class Animated(val value: UVAnimated) : UV
    }

    sealed interface Motion {
        data class Static(val unused: Boolean = true) : Motion
        data class Dynamic(
            val direction: DirectionSpec,
            val speed: String,
            val acceleration: VecExpr,
            val drag: String,
        ) : Motion
        data class Parametric(val offset: VecExpr, val direction: VecExpr) : Motion
    }

    sealed interface Rotation {
        data class Dynamic(
            val startRotation: String,
            val speed: String,
            val acceleration: String,
            val drag: String,
        ) : Rotation
        data class Parametric(val expression: String) : Rotation
    }

    data class Emitter(
        val startExpressions: String,
        val updateExpressions: String,
        val rate: Rate,
        val shape: Shape,
        val lifetime: Lifetime,
        val localPosition: Boolean,
        val localRotation: Boolean,
        val localVelocity: Boolean,
        val entityScaling: Boolean,
        val creationEvents: List<String>,
        val expirationEvents: List<String>,
        val eventTimeline: List<TimedEvents>,
        val travelDistanceEvents: List<TimedEvents>,
        val loopingTravelDistanceEvents: List<LoopingTravelEvents>,
    )

    data class Effect(
        val id: String,
        val material: Material,
        val texture: String,
        val emitter: Emitter,
        val particle: Particle,
        val curves: List<Curve>,
        val events: Map<String, Event>,
    )

    data class FrameRegion(
        val frame: Int,
        val textureId: String,
        val textureWidth: Int,
        val textureHeight: Int,
        val u: Double,
        val v: Double,
        val width: Double,
        val height: Double,
    ) {
        val u0: Double get() = if (textureWidth <= 0) 0.0 else u * 16.0 / textureWidth
        val v0: Double get() = if (textureHeight <= 0) 0.0 else v * 16.0 / textureHeight
        val u1: Double get() = if (textureWidth <= 0) 16.0 else (u + width) * 16.0 / textureWidth
        val v1: Double get() = if (textureHeight <= 0) 16.0 else (v + height) * 16.0 / textureHeight
    }

    fun identifier(json: JsonObject): String? {
        val effect = json.get("particle_effect")
        if (effect == null || !effect.isJsonObject) return null
        val description = effect.asJsonObject.get("description")
        if (description == null || !description.isJsonObject) return null
        val raw = description.asJsonObject.get("identifier")?.exprString() ?: return null
        return normalizeIdentifier(raw)
    }

    fun parse(json: JsonObject): Effect? {
        val effectJson = json.get("particle_effect")?.takeIf { it.isJsonObject }?.asJsonObject ?: return null
        val descJson = effectJson.get("description")?.takeIf { it.isJsonObject }?.asJsonObject ?: return null
        val basic = descJson.get("basic_render_parameters")?.takeIf { it.isJsonObject }?.asJsonObject
        val id = normalizeIdentifier(descJson.get("identifier")?.exprString() ?: "effect")
        val material = when (basic?.get("material")?.exprString()?.lowercase(Locale.ROOT)) {
            "particles_opaque", "particle_opaque" -> Material.OPAQUE
            "particles_blend", "particle_blend" -> Material.BLEND
            "particles_add", "particle_add" -> Material.ADD
            else -> Material.ALPHA
        }
        val texture = basic?.get("texture")?.exprString() ?: "textures/particles/vanilla/generic"
        val curvesJson = effectJson.get("curves")?.takeIf { it.isJsonObject }?.asJsonObject
        val components = effectJson.get("components")?.takeIf { it.isJsonObject }?.asJsonObject
        if (components == null) return null
        val emitterInit = components.get("emitter_initialization")?.takeIf { it.isJsonObject }?.asJsonObject
        val particleInit = components.get("particle_initialization")?.takeIf { it.isJsonObject }?.asJsonObject
        val startExpressions = emitterInit?.get("creation_expression")?.exprString() ?: ""
        val emitterUpdateExpressions = emitterInit?.get("per_update_expression")?.exprString() ?: ""
        val particleUpdateExpressions = particleInit?.get("per_update_expression")?.exprString() ?: ""
        val particleRenderExpressions = (particleInit?.get("per_render_expressions")
            ?: particleInit?.get("per_render_expression"))?.exprString() ?: ""

        val instantRateJson = components.get("minecraft:emitter_rate_instant")?.takeIf { it.isJsonObject }?.asJsonObject
        val steadyRateJson = components.get("minecraft:emitter_rate_steady")?.takeIf { it.isJsonObject }?.asJsonObject
        val rate = when {
            instantRateJson != null -> Rate(
                mode = RateMode.INSTANT,
                amount = instantRateJson.get("num_particles")?.exprString() ?: "1",
            )
            steadyRateJson != null -> Rate(
                mode = RateMode.STEADY,
                rate = steadyRateJson.get("spawn_rate")?.exprString() ?: "1",
                maximum = steadyRateJson.get("max_particles")?.exprString() ?: "1",
            )
            else -> return null
        }

        val lifetimeOnceJson = components.get("minecraft:emitter_lifetime_once")?.takeIf { it.isJsonObject }?.asJsonObject
        val lifetimeLoopingJson = components.get("minecraft:emitter_lifetime_looping")?.takeIf { it.isJsonObject }?.asJsonObject
        val lifetimeExpressionJson = components.get("minecraft:emitter_lifetime_expression")?.takeIf { it.isJsonObject }?.asJsonObject
        val lifetime = when {
            lifetimeOnceJson != null -> Lifetime(
                mode = LifetimeMode.ONCE,
                activeTime = lifetimeOnceJson.get("active_time")?.exprString() ?: "1",
            )
            lifetimeLoopingJson != null -> Lifetime(
                mode = LifetimeMode.LOOPING,
                activeTime = lifetimeLoopingJson.get("active_time")?.exprString() ?: "1",
                sleepTime = lifetimeLoopingJson.get("sleep_time")?.exprString() ?: "0",
            )
            lifetimeExpressionJson != null -> Lifetime(
                mode = LifetimeMode.EXPRESSION,
                activation = lifetimeExpressionJson.get("activation_expression")?.exprString() ?: "0",
                expiration = lifetimeExpressionJson.get("expiration_expression")?.exprString() ?: "0",
            )
            else -> return null
        }

        val localSpaceJson = components.get("minecraft:emitter_local_space")
            ?.takeIf { it.isJsonObject }?.asJsonObject
        val localRotation = localSpaceJson?.get("rotation")?.exprBoolean() ?: false
        val localPosition = localRotation || (localSpaceJson?.get("position")?.exprBoolean() ?: false)
        val localVelocity = localSpaceJson?.get("velocity")?.exprBoolean() ?: false
        val entityScaling = components.get("cobblemon:emitter_space")
            ?.takeIf { it.isJsonObject }?.asJsonObject
            ?.get("scaling")?.exprString()?.equals("entity", ignoreCase = true) ?: false

        val shapeEntry = firstShape(components) ?: return null
        val shape = parseShape(shapeEntry.first, shapeEntry.second, localRotation)

        val dynamicMotionJson = components.get("minecraft:particle_motion_dynamic")
            ?.takeIf { it.isJsonObject }?.asJsonObject
        val parametricMotionJson = components.get("minecraft:particle_motion_parametric")
            ?.takeIf { it.isJsonObject }?.asJsonObject
        val initialSpeed = components.get("minecraft:particle_initial_speed")?.exprString() ?: "0.0"
        val motion = when {
            dynamicMotionJson != null -> Motion.Dynamic(
                direction = shape.direction,
                speed = initialSpeed,
                acceleration = dynamicMotionJson.exprVec("linear_acceleration", 0.0, 0.0, 0.0),
                drag = dynamicMotionJson.get("linear_drag_coefficient")?.exprString() ?: "0",
            )
            parametricMotionJson != null -> Motion.Parametric(
                offset = parametricMotionJson.exprVec("relative_position", 0.0, 0.0, 0.0),
                direction = parametricMotionJson.exprVec("direction", 0.0, 0.0, 0.0),
            )
            else -> Motion.Static()
        }

        val billboard = components.get("minecraft:particle_appearance_billboard")
            ?.takeIf { it.isJsonObject }?.asJsonObject
        val size = billboard?.get("size")?.asJsonArray
        val sizeX = size?.exprAt(0) ?: "1.0"
        val sizeY = size?.exprAt(1) ?: "1.0"
        val intervalFrom = components.get("minecraft:particle_lifetime_expression")
            ?.takeIf { it.isJsonObject }?.asJsonObject
        val maxAge = intervalFrom?.get("max_lifetime")?.exprString() ?: "0.0"
        val killExpression = intervalFrom?.get("expiration_expression")?.exprString() ?: "0"

        val cameraMode = when (billboard?.get("facing_camera_mode")?.exprString()?.lowercase(Locale.ROOT) ?: "rotate_xyz") {
            "rotate_xyz" -> CameraMode.ROTATE_XYZ
            "rotate_y" -> CameraMode.ROTATE_Y
            "lookat_xyz" -> CameraMode.LOOKAT_XYZ
            "lookat_y" -> CameraMode.LOOKAT_Y
            "lookat_direction" -> CameraMode.LOOKAT_DIRECTION
            "direction_x" -> CameraMode.DIRECTION_X
            "direction_y" -> CameraMode.DIRECTION_Y
            "direction_z" -> CameraMode.DIRECTION_Z
            "emitter_transform_xy" -> CameraMode.EMITTER_TRANSFORM_XY
            "emitter_transform_xz" -> CameraMode.EMITTER_TRANSFORM_XZ
            else -> CameraMode.EMITTER_TRANSFORM_YZ
        }

        val uvJson = billboard?.get("uv")?.takeIf { it.isJsonObject }?.asJsonObject
        val uv = parseUV(uvJson)

        val initialSpinJson = components.get("minecraft:particle_initial_spin")
            ?.takeIf { it.isJsonObject }?.asJsonObject
        val spinRotation = initialSpinJson?.get("rotation")?.exprString() ?: "0"
        val spinSpeed = initialSpinJson?.get("rotation_rate")?.exprString() ?: "0"
        val rotation = if (parametricMotionJson != null && parametricMotionJson.has("rotation")) {
            Rotation.Parametric(parametricMotionJson.get("rotation")?.exprString() ?: "0")
        } else {
            Rotation.Dynamic(
                startRotation = spinRotation,
                speed = spinSpeed,
                acceleration = dynamicMotionJson?.get("rotation_acceleration")?.exprString() ?: "0",
                drag = dynamicMotionJson?.get("rotation_drag_coefficient")?.exprString() ?: "0",
            )
        }

        val tinting = parseTint(components.get("minecraft:particle_appearance_tinting")
            ?.takeIf { it.isJsonObject }?.asJsonObject)
        val collisionJson = components.get("minecraft:particle_motion_collision")
            ?.takeIf { it.isJsonObject }?.asJsonObject
        val collisionRadiusRaw = collisionJson?.get("collision_radius")?.exprString()
        val collision = if (collisionJson == null) {
            Collision()
        } else {
            Collision(
                enabled = collisionJson.get("enabled")?.exprString() ?: "1",
                radius = collisionRadiusRaw ?: "0.1",
                friction = collisionJson.get("collision_drag")?.exprString() ?: "10",
                bounciness = collisionJson.get("coefficient_of_restitution")?.exprString() ?: "0",
                expiresOnContact = collisionJson.get("expire_on_contact")?.exprBoolean() ?: false,
            )
        }
        val environmentLighting = components.has("minecraft:particle_appearance_lighting")

        val particleEvents = parseParticleEvents(components.get("minecraft:particle_lifetime_events")
            ?.takeIf { it.isJsonObject }?.asJsonObject)
        val emitterEvents = parseEmitterEvents(components.get("minecraft:emitter_lifetime_events")
            ?.takeIf { it.isJsonObject }?.asJsonObject)

        val particle = Particle(
            texture = texture,
            material = material,
            sizeX = sizeX,
            sizeY = sizeY,
            maxAge = maxAge,
            killExpression = killExpression,
            initialSpeed = initialSpeed,
            updateExpressions = particleUpdateExpressions,
            renderExpressions = particleRenderExpressions,
            motion = motion,
            rotation = rotation,
            cameraMode = cameraMode,
            uv = uv,
            tinting = tinting,
            collision = collision,
            environmentLighting = environmentLighting,
            creationEvents = particleEvents.first,
            expirationEvents = particleEvents.second,
            timeline = particleEvents.third,
        )
        val emitter = Emitter(
            startExpressions = startExpressions,
            updateExpressions = emitterUpdateExpressions,
            rate = rate,
            shape = shape,
            lifetime = lifetime,
            localPosition = localPosition,
            localRotation = localRotation,
            localVelocity = localVelocity,
            entityScaling = entityScaling,
            creationEvents = emitterEvents.first,
            expirationEvents = emitterEvents.second,
            eventTimeline = emitterEvents.third,
            travelDistanceEvents = emitterEvents.fourth,
            loopingTravelDistanceEvents = emitterEvents.fifth,
        )

        val curves = curvesJson?.entrySet()?.mapNotNull { (rawName, value) ->
            val obj = value?.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapNotNull null
            val type = when (obj.get("type")?.exprString()?.lowercase(Locale.ROOT)) {
                "linear" -> CurveType.LINEAR
                "bezier" -> CurveType.BEZIER
                "catmull_rom" -> CurveType.CATMULL_ROM
                "bezier_chain" -> CurveType.BEZIER_CHAIN
                else -> return@mapNotNull null
            }
            val name = rawName
            val input = obj.get("input")?.exprString() ?: "0"
            val horizontalRange = obj.get("horizontal_range")?.exprString() ?: "1"
            val nodes = obj.get("nodes")?.takeIf { it.isJsonArray }?.asJsonArray
                ?.mapNotNull { it.numberOrNull() } ?: emptyList()
            val chain: Map<Double, Curve.ChainNode> = if (type == CurveType.BEZIER_CHAIN) {
                obj.get("nodes")?.takeIf { it.isJsonObject }?.asJsonObject?.entrySet()?.mapNotNull { (key, node) ->
                    val time = key.toDoubleOrNull() ?: return@mapNotNull null
                    val n = node?.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapNotNull null
                    time to Curve.ChainNode(
                        n.get("value")?.numberOrNull() ?: 0.0,
                        n.get("slope")?.numberOrNull() ?: 0.0,
                    )
                }?.toMap() ?: emptyMap()
            } else {
                emptyMap()
            }
            Curve(
                name = name,
                type = type,
                input = input,
                horizontalRange = horizontalRange,
                nodes = nodes,
                v0 = nodes.getOrElse(0) { 0.0 },
                v1 = nodes.getOrElse(1) { 0.0 },
                v2 = nodes.getOrElse(2) { 0.0 },
                v3 = nodes.getOrElse(3) { 0.0 },
                chainNodes = chain,
            )
        } ?: emptyList()

        val events = parseEvents(effectJson.get("events")?.takeIf { it.isJsonObject }?.asJsonObject)
        return Effect(
            id = id,
            material = material,
            texture = texture,
            emitter = emitter,
            particle = particle,
            curves = curves,
            events = events,
        )
    }

    fun frameRegions(
        effect: Effect,
        textureId: String,
        variables: Map<String, Double> = emptyMap(),
        random: Random? = null,
    ): List<FrameRegion> {
        val uv = when (val value = effect.particle.uv) {
            is UV.Static -> {
                val startU = Molang.tryEval(value.value.startU, variables, random)
                val startV = Molang.tryEval(value.value.startV, variables, random)
                val width = Molang.tryEval(value.value.uSize, variables, random)
                val height = Molang.tryEval(value.value.vSize, variables, random)
                return listOf(
                    FrameRegion(
                        frame = 0,
                        textureId = textureId,
                        textureWidth = value.value.textureWidth.coerceAtLeast(1),
                        textureHeight = value.value.textureHeight.coerceAtLeast(1),
                        u = startU,
                        v = startV,
                        width = width,
                        height = height,
                    ),
                )
            }
            is UV.Animated -> value.value
        }
        val rawMax = Molang.tryEval(uv.maxFrame, variables, random).toInt()
        val maxFrame = max(0, rawMax - 1).coerceAtMost(MAX_FLIPBOOK_FRAMES - 1)
        val startU = Molang.tryEval(uv.startU, variables, random)
        val startV = Molang.tryEval(uv.startV, variables, random)
        val uSize = Molang.tryEval(uv.uSize, variables, random)
        val vSize = Molang.tryEval(uv.vSize, variables, random)
        val stepU = Molang.tryEval(uv.stepU, variables, random)
        val stepV = Molang.tryEval(uv.stepV, variables, random)
        val result = mutableListOf<FrameRegion>()
        for (frame in 0..maxFrame) {
            result.add(
                FrameRegion(
                    frame = frame,
                    textureId = textureId,
                    textureWidth = uv.textureWidth.coerceAtLeast(1),
                    textureHeight = uv.textureHeight.coerceAtLeast(1),
                    u = startU + frame * stepU,
                    v = startV + frame * stepV,
                    width = uSize,
                    height = vSize,
                ),
            )
        }
        return result
    }

    /**
     * Every UV region a particle can display, including static UV expressions
     * that depend on particle random values, particle age or effect curves.
     * The resource pack generator emits a model for each distinct region.
     */
    fun possibleFrameRegions(
        effect: Effect,
        textureId: String,
    ): List<FrameRegion> {
        val regions = linkedMapOf<String, FrameRegion>()
        fun add(variables: Map<String, Double>) {
            for (region in frameRegions(effect, textureId, variables, null)) {
                regions[modelKey(region)] = region
            }
        }
        val base = mutableMapOf<String, Double>()
        effect.curves.forEach { it.apply(base, null) }
        add(base)
        val uv = when (val value = effect.particle.uv) {
            is UV.Static -> listOf(
                value.value.startU, value.value.startV,
                value.value.uSize, value.value.vSize,
            ).joinToString(" ")
            is UV.Animated -> return regions.values.toList()
        }
        val curveInputs = effect.curves.joinToString(" ") { it.input }
        val hasAge = uv.contains("particle_age") || uv.contains("particle_lifetime") ||
            curveInputs.contains("particle_age") || curveInputs.contains("particle_lifetime")
        val hasRandom = uv.contains("particle_random")
        val randomValues = listOf(0.0, 0.5, 0.999)
        if (!hasAge && !hasRandom) return regions.values.toList()
        if (hasAge) {
            val maxAge = Molang.tryEval(effect.particle.maxAge, base, null).coerceIn(0.01, 10.0)
            val steps = 16
            for (ageStep in 0..steps) {
                val age = maxAge * ageStep / steps
                fun sample(randomVariable: Int?, randomValue: Double) {
                    val variables = mutableMapOf<String, Double>()
                    variables["v.particle_age"] = age
                    variables["v.particle_lifetime"] = maxAge
                    for (i in 1..4) {
                        variables["v.particle_random_$i"] =
                            if (randomVariable == i) randomValue else 0.0
                    }
                    if (randomVariable == null) {
                        for (i in 1..4) variables["v.particle_random_$i"] = randomValue
                    }
                    effect.curves.forEach { it.apply(variables, null) }
                    add(variables)
                }
                sample(null, 0.0)
                if (hasRandom) {
                    for (i in 1..4) {
                        for (value in randomValues) sample(i, value)
                    }
                }
            }
        } else if (hasRandom) {
            for (value in randomValues) {
                val variables = mutableMapOf<String, Double>()
                for (i in 1..4) variables["v.particle_random_$i"] = value
                effect.curves.forEach { it.apply(variables, null) }
                add(variables)
            }
            for (i in 1..4) {
                for (value in randomValues) {
                    val variables = mutableMapOf<String, Double>()
                    for (j in 1..4) variables["v.particle_random_$j"] = 0.0
                    variables["v.particle_random_$i"] = value
                    effect.curves.forEach { it.apply(variables, null) }
                    add(variables)
                }
            }
            for (i in 1..4) {
                for (j in i + 1..4) {
                    for (a in randomValues) {
                        for (b in randomValues) {
                            val variables = mutableMapOf<String, Double>()
                            for (k in 1..4) variables["v.particle_random_$k"] = 0.0
                            variables["v.particle_random_$i"] = a
                            variables["v.particle_random_$j"] = b
                            effect.curves.forEach { it.apply(variables, null) }
                            add(variables)
                        }
                    }
                }
            }
        }
        return regions.values.toList()
    }

    fun frameAt(
        effect: Effect,
        ageSeconds: Double,
        maxAgeSeconds: Double,
        variables: Map<String, Double>,
        random: Random?,
    ): Int {
        val uv = (effect.particle.uv as? UV.Animated)?.value ?: return 0
        val rawMax = Molang.tryEval(uv.maxFrame, variables, random).toInt()
        val maxFrame = max(0, rawMax - 1).coerceAtMost(MAX_FLIPBOOK_FRAMES - 1)
        if (maxFrame <= 0) return 0
        if (uv.stretchToLifetime) {
            val fraction = ageSeconds / maxAgeSeconds.coerceAtLeast(1e-6)
            return (fraction * maxFrame).toInt().coerceIn(0, maxFrame)
        }
        val fps = Molang.tryEval(uv.fps, variables, random)
        val value = ageSeconds * fps
        val effective = (value % maxFrame.toDouble()).toInt().coerceIn(0, maxFrame)
        return if (!uv.loop && value >= maxFrame) maxFrame else effective
    }

    fun regionForFrame(
        effect: Effect,
        textureId: String,
        frame: Int,
        variables: Map<String, Double> = emptyMap(),
        random: Random? = null,
    ): FrameRegion? {
        val regions = frameRegions(effect, textureId, variables, random)
        if (regions.isEmpty()) return null
        return regions.firstOrNull { it.frame == frame } ?: regions.last()
    }

    fun modelKey(region: FrameRegion): String {
        val tex = safeId(region.textureId.replace(':', '/'))
        return "particle/$tex/${numberKey(region.u)}_${numberKey(region.v)}_${numberKey(region.width)}_${numberKey(region.height)}"
    }

    fun modelKey(textureId: String, u: Double, v: Double, width: Double, height: Double): String {
        val tex = safeId(textureId.replace(':', '/'))
        return "particle/$tex/${numberKey(u)}_${numberKey(v)}_${numberKey(width)}_${numberKey(height)}"
    }

    private fun numberKey(value: Double): String {
        val scaled = Math.round(value * 100.0)
        if (scaled % 100L == 0L) return (scaled / 100L).toString()
        return scaled.toString().replace('-', 'm').replace('.', 'p')
    }

    fun safeId(value: String): String =
        value.trim().lowercase(Locale.ROOT).replace(Regex("[^a-z0-9/._-]"), "_")

    /** Maps an original texture reference to a texture id that exists in the pack. */
    fun textureResource(rawTexture: String, exists: (String) -> Boolean = { false }): String {
        val cleaned = rawTexture.trim().removePrefix("#").removeSuffix(".png")
        if (cleaned.startsWith("minecraft:")) {
            val path = cleaned.substringAfter("minecraft:")
            if (path == "blocks/wool_colored_white") return VANILLA_WHITE_WOOL
            return "minecraft:$path"
        }
        var path = cleaned.substringAfter(':', cleaned)
        if (path.startsWith("textures/")) path = path.removePrefix("textures/")
        if (path.startsWith("textures/")) path = path.removePrefix("textures/")
        if (path.contains("wool_colored_white")) return VANILLA_WHITE_WOOL
        val candidates = linkedSetOf<String>()
        when {
            path.startsWith("particles/") -> candidates.add("particle/" + path.removePrefix("particles/"))
            path.startsWith("particle/") -> candidates.add(path)
            path.startsWith("blocks/") -> candidates.add("particle/" + path)
            else -> {
                candidates.add("particle/$path")
                candidates.add(path)
            }
        }
        for (candidate in candidates) {
            if (exists("textures/$candidate.png")) return "$NAMESPACE:$candidate"
        }
        if (exists("textures/particle/vanilla/generic.png")) return FALLBACK_TEXTURE
        return candidates.firstOrNull()?.let { "$NAMESPACE:$it" } ?: FALLBACK_TEXTURE
    }

    private data class ParsedEmitterEvents(
        val first: List<String>,
        val second: List<String>,
        val third: List<TimedEvents>,
        val fourth: List<TimedEvents>,
        val fifth: List<LoopingTravelEvents>,
    )

    private fun parseParticleEvents(json: JsonObject?): Triple<List<String>, List<String>, List<TimedEvents>> {
        val creation = stringArray(json?.get("creation_event"))
        val expiration = stringArray(json?.get("expiration_event"))
        val timeline = timeline(json?.get("timeline"))
        return Triple(creation, expiration, timeline)
    }

    private fun parseEmitterEvents(json: JsonObject?): ParsedEmitterEvents {
        return ParsedEmitterEvents(
            first = stringArray(json?.get("creation_event")),
            second = stringArray(json?.get("expiration_event")),
            third = timeline(json?.get("timeline")),
            fourth = timeline(json?.get("travel_distance_events")),
            fifth = json?.get("looping_travel_distance_events")?.takeIf { it.isJsonArray }?.asJsonArray
                ?.mapNotNull { element ->
                    val obj = element.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapNotNull null
                    val distance = obj.get("distance")?.numberOrNull() ?: return@mapNotNull null
                    LoopingTravelEvents(distance, stringArray(obj.get("events")))
                } ?: emptyList(),
        )
    }

    private fun parseEvents(json: JsonObject?): Map<String, Event> {
        if (json == null) return emptyMap()
        val result = linkedMapOf<String, Event>()
        for ((name, value) in json.entrySet()) {
            val obj = value?.takeIf { it.isJsonObject }?.asJsonObject ?: continue
            val particle = obj.get("particle_effect")?.takeIf { it.isJsonObject }?.asJsonObject?.let { pe ->
                val effect = pe.get("effect")?.exprString() ?: return@let null
                val type = pe.get("type")?.exprString() ?: "emitter"
                val pre = pe.get("pre_effect_expression")?.exprString()
                EventParticle(normalizeIdentifier(effect), type, pre)
            }
            val sound = obj.get("sound_effect")?.takeIf { it.isJsonObject }?.asJsonObject
                ?.get("event_name")?.exprString()
            val expression = obj.get("expression")?.exprString()
            result[name] = Event(particle, sound, expression)
        }
        return result
    }

    private fun timeline(json: JsonElement?): List<TimedEvents> {
        val obj = json?.takeIf { it.isJsonObject }?.asJsonObject ?: return emptyList()
        return obj.entrySet().mapNotNull { (key, value) ->
            val time = key.toDoubleOrNull() ?: return@mapNotNull null
            TimedEvents(time, stringArray(value))
        }.sortedBy { it.time }
    }

    private fun parseUV(json: JsonObject?): UV {
        if (json == null) return UV.Static(UVStatic())
        val flipbook = json.get("flipbook")?.takeIf { it.isJsonObject }?.asJsonObject
        if (flipbook != null) {
            val base = flipbook.get("base_UV")?.asJsonArray
            val size = flipbook.get("size_UV")?.asJsonArray
            val step = flipbook.get("step_UV")?.asJsonArray
            return UV.Animated(
                UVAnimated(
                    startU = base?.exprAt(0) ?: "0",
                    startV = base?.exprAt(1) ?: "0",
                    uSize = size?.exprAt(0) ?: "8",
                    vSize = size?.exprAt(1) ?: "8",
                    stepU = step?.exprAt(0) ?: "8",
                    stepV = step?.exprAt(1) ?: "0",
                    textureWidth = json.get("texture_width")?.intOrNull() ?: DEFAULT_TEXTURE_WIDTH,
                    textureHeight = json.get("texture_height")?.intOrNull() ?: DEFAULT_TEXTURE_HEIGHT,
                    maxFrame = flipbook.get("max_frame")?.exprString() ?: "0",
                    fps = flipbook.get("frames_per_second")?.exprString() ?: "1",
                    stretchToLifetime = flipbook.get("stretch_to_lifetime")?.exprBoolean() ?: false,
                    loop = flipbook.get("loop")?.exprBoolean() ?: false,
                ),
            )
        }
        val uv = json.get("uv")?.asJsonArray
        val uvSize = json.get("uv_size")?.asJsonArray
        return UV.Static(
            UVStatic(
                startU = uv?.exprAt(0) ?: "0",
                startV = uv?.exprAt(1) ?: "0",
                uSize = uvSize?.exprAt(0) ?: "128",
                vSize = uvSize?.exprAt(1) ?: "128",
                textureWidth = json.get("texture_width")?.intOrNull() ?: DEFAULT_TEXTURE_WIDTH,
                textureHeight = json.get("texture_height")?.intOrNull() ?: DEFAULT_TEXTURE_HEIGHT,
            ),
        )
    }

    private fun parseTint(json: JsonObject?): Tint {
        if (json == null) return Tint()
        val color = json.get("color") ?: return Tint()
        if (color.isJsonObject) {
            val obj = color.asJsonObject
            val interpolant = obj.get("interpolant")?.exprString() ?: "0"
            val stops = obj.get("gradient")?.takeIf { it.isJsonObject }?.asJsonObject?.entrySet()
                ?.mapNotNull { (key, value) ->
                    val position = key.toDoubleOrNull() ?: return@mapNotNull null
                    val colour = parseColor(value.exprString() ?: return@mapNotNull null) ?: return@mapNotNull null
                    position to colour
                } ?: emptyList()
            return Tint(mode = TintMode.GRADIENT, interpolant = interpolant, stops = stops)
        }
        if (color.isJsonArray) {
            val arr = color.asJsonArray
            return Tint(
                mode = TintMode.EXPRESSION,
                red = arr.exprAt(0) ?: "1",
                green = arr.exprAt(1) ?: "1",
                blue = arr.exprAt(2) ?: "1",
                alpha = arr.exprAt(3) ?: "1",
            )
        }
        return Tint()
    }

    private fun parseColor(value: String): DoubleArray? {
        val hex = value.trim().removePrefix("#")
        return when (hex.length) {
            8 -> doubleArrayOf(
                hex.substring(2, 4).toIntOrNull(16)?.div(255.0) ?: return null,
                hex.substring(4, 6).toIntOrNull(16)?.div(255.0) ?: return null,
                hex.substring(6, 8).toIntOrNull(16)?.div(255.0) ?: return null,
                hex.substring(0, 2).toIntOrNull(16)?.div(255.0) ?: return null,
            )
            6 -> doubleArrayOf(
                hex.substring(0, 2).toIntOrNull(16)?.div(255.0) ?: return null,
                hex.substring(2, 4).toIntOrNull(16)?.div(255.0) ?: return null,
                hex.substring(4, 6).toIntOrNull(16)?.div(255.0) ?: return null,
                1.0,
            )
            else -> null
        }
    }

    private fun firstShape(components: JsonObject): Pair<String, JsonObject>? {
        val names = listOf(
            "minecraft:emitter_shape_point",
            "minecraft:emitter_shape_sphere",
            "minecraft:emitter_shape_disc",
            "minecraft:emitter_shape_box",
            "minecraft:emitter_shape_entity_aabb",
        )
        for (name in names) {
            val value = components.get(name)?.takeIf { it.isJsonObject }?.asJsonObject
            if (value != null) return name to value
        }
        return null
    }

    private fun parseShape(typeName: String, json: JsonObject, localRotation: Boolean): Shape {
        val attachments = parseAttachment(json.get("attachment_options")?.takeIf { it.isJsonObject }?.asJsonObject)
        val direction = parseDirection(json.get("direction"))
        val offset = json.exprArrayVec("offset", 0.0, 0.0, 0.0)
        return when {
            typeName.endsWith("_point") -> Shape(
                type = ShapeType.POINT,
                offset = offset,
                attachments = attachments,
                direction = direction,
            )
            typeName.endsWith("_sphere") -> Shape(
                type = ShapeType.SPHERE,
                offset = offset,
                radius = json.get("radius")?.exprString() ?: "0",
                surfaceOnly = json.get("surface_only")?.exprBoolean() ?: false,
                attachments = attachments,
                direction = direction,
            )
            typeName.endsWith("_disc") -> Shape(
                type = ShapeType.DISC,
                offset = offset,
                radius = json.get("radius")?.exprString() ?: "0",
                normal = parseNormal(json.get("plane_normal")),
                surfaceOnly = json.get("surface_only")?.exprBoolean() ?: false,
                attachments = withLocalRotation(attachments, localRotation),
                direction = direction,
            )
            typeName.endsWith("_box") -> Shape(
                type = ShapeType.BOX,
                offset = offset,
                halfDimensions = json.exprArrayVec("half_dimensions", 0.0, 0.0, 0.0),
                surfaceOnly = json.get("surface_only")?.exprBoolean() ?: false,
                attachments = withLocalRotation(attachments, localRotation),
                direction = direction,
            )
            else -> Shape(
                type = ShapeType.ENTITY_BOUNDING_BOX,
                surfaceOnly = json.get("surface_only")?.exprBoolean() ?: true,
                attachments = attachments,
                direction = direction,
            )
        }
    }

    private fun withLocalRotation(
        attachments: Map<Attachment, Boolean>,
        localRotation: Boolean,
    ): Map<Attachment, Boolean> {
        if (!localRotation || attachments.containsKey(Attachment.ROTATION)) return attachments
        return attachments + (Attachment.ROTATION to true)
    }

    private fun parseAttachment(json: JsonObject?): Map<Attachment, Boolean> {
        if (json == null) return emptyMap()
        val result = linkedMapOf<Attachment, Boolean>()
        for ((key, value) in json.entrySet()) {
            val attachment = when (key.lowercase(Locale.ROOT)) {
                "position" -> Attachment.POSITION
                "rotation" -> Attachment.ROTATION
                "scale" -> Attachment.SCALE
                else -> continue
            }
            result[attachment] = value.exprBoolean() ?: false
        }
        return result
    }

    private fun parseNormal(value: JsonElement?): VecExpr {
        if (value == null || value.isJsonNull) return VecExpr("0", "1", "0")
        if (value.isJsonArray) {
            val arr = value.asJsonArray
            return VecExpr(arr.exprAt(0) ?: "0", arr.exprAt(1) ?: "1", arr.exprAt(2) ?: "0")
        }
        return when (value.exprString()?.lowercase(Locale.ROOT)) {
            "x" -> VecExpr("1", "0", "0")
            "y" -> VecExpr("0", "1", "0")
            else -> VecExpr("0", "0", "1")
        }
    }

    private fun parseDirection(value: JsonElement?): DirectionSpec {
        if (value == null || value.isJsonNull) return DirectionSpec(DirectionMode.OUTWARDS)
        if (value.isJsonArray) {
            val arr = value.asJsonArray
            return DirectionSpec(
                DirectionMode.CUSTOM,
                VecExpr(arr.exprAt(0) ?: "0", arr.exprAt(1) ?: "0", arr.exprAt(2) ?: "0"),
            )
        }
        return when (value.exprString()?.lowercase(Locale.ROOT)) {
            "outwards" -> DirectionSpec(DirectionMode.OUTWARDS)
            else -> DirectionSpec(DirectionMode.INWARDS)
        }
    }

    fun normalizeIdentifier(value: String): String {
        val trimmed = value.trim()
        if (trimmed.isEmpty()) return "$NAMESPACE:effect"
        return if (trimmed.contains(':')) trimmed else "$NAMESPACE:$trimmed"
    }

    private fun stringArray(value: JsonElement?): List<String> = when {
        value == null || value.isJsonNull -> emptyList()
        value.isJsonArray -> value.asJsonArray.mapNotNull { it.exprString() }.filter { it.isNotBlank() }
        else -> value.exprString()?.takeIf { it.isNotBlank() }?.let { listOf(it) } ?: emptyList()
    }

    private fun JsonElement?.exprString(): String? = when {
        this == null || isJsonNull -> null
        isJsonPrimitive -> asString
        else -> null
    }

    private fun JsonElement?.exprBoolean(): Boolean? {
        if (this == null || isJsonNull) return null
        if (isJsonPrimitive) {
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
        return null
    }

    private fun JsonElement?.numberOrNull(): Double? {
        if (this == null || isJsonNull) return null
        if (isJsonPrimitive) {
            val primitive = asJsonPrimitive
            return when {
                primitive.isNumber -> asDouble
                primitive.isString -> asString.toDoubleOrNull()
                else -> null
            }
        }
        return null
    }

    private fun JsonElement?.intOrNull(): Int? = numberOrNull()?.toInt()

    private fun JsonArray?.exprAt(index: Int): String? =
        this?.takeIf { index >= 0 && index < size() }?.get(index)?.exprString()

    private fun JsonObject.exprVec(key: String, defaultX: Double, defaultY: Double, defaultZ: Double): VecExpr {
        val value = get(key)
        if (value != null && value.isJsonArray) {
            val arr = value.asJsonArray
            return VecExpr(
                arr.exprAt(0) ?: defaultX.toString(),
                arr.exprAt(1) ?: defaultY.toString(),
                arr.exprAt(2) ?: defaultZ.toString(),
            )
        }
        return VecExpr(defaultX.toString(), defaultY.toString(), defaultZ.toString())
    }

    private fun JsonObject.exprArrayVec(key: String, defaultX: Double, defaultY: Double, defaultZ: Double): VecExpr =
        exprVec(key, defaultX, defaultY, defaultZ)
}

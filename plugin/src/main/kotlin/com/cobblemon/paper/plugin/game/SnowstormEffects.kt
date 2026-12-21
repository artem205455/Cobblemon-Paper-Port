package com.cobblemon.paper.plugin.game

import com.cobblemon.paper.engine.visual.BedrockActionEffects
import com.cobblemon.paper.engine.visual.Molang
import com.cobblemon.paper.engine.visual.PoseState
import com.cobblemon.paper.engine.visual.SnowstormParticles
import com.cobblemon.paper.plugin.CobblemonPaperPlugin
import com.cobblemon.paper.plugin.audio.CobblemonSounds
import com.cobblemon.paper.plugin.resource.GeneratedResourcePack
import com.cobblemon.paper.plugin.resource.ParticlePackModels
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import org.bukkit.Bukkit
import org.bukkit.Color
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.entity.Display
import org.bukkit.entity.ItemDisplay
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.bukkit.scheduler.BukkitTask
import org.bukkit.util.Transformation
import org.joml.AxisAngle4f
import org.joml.Vector3f
import java.util.Locale
import java.util.Random
import java.util.UUID
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Server-side playback of the original Snowstorm particle effects and action
 * effect timelines. Original JSON definitions from the Cobblemon repository are
 * parsed by the engine; this runtime simulates their emitters and particles and
 * renders the original particle textures through generated billboard item
 * models on vanilla [ItemDisplay] entities.
 *
 * The original effect is client-side. Everything that can be expressed on the
 * server is kept: effect lifetime, instant/steady rates, shapes, directions,
 * dynamic/parametric motion, flipbook UVs, gradient/expression tinting,
 * collision, particle events and emitter/particle timelines. Material alpha
 * blending modes and per-pixel shader behaviour are approximated by the
 * vanilla item rendering pipeline; opacity is not sent to the client because
 * vanilla item model tints have no alpha channel.
 */
object SnowstormEffects {
    private const val PARTICLE_INDEX = "META-INF/cobblemon/paper/pokemon-particle-files.txt"
    private const val ACTION_INDEX = "META-INF/cobblemon/paper/action-effect-files.txt"
    private const val PARTICLE_ROOT = "data/cobblemon/particle-assets/"
    private const val ACTION_ROOT = "data/cobblemon/action_effects/"

    private const val VIEW_DISTANCE = 64.0
    private const val VIEW_DISTANCE_SQUARED = VIEW_DISTANCE * VIEW_DISTANCE
    private const val MAX_ACTION_EFFECTS = 64
    private const val MAX_EMITTERS = 192
    private const val MAX_PARTICLES = 512
    private const val MAX_PARTICLES_PER_EMITTER = 160
    private const val MAX_ACTION_DEPTH = 4
    private const val MAX_EVENT_DEPTH = 3
    private const val TICKS_PER_SECOND = 20.0

    private val SOUND_PATTERN = Regex("""q\.sound\(\s*['"]([^'"]+)['"]\s*\)""")
    private val PARTICLE_PATTERN = Regex(
        """q\.particle\(\s*['"]([^'"]+)['"]\s*,\s*['"]([^'"]+)['"]\s*\)""",
    )

    private class Anchor(
        val location: Location,
        val isUser: Boolean,
        val width: Double = 1.0,
        val height: Double = 1.5,
        val scale: Double = 1.0,
        val standId: UUID? = null,
    )

    private class Cursor(
        val steps: List<BedrockActionEffects.Step>,
        val depth: Int,
    ) {
        var index: Int = 0
        var waitTicks: Int = 0
        var child: Cursor? = null
        var children: MutableList<Cursor>? = null
    }

    private class ActionRunner(
        val plugin: CobblemonPaperPlugin,
        val timeline: BedrockActionEffects.Timeline,
        val actionId: String,
        val user: Anchor,
        val target: Anchor?,
        val standId: UUID?,
        val random: Random,
        val variables: MutableMap<String, Double>,
        val strings: Map<String, String>,
        val cursor: Cursor = Cursor(timeline.steps, 0),
        val detached: MutableList<Cursor> = mutableListOf(),
    ) {
        var done: Boolean = false
    }

    private class ActiveEmitter(
        val plugin: CobblemonPaperPlugin,
        val effect: SnowstormParticles.Effect,
        val origin: Location,
        val target: Location?,
        val width: Double,
        val height: Double,
        val entityScale: Double,
        val random: Random,
        val depth: Int,
        val eventDepth: Int,
        val strings: Map<String, String>,
        val variables: MutableMap<String, Double> = mutableMapOf(),
        val particles: MutableList<ActiveParticle> = mutableListOf(),
        var ageTicks: Int = 0,
        var started: Boolean = false,
        var stopped: Boolean = false,
        var initialized: Boolean = false,
        var expirationsRun: Boolean = false,
        var overflow: Double = 0.0,
        var emitterRandoms: DoubleArray = doubleArrayOf(0.0, 0.0, 0.0, 0.0),
    )

    private class ActiveParticle(
        val emitter: ActiveEmitter,
        val effect: SnowstormParticles.Effect,
        val textureId: String,
        val random: Random,
        val variables: MutableMap<String, Double>,
        var x: Double,
        var y: Double,
        var z: Double,
        var vx: Double = 0.0,
        var vy: Double = 0.0,
        var vz: Double = 0.0,
        var ageTicks: Int = 0,
        var lifetimeTicks: Int = 0,
        var maxAgeSeconds: Double = 0.0,
        var roll: Double = 0.0,
        var previousRoll: Double = 0.0,
        var angularVelocity: Double = 0.0,
        var viewX: Double = 0.0,
        var viewY: Double = 0.0,
        var viewZ: Double = 0.0,
        var display: ItemDisplay? = null,
        var displayModelKey: String? = null,
        var displayScaleX: Float = Float.NaN,
        var displayScaleY: Float = Float.NaN,
        var displayRoll: Float = Float.NaN,
        var displayColor: Int = Int.MIN_VALUE,
        var displayYaw: Float = Float.NaN,
        var displayPitch: Float = Float.NaN,
        var displayBillboard: Display.Billboard? = null,
        var regions: List<SnowstormParticles.FrameRegion>? = null,
        var ageDependentUv: Boolean = false,
        var dead: Boolean = false,
    )

    private var pluginRef: CobblemonPaperPlugin? = null
    private var tickTask: BukkitTask? = null
    private val actions = mutableListOf<ActionRunner>()
    private val emitters = mutableListOf<ActiveEmitter>()
    private val identifierIndex: Map<String, String> by lazy { buildIdentifierIndex() }
    private val actionIndex: Map<String, String> by lazy { buildActionIndex() }
    private val textureIds = HashMap<String, String>()
    private val effects = HashMap<String, SnowstormParticles.Effect?>()
    private val missingEffects = HashSet<String>()
    private val actionTimelines = HashMap<String, BedrockActionEffects.Timeline?>()

    /** Number of currently playing action effect timelines. */
    fun activeActionCount(): Int = actions.size

    /** Number of currently emitting Snowstorm emitters. */
    fun activeEmitterCount(): Int = emitters.size

    /** Number of currently alive Snowstorm particles. */
    fun activeParticleCount(): Int = emitters.sumOf { it.particles.size }

    // ---------------------------------------------------------------------
    // Public entry points used by VisualEffects and GameService
    // ---------------------------------------------------------------------

    /**
     * Plays an original move action effect (`data/cobblemon/action_effects/moves`).
     * The effect is looked up as `<move>_<species>`, then `<move>`, then
     * `generic_move`, matching the original `ActionEffects` lookup order.
     * Returns false when no action effect exists so the caller can fall back
     * to a vanilla particle/sound burst.
     */
    fun playMove(
        plugin: CobblemonPaperPlugin,
        moveId: String,
        speciesId: String?,
        standId: UUID?,
        user: Location,
        target: Location?,
        moveType: String?,
        damageCategory: String? = null,
    ): Boolean {
        val id = safeId(moveId)
        if (id.isEmpty()) return false
        val species = speciesId?.let(::safeId)?.takeIf { it.isNotEmpty() }
        val timeline = (species?.let { actionTimeline("moves/${id}_$it") }
            ?: actionTimeline("moves/$id")
            ?: actionTimeline("moves/generic_move")) ?: return false
        val strings = linkedMapOf(
            "q.move.name" to id,
            "q.move.type" to (moveType?.lowercase(Locale.ROOT) ?: "normal"),
            "q.move.damage_category" to (damageCategory?.lowercase(Locale.ROOT) ?: "physical"),
        )
        val variables = linkedMapOf(
            "q.move.name" to 0.0,
            "q.move.type" to 0.0,
            "q.move.damage_category" to categoryValue(damageCategory),
            "move.damage_category" to categoryValue(damageCategory),
        )
        return startAction(
            plugin,
            timeline,
            "moves/$id",
            standId,
            user,
            target,
            strings,
            variables,
        )
    }

    /** Plays an original status action effect (`data/cobblemon/action_effects/statuses`). */
    fun playStatus(
        plugin: CobblemonPaperPlugin,
        status: String?,
        standId: UUID?,
        user: Location,
        target: Location?,
    ): Boolean {
        val name = normalizeStatus(status) ?: return false
        val timeline = actionTimeline("statuses/$name") ?: return false
        return startAction(
            plugin,
            timeline,
            "statuses/$name",
            standId,
            user,
            target,
            emptyMap(),
            emptyMap(),
        )
    }

    /** Plays the original generic damage action effect (`misc/generic_damage.json`). */
    fun playGenericDamage(
        plugin: CobblemonPaperPlugin,
        standId: UUID?,
        user: Location,
        target: Location?,
    ): Boolean {
        val timeline = actionTimelineById("generic_damage") ?: return false
        return startAction(
            plugin,
            timeline,
            "generic_damage",
            standId,
            user,
            target,
            emptyMap(),
            emptyMap(),
        )
    }

    /** Plays an original Snowstorm particle effect at [location] as a standalone emitter. */
    fun playParticle(
        plugin: CobblemonPaperPlugin,
        identifier: String,
        location: Location,
        target: Location? = null,
    ): Boolean {
        val effect = effect(identifier) ?: return false
        val world = location.world ?: return false
        if (nearbyPlayers(location).isEmpty()) return true
        val anchor = Anchor(location, true)
        val emitter = ActiveEmitter(
            plugin = plugin,
            effect = effect,
            origin = location.clone(),
            target = target?.clone(),
            width = anchor.width,
            height = anchor.height,
            entityScale = anchor.scale,
            random = Random(),
            depth = 0,
            eventDepth = 0,
            strings = emptyMap(),
        )
        emitters.add(emitter)
        ensureTick(plugin)
        // Force a spawn immediately when the caller expects a visible burst.
        emitter.ageTicks = 0
        return true
    }

    /**
     * Plays the original Poké Ball send-out particle sequence: `<ball>/<mode>/sendflash`
     * now, `<ball>/<mode>/ballsparks` and `ballsendsparkle` on the next tick,
     * and `<ball>/ballsparkle` after 0.4 seconds.
     */
    fun playBallSendOut(
        plugin: CobblemonPaperPlugin,
        ballId: String,
        battle: Boolean,
        location: Location,
    ) {
        val ball = safeId(ballId.replace("_", "").substringAfter(':'))
        if (ball.isEmpty()) return
        val mode = if (battle) "battle" else "casual"
        playParticle(plugin, "cobblemon:$ball/$mode/sendflash", location)
        schedule(plugin, 1L) {
            playParticle(plugin, "cobblemon:$ball/$mode/ballsparks", location)
            playParticle(plugin, "cobblemon:$ball/$mode/ballsendsparkle", location)
        }
        schedule(plugin, ticks(0.4).toLong()) {
            playParticle(plugin, "cobblemon:$ball/ballsparkle", location)
        }
    }

    /**
     * Plays the original capture success effects from the Poké Ball animation:
     * `capturesparks`/`capturestar` (or the Hisuian `hisuispark`/`hisuicapturestar`
     * for ancient balls), then `afterspark`/`hisuiafterspark`.
     */
    fun playBallCapture(
        plugin: CobblemonPaperPlugin,
        ballId: String,
        location: Location,
        success: Boolean,
    ) {
        if (!success) return
        val ball = ballId.lowercase(Locale.ROOT)
        val hisui = ball.contains("ancient")
        if (hisui) {
            schedule(plugin, 1L) { playParticle(plugin, "cobblemon:hisuispark", location) }
            schedule(plugin, 1L) { playParticle(plugin, "cobblemon:hisuicapturestar", location) }
            schedule(plugin, ticks(0.125).toLong()) { playParticle(plugin, "cobblemon:hisuiafterspark", location) }
        } else {
            schedule(plugin, 1L) { playParticle(plugin, "cobblemon:capturesparks", location) }
            schedule(plugin, 1L) { playParticle(plugin, "cobblemon:capturestar", location) }
            schedule(plugin, ticks(0.125).toLong()) { playParticle(plugin, "cobblemon:afterspark", location) }
        }
    }

    /** Stops all active effects and removes every particle display entity. */
    fun shutdown() {
        tickTask?.cancel()
        tickTask = null
        for (runner in actions) {
            runner.done = true
        }
        actions.clear()
        for (emitter in emitters) {
            for (particle in emitter.particles) {
                removeDisplay(particle)
            }
            emitter.particles.clear()
        }
        emitters.clear()
        pluginRef = null
    }

    // ---------------------------------------------------------------------
    // Action effect execution
    // ---------------------------------------------------------------------

    private fun startAction(
        plugin: CobblemonPaperPlugin,
        timeline: BedrockActionEffects.Timeline,
        actionId: String,
        standId: UUID?,
        user: Location,
        target: Location?,
        strings: Map<String, String>,
        baseVariables: Map<String, Double>,
    ): Boolean {
        val world = user.world ?: return false
        if (nearbyPlayers(user).isEmpty()) return true
        ensureTick(plugin)
        if (actions.size >= MAX_ACTION_EFFECTS) {
            actions.removeAt(0).done = true
        }
        val userAnchor = Anchor(user.clone(), true, standId = standId)
        val targetAnchor = if (target != null && target.world === world) {
            Anchor(target.clone(), false)
        } else {
            null
        }
        val variables = mutableMapOf<String, Double>()
        for ((key, value) in baseVariables) {
            variables[key] = value
            if (key.startsWith("q.")) variables["query." + key.removePrefix("q.")] = value
            if (key.startsWith("query.")) variables["q." + key.removePrefix("query.")] = value
        }
        val runner = ActionRunner(
            plugin = plugin,
            timeline = timeline,
            actionId = actionId,
            user = userAnchor,
            target = targetAnchor,
            standId = standId,
            random = Random(),
            variables = variables,
            strings = strings,
        )
        actions.add(runner)
        return true
    }

    private fun tickActions() {
        if (actions.isEmpty()) return
        for (runner in actions.toList()) {
            if (runner.done) continue
            val timelineCondition = runner.timeline.condition
            if (timelineCondition != null &&
                !Molang.boolean(timelineCondition, runner.variables, runner.random)
            ) {
                runner.done = true
                continue
            }
            val done = tickCursor(runner, runner.cursor)
            val it = runner.detached.iterator()
            while (it.hasNext()) {
                if (tickCursor(runner, it.next())) it.remove()
            }
            if (done && runner.detached.isEmpty()) {
                runner.done = true
            }
        }
        actions.removeAll { it.done }
    }

    private fun tickCursor(runner: ActionRunner, cursor: Cursor): Boolean {
        if (cursor.waitTicks > 0) {
            cursor.waitTicks--
            return false
        }
        while (true) {
            val child = cursor.child
            if (child != null) {
                if (tickCursor(runner, child)) {
                    cursor.child = null
                } else {
                    return false
                }
                continue
            }
            val children = cursor.children
            if (children != null) {
                val it = children.iterator()
                while (it.hasNext()) {
                    if (tickCursor(runner, it.next())) it.remove()
                }
                if (children.isNotEmpty()) return false
                cursor.children = null
                continue
            }
            if (cursor.index >= cursor.steps.size) return true
            val step = cursor.steps[cursor.index++]
            val condition = step.condition
            if (!condition.isNullOrBlank() &&
                !Molang.boolean(condition, runner.variables, runner.random)
            ) {
                continue
            }
            var wait = 0
            when (step) {
                is BedrockActionEffects.Step.Pause -> {
                    wait = ticks(resolveSeconds(step.seconds, runner.variables, runner.random, 1.0))
                }
                is BedrockActionEffects.Step.Animation -> {
                    handleAnimation(runner, step)
                    wait = ticks(resolveSeconds(step.delay, runner.variables, runner.random, 0.0))
                }
                is BedrockActionEffects.Step.EntityParticles -> {
                    handleEntityParticles(runner, step)
                    wait = ticks(resolveSeconds(step.delay, runner.variables, runner.random, 0.0))
                }
                is BedrockActionEffects.Step.EntitySound -> {
                    handleEntitySound(runner, step)
                    wait = ticks(resolveSeconds(step.delay, runner.variables, runner.random, 0.0))
                }
                is BedrockActionEffects.Step.EntityMolang -> {
                    handleEntityMolang(runner, step)
                    wait = ticks(resolveSeconds(step.delay, runner.variables, runner.random, 0.0))
                }
                is BedrockActionEffects.Step.Sequence -> {
                    if (cursor.depth < MAX_ACTION_DEPTH && step.keyframes.isNotEmpty()) {
                        cursor.child = Cursor(step.keyframes, cursor.depth + 1)
                        continue
                    }
                }
                is BedrockActionEffects.Step.Parallel -> {
                    if (cursor.depth < MAX_ACTION_DEPTH && step.keyframes.isNotEmpty()) {
                        cursor.children = step.keyframes
                            .map { Cursor(listOf(it), cursor.depth + 1) }
                            .toMutableList()
                        continue
                    }
                }
                is BedrockActionEffects.Step.Fork -> {
                    if (cursor.depth < MAX_ACTION_DEPTH) {
                        val forkCondition = step.condition
                        val chooseTrue = forkCondition == null || forkCondition.isBlank() ||
                            Molang.boolean(forkCondition, runner.variables, runner.random)
                        val branch = if (chooseTrue) step.ifTrue else step.ifFalse
                        if (branch.isNotEmpty()) {
                            cursor.child = Cursor(branch, cursor.depth + 1)
                            continue
                        }
                    }
                }
                is BedrockActionEffects.Step.Run -> {
                    val raw = step.actionEffect
                    if (!raw.isNullOrBlank() && cursor.depth < MAX_ACTION_DEPTH) {
                        val nested = actionTimelineById(raw)
                        if (nested != null) {
                            val child = Cursor(nested.steps, cursor.depth + 1)
                            if (step.wait) {
                                cursor.child = child
                                continue
                            } else {
                                runner.detached.add(child)
                            }
                        }
                    }
                }
                is BedrockActionEffects.Step.Other -> {
                    wait = ticks(resolveSeconds(step.delay, runner.variables, runner.random, 0.0))
                }
            }
            if (wait > 0) {
                cursor.waitTicks = wait
                return false
            }
        }
    }

    private fun anchors(runner: ActionRunner): List<Anchor> {
        val result = mutableListOf<Anchor>()
        result.add(runner.user)
        runner.target?.let { result.add(it) }
        return result
    }

    private fun entityConditionMatches(
        condition: String?,
        anchor: Anchor,
        runner: ActionRunner,
    ): Boolean {
        if (condition.isNullOrBlank()) return true
        val variables = runner.variables.toMutableMap()
        addEntityVariables(variables, anchor, runner.target ?: runner.user)
        return Molang.boolean(condition, variables, runner.random)
    }

    private fun handleAnimation(runner: ActionRunner, step: BedrockActionEffects.Step.Animation) {
        val names = step.animation.map { resolveString(it, runner.strings) }
            .filter { it.isNotBlank() }
        if (names.isEmpty() || runner.standId == null) return
        val duration = resolveSeconds(step.delay, runner.variables, runner.random, 1.2)
            .coerceIn(0.3, 8.0)
        val played = PokemonDisplay.playNamedAnimation(
            runner.plugin,
            runner.standId,
            names,
            duration,
        )
        if (!played) {
            PokemonDisplay.playStandState(
                runner.plugin,
                runner.standId,
                PoseState.ATTACK,
                duration,
            )
        }
    }

    private fun handleEntityParticles(
        runner: ActionRunner,
        step: BedrockActionEffects.Step.EntityParticles,
    ) {
        for (anchor in anchors(runner)) {
            if (!entityConditionMatches(step.entityCondition, anchor, runner)) continue
            if (emitters.size >= MAX_EMITTERS) return
            val effectId = resolveString(step.effect, runner.strings)
            val effect = effect(effectId) ?: continue
            val origin = anchor.location.clone()
            val locator = step.locators.firstOrNull() ?: "target"
            origin.add(locatorOffset(runner.plugin, locator, anchor))
            val targetAnchor = runner.target
            val targetLocation = targetAnchor?.let {
                val target = it.location.clone()
                target.add(locatorOffset(runner.plugin, step.targetLocators.firstOrNull() ?: "target", it))
                target
            }
            spawnEmitter(
                runner.plugin,
                effect,
                origin,
                targetLocation,
                anchor,
                runner.random,
                runner.strings,
                depth = 0,
                eventDepth = 0,
            )
        }
    }

    private fun handleEntitySound(runner: ActionRunner, step: BedrockActionEffects.Step.EntitySound) {
        val raw = step.sound ?: return
        val rawName = resolveString(raw, runner.strings)
        val sound = soundName(rawName)
        if (sound.isEmpty()) return
        for (anchor in anchors(runner)) {
            if (!entityConditionMatches(step.entityCondition, anchor, runner)) continue
            val location = anchor.location.clone()
            location.add(0.0, anchor.height * 0.5, 0.0)
            CobblemonSounds.playNearby(location, sound, 0.8F)
        }
    }

    private fun handleEntityMolang(runner: ActionRunner, step: BedrockActionEffects.Step.EntityMolang) {
        for (anchor in anchors(runner)) {
            if (!entityConditionMatches(step.entityCondition, anchor, runner)) continue
            for (rawExpression in step.expressions) {
                val expression = resolveString(rawExpression, runner.strings)
                for (match in SOUND_PATTERN.findAll(expression)) {
                    val sound = soundName(match.groupValues[1])
                    if (sound.isNotEmpty()) {
                        val location = anchor.location.clone()
                        location.add(0.0, anchor.height * 0.5, 0.0)
                        CobblemonSounds.playNearby(location, sound, 0.8F)
                    }
                }
                for (match in PARTICLE_PATTERN.findAll(expression)) {
                    val effectId = match.groupValues[1]
                    val locator = match.groupValues[2]
                    val effect = effect(effectId) ?: continue
                    val origin = anchor.location.clone()
                    origin.add(locatorOffset(runner.plugin, locator, anchor))
                    if (emitters.size >= MAX_EMITTERS) break
                    spawnEmitter(
                        runner.plugin,
                        effect,
                        origin,
                        runner.target?.location?.clone(),
                        anchor,
                        runner.random,
                        runner.strings,
                        depth = 0,
                        eventDepth = 0,
                    )
                }
                val variables = runner.variables.toMutableMap()
                addEntityVariables(variables, anchor, runner.target ?: runner.user)
                Molang.execute(expression, variables, runner.random)
            }
        }
    }

    // ---------------------------------------------------------------------
    // Emitter simulation
    // ---------------------------------------------------------------------

    private fun spawnEmitter(
        plugin: CobblemonPaperPlugin,
        effect: SnowstormParticles.Effect,
        origin: Location,
        target: Location?,
        anchor: Anchor,
        random: Random,
        strings: Map<String, String>,
        depth: Int,
        eventDepth: Int,
    ): ActiveEmitter? {
        if (emitters.size >= MAX_EMITTERS) return null
        val emitter = ActiveEmitter(
            plugin = plugin,
            effect = effect,
            origin = origin.clone(),
            target = target?.clone(),
            width = anchor.width,
            height = anchor.height,
            entityScale = anchor.scale,
            random = random,
            depth = depth,
            eventDepth = eventDepth,
            strings = strings,
        )
        emitters.add(emitter)
        return emitter
    }

    private fun tickEmitters() {
        if (emitters.isEmpty()) return
        for (emitter in emitters.toList()) {
            if (nearbyPlayers(emitter.origin).isEmpty()) {
                for (particle in emitter.particles) removeDisplay(particle)
                emitter.particles.clear()
                emitter.stopped = true
                continue
            }
            if (!emitter.stopped) {
                tickEmitter(emitter)
            }
            val it = emitter.particles.iterator()
            while (it.hasNext()) {
                val particle = it.next()
                tickParticle(particle)
                if (particle.dead) {
                    removeDisplay(particle)
                    it.remove()
                }
            }
        }
        emitters.removeAll { emitter ->
            if (emitter.stopped && emitter.particles.isEmpty()) {
                true
            } else {
                false
            }
        }
    }

    private fun tickEmitter(emitter: ActiveEmitter) {
        val effect = emitter.effect
        val variables = emitter.variables
        updateEmitterVariables(emitter, variables)
        emitter.emitterRandoms = doubleArrayOf(
            emitter.random.nextDouble(),
            emitter.random.nextDouble(),
            emitter.random.nextDouble(),
            emitter.random.nextDouble(),
        )
        for (index in 1..4) {
            variables["v.emitter_random_$index"] = emitter.emitterRandoms[index - 1]
            variables["variable.emitter_random_$index"] = emitter.emitterRandoms[index - 1]
        }
        val previousAge = (emitter.ageTicks - 1) / TICKS_PER_SECOND
        val age = emitter.ageTicks / TICKS_PER_SECOND
        variables["v.emitter_age"] = age
        variables["variable.emitter_age"] = age
        variables["emitter_age"] = age
        variables["emitter_lifetime"] = resolveSeconds(
            effect.emitter.lifetime.activeTime,
            variables,
            emitter.random,
            0.0,
        )
        if (!emitter.initialized) {
            emitter.initialized = true
            Molang.execute(effect.emitter.startExpressions, variables, emitter.random)
            for (event in effect.emitter.creationEvents) {
                runEvent(emitter, null, event)
            }
        }
        Molang.execute(effect.emitter.updateExpressions, variables, emitter.random)
        for (curve in effect.curves) curve.apply(variables, null)

        val action = effect.emitter.lifetime.action(
            emitter.started,
            age,
            variables,
            emitter.random,
        )
        when (action) {
            SnowstormParticles.EmitterAction.GO -> {
                val result = effect.emitter.rate.emitCount(
                    emitter.started,
                    emitter.particles.size,
                    emitter.overflow,
                    variables,
                    emitter.random,
                )
                emitter.overflow = result.second
                emitter.started = true
                var count = result.first
                val remaining = MAX_PARTICLES - activeParticleCount()
                count = count.coerceAtMost(remaining.coerceAtLeast(0))
                count = count.coerceAtMost(MAX_PARTICLES_PER_EMITTER - emitter.particles.size)
                for (index in 0 until count) {
                    if (emitter.particles.size >= MAX_PARTICLES_PER_EMITTER) break
                    spawnParticle(emitter)
                }
            }
            SnowstormParticles.EmitterAction.NOTHING -> {
                // Waiting for an expression emitter to activate.
            }
            SnowstormParticles.EmitterAction.STOP -> {
                stopEmitter(emitter)
            }
            SnowstormParticles.EmitterAction.RESET -> {
                emitter.started = false
                emitter.overflow = 0.0
            }
        }
        if (!emitter.stopped) {
            runTimelineEvents(emitter, effect.emitter.eventTimeline, previousAge, age)
        }
        emitter.ageTicks++
    }

    private fun stopEmitter(emitter: ActiveEmitter) {
        emitter.stopped = true
        if (!emitter.expirationsRun) {
            emitter.expirationsRun = true
            for (event in emitter.effect.emitter.expirationEvents) {
                runEvent(emitter, null, event)
            }
        }
    }

    private fun updateEmitterVariables(emitter: ActiveEmitter, variables: MutableMap<String, Double>) {
        variables["q.entity_width"] = emitter.width
        variables["q.entity_height"] = emitter.height
        variables["q.entity_size"] = max(emitter.width, emitter.height)
        variables["q.entity_radius"] = max(emitter.width, emitter.height) / 2.0
        variables["q.entity_scale"] = emitter.entityScale
        variables["entity_width"] = emitter.width
        variables["entity_height"] = emitter.height
        variables["entity_size"] = max(emitter.width, emitter.height)
        variables["entity_radius"] = max(emitter.width, emitter.height) / 2.0
        variables["entity_scale"] = emitter.entityScale
        variables["q.entity.is_user"] = 0.0
        variables["q.entity.uuid"] = 0.0
        variables["q.missed"] = 0.0
        variables["q.hurt"] = 0.0
        variables["q.failed"] = 0.0
        val target = emitter.target
        if (target != null) {
            val dx = target.x - emitter.origin.x
            val dy = target.y - emitter.origin.y
            val dz = target.z - emitter.origin.z
            val distance = sqrt(dx * dx + dy * dy + dz * dz)
            variables["q.target_deltax"] = dx
            variables["q.target_deltay"] = -dy
            variables["q.target_deltaz"] = dz
            variables["q.target_distance"] = distance
            variables["target_deltax"] = dx
            variables["target_deltay"] = -dy
            variables["target_deltaz"] = dz
            variables["target_distance"] = distance
            variables["v.target_deltax"] = dx
            variables["v.target_deltay"] = -dy
            variables["v.target_deltaz"] = dz
            variables["v.target_distance"] = distance
        }
    }

    private fun spawnParticle(emitter: ActiveEmitter) {
        if (emitter.particles.size >= MAX_PARTICLES_PER_EMITTER) return
        if (activeParticleCount() >= MAX_PARTICLES) return
        val effect = emitter.effect
        if (nearbyPlayers(emitter.origin).isEmpty()) return
        val particleRandom = Random()
        val randomValues = doubleArrayOf(
            particleRandom.nextDouble(),
            particleRandom.nextDouble(),
            particleRandom.nextDouble(),
            particleRandom.nextDouble(),
        )
        val variables = mutableMapOf<String, Double>()
        variables.putAll(emitter.variables)
        for (index in 1..4) {
            variables["v.particle_random_$index"] = randomValues[index - 1]
            variables["variable.particle_random_$index"] = randomValues[index - 1]
        }
        variables["v.particle_age"] = 0.0
        variables["v.particle_lifetime"] = 0.0
        for (curve in effect.curves) curve.apply(variables, null)

        val shape = effect.emitter.shape
        val local = shape.sample(variables, particleRandom, emitter.width, emitter.height)
        val x = emitter.origin.x + local[0]
        val y = emitter.origin.y + local[1]
        val z = emitter.origin.z + local[2]
        val center = shape.center(variables, particleRandom)
        val emitterCenter = doubleArrayOf(
            emitter.origin.x + center[0],
            emitter.origin.y + center[1],
            emitter.origin.z + center[2],
        )
        val initial = initialVelocity(emitter, effect, variables, particleRandom, x, y, z, emitterCenter)
        val maxAge = Molang.tryEval(effect.particle.maxAge, variables, particleRandom)
        val lifetimeTicks = (maxAge * TICKS_PER_SECOND).roundToInt().coerceAtLeast(0)
        val hasAgeDependentUv = uvHasAgeDependency(effect)
        val particle = ActiveParticle(
            emitter = emitter,
            effect = effect,
            textureId = textureId(effect.particle.texture),
            random = particleRandom,
            variables = variables,
            x = x,
            y = y,
            z = z,
            vx = initial[0],
            vy = initial[1],
            vz = initial[2],
            lifetimeTicks = lifetimeTicks,
            maxAgeSeconds = maxAge.coerceAtLeast(0.0),
            roll = Molang.tryEval(rotationStart(effect), variables, particleRandom),
            previousRoll = Molang.tryEval(rotationStart(effect), variables, particleRandom),
            angularVelocity = Molang.tryEval(rotationSpeed(effect), variables, particleRandom) / TICKS_PER_SECOND,
            viewX = initial[0],
            viewY = initial[1],
            viewZ = initial[2],
            ageDependentUv = hasAgeDependentUv,
        )
        particle.variables["v.particle_lifetime"] = particle.maxAgeSeconds
        emitter.particles.add(particle)
        for (event in effect.particle.creationEvents) {
            runEvent(emitter, particle, event)
        }
        updateParticleDisplay(particle, 0.0)
    }

    private fun rotationStart(effect: SnowstormParticles.Effect): String =
        when (val rotation = effect.particle.rotation) {
            is SnowstormParticles.Rotation.Dynamic -> rotation.startRotation
            is SnowstormParticles.Rotation.Parametric -> rotation.expression
        }

    private fun rotationSpeed(effect: SnowstormParticles.Effect): String =
        when (val rotation = effect.particle.rotation) {
            is SnowstormParticles.Rotation.Dynamic -> rotation.speed
            is SnowstormParticles.Rotation.Parametric -> "0"
        }

    private fun initialVelocity(
        emitter: ActiveEmitter,
        effect: SnowstormParticles.Effect,
        variables: Map<String, Double>,
        random: Random,
        px: Double,
        py: Double,
        pz: Double,
        emitterCenter: DoubleArray,
    ): DoubleArray {
        return when (val motion = effect.particle.motion) {
            is SnowstormParticles.Motion.Static -> doubleArrayOf(0.0, 0.0, 0.0)
            is SnowstormParticles.Motion.Parametric -> doubleArrayOf(0.0, 0.0, 0.0)
            is SnowstormParticles.Motion.Dynamic -> {
                val direction = directionVector(
                    motion.direction,
                    variables,
                    random,
                    px,
                    py,
                    pz,
                    emitterCenter,
                )
                val speed = Molang.tryEval(motion.speed, variables, random) / TICKS_PER_SECOND
                doubleArrayOf(direction[0] * speed, direction[1] * speed, direction[2] * speed)
            }
        }
    }

    private fun directionVector(
        spec: SnowstormParticles.DirectionSpec,
        variables: Map<String, Double>,
        random: Random,
        px: Double,
        py: Double,
        pz: Double,
        emitterCenter: DoubleArray,
    ): DoubleArray {
        return when (spec.mode) {
            SnowstormParticles.DirectionMode.INWARDS -> normalize(
                doubleArrayOf(emitterCenter[0] - px, emitterCenter[1] - py, emitterCenter[2] - pz),
                random,
            )
            SnowstormParticles.DirectionMode.OUTWARDS -> normalize(
                doubleArrayOf(px - emitterCenter[0], py - emitterCenter[1], pz - emitterCenter[2]),
                random,
            )
            SnowstormParticles.DirectionMode.CUSTOM -> normalize(
                spec.custom?.resolve(variables, random) ?: doubleArrayOf(0.0, 0.0, 1.0),
                random,
            )
        }
    }

    private fun normalize(value: DoubleArray, random: Random): DoubleArray {
        val length = sqrt(value[0] * value[0] + value[1] * value[1] + value[2] * value[2])
        if (length < 1e-9) {
            return normalize(
                doubleArrayOf(
                    random.nextDouble() - 0.5,
                    random.nextDouble() - 0.5,
                    random.nextDouble() - 0.5,
                ),
                random,
            )
        }
        return doubleArrayOf(value[0] / length, value[1] / length, value[2] / length)
    }

    private fun tickParticle(particle: ActiveParticle) {
        if (particle.dead) return
        val effect = particle.effect
        val variables = particle.variables
        val ageSeconds = particle.ageTicks / TICKS_PER_SECOND
        val maxAgeSeconds = particle.maxAgeSeconds
        variables["v.particle_age"] = ageSeconds
        variables["variable.particle_age"] = ageSeconds
        variables["v.particle_lifetime"] = maxAgeSeconds
        variables["variable.particle_lifetime"] = maxAgeSeconds
        for (curve in effect.curves) curve.apply(variables, null)
        Molang.execute(effect.particle.updateExpressions, variables, particle.random)

        particle.angularVelocity = nextAngularVelocity(particle, variables)
        val killed = particle.ageTicks >= particle.lifetimeTicks ||
            (!effect.particle.killExpression.isBlank() &&
                Molang.boolean(effect.particle.killExpression, variables, particle.random))
        if (killed) {
            for (event in effect.particle.expirationEvents) {
                runEvent(particle.emitter, particle, event)
            }
            particle.dead = true
            return
        }

        when (val motion = effect.particle.motion) {
            is SnowstormParticles.Motion.Static -> {
                // Static motion keeps its (zero) velocity.
            }
            is SnowstormParticles.Motion.Dynamic -> {
                val acceleration = motion.acceleration.resolve(variables, particle.random)
                val drag = Molang.tryEval(motion.drag, variables, particle.random)
                particle.vx += (acceleration[0] - particle.vx * 20.0 * drag) / 400.0
                particle.vy += (acceleration[1] - particle.vy * 20.0 * drag) / 400.0
                particle.vz += (acceleration[2] - particle.vz * 20.0 * drag) / 400.0
            }
            is SnowstormParticles.Motion.Parametric -> {
                val offset = motion.offset.resolve(variables, particle.random)
                val targetX = particle.emitter.origin.x + offset[0]
                val targetY = particle.emitter.origin.y + offset[1]
                val targetZ = particle.emitter.origin.z + offset[2]
                particle.vx = targetX - particle.x
                particle.vy = targetY - particle.y
                particle.vz = targetZ - particle.z
            }
        }

        particle.previousRoll = particle.roll
        particle.roll = particle.previousRoll - particle.angularVelocity
        val speedSquared = particle.vx * particle.vx + particle.vy * particle.vy + particle.vz * particle.vz
        if (speedSquared > 1e-12) {
            val length = sqrt(speedSquared)
            particle.viewX = particle.vx / length
            particle.viewY = particle.vy / length
            particle.viewZ = particle.vz / length
        }

        val previousAge = particle.ageTicks / TICKS_PER_SECOND
        moveParticle(particle, variables)
        particle.ageTicks++
        val age = particle.ageTicks / TICKS_PER_SECOND
        runTimelineEvents(particle.emitter, effect.particle.timeline, previousAge, age)
        updateParticleDisplay(particle, age)
    }

    private fun nextAngularVelocity(
        particle: ActiveParticle,
        variables: Map<String, Double>,
    ): Double {
        return when (val rotation = particle.effect.particle.rotation) {
            is SnowstormParticles.Rotation.Dynamic -> {
                val acceleration = Molang.tryEval(rotation.acceleration, variables, particle.random)
                val drag = Molang.tryEval(rotation.drag, variables, particle.random)
                val next = particle.angularVelocity * 20.0 + acceleration
                val dragValue = next * drag
                val value = if (abs(dragValue) > abs(next)) {
                    particle.angularVelocity
                } else {
                    particle.angularVelocity + (next - dragValue - particle.angularVelocity * 20.0)
                }
                value / 20.0
            }
            is SnowstormParticles.Rotation.Parametric -> {
                val target = Molang.tryEval(rotation.expression, variables, particle.random)
                (target - (-particle.roll)) / 20.0
            }
        }
    }

    private fun moveParticle(particle: ActiveParticle, variables: Map<String, Double>) {
        val collision = particle.effect.particle.collision
        val enabled = !collision.enabled.isBlank() &&
            Molang.boolean(collision.enabled, variables, particle.random)
        val newX = particle.x + particle.vx
        val newY = particle.y + particle.vy
        val newZ = particle.z + particle.vz
        if (!enabled) {
            particle.x = newX
            particle.y = newY
            particle.z = newZ
            return
        }
        val world = particle.emitter.origin.world
        val solid = world != null && isSolid(world, newX, newY, newZ)
        if (!solid) {
            val headSolid = world != null && isSolid(world, newX, newY + 0.05, newZ)
            if (!headSolid) {
                particle.x = newX
                particle.y = newY
                particle.z = newZ
                return
            }
        }
        if (collision.expiresOnContact) {
            particle.dead = true
            return
        }
        val bounciness = Molang.tryEval(collision.bounciness, variables, particle.random)
        val speedSquared = particle.vx * particle.vx + particle.vy * particle.vy + particle.vz * particle.vz
        if (bounciness > 0.0 && speedSquared > 1e-8) {
            particle.vx = -bounciness * particle.vx
            particle.vy = -bounciness * particle.vy
            particle.vz = -bounciness * particle.vz
        } else {
            val friction = Molang.tryEval(collision.friction, variables, particle.random)
            val speed = sqrt(speedSquared)
            if (speed * TICKS_PER_SECOND <= friction) {
                particle.vx = 0.0
                particle.vy = 0.0
                particle.vz = 0.0
            } else {
                val scale = (1.0 - (friction / TICKS_PER_SECOND) / speed).coerceIn(0.0, 1.0)
                particle.vx *= scale
                particle.vy *= scale
                particle.vz *= scale
            }
        }
    }

    private fun isSolid(world: org.bukkit.World, x: Double, y: Double, z: Double): Boolean {
        return try {
            val type = world.getBlockAt(x.toInt(), y.toInt(), z.toInt()).type
            type.isSolid
        } catch (_: RuntimeException) {
            false
        }
    }

    private fun runTimelineEvents(
        emitter: ActiveEmitter,
        timeline: List<SnowstormParticles.TimedEvents>,
        previousTime: Double,
        newTime: Double,
    ) {
        if (timeline.isEmpty()) return
        for (timed in timeline) {
            if (timed.time in previousTime..newTime) {
                for (event in timed.events) {
                    runEvent(emitter, null, event)
                }
            }
        }
    }

    private fun runEvent(emitter: ActiveEmitter, particle: ActiveParticle?, eventName: String) {
        val event = emitter.effect.events[eventName] ?: return
        val eventParticle = event.particle
        if (eventParticle != null && emitter.eventDepth < MAX_EVENT_DEPTH) {
            val effectId = resolveString(eventParticle.effect, emitter.strings)
            val childEffect = effect(effectId)
            if (childEffect != null && emitters.size < MAX_EMITTERS) {
                val type = eventParticle.type.lowercase(Locale.ROOT)
                val particleBased = type.contains("particle")
                val origin = if (particle != null && particleBased) {
                    Location(
                        emitter.origin.world,
                        particle.x,
                        particle.y,
                        particle.z,
                        emitter.origin.yaw,
                        emitter.origin.pitch,
                    )
                } else {
                    emitter.origin.clone()
                }
                val child = ActiveEmitter(
                    plugin = emitter.plugin,
                    effect = childEffect,
                    origin = origin,
                    target = emitter.target?.clone(),
                    width = emitter.width,
                    height = emitter.height,
                    entityScale = emitter.entityScale,
                    random = emitter.random,
                    depth = emitter.depth + 1,
                    eventDepth = emitter.eventDepth + 1,
                    strings = emitter.strings,
                )
                child.variables.putAll(emitter.variables)
                eventParticle.preExpression?.let { expression ->
                    Molang.execute(expression, child.variables, child.random)
                }
                emitters.add(child)
            }
        }
        event.sound?.let { raw ->
            val sound = soundName(raw)
            if (sound.isNotEmpty()) {
                val location = if (particle != null) {
                    Location(emitter.origin.world, particle.x, particle.y, particle.z)
                } else {
                    emitter.origin
                }
                CobblemonSounds.playNearby(location, sound, 1.0F)
            }
        }
        event.expression?.let { expression ->
            Molang.execute(expression, emitter.variables, emitter.random)
        }
    }

    // ---------------------------------------------------------------------
    // Particle display update
    // ---------------------------------------------------------------------

    private fun updateParticleDisplay(particle: ActiveParticle, ageSeconds: Double) {
        val effect = particle.effect
        val variables = particle.variables
        variables["v.particle_age"] = ageSeconds
        variables["variable.particle_age"] = ageSeconds
        variables["v.particle_lifetime"] = particle.maxAgeSeconds
        variables["variable.particle_lifetime"] = particle.maxAgeSeconds
        for (curve in effect.curves) curve.apply(variables, null)
        Molang.execute(effect.particle.renderExpressions, variables, particle.random)

        val sizeX = abs(Molang.tryEval(effect.particle.sizeX, variables, particle.random)).toFloat()
        val sizeY = abs(Molang.tryEval(effect.particle.sizeY, variables, particle.random)).toFloat()
        val scaleX = (sizeX * 4.0F / 3.0F).coerceAtLeast(0.0001F)
        val scaleY = (sizeY * 4.0F / 3.0F).coerceAtLeast(0.0001F)
        val tint = effect.particle.tinting.color(variables, particle.random)
        val color = tintColor(tint)

        val regions = frameRegions(particle, variables)
        val frame = SnowstormParticles.frameAt(
            effect,
            ageSeconds,
            particle.maxAgeSeconds.coerceAtLeast(1e-6),
            variables,
            particle.random,
        )
        val region = when (val uv = effect.particle.uv) {
            is SnowstormParticles.UV.Static -> regions.firstOrNull()
            is SnowstormParticles.UV.Animated -> {
                regions.firstOrNull { it.frame == frame } ?: regions.lastOrNull()
            }
        }
        val modelKey = region?.let { ParticlePackModels.modelKeyFor(it) }
        if (modelKey == null) {
            removeDisplay(particle)
            return
        }
        val world = particle.emitter.origin.world ?: return
        val billboard = billboardFor(effect.particle.cameraMode)
        val yaw = fixedYaw(particle, billboard)
        val pitch = fixedPitch(particle, billboard)
        val display = particle.display?.takeIf { it.isValid } ?: createDisplay(
            particle,
            world,
            modelKey,
            color,
            billboard,
            scaleX,
            scaleY,
            yaw,
            pitch,
        ) ?: return
        if (particle.displayModelKey != modelKey) {
            display.setItemStack(particleItem(modelKey, color))
            particle.displayModelKey = modelKey
            particle.displayColor = color
        } else if (particle.displayColor != color) {
            val current = display.getItemStack()
            val meta = current.itemMeta
            if (meta != null) {
                val component = meta.getCustomModelDataComponent()
                component.setColors(listOf(Color.fromRGB(color)))
                meta.setCustomModelDataComponent(component)
                current.itemMeta = meta
                display.setItemStack(current)
            }
            particle.displayColor = color
        }
        if (particle.displayScaleX != scaleX || particle.displayScaleY != scaleY ||
            particle.displayRoll != particle.roll.toFloat()
        ) {
            try {
                display.transformation = transformation(
                    scaleX,
                    scaleY,
                    particle.roll.toFloat(),
                )
            } catch (_: RuntimeException) {
                // The display may have been removed between checks.
            }
            particle.displayScaleX = scaleX
            particle.displayScaleY = scaleY
            particle.displayRoll = particle.roll.toFloat()
        }
        val moved = particle.displayLocationDistance(display)
        val orientationChanged = particle.displayYaw != yaw || particle.displayPitch != pitch
        if (moved > 1e-6 || orientationChanged) {
            try {
                display.teleport(Location(world, particle.x, particle.y, particle.z, yaw, pitch))
            } catch (_: RuntimeException) {
                return
            }
            particle.displayYaw = yaw
            particle.displayPitch = pitch
        }
    }

    private fun ActiveParticle.displayLocationDistance(display: ItemDisplay): Double {
        val location = display.location
        if (location.world !== emitter.origin.world) return Double.MAX_VALUE
        val dx = location.x - x
        val dy = location.y - y
        val dz = location.z - z
        return dx * dx + dy * dy + dz * dz
    }

    private fun frameRegions(
        particle: ActiveParticle,
        variables: Map<String, Double>,
    ): List<SnowstormParticles.FrameRegion> {
        val cached = particle.regions
        if (cached != null && !particle.ageDependentUv) return cached
        val regions = try {
            SnowstormParticles.frameRegions(
                particle.effect,
                particle.textureId,
                variables,
                particle.random,
            )
        } catch (_: RuntimeException) {
            emptyList()
        }
        particle.regions = regions
        return regions
    }

    private fun createDisplay(
        particle: ActiveParticle,
        world: org.bukkit.World,
        modelKey: String,
        color: Int,
        billboard: Display.Billboard,
        scaleX: Float,
        scaleY: Float,
        yaw: Float,
        pitch: Float,
    ): ItemDisplay? {
        return try {
            val location = Location(world, particle.x, particle.y, particle.z, yaw, pitch)
            val display = world.spawn(location, ItemDisplay::class.java)
            display.isPersistent = false
            display.isInvulnerable = true
            display.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.NONE)
            display.setBillboard(billboard)
            display.setViewRange(1.0F)
            display.setItemStack(particleItem(modelKey, color))
            display.transformation = transformation(scaleX, scaleY, particle.roll.toFloat())
            particle.display = display
            particle.displayModelKey = modelKey
            particle.displayColor = color
            particle.displayScaleX = scaleX
            particle.displayScaleY = scaleY
            particle.displayRoll = particle.roll.toFloat()
            particle.displayYaw = yaw
            particle.displayPitch = pitch
            particle.displayBillboard = billboard
            display
        } catch (_: RuntimeException) {
            null
        }
    }

    private fun particleItem(modelKey: String, color: Int): ItemStack {
        val item = ItemStack(Material.PAPER)
        val meta = item.itemMeta ?: return item
        meta.setItemModel(NamespacedKey(GeneratedResourcePack.NAMESPACE, modelKey))
        val component = meta.getCustomModelDataComponent()
        component.setColors(listOf(Color.fromRGB(color)))
        meta.setCustomModelDataComponent(component)
        item.itemMeta = meta
        return item
    }

    private fun transformation(scaleX: Float, scaleY: Float, rollDegrees: Float): Transformation {
        return Transformation(
            Vector3f(0.0F, 0.0F, 0.0F),
            AxisAngle4f(Math.toRadians(rollDegrees.toDouble()).toFloat(), 0.0F, 0.0F, 1.0F),
            Vector3f(scaleX, scaleY, 1.0F),
            AxisAngle4f(0.0F, 0.0F, 0.0F, 1.0F),
        )
    }

    private fun billboardFor(cameraMode: SnowstormParticles.CameraMode): Display.Billboard {
        return when (cameraMode) {
            SnowstormParticles.CameraMode.ROTATE_XYZ,
            SnowstormParticles.CameraMode.LOOKAT_XYZ,
            -> Display.Billboard.CENTER
            SnowstormParticles.CameraMode.ROTATE_Y,
            SnowstormParticles.CameraMode.LOOKAT_Y,
            -> Display.Billboard.VERTICAL
            else -> Display.Billboard.FIXED
        }
    }

    private fun fixedYaw(particle: ActiveParticle, billboard: Display.Billboard): Float {
        if (billboard != Display.Billboard.FIXED) return 0.0F
        val emitter = particle.emitter
        return when (emitter.effect.particle.cameraMode) {
            SnowstormParticles.CameraMode.EMITTER_TRANSFORM_YZ -> emitter.origin.yaw + 90.0F
            SnowstormParticles.CameraMode.EMITTER_TRANSFORM_XY,
            SnowstormParticles.CameraMode.EMITTER_TRANSFORM_XZ,
            -> emitter.origin.yaw
            SnowstormParticles.CameraMode.DIRECTION_X -> {
                val horizontal = sqrt(particle.viewX * particle.viewX + particle.viewZ * particle.viewZ)
                if (horizontal < 1e-6) emitter.origin.yaw + 90.0F
                else Math.toDegrees(atan2(particle.viewX, particle.viewZ)).toFloat() - 90.0F
            }
            else -> {
                val horizontal = sqrt(particle.viewX * particle.viewX + particle.viewZ * particle.viewZ)
                if (horizontal < 1e-6) emitter.origin.yaw
                else Math.toDegrees(atan2(particle.viewX, particle.viewZ)).toFloat()
            }
        }
    }

    private fun fixedPitch(particle: ActiveParticle, billboard: Display.Billboard): Float {
        if (billboard != Display.Billboard.FIXED) return 0.0F
        val emitter = particle.emitter
        return when (emitter.effect.particle.cameraMode) {
            SnowstormParticles.CameraMode.EMITTER_TRANSFORM_XZ -> 90.0F
            SnowstormParticles.CameraMode.EMITTER_TRANSFORM_YZ,
            SnowstormParticles.CameraMode.EMITTER_TRANSFORM_XY,
            -> 0.0F
            SnowstormParticles.CameraMode.DIRECTION_X,
            SnowstormParticles.CameraMode.DIRECTION_Z,
            -> {
                val horizontal = sqrt(particle.viewX * particle.viewX + particle.viewZ * particle.viewZ)
                if (horizontal < 1e-6) 0.0F
                else -Math.toDegrees(atan2(particle.viewY, horizontal)).toFloat()
            }
            SnowstormParticles.CameraMode.DIRECTION_Y -> {
                val horizontal = sqrt(particle.viewX * particle.viewX + particle.viewZ * particle.viewZ)
                Math.toDegrees(atan2(horizontal, particle.viewY)).toFloat()
            }
            else -> 0.0F
        }
    }

    private fun removeDisplay(particle: ActiveParticle) {
        val display = particle.display
        particle.display = null
        particle.displayModelKey = null
        particle.displayScaleX = Float.NaN
        particle.displayScaleY = Float.NaN
        particle.displayRoll = Float.NaN
        particle.displayColor = Int.MIN_VALUE
        particle.displayYaw = Float.NaN
        particle.displayPitch = Float.NaN
        if (display != null && display.isValid) {
            try {
                display.remove()
            } catch (_: RuntimeException) {
                // The world may already be unloading.
            }
        }
    }

    private fun tintColor(tint: DoubleArray): Int {
        val red = (tint.getOrElse(0) { 1.0 } * 255.0).roundToInt().coerceIn(0, 255)
        val green = (tint.getOrElse(1) { 1.0 } * 255.0).roundToInt().coerceIn(0, 255)
        val blue = (tint.getOrElse(2) { 1.0 } * 255.0).roundToInt().coerceIn(0, 255)
        return (red shl 16) or (green shl 8) or blue
    }

    // ---------------------------------------------------------------------
    // Scheduler / helpers
    // ---------------------------------------------------------------------

    private fun ensureTick(plugin: CobblemonPaperPlugin) {
        pluginRef = plugin
        if (tickTask != null && !tickTask!!.isCancelled) return
        try {
            tickTask = plugin.server.scheduler.runTaskTimer(
                plugin,
                Runnable { tick() },
                0L,
                1L,
            )
        } catch (_: RuntimeException) {
            tickTask = null
        }
    }

    private fun tick() {
        val plugin = pluginRef ?: return
        if (!plugin.isEnabled) {
            shutdown()
            return
        }
        tickActions()
        tickEmitters()
        if (actions.isEmpty() && emitters.isEmpty()) {
            tickTask?.cancel()
            tickTask = null
        }
    }

    private fun schedule(plugin: CobblemonPaperPlugin, delayTicks: Long, task: () -> Unit) {
        pluginRef = plugin
        if (delayTicks <= 0L) {
            task()
            return
        }
        try {
            plugin.server.scheduler.runTaskLater(
                plugin,
                Runnable {
                    if (pluginRef === plugin && plugin.isEnabled) task()
                },
                delayTicks,
            )
        } catch (_: RuntimeException) {
            // The plugin may be disabling.
        }
    }

    private fun nearbyPlayers(location: Location): List<Player> {
        val world = location.world ?: return emptyList()
        return try {
            world.players.filter {
                it.location.distanceSquared(location) <= VIEW_DISTANCE_SQUARED
            }
        } catch (_: RuntimeException) {
            emptyList()
        }
    }

    private fun buildIdentifierIndex(): Map<String, String> {
        val map = linkedMapOf<String, String>()
        val stream = SnowstormEffects::class.java.classLoader.getResourceAsStream(PARTICLE_INDEX)
            ?: return map
        val entries = stream.bufferedReader(Charsets.UTF_8).useLines { lines ->
            lines.map { it.trim() }.filter { it.isNotEmpty() }.toList()
        }
        for (entry in entries) {
            val json = parseJson(PARTICLE_ROOT + entry) ?: continue
            val identifier = try {
                SnowstormParticles.identifier(json)
            } catch (_: RuntimeException) {
                null
            } ?: continue
            map.putIfAbsent(identifier, entry)
        }
        return map
    }

    private fun buildActionIndex(): Map<String, String> {
        val map = linkedMapOf<String, String>()
        val stream = SnowstormEffects::class.java.classLoader.getResourceAsStream(ACTION_INDEX)
            ?: return map
        stream.bufferedReader(Charsets.UTF_8).useLines { lines ->
            for (raw in lines) {
                val entry = raw.trim()
                if (entry.isEmpty() || !entry.endsWith(".json")) continue
                val name = entry.substringAfterLast('/').removeSuffix(".json")
                map.putIfAbsent(name, entry.removeSuffix(".json"))
            }
        }
        return map
    }

    private fun actionTimelineById(identifier: String): BedrockActionEffects.Timeline? {
        val raw = resolveString(identifier, emptyMap()).trim()
            .substringAfter(':')
            .substringAfterLast('/')
            .removeSuffix(".json")
        if (raw.isEmpty()) return null
        val path = actionIndex[raw] ?: raw
        val timeline = actionTimeline(path)
        if (timeline != null) return timeline
        // Fall back to the conventional folders when no index is available.
        return actionTimeline("moves/$raw")
            ?: actionTimeline("misc/$raw")
            ?: actionTimeline("statuses/$raw")
            ?: actionTimeline("damages/$raw")
            ?: actionTimeline("activates/$raw")
    }

    private fun parseJson(path: String): JsonObject? {
        return try {
            val stream = SnowstormEffects::class.java.classLoader.getResourceAsStream(path) ?: return null
            stream.bufferedReader(Charsets.UTF_8).use { reader ->
                JsonParser.parseReader(reader).asJsonObject
            }
        } catch (_: RuntimeException) {
            null
        }
    }

    private fun effect(identifier: String): SnowstormParticles.Effect? {
        val id = try {
            SnowstormParticles.normalizeIdentifier(identifier)
        } catch (_: RuntimeException) {
            return null
        }
        effects[id]?.let { return it }
        if (id in missingEffects) return null
        val entry = identifierIndex[id]
        if (entry == null) {
            missingEffects.add(id)
            return null
        }
        val json = parseJson(PARTICLE_ROOT + entry)
        val parsed = if (json != null) {
            try {
                SnowstormParticles.parse(json)
            } catch (_: RuntimeException) {
                null
            }
        } else {
            null
        }
        if (parsed == null) {
            missingEffects.add(id)
        }
        effects[id] = parsed
        return parsed
    }

    private fun actionTimeline(path: String): BedrockActionEffects.Timeline? {
        if (actionTimelines.containsKey(path)) return actionTimelines[path]
        val json = parseJson(ACTION_ROOT + path + ".json")
        val parsed = if (json != null) {
            try {
                BedrockActionEffects.parse(json)
            } catch (_: RuntimeException) {
                null
            }
        } else {
            null
        }
        actionTimelines[path] = parsed
        return parsed
    }

    private fun textureId(rawTexture: String): String {
        return textureIds.getOrPut(rawTexture) {
            try {
                ParticlePackModels.textureId(rawTexture)
            } catch (_: RuntimeException) {
                SnowstormParticles.FALLBACK_TEXTURE
            }
        }
    }

    private fun normalizeStatus(status: String?): String? {
        val raw = status?.trim()?.lowercase(Locale.ROOT)
            ?.replace(Regex("[^a-z0-9_ ]"), "") ?: return null
        if (raw.isEmpty()) return null
        return when {
            raw.contains("burn") || raw == "brn" -> "burn"
            raw.contains("paraly") || raw.contains("par") && raw.length <= 4 -> "paralysis"
            raw.contains("badly") && raw.contains("poison") -> "poisonbadly"
            raw.contains("toxic") || raw == "tox" -> "poisonbadly"
            raw.contains("poison") || raw == "psn" -> "poison"
            raw.contains("sleep") || raw == "slp" -> "sleep"
            raw.contains("confus") -> "confused"
            raw.contains("attract") || raw.contains("infatuat") -> "attract"
            else -> raw.replace(' ', '_')
        }
    }

    private fun categoryValue(category: String?): Double {
        return when (category?.trim()?.lowercase(Locale.ROOT)) {
            "status" -> 0.0
            "physical" -> 1.0
            "special" -> 2.0
            else -> 1.0
        }
    }

    /** Resolves the small string expression subset used by original action effect JSON. */
    private fun resolveString(raw: String, strings: Map<String, String>): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        if (!trimmed.contains('+')) return simpleString(trimmed, strings)
        val parts = trimmed.split('+')
        val builder = StringBuilder()
        for (part in parts) {
            builder.append(simpleString(part.trim(), strings))
        }
        return builder.toString()
    }

    private fun simpleString(value: String, strings: Map<String, String>): String {
        if (value.length >= 2 && (
                (value.startsWith("'") && value.endsWith("'")) ||
                    (value.startsWith("\"") && value.endsWith("\""))
                )
        ) {
            return value.substring(1, value.length - 1)
        }
        strings[value]?.let { return it }
        if (value.startsWith("q.")) {
            strings["query." + value.removePrefix("q.")]?.let { return it }
        }
        if (value.startsWith("query.")) {
            strings["q." + value.removePrefix("query.")]?.let { return it }
        }
        return value
    }

    private fun soundName(raw: String): String {
        val value = raw.trim().trim('\'', '"')
        return value.removePrefix("cobblemon:")
    }

    private fun resolveSeconds(
        expression: String,
        variables: Map<String, Double>,
        random: Random,
        default: Double,
    ): Double {
        if (expression.isBlank()) return default
        return try {
            Molang.tryEval(expression, variables, random).let {
                if (it.isNaN()) default else it
            }
        } catch (_: RuntimeException) {
            default
        }
    }

    private fun ticks(seconds: Double): Int {
        if (!seconds.isFinite() || seconds <= 0.0) return 0
        return ceil(seconds * TICKS_PER_SECOND).toInt().coerceAtLeast(0)
    }

    private fun uvHasAgeDependency(effect: SnowstormParticles.Effect): Boolean {
        val text = buildString {
            when (val uv = effect.particle.uv) {
                is SnowstormParticles.UV.Static -> {
                    append(uv.value.startU).append(' ').append(uv.value.startV).append(' ')
                    append(uv.value.uSize).append(' ').append(uv.value.vSize)
                }
                is SnowstormParticles.UV.Animated -> {
                    append(uv.value.startU).append(' ').append(uv.value.startV).append(' ')
                    append(uv.value.uSize).append(' ').append(uv.value.vSize).append(' ')
                    append(uv.value.stepU).append(' ').append(uv.value.stepV).append(' ')
                    append(uv.value.maxFrame)
                }
            }
        }
        if (text.contains("particle_age") || text.contains("particle_lifetime") ||
            text.contains("emitter_age")
        ) {
            return true
        }
        for (curve in effect.curves) {
            val input = curve.input
            if (!input.contains("particle_age") && !input.contains("particle_lifetime") &&
                !input.contains("emitter_age")
            ) {
                continue
            }
            val name = curve.name.removePrefix("variable.").removePrefix("v.")
            if (name.isNotBlank() && (text.contains(curve.name) || text.contains(name))) {
                return true
            }
        }
        return false
    }

    private fun addEntityVariables(
        variables: MutableMap<String, Double>,
        anchor: Anchor,
        other: Anchor,
    ) {
        variables["q.entity_height"] = anchor.height
        variables["q.entity_width"] = anchor.width
        variables["q.entity_size"] = max(anchor.width, anchor.height)
        variables["q.entity_radius"] = max(anchor.width, anchor.height) / 2.0
        variables["q.entity_scale"] = anchor.scale
        variables["q.entity.is_user"] = if (anchor.isUser) 1.0 else 0.0
        variables["q.entity.uuid"] = 0.0
        variables["q.missed"] = 0.0
        variables["q.hurt"] = 0.0
        variables["q.failed"] = 0.0
        val dx = other.location.x - anchor.location.x
        val dy = other.location.y - anchor.location.y
        val dz = other.location.z - anchor.location.z
        variables["q.target_deltax"] = dx
        variables["q.target_deltay"] = -dy
        variables["q.target_deltaz"] = dz
        variables["q.target_distance"] = sqrt(dx * dx + dy * dy + dz * dz)
    }

    private fun locatorOffset(
        plugin: CobblemonPaperPlugin,
        locator: String,
        anchor: Anchor,
    ): org.bukkit.util.Vector {
        val exact = PokemonDisplay.locatorOffset(plugin, anchor.standId, locator, anchor.height)
        if (exact != null) return exact
        val name = locator.lowercase(Locale.ROOT)
        val y = when {
            name.contains("hat") || name.contains("top") -> anchor.height * 0.95
            name.contains("head") || name.contains("mouth") || name.contains("special") ||
                name.contains("effect") -> anchor.height * 0.7
            name.contains("foot") || name.contains("feet") || name.contains("bottom") -> 0.0
            else -> anchor.height * 0.5
        }
        return org.bukkit.util.Vector(0.0, y, 0.0)
    }

    private fun safeId(value: String): String {
        return value.trim().lowercase(Locale.ROOT)
            .substringAfter(':')
            .replace(Regex("[^a-z0-9_]"), "")
    }
}

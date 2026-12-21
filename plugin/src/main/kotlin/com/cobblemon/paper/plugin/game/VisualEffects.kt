package com.cobblemon.paper.plugin.game

import com.cobblemon.paper.plugin.CobblemonPaperPlugin
import com.cobblemon.paper.plugin.audio.CobblemonSounds
import com.cobblemon.paper.plugin.resource.GeneratedResourcePack
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.Particle
import org.bukkit.entity.ItemDisplay
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.bukkit.scheduler.BukkitRunnable
import org.bukkit.util.Transformation
import org.joml.AxisAngle4f
import org.joml.Vector3f
import kotlin.math.PI
import kotlin.math.sin

/**
 * Server-side world visuals for Poké Balls and Showdown battle events.
 *
 * Poké Ball throws, shakes, capture success/failure, send-out and return use
 * the original ball item models from the resource pack and the original
 * `poke_ball.*` sound events. Battle effects are synchronized to the same
 * Showdown messages that drive the battle chat and play the original move
 * actor/target sounds, original attack/faint pose states on the Pokémon rig and
 * vanilla particles for hit, status and faint effects (the original client
 * Snowstorm particle definitions require the Cobblemon client mod and are not
 * reproduced by vanilla particles).
 */
object VisualEffects {
    private const val BALL_SCALE = 0.35F

    private fun ballStack(plugin: CobblemonPaperPlugin, ballId: String): ItemStack? =
        PokeballItems.create(plugin, ballId, 1)

    private fun spawnBall(plugin: CobblemonPaperPlugin, location: Location, ballId: String): ItemDisplay? {
        val world = location.world ?: return null
        val stack = ballStack(plugin, ballId) ?: return null
        return try {
            world.spawn(location, ItemDisplay::class.java).apply {
                isPersistent = false
                isInvulnerable = true
                setItemStack(stack)
                setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.NONE)
                transformation = ballTransformation(0F)
            }
        } catch (_: RuntimeException) {
            null
        }
    }

    private fun ballTransformation(angleDegrees: Float): Transformation =
        Transformation(
            Vector3f(0F, 0F, 0F),
            AxisAngle4f(Math.toRadians(angleDegrees.toDouble()).toFloat(), 1F, 0F, 0F),
            Vector3f(BALL_SCALE, BALL_SCALE, BALL_SCALE),
            AxisAngle4f(0F, 0F, 1F, 0F),
        )

    private fun ballShakeTransformation(angleDegrees: Float): Transformation =
        Transformation(
            Vector3f(0F, 0F, 0F),
            AxisAngle4f(Math.toRadians(angleDegrees.toDouble()).toFloat(), 0F, 0F, 1F),
            Vector3f(BALL_SCALE, BALL_SCALE, BALL_SCALE),
            AxisAngle4f(0F, 0F, 1F, 0F),
        )

    /** Animates a thrown Poké Ball from the player to [target] using the original ball model. */
    fun throwBall(plugin: CobblemonPaperPlugin, player: Player, target: Location, ballId: String) {
        val world = target.world ?: return
        val start = player.location.clone().add(0.0, 1.25, 0.0)
        val display = spawnBall(plugin, start, ballId) ?: return
        CobblemonSounds.playNearby(player.location, "poke_ball.throw", 0.8F)
        val startYaw = player.location.yaw
        try {
            object : BukkitRunnable() {
                var tick = 0
                override fun run() {
                    if (!display.isValid || tick > FLIGHT_TICKS) {
                        if (display.isValid) display.remove()
                        cancel()
                        return
                    }
                    val t = tick.toDouble() / FLIGHT_TICKS
                    val x = start.x + (target.x - start.x) * t
                    val z = start.z + (target.z - start.z) * t
                    val baseY = start.y + (target.y + 0.4 - start.y) * t
                    val y = baseY + sin(t * PI) * 0.8
                    display.teleport(Location(world, x, y, z, startYaw + tick * 35F, 0F))
                    display.transformation = ballTransformation(tick * 45F)
                    tick++
                    if (tick > FLIGHT_TICKS) {
                        if (display.isValid) display.remove()
                        CobblemonSounds.playNearby(target, "poke_ball.hit", 0.5F)
                        world.spawnParticle(Particle.CRIT, target.clone().add(0.0, 0.5, 0.0), 8, 0.15, 0.15, 0.15, 0.05)
                        cancel()
                    }
                }
            }.runTaskTimer(plugin, 0L, 1L)
        } catch (_: RuntimeException) {
            if (display.isValid) display.remove()
        }
    }

    /**
     * Shows the original Poké Ball capture process at [target]: the ball lands,
     * shakes [shakes] times with `poke_ball.shake`, then opens with the success
     * sound or breaks free with `poke_ball.break`.
     */
    fun capture(
        plugin: CobblemonPaperPlugin,
        target: Location,
        ballId: String,
        shakes: Int,
        success: Boolean,
        delayTicks: Long = FLIGHT_TICKS.toLong(),
    ) {
        val world = target.world ?: return
        try {
            object : BukkitRunnable() {
                var display: ItemDisplay? = null
                var tick = 0
                var shakesDone = 0
                var finished = false
                val shakeTicks = 7
                val totalShakeTicks = shakes.coerceIn(0, 3) * shakeTicks

                override fun run() {
                    if (finished) {
                        cancel()
                        return
                    }
                    if (display == null) {
                        display = spawnBall(plugin, target.clone().add(0.0, 0.35, 0.0), ballId)
                        if (display == null) {
                            cancel()
                            return
                        }
                        CobblemonSounds.playNearby(target, "poke_ball.open", 0.5F)
                    }
                    val ball = display ?: return
                    if (!ball.isValid) {
                        cancel()
                        return
                    }
                    tick++
                    if (shakesDone < shakes.coerceIn(0, 3) && tick <= totalShakeTicks) {
                        val phase = (tick - 1) % shakeTicks
                        val angle = if (phase < 4) sin(phase / 4.0 * PI).toFloat() * 35F else 0F
                        ball.transformation = ballShakeTransformation(angle)
                        if (phase == 0) {
                            ball.transformation = ballTransformation(0F)
                            CobblemonSounds.playNearby(target, "poke_ball.shake", 0.7F)
                        }
                        if (phase == shakeTicks - 1) shakesDone++
                        return
                    }
                    val extra = tick - totalShakeTicks
                    if (extra == 1) {
                        ball.transformation = ballTransformation(0F)
                        if (success) {
                            CobblemonSounds.playNearby(target, "poke_ball.capture_succeeded", 0.7F)
                            CobblemonSounds.playNearby(target, "poke_ball.shut", 0.6F)
                            SnowstormEffects.playBallCapture(
                                plugin,
                                ballId,
                                target.clone().add(0.0, 0.35, 0.0),
                                true,
                            )
                            if (!GeneratedResourcePack.hasOriginalAssets()) {
                                world.spawnParticle(
                                    Particle.HEART, target.clone().add(0.0, 0.7, 0.0), 12, 0.35, 0.35, 0.35, 0.02,
                                )
                                world.spawnParticle(
                                    Particle.CRIT, target.clone().add(0.0, 0.7, 0.0), 16, 0.4, 0.4, 0.4, 0.1,
                                )
                            }
                        } else {
                            CobblemonSounds.playNearby(target, "poke_ball.break", 0.9F)
                            if (!GeneratedResourcePack.hasOriginalAssets()) {
                                world.spawnParticle(
                                    Particle.CLOUD, target.clone().add(0.0, 0.7, 0.0), 18, 0.4, 0.3, 0.4, 0.02,
                                )
                            }
                        }
                    }
                    if (extra == 1 && !success) {
                        ball.remove()
                        finished = true
                        cancel()
                        return
                    }
                    if (extra >= 12) {
                        ball.remove()
                        finished = true
                        cancel()
                    }
                }
            }.runTaskTimer(plugin, delayTicks, 1L)
        } catch (_: RuntimeException) {
            // The plugin may be disabling.
        }
    }

    /** Plays the original send-out ball opening and the species cry. */
    fun sendOut(
        plugin: CobblemonPaperPlugin,
        location: Location,
        ballId: String,
        speciesId: String,
        formName: String? = null,
        shiny: Boolean = false,
        battle: Boolean = false,
    ) {
        val world = location.world ?: return
        CobblemonSounds.playNearby(location, if (shiny) "poke_ball.shiny_send_out" else "poke_ball.send_out", 0.6F)
        CobblemonSounds.playNearby(location, "poke_ball.open", 0.6F)
        SnowstormEffects.playBallSendOut(
            plugin,
            ballId,
            battle,
            location.clone().add(0.0, 0.5, 0.0),
        )
        if (!GeneratedResourcePack.hasOriginalAssets()) {
            try {
                world.spawnParticle(Particle.CRIT, location.clone().add(0.0, 0.7, 0.0), 20, 0.4, 0.4, 0.4, 0.1)
                world.spawnParticle(Particle.END_ROD, location.clone().add(0.0, 0.7, 0.0), 10, 0.3, 0.3, 0.3, 0.02)
            } catch (_: RuntimeException) {
                // Particle types are always present in 1.21; ignore a shutting down world.
            }
        }
        CobblemonSounds.playCry(location, speciesId, formName, 0.8F)
    }

    /** Plays the original recall sound and a return particle burst. */
    fun recall(location: Location) {
        val world = location.world ?: return
        CobblemonSounds.playNearby(location, "poke_ball.recall", 0.7F)
        try {
            world.spawnParticle(Particle.CLOUD, location.clone().add(0.0, 0.6, 0.0), 10, 0.3, 0.3, 0.3, 0.02)
        } catch (_: RuntimeException) {
            // Ignore a shutting down world.
        }
    }

    fun particleForType(type: String?): Particle = when (type?.lowercase()) {
        "fire" -> Particle.FLAME
        "water" -> Particle.SPLASH
        "electric" -> Particle.ELECTRIC_SPARK
        "grass", "bug" -> Particle.HAPPY_VILLAGER
        "ice" -> Particle.SNOWFLAKE
        "dragon" -> Particle.DRAGON_BREATH
        "psychic", "fairy" -> Particle.ENCHANT
        "ghost", "dark", "poison" -> Particle.PORTAL
        "flying" -> Particle.CLOUD
        "ground", "rock", "steel", "fighting", "normal" -> Particle.CRIT
        else -> Particle.CRIT
    }

    /**
     * Move actor/target effects at [location] and [target], synced to Showdown
     * move messages. The original move action effect JSON (`data/cobblemon/action_effects/moves`)
     * is played first; the vanilla burst is used only when it is unavailable.
     */
    fun battleMove(
        plugin: CobblemonPaperPlugin,
        location: Location,
        target: Location?,
        standId: java.util.UUID?,
        speciesId: String?,
        moveId: String,
        moveType: String?,
        damageCategory: String? = null,
    ) {
        if (SnowstormEffects.playMove(
                plugin,
                moveId,
                speciesId,
                standId,
                location,
                target,
                moveType,
                damageCategory,
            )
        ) {
            return
        }
        CobblemonSounds.playMove(location, moveId, target = false)
        if (target != null) {
            CobblemonSounds.playMove(target, moveId, target = true)
            val world = target.world
            if (world != null) {
                try {
                    world.spawnParticle(
                        particleForType(moveType),
                        target.clone().add(0.0, 0.8, 0.0),
                        18, 0.4, 0.4, 0.4, 0.08,
                    )
                } catch (_: RuntimeException) {
                    // Ignore a shutting down world.
                }
            }
        }
        val world = location.world
        if (world != null) {
            try {
                world.spawnParticle(
                    Particle.ENCHANT,
                    location.clone().add(0.0, 1.0, 0.0),
                    10, 0.35, 0.35, 0.35, 0.05,
                )
            } catch (_: RuntimeException) {
                // Ignore a shutting down world.
            }
        }
    }

    fun battleHit(
        plugin: CobblemonPaperPlugin,
        location: Location,
        standId: java.util.UUID?,
        target: Location?,
    ) {
        if (SnowstormEffects.playGenericDamage(plugin, standId, location, target)) return
        val world = location.world ?: return
        try {
            world.spawnParticle(Particle.CRIT, location.clone().add(0.0, 0.8, 0.0), 16, 0.35, 0.35, 0.35, 0.15)
            world.spawnParticle(Particle.SMOKE, location.clone().add(0.0, 0.8, 0.0), 8, 0.25, 0.25, 0.25, 0.02)
        } catch (_: RuntimeException) {
            // Ignore a shutting down world.
        }
    }

    fun battleStatus(
        plugin: CobblemonPaperPlugin,
        location: Location,
        standId: java.util.UUID?,
        status: String?,
    ) {
        if (SnowstormEffects.playStatus(plugin, status, standId, location, null)) return
        val world = location.world ?: return
        val code = status?.lowercase() ?: return
        val particle = when {
            code.contains("brn") || code.contains("burn") -> Particle.FLAME
            code.contains("par") -> Particle.ELECTRIC_SPARK
            code.contains("frz") || code.contains("freeze") -> Particle.SNOWFLAKE
            code.contains("slp") || code.contains("sleep") -> Particle.CLOUD
            code.contains("psn") || code.contains("poison") -> Particle.WITCH
            else -> Particle.ENCHANT
        }
        try {
            world.spawnParticle(particle, location.clone().add(0.0, 0.8, 0.0), 16, 0.35, 0.5, 0.35, 0.03)
        } catch (_: RuntimeException) {
            // Ignore a shutting down world.
        }
    }

    fun battleFaint(location: Location, speciesId: String?, formName: String?) {
        val world = location.world ?: return
        try {
            world.spawnParticle(Particle.CLOUD, location.clone().add(0.0, 0.5, 0.0), 24, 0.45, 0.35, 0.45, 0.02)
            world.spawnParticle(Particle.PORTAL, location.clone().add(0.0, 0.5, 0.0), 16, 0.35, 0.35, 0.35, 0.05)
        } catch (_: RuntimeException) {
            // Ignore a shutting down world.
        }
        if (speciesId != null) {
            CobblemonSounds.playCry(location, speciesId, formName, 0.6F, 0.75F)
        }
    }

    fun battleEnd(location: Location, victory: Boolean) {
        val world = location.world ?: return
        try {
            world.spawnParticle(
                if (victory) Particle.TOTEM_OF_UNDYING else Particle.CLOUD,
                location.clone().add(0.0, 1.0, 0.0),
                if (victory) 24 else 16, 0.5, 0.5, 0.5, 0.08,
            )
        } catch (_: RuntimeException) {
            // Ignore a shutting down world.
        }
    }

    private const val FLIGHT_TICKS = 8
}

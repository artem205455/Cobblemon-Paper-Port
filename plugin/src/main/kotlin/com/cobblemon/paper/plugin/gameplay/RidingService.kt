package com.cobblemon.paper.plugin.gameplay

import com.cobblemon.paper.engine.pokemon.Pokemon
import com.cobblemon.paper.engine.riding.RideService
import com.cobblemon.paper.engine.riding.RideSettingsRegistry
import com.cobblemon.paper.engine.riding.RidingStat
import com.cobblemon.paper.engine.riding.RidingStyle
import com.cobblemon.paper.plugin.CobblemonPaperPlugin
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.entity.ArmorStand
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.Listener
import org.bukkit.event.player.PlayerJoinEvent
import org.bukkit.event.player.PlayerMoveEvent
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.event.player.PlayerToggleSneakEvent
import org.bukkit.persistence.PersistentDataType
import org.bukkit.scheduler.BukkitTask
import org.bukkit.util.Vector
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs

/**
 * Server-side riding: `/cobblemon ride <slot>` starts riding the chosen party
 * Pokémon with its species `riding` behaviour and ride settings. The ridden
 * Pokémon is represented by a persistent ArmorStand following the rider;
 * riding style (LAND/LIQUID/AIR) is selected from the environment, the speed,
 * jump and stamina values come from the original ride stat expressions, and
 * stamina drains while moving/sprinting and regenerates while still.
 */
class RidingService(private val plugin: CobblemonPaperPlugin) : Listener {
    data class Ride(
        val playerId: UUID,
        val pokemon: Pokemon,
        var style: RidingStyle,
        val markerId: UUID,
        var stamina: Double,
        var maxStamina: Double,
        var infiniteStamina: Boolean,
        var speed: Double,
        var jump: Double,
        val previousAllowFlight: Boolean,
        val previousFlying: Boolean,
        val previousWalkSpeed: Float,
        val previousFlySpeed: Float,
        var lastLocation: Location,
        var movingTicks: Int = 0,
        var startedAt: Long = System.currentTimeMillis(),
    )

    private val rides = ConcurrentHashMap<UUID, Ride>()
    private var task: BukkitTask? = null

    private fun key(name: String): NamespacedKey = NamespacedKey(plugin, name)

    fun start() {
        if (task != null) return
        task = plugin.server.scheduler.runTaskTimer(plugin, Runnable { tickAll() }, 1L, 1L)
    }

    fun shutdown() {
        task?.cancel()
        task = null
        for (ride in rides.values.toList()) {
            dismount(ride.playerId, styleChange = false)
        }
        rides.clear()
    }

    fun ride(player: Player, slotNumber: Int): Boolean {
        val game = plugin.games ?: run {
            player.sendMessage(Component.text("Cobblemon engine is not ready yet.", NamedTextColor.RED))
            return false
        }
        if (rides.containsKey(player.uniqueId)) {
            player.sendMessage(Component.text("You are already riding a Pokémon.", NamedTextColor.YELLOW))
            return false
        }
        val session = plugin.sessions?.session(player.uniqueId) ?: run {
            player.sendMessage(Component.text("Your Pokémon data is not loaded yet.", NamedTextColor.YELLOW))
            return false
        }
        val pokemon = session.stores?.party?.get(slotNumber - 1) ?: run {
            player.sendMessage(Component.text("Party slot $slotNumber is empty.", NamedTextColor.RED))
            return false
        }
        if (pokemon.isFainted) {
            player.sendMessage(Component.text("${pokemon.describe()} cannot be ridden while fainted.", NamedTextColor.RED))
            return false
        }
        if (pokemon.form.riding.isEmpty) {
            player.sendMessage(Component.text(
                "${pokemon.species.name} cannot be ridden (no species riding behaviours).",
                NamedTextColor.YELLOW,
            ))
            return false
        }
        val style = RideService.bestStyle(
            pokemon,
            inWater = player.isInWater,
            flying = !player.isOnGround && !player.isInsideVehicle && player.allowFlight,
        ) ?: run {
            player.sendMessage(Component.text(
                "${pokemon.species.name} has no riding style available here.",
                NamedTextColor.YELLOW,
            ))
            return false
        }
        val registry = game.rideSettings
        val speed = RideService.compute(pokemon, registry, style, "speedExpr") ?: 0.0
        val stamina = RideService.compute(pokemon, registry, style, "staminaExpr") ?: 0.0
        val jump = RideService.compute(pokemon, registry, style, "jumpExpr") ?: 0.0
        val infinite = RideService.boolean(pokemon, registry, style, "infiniteStamina", false)
        val marker = spawnMarker(player, pokemon, style)
        val ride = Ride(
            playerId = player.uniqueId,
            pokemon = pokemon,
            style = style,
            markerId = marker.uniqueId,
            stamina = if (infinite) 1.0 else 1.0,
            maxStamina = if (infinite) 1.0 else maxOf(stamina, 1.0),
            infiniteStamina = infinite,
            speed = speed,
            jump = jump,
            previousAllowFlight = player.allowFlight,
            previousFlying = player.isFlying,
            previousWalkSpeed = player.walkSpeed,
            previousFlySpeed = player.flySpeed,
            lastLocation = player.location.clone(),
        )
        rides[player.uniqueId] = ride
        applyMovement(player, ride)
        player.sendMessage(Component.text(
            "Now riding ${pokemon.describe()} [${style.name}: speed ${"%.2f".format(speed)}, " +
                "stamina ${"%.1f".format(stamina)}, jump ${"%.2f".format(jump)}" +
                (if (infinite) ", infinite stamina" else "") + "]. " +
                "Sneak or use /cobblemon dismount to get off.",
            NamedTextColor.GREEN,
        ))
        return true
    }

    fun dismount(playerId: UUID, styleChange: Boolean): Boolean {
        val ride = rides.remove(playerId) ?: return false
        val player = plugin.server.getPlayer(playerId)
        if (player != null) {
            player.allowFlight = ride.previousAllowFlight
            player.isFlying = ride.previousFlying
            player.walkSpeed = ride.previousWalkSpeed
            player.flySpeed = ride.previousFlySpeed
            if (!styleChange) {
                player.sendMessage(Component.text(
                    "Dismounted ${ride.pokemon.describe()}.", NamedTextColor.GRAY,
                ))
            }
        }
        removeMarker(ride)
        return true
    }

    fun dismount(player: Player): Boolean {
        if (!rides.containsKey(player.uniqueId)) {
            player.sendMessage(Component.text("You are not riding a Pokémon.", NamedTextColor.YELLOW))
            return false
        }
        return dismount(player.uniqueId, styleChange = false)
    }

    fun activeRide(player: Player): Ride? = rides[player.uniqueId]

    private fun spawnMarker(player: Player, pokemon: Pokemon, style: RidingStyle): ArmorStand {
        val stand = player.world.spawn(player.location, ArmorStand::class.java)
        stand.setMarker(false)
        stand.setBasePlate(false)
        stand.setVisible(false)
        stand.setGravity(false)
        stand.setInvulnerable(true)
        stand.setCustomNameVisible(true)
        stand.customName(Component.text(
            "${pokemon.describe()} (${style.name})",
            NamedTextColor.AQUA,
        ))
        stand.persistentDataContainer.set(
            key(RIDE_MARKER_KEY), PersistentDataType.STRING, player.uniqueId.toString(),
        )
        return stand
    }

    private fun removeMarker(ride: Ride) {
        val entity = plugin.server.getEntity(ride.markerId) ?: return
        entity.remove()
    }

    private fun applyMovement(player: Player, ride: Ride) {
        when (ride.style) {
            RidingStyle.LAND -> {
                player.allowFlight = false
                player.isFlying = false
                player.walkSpeed = (ride.speed * 0.5).coerceIn(0.2, 1.0).toFloat()
            }
            RidingStyle.LIQUID -> {
                player.allowFlight = false
                player.isFlying = false
                player.walkSpeed = (ride.speed * 0.35).coerceIn(0.15, 0.9).toFloat()
            }
            RidingStyle.AIR -> {
                player.allowFlight = true
                player.isFlying = true
                player.flySpeed = (ride.speed / 20.0).coerceIn(0.05, 1.0).toFloat()
            }
        }
    }

    private fun tickAll() {
        if (!plugin.isAcceptingTasks) return
        for (ride in rides.values.toList()) {
            val player = plugin.server.getPlayer(ride.playerId)
            if (player == null || !player.isOnline || player.isDead) {
                dismount(ride.playerId, styleChange = true)
                continue
            }
            tick(player, ride)
        }
    }

    private fun tick(player: Player, ride: Ride) {
        val game = plugin.games ?: return
        val registry: RideSettingsRegistry = game.rideSettings
        val inWater = player.isInWater || player.location.block.type == Material.WATER
        val flying = !player.isOnGround && ride.style == RidingStyle.AIR
        val desired = RideService.bestStyle(ride.pokemon, inWater = inWater, flying = flying)
        if (desired != null && desired != ride.style) {
            val available = RideService.compute(ride.pokemon, registry, desired, "speedExpr") != null
            if (available) {
                ride.style = desired
                ride.speed = RideService.compute(ride.pokemon, registry, desired, "speedExpr") ?: 0.0
                ride.maxStamina = RideService.compute(
                    ride.pokemon, registry, desired, "staminaExpr",
                )?.coerceAtLeast(1.0) ?: 1.0
                ride.infiniteStamina = RideService.boolean(
                    ride.pokemon, registry, desired, "infiniteStamina", false,
                )
                ride.stamina = minOf(ride.stamina, 1.0)
                applyMovement(player, ride)
                player.sendMessage(Component.text(
                    "Riding style changed to ${desired.name}.", NamedTextColor.AQUA,
                ))
            }
        }

        val marker = plugin.server.getEntity(ride.markerId)
        if (marker != null) {
            marker.teleport(player.location.clone().add(0.0, 0.1, 0.0))
        }

        val distance = if (ride.lastLocation.world == player.location.world) {
            ride.lastLocation.distance(player.location)
        } else {
            0.0
        }
        ride.lastLocation = player.location.clone()
        val moving = distance > 0.01
        ride.movingTicks = if (moving) ride.movingTicks + 1 else 0

        if (ride.infiniteStamina) {
            ride.stamina = 1.0
            return
        }
        val drainRate = (1.0 / ride.maxStamina.coerceAtLeast(1.0)) / 20.0
        val sprinting = player.isSprinting && moving
        if (sprinting) {
            ride.stamina = (ride.stamina - drainRate).coerceAtLeast(0.0)
            if (ride.stamina <= 0.0) {
                player.isSprinting = false
                player.sendMessage(Component.text(
                    "${ride.pokemon.species.name} is out of stamina! Stop sprinting to recover.",
                    NamedTextColor.YELLOW,
                ))
            }
        } else if (moving) {
            // Walking drains at half the sprint rate.
            ride.stamina = (ride.stamina - drainRate * 0.5).coerceAtLeast(0.0)
        } else {
            ride.stamina = (ride.stamina + drainRate * 8.0).coerceAtMost(1.0)
        }

        if (ride.style == RidingStyle.LIQUID && inWater && moving && !player.isSneaking) {
            val look = player.location.direction.clone().setY(0.0)
            if (look.lengthSquared() > 0.001) {
                look.normalize().multiply(ride.speed * 0.12)
                look.setY(player.location.direction.y * 0.05)
                player.velocity = player.velocity.clone().multiply(0.6).add(look)
            }
        } else if (ride.style == RidingStyle.AIR && player.isFlying) {
            // The client moves the flying rider; the server only keeps the mount entity attached.
        }
    }

    @EventHandler
    fun onMove(event: PlayerMoveEvent) {
        if (event.from.world != event.to.world) {
            val ride = rides[event.player.uniqueId] ?: return
            ride.lastLocation = event.to.clone()
            return
        }
    }

    @EventHandler
    fun onSneak(event: PlayerToggleSneakEvent) {
        if (!event.isSneaking) return
        if (rides.containsKey(event.player.uniqueId)) {
            dismount(event.player.uniqueId, styleChange = false)
        }
    }

    @EventHandler
    fun onJoin(event: PlayerJoinEvent) {
        // Rides do not survive a reload of the plugin.
        rides.remove(event.player.uniqueId)
    }

    @EventHandler
    fun onQuit(event: PlayerQuitEvent) {
        dismount(event.player.uniqueId, styleChange = true)
    }

    companion object {
        const val RIDE_MARKER_KEY = "ride_marker"
    }
}

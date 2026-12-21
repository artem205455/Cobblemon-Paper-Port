package com.cobblemon.paper.plugin.gameplay

import com.cobblemon.paper.engine.pokemon.Pokemon
import com.cobblemon.paper.engine.riding.RideService
import com.cobblemon.paper.engine.riding.RideSettingsRegistry
import com.cobblemon.paper.engine.riding.RidingStyle
import com.cobblemon.paper.plugin.CobblemonPaperPlugin
import com.cobblemon.paper.plugin.audio.CobblemonSounds
import com.cobblemon.paper.plugin.game.PokemonDisplay
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.attribute.Attribute
import org.bukkit.entity.Entity
import org.bukkit.entity.HappyGhast
import org.bukkit.entity.Horse
import org.bukkit.entity.LivingEntity
import org.bukkit.entity.Player
import org.bukkit.entity.boat.OakBoat
import org.bukkit.event.EventHandler
import org.bukkit.event.Listener
import org.bukkit.event.player.PlayerJoinEvent
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.event.player.PlayerToggleSneakEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import org.bukkit.scheduler.BukkitTask
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.logging.Level

/**
 * Server-side riding: `/cobblemon ride <slot>` starts riding the chosen party
 * Pokémon with its species `riding` behaviour and ride settings. The player is
 * a real passenger of a controlled game entity: a saddled invisible horse for
 * LAND, an invisible boat for LIQUID and a harnessed invisible happy ghast for
 * AIR. The vehicle's speed and jump attributes come from the original ride
 * stat expressions, riding style is selected from the environment and the
 * entity is swapped when the style changes. Stamina drains while moving or
 * sprinting and regenerates while still.
 */
class RidingService(private val plugin: CobblemonPaperPlugin) : Listener {
    data class Ride(
        val playerId: UUID,
        val pokemon: Pokemon,
        var style: RidingStyle,
        var mountId: UUID,
        var stamina: Double,
        var maxStamina: Double,
        var infiniteStamina: Boolean,
        var speed: Double,
        var jump: Double,
        var lastLocation: Location,
        var displayId: UUID? = null,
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
        plugin.followers?.recallForRiding(player)
        val mount = spawnMount(player, player.location.clone(), pokemon, style, speed, jump) ?: run {
            player.sendMessage(Component.text(
                "Could not spawn the mount entity for ${pokemon.species.name}.",
                NamedTextColor.RED,
            ))
            return false
        }
        if (!mount.addPassenger(player)) {
            mount.remove()
            player.sendMessage(Component.text(
                "${pokemon.species.name} could not be mounted here.",
                NamedTextColor.RED,
            ))
            return false
        }
        val ride = Ride(
            playerId = player.uniqueId,
            pokemon = pokemon,
            style = style,
            mountId = mount.uniqueId,
            stamina = if (infinite) 1.0 else 1.0,
            maxStamina = if (infinite) 1.0 else maxOf(stamina, 1.0),
            infiniteStamina = infinite,
            speed = speed,
            jump = jump,
            lastLocation = mount.location.clone(),
            displayId = PokemonDisplay.spawnVisual(plugin, mount.location, pokemon),
        )
        rides[player.uniqueId] = ride
        playRideSound(player, style)
        player.sendMessage(Component.text(
            "Now riding ${pokemon.describe()} [${style.name}: speed ${"%.2f".format(speed)}, " +
                "stamina ${"%.1f".format(stamina)}, jump ${"%.2f".format(jump)}" +
                (if (infinite) ", infinite stamina" else "") + "]. " +
                "The mount is a real ${mountTypeName(mount)} entity. " +
                "Sneak or use /cobblemon dismount to get off.",
            NamedTextColor.GREEN,
        ))
        return true
    }

    fun dismount(playerId: UUID, styleChange: Boolean): Boolean {
        val ride = rides.remove(playerId) ?: return false
        PokemonDisplay.removeById(ride.displayId)
        ride.displayId = null
        val player = plugin.server.getPlayer(playerId)
        val mount = plugin.server.getEntity(ride.mountId)
        if (mount != null && player != null) {
            try {
                mount.removePassenger(player)
            } catch (e: RuntimeException) {
                plugin.logger.log(Level.WARNING, "Could not remove the rider from the mount", e)
            }
        }
        if (mount != null) {
            try {
                mount.remove()
            } catch (e: RuntimeException) {
                plugin.logger.log(Level.WARNING, "Could not remove the riding mount", e)
            }
        }
        // Remove any other mount still tagged for this player (for example a
        // mount left behind by a style switch) so dismounting never leaves a
        // controlled horse/boat/ghast behind.
        val world = player?.world ?: mount?.world
        if (world != null) {
            for (entity in world.entities.toList()) {
                if (entity === mount || entity === player) continue
                if (entity !is Horse && entity !is OakBoat && entity !is HappyGhast) continue
                val owner = entity.persistentDataContainer.get(
                    key(RIDE_MOUNT_KEY), PersistentDataType.STRING,
                ) ?: continue
                if (owner != playerId.toString()) continue
                try {
                    entity.remove()
                } catch (e: RuntimeException) {
                    plugin.logger.log(Level.WARNING, "Could not remove a leftover riding mount", e)
                }
            }
        }
        if (player != null && !styleChange) {
            player.sendMessage(Component.text(
                "Dismounted ${ride.pokemon.describe()}.", NamedTextColor.GRAY,
            ))
        }
        return true
    }

    fun dismount(player: Player): Boolean {
        if (!rides.containsKey(player.uniqueId)) {
            player.sendMessage(Component.text("You are not riding a Pokémon.", NamedTextColor.YELLOW))
            return false
        }
        return dismount(player.uniqueId, styleChange = false)
    }

    fun isRiding(playerId: UUID): Boolean = rides.containsKey(playerId)

    fun activeRide(player: Player): Ride? = rides[player.uniqueId]

    private fun equipSaddle(horse: Horse) {
        horse.inventory.setSaddle(ItemStack(Material.SADDLE))
        try {
            horse.equipment.setItem(EquipmentSlot.SADDLE, ItemStack(Material.SADDLE))
        } catch (e: RuntimeException) {
            plugin.logger.log(Level.FINE, "Could not equip the horse saddle slot directly", e)
        }
    }

    private fun spawnMount(
        player: Player,
        location: Location,
        pokemon: Pokemon,
        style: RidingStyle,
        speed: Double,
        jump: Double,
    ): Entity? {
        val world = location.world ?: return null
        val name = Component.text(
            "${pokemon.describe()} (${style.name})",
            NamedTextColor.AQUA,
        )
        val mount: Entity = when (style) {
            RidingStyle.LAND -> {
                val horse = world.spawn(location, Horse::class.java)
                horse.setTamed(true)
                horse.owner = player
                horse.setAdult()
                horse.setAware(false)
                horse.setRemoveWhenFarAway(false)
                horse.setSilent(true)
                horse.setInvisible(true)
                horse.setInvulnerable(true)
                horse.setPersistent(true)
                horse.setCustomNameVisible(true)
                horse.customName(name)
                horse.persistentDataContainer.set(
                    key(RIDE_MOUNT_KEY), PersistentDataType.STRING, player.uniqueId.toString(),
                )
                equipSaddle(horse)
                applyMountStats(horse, speed, jump)
                horse
            }
            RidingStyle.LIQUID -> {
                val boat = world.spawn(location, OakBoat::class.java)
                boat.setSilent(true)
                boat.setInvisible(true)
                boat.setInvulnerable(true)
                boat.setPersistent(true)
                boat.setGravity(true)
                boat.setCustomNameVisible(true)
                boat.customName(name)
                boat.persistentDataContainer.set(
                    key(RIDE_MOUNT_KEY), PersistentDataType.STRING, player.uniqueId.toString(),
                )
                boat
            }
            RidingStyle.AIR -> {
                val ghast = world.spawn(location, HappyGhast::class.java)
                ghast.setAdult()
                ghast.setAware(false)
                ghast.setRemoveWhenFarAway(false)
                ghast.setSilent(true)
                ghast.setInvisible(true)
                ghast.setInvulnerable(true)
                ghast.setPersistent(true)
                ghast.setGravity(false)
                ghast.setCustomNameVisible(true)
                ghast.customName(name)
                ghast.persistentDataContainer.set(
                    key(RIDE_MOUNT_KEY), PersistentDataType.STRING, player.uniqueId.toString(),
                )
                val harness = Material.matchMaterial("white_harness")
                    ?: Material.matchMaterial("harness")
                if (harness == null) {
                    plugin.logger.warning("No harness material is available for the AIR riding mount")
                    ghast.remove()
                    return null
                }
                ghast.equipment.setItem(EquipmentSlot.BODY, ItemStack(harness))
                applyMountStats(ghast, speed, jump)
                ghast
            }
        }
        return mount
    }

    private fun applyMountStats(mount: LivingEntity, speed: Double, jump: Double) {
        val movement = (speed * 0.6).coerceIn(0.05, 1.0)
        val jumpStrength = (jump * 0.5).coerceIn(0.1, 1.5)
        mount.getAttribute(Attribute.MOVEMENT_SPEED)?.baseValue = movement
        mount.getAttribute(Attribute.FLYING_SPEED)?.baseValue = movement
        mount.getAttribute(Attribute.JUMP_STRENGTH)?.baseValue = jumpStrength
        if (mount is Horse) mount.setJumpStrength(jumpStrength)
    }

    private fun switchMount(
        player: Player,
        ride: Ride,
        style: RidingStyle,
        location: Location,
    ): Boolean {
        val game = plugin.games ?: return false
        val registry: RideSettingsRegistry = game.rideSettings
        val speed = RideService.compute(ride.pokemon, registry, style, "speedExpr") ?: 0.0
        val stamina = RideService.compute(ride.pokemon, registry, style, "staminaExpr") ?: 0.0
        val jump = RideService.compute(ride.pokemon, registry, style, "jumpExpr") ?: 0.0
        val infinite = RideService.boolean(ride.pokemon, registry, style, "infiniteStamina", false)
        val oldMount = plugin.server.getEntity(ride.mountId)
        PokemonDisplay.removeById(ride.displayId)
        ride.displayId = null
        if (oldMount != null && player.vehicle?.uniqueId == oldMount.uniqueId) {
            oldMount.removePassenger(player)
        }
        val newMount = spawnMount(player, location, ride.pokemon, style, speed, jump)
        if (newMount == null || !newMount.addPassenger(player)) {
            newMount?.remove()
            oldMount?.remove()
            dismount(player.uniqueId, styleChange = true)
            return false
        }
        oldMount?.remove()
        ride.mountId = newMount.uniqueId
        ride.displayId = PokemonDisplay.spawnVisual(plugin, newMount.location, ride.pokemon)
        ride.style = style
        ride.speed = speed
        ride.maxStamina = if (infinite) 1.0 else maxOf(stamina, 1.0)
        ride.infiniteStamina = infinite
        ride.jump = jump
        ride.stamina = minOf(ride.stamina, 1.0)
        ride.lastLocation = newMount.location.clone()
        playRideSound(player, style)
        return true
    }

    private fun playRideSound(player: Player, style: RidingStyle) {
        val event = when (style) {
            RidingStyle.LIQUID -> "ride.loop.water_surface.stereo"
            RidingStyle.AIR -> "ride.loop.wind.stereo"
            RidingStyle.LAND -> return
        }
        CobblemonSounds.play(player, event, 0.35F)
    }

    private fun mountTypeName(mount: Entity): String = when (mount) {
        is Horse -> "horse"
        is OakBoat -> "boat"
        is HappyGhast -> "happy_ghast"
        else -> mount.type.key.value().lowercase()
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
        val mount = plugin.server.getEntity(ride.mountId)
        if (mount == null || !mount.isValid) {
            dismount(player.uniqueId, styleChange = true)
            return
        }
        if (player.vehicle?.uniqueId != mount.uniqueId) {
            // The player was ejected or the vehicle was removed by the server.
            dismount(player.uniqueId, styleChange = true)
            return
        }
        if (mount is Horse) {
            val saddleEquipped = try {
                mount.equipment.getItem(EquipmentSlot.SADDLE).type == Material.SADDLE
            } catch (_: RuntimeException) {
                false
            }
            val saddleInInventory = mount.inventory.saddle?.type == Material.SADDLE
            if (!saddleEquipped || !saddleInInventory) {
                equipSaddle(mount)
            }
        }
        val mountLocation = mount.location
        ride.displayId = PokemonDisplay.syncVisual(plugin, ride.displayId, mountLocation, ride.pokemon)
        val inWater = player.isInWater || mount.isInWater || mountLocation.block.type == Material.WATER
        val flying = ride.style == RidingStyle.AIR && !mount.isOnGround
        val desired = RideService.bestStyle(ride.pokemon, inWater = inWater, flying = flying)
        if (desired != null && desired != ride.style) {
            val available = RideService.compute(ride.pokemon, registry, desired, "speedExpr") != null
            if (available && switchMount(player, ride, desired, mountLocation.clone())) {
                player.sendMessage(Component.text(
                    "Riding style changed to ${desired.name}.", NamedTextColor.AQUA,
                ))
                return
            }
        }

        val distance = if (ride.lastLocation.world == mountLocation.world) {
            ride.lastLocation.distance(mountLocation)
        } else {
            0.0
        }
        ride.lastLocation = mountLocation.clone()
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
        const val RIDE_MOUNT_KEY = "ride_mount"
    }
}

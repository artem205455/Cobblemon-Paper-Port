package com.cobblemon.paper.plugin.npc

import com.cobblemon.paper.plugin.CobblemonPaperPlugin
import com.cobblemon.paper.plugin.game.GameItemStacks
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.Chunk
import org.bukkit.Location
import org.bukkit.NamespacedKey
import org.bukkit.block.Block
import org.bukkit.entity.ArmorStand
import org.bukkit.entity.Player
import org.bukkit.persistence.PersistentDataType
import java.util.UUID
import kotlin.random.Random

/**
 * World NPC trainer entities: each placement is saved in
 * plugins/Cobblemon/world_npcs.json and represented by a persistent
 * invisible ArmorStand carrying the trainer id in its PDC. Right-clicking the
 * entity starts the original NPC trainer battle.
 */
class WorldNpcService(private val plugin: CobblemonPaperPlugin) {
    data class Placement(
        val id: UUID,
        val npcId: String,
        val name: String,
        val world: String,
        val x: Double,
        val y: Double,
        val z: Double,
        val yaw: Float,
    )

    private val placements = linkedMapOf<UUID, Placement>()
    private val file get() = plugin.dataFolder.toPath().resolve("world_npcs.json").toFile()

    private fun key(name: String): NamespacedKey = NamespacedKey(plugin, name)

    fun all(): Collection<Placement> = placements.values

    fun load() {
        placements.clear()
        if (!file.isFile) return
        try {
            val parsed = JsonParser.parseReader(file.bufferedReader(Charsets.UTF_8))
            if (!parsed.isJsonArray) return
            for (element in parsed.asJsonArray) {
                if (!element.isJsonObject) continue
                val json = element.asJsonObject
                val id = json.string("id")?.let { UUID.fromString(it) } ?: continue
                val npcId = json.string("npcId") ?: continue
                val placement = Placement(
                    id = id,
                    npcId = npcId,
                    name = json.string("name") ?: npcId,
                    world = json.string("world") ?: continue,
                    x = json.double("x") ?: continue,
                    y = json.double("y") ?: continue,
                    z = json.double("z") ?: continue,
                    yaw = json.float("yaw") ?: 0F,
                )
                placements[id] = placement
            }
        } catch (e: RuntimeException) {
            plugin.logger.warning("Could not load world NPCs: ${e.message}")
            return
        }
        for (placement in placements.values) spawnIfMissing(placement)
    }

    fun save() {
        try {
            file.parentFile?.mkdirs()
            val array = JsonArray()
            for (placement in placements.values) {
                array.add(JsonObject().apply {
                    addProperty("id", placement.id.toString())
                    addProperty("npcId", placement.npcId)
                    addProperty("name", placement.name)
                    addProperty("world", placement.world)
                    addProperty("x", placement.x)
                    addProperty("y", placement.y)
                    addProperty("z", placement.z)
                    addProperty("yaw", placement.yaw)
                })
            }
            file.writeText(array.toString(), Charsets.UTF_8)
        } catch (e: RuntimeException) {
            plugin.logger.warning("Could not save world NPCs: ${e.message}")
        }
    }

    fun spawnAt(player: Player, rawNpcId: String): Placement? {
        val game = plugin.games ?: return null
        val npc = game.npcs.get(rawNpcId) ?: run {
            player.sendMessage(Component.text("Unknown trainer '$rawNpcId'.", NamedTextColor.RED))
            return null
        }
        val direction = player.location.direction.clone().setY(0.0)
        if (direction.lengthSquared() < 0.001) direction.setX(1.0)
        direction.normalize().multiply(3.0)
        val location = player.location.clone().add(direction)
        val world = location.world
        val y = if (world != null) {
            maxOf(location.y, world.getHighestBlockYAt(location.blockX, location.blockZ).toDouble() + 1.0)
        } else {
            location.y
        }
        val placement = Placement(
            id = UUID.randomUUID(),
            npcId = npc.id.toString(),
            name = npc.displayName,
            world = player.world.name,
            x = location.x,
            y = y,
            z = location.z,
            yaw = player.location.yaw,
        )
        placements[placement.id] = placement
        save()
        spawnIfMissing(placement)
        player.sendMessage(Component.text(
            "Spawned trainer ${placement.name} (${npc.id.path}) at ${location.blockX}, " +
                "${y.toInt()}, ${location.blockZ}.",
            NamedTextColor.GREEN,
        ))
        return placement
    }

    fun remove(player: Player, query: String): Boolean {
        val placement = placements.values.firstOrNull {
            it.id.toString().equals(query, ignoreCase = true) ||
                it.npcId.equals(query, ignoreCase = true) ||
                it.npcId.substringAfter(':').equals(query, ignoreCase = true) ||
                it.name.equals(query, ignoreCase = true)
        } ?: run {
            player.sendMessage(Component.text("No world trainer matches '$query'.", NamedTextColor.RED))
            return false
        }
        val entity = findEntity(placement)
        if (entity != null) {
            com.cobblemon.paper.plugin.game.PokemonDisplay.removeNpc(plugin, entity)
            entity.remove()
        }
        placements.remove(placement.id)
        save()
        player.sendMessage(Component.text(
            "Removed trainer ${placement.name} (${placement.id}).", NamedTextColor.GREEN,
        ))
        return true
    }

    fun spawnIfMissing(placement: Placement) {
        val world = plugin.server.getWorld(placement.world) ?: return
        if (!world.isChunkLoaded(placement.x.toInt() shr 4, placement.z.toInt() shr 4)) return
        val existing = findEntity(placement)
        if (existing != null) {
            com.cobblemon.paper.plugin.game.PokemonDisplay.attachNpc(plugin, existing, placement.npcId)
            return
        }
        spawnMarker(placement, world)
    }

    fun spawnInChunk(chunk: Chunk) {
        try {
            plugin.server.scheduler.runTask(plugin, Runnable {
                if (!chunk.isLoaded) return@Runnable
                for (placement in placements.values.toList()) {
                    if (placement.world != chunk.world.name) continue
                    if ((placement.x.toInt() shr 4) != chunk.x || (placement.z.toInt() shr 4) != chunk.z) continue
                    spawnIfMissing(placement)
                }
            })
        } catch (_: RuntimeException) {
            // The plugin was disabled before the task could be scheduled.
        }
    }

    private fun findEntity(placement: Placement): ArmorStand? {
        val world = plugin.server.getWorld(placement.world) ?: return null
        val location = Location(world, placement.x, placement.y, placement.z)
        return world.getNearbyEntities(location, 2.0, 3.0, 2.0)
            .filterIsInstance<ArmorStand>()
            .firstOrNull {
                it.persistentDataContainer.get(key(NPC_ENTITY_KEY), PersistentDataType.STRING) ==
                    placement.id.toString()
            }
    }

    private fun spawnMarker(placement: Placement, world: org.bukkit.World) {
        val location = Location(world, placement.x, placement.y, placement.z, placement.yaw, 0f)
        val stand = world.spawn(location, ArmorStand::class.java)
        stand.setMarker(false)
        stand.setBasePlate(false)
        stand.setVisible(false)
        stand.setGravity(false)
        stand.setInvulnerable(true)
        stand.setPersistent(true)
        stand.setCustomNameVisible(true)
        stand.customName(Component.text("${placement.name} (Trainer)", NamedTextColor.GOLD))
        stand.persistentDataContainer.set(
            key(NPC_KEY), PersistentDataType.STRING, placement.npcId,
        )
        stand.persistentDataContainer.set(
            key(NPC_ENTITY_KEY), PersistentDataType.STRING, placement.id.toString(),
        )
        com.cobblemon.paper.plugin.game.PokemonDisplay.attachNpc(plugin, stand, placement.npcId)
    }

    fun isNpc(entity: org.bukkit.entity.Entity): Boolean =
        entity.persistentDataContainer.has(key(NPC_KEY), PersistentDataType.STRING)

    /** Handles a right-click on a trainer ArmorStand. Returns true when it was an NPC. */
    fun onInteract(player: Player, stand: ArmorStand): Boolean {
        val npcId = stand.persistentDataContainer
            .get(key(NPC_KEY), PersistentDataType.STRING) ?: return false
        val game = plugin.games ?: return true
        val trainer = game.npcs.get(npcId) ?: run {
            player.sendMessage(Component.text(
                "Unknown trainer '$npcId'.", NamedTextColor.RED,
            ))
            return true
        }
        if (!trainer.canChallenge) {
            player.sendMessage(Component.text(
                "${trainer.displayName} cannot be challenged.", NamedTextColor.YELLOW,
            ))
            return true
        }
        val party = trainer.buildParty(game.species, Random.Default)
        if (party.isEmpty()) {
            player.sendMessage(Component.text(
                "${trainer.displayName} has no Pokémon to battle with.", NamedTextColor.RED,
            ))
            return true
        }
        val name = trainer.names.firstOrNull() ?: trainer.displayName
        if (game.startTrainerBattle(player, name, party) != null) {
            player.sendMessage(Component.text(
                "Trainer $name challenged you with ${party.size} Pokémon!",
                NamedTextColor.GOLD,
            ))
        }
        return true
    }

    companion object {
        const val NPC_KEY = "world_npc"
        const val NPC_ENTITY_KEY = "world_npc_entity"
    }

    private fun JsonObject.string(key: String): String? =
        get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString

    private fun JsonObject.double(key: String): Double? =
        get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asDouble

    private fun JsonObject.float(key: String): Float? =
        get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asFloat
}

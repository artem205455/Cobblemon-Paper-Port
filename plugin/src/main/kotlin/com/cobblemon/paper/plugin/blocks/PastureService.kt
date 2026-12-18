package com.cobblemon.paper.plugin.blocks

import com.cobblemon.paper.engine.pokemon.Pokemon
import com.cobblemon.paper.plugin.CobblemonPaperPlugin
import com.cobblemon.paper.plugin.game.PokemonDisplay
import com.cobblemon.paper.plugin.gui.GameGuis
import com.cobblemon.paper.plugin.session.PlayerSession
import com.cobblemon.paper.plugin.session.Placement
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.Location
import org.bukkit.NamespacedKey
import org.bukkit.block.Block
import org.bukkit.block.TileState
import org.bukkit.entity.ArmorStand
import org.bukkit.entity.Player
import org.bukkit.persistence.PersistentDataType
import java.util.Locale
import kotlin.math.cos
import kotlin.math.sin

/**
 * The Pasture block stores pastured Pokémon on the block entity's
 * PersistentDataContainer and represents each one with a marker ArmorStand
 * around the block. The Pasture GUI moves party Pokémon in and out.
 */
object PastureService {
    const val CAPACITY = 16
    const val MARKER_KEY = "pasture_marker"
    const val MARKER_POKEMON_KEY = "pasture_marker_pokemon"

    data class PastureState(val pokemon: MutableList<Pokemon>)

    fun blockKey(block: Block): String =
        "${block.world.name};${block.x};${block.y};${block.z}"

    fun blockFromKey(plugin: CobblemonPaperPlugin, key: String?): Block? {
        if (key.isNullOrBlank()) return null
        val parts = key.split(';')
        if (parts.size != 4) return null
        val world = plugin.server.getWorld(parts[0]) ?: return null
        val x = parts[1].toIntOrNull() ?: return null
        val y = parts[2].toIntOrNull() ?: return null
        val z = parts[3].toIntOrNull() ?: return null
        val block = world.getBlockAt(x, y, z)
        return block.takeIf { WorldBlockService.identify(plugin, it) == "pasture" }
    }

    private fun markerKey(plugin: CobblemonPaperPlugin): NamespacedKey =
        NamespacedKey(plugin, MARKER_KEY)

    private fun markerPokemonKey(plugin: CobblemonPaperPlugin): NamespacedKey =
        NamespacedKey(plugin, MARKER_POKEMON_KEY)

    fun read(plugin: CobblemonPaperPlugin, block: Block): MutableList<Pokemon> {
        val state = block.state as? TileState ?: return mutableListOf()
        val raw = WorldBlockService.readData(plugin, state, WorldBlockService.PASTURE_KEY)
            ?: return mutableListOf()
        val codec = plugin.games?.codec ?: return mutableListOf()
        return try {
            val parsed = com.google.gson.JsonParser.parseString(raw)
            if (!parsed.isJsonArray) return mutableListOf()
            parsed.asJsonArray.mapNotNull { element ->
                if (!element.isJsonObject) return@mapNotNull null
                try {
                    codec.decode(element.asJsonObject)
                } catch (_: RuntimeException) {
                    null
                }
            }.toMutableList()
        } catch (_: RuntimeException) {
            mutableListOf()
        }
    }

    fun write(plugin: CobblemonPaperPlugin, block: Block, pokemon: List<Pokemon>) {
        val state = block.state as? TileState ?: return
        val raw = encode(plugin, pokemon)
        WorldBlockService.writeData(plugin, state, WorldBlockService.PASTURE_KEY, raw)
    }

    private fun encode(plugin: CobblemonPaperPlugin, pokemon: List<Pokemon>): String {
        val codec = plugin.games?.codec
        val array = com.google.gson.JsonArray()
        if (codec != null) {
            pokemon.forEach { array.add(codec.encode(it)) }
        }
        return array.toString()
    }

    fun open(plugin: CobblemonPaperPlugin, player: Player, block: Block) {
        GameGuis.openPasture(plugin, player, block)
    }

    fun deposit(
        plugin: CobblemonPaperPlugin,
        player: Player,
        block: Block,
        partySlot: Int,
    ): Boolean {
        val session = plugin.sessions?.session(player.uniqueId) ?: run {
            player.sendMessage(Component.text("Your Pokémon data is not loaded yet.", NamedTextColor.YELLOW))
            return false
        }
        val stores = session.stores ?: return false
        val pokemon = stores.party.get(partySlot) ?: run {
            player.sendMessage(Component.text("That party slot is empty.", NamedTextColor.RED))
            return false
        }
        val current = read(plugin, block)
        if (current.size >= CAPACITY) {
            player.sendMessage(Component.text("The Pasture is full ($CAPACITY Pokémon).", NamedTextColor.RED))
            return false
        }
        session.stores = stores.withStore(stores.party.withSlot(partySlot, null))
        session.markDirty()
        current.add(pokemon)
        write(plugin, block, current)
        spawnMarkers(plugin, block)
        plugin.sessions?.saveNow(session)
        player.sendMessage(Component.text(
            "Moved ${pokemon.describe()} to the Pasture (${current.size}/$CAPACITY).",
            NamedTextColor.GREEN,
        ))
        return true
    }

    fun withdraw(
        plugin: CobblemonPaperPlugin,
        player: Player,
        block: Block,
        index: Int,
    ): Boolean {
        val session = plugin.sessions?.session(player.uniqueId) ?: run {
            player.sendMessage(Component.text("Your Pokémon data is not loaded yet.", NamedTextColor.YELLOW))
            return false
        }
        if (session.stores == null) return false
        val current = read(plugin, block)
        val pokemon = current.getOrNull(index) ?: run {
            player.sendMessage(Component.text("That Pasture slot is empty.", NamedTextColor.RED))
            return false
        }
        val placement: Placement? = try {
            session.place(pokemon)
        } catch (e: IllegalStateException) {
            player.sendMessage(Component.text(e.message ?: "Could not store Pokémon.", NamedTextColor.RED))
            return false
        }
        if (placement == null) {
            player.sendMessage(Component.text("Your party and PC are full.", NamedTextColor.RED))
            return false
        }
        current.removeAt(index)
        write(plugin, block, current)
        spawnMarkers(plugin, block)
        plugin.sessions?.saveNow(session)
        val where = if (placement.type == com.cobblemon.paper.engine.storage.StoreType.PARTY) "Party" else "PC"
        player.sendMessage(Component.text(
            "Withdrew ${pokemon.describe()} to $where slot ${placement.slot + 1}.",
            NamedTextColor.GREEN,
        ))
        return true
    }

    fun spawnMarkers(plugin: CobblemonPaperPlugin, block: Block) {
        removeMarkers(plugin, block)
        val game = plugin.games ?: return
        val pokemon = read(plugin, block)
        if (pokemon.isEmpty()) return
        val key = blockKey(block)
        val center = block.location.clone().add(0.5, 0.0, 0.5)
        pokemon.forEachIndexed { index, mon ->
            val angle = Math.toRadians((index * 360.0) / CAPACITY.coerceAtLeast(1))
            val radius = 2.5
            val location = Location(
                block.world,
                center.x + cos(angle) * radius,
                block.y + 1.0,
                center.z + sin(angle) * radius,
                (angle * 180.0 / Math.PI).toFloat(),
                0f,
            )
            val stand = block.world.spawn(location, ArmorStand::class.java)
            configureStand(stand)
            stand.customName(Component.text(
                "Pasture: ${mon.describe()}",
                if (mon.shiny) NamedTextColor.GOLD else NamedTextColor.GREEN,
            ))
            stand.persistentDataContainer.set(markerKey(plugin), PersistentDataType.STRING, key)
            stand.persistentDataContainer.set(
                markerPokemonKey(plugin), PersistentDataType.STRING,
                try {
                    game.codec.encode(mon).toString()
                } catch (_: RuntimeException) {
                    mon.uuid.toString()
                },
            )
            PokemonDisplay.attach(plugin, stand, mon)
        }
    }

    fun removeMarkers(plugin: CobblemonPaperPlugin, block: Block) {
        val key = blockKey(block)
        val entities = block.world.getNearbyEntities(
            block.location.clone().add(0.5, 1.0, 0.5), 8.0, 8.0, 8.0,
        ).filterIsInstance<ArmorStand>()
        for (entity in entities) {
            val marker = entity.persistentDataContainer
                .get(markerKey(plugin), PersistentDataType.STRING)
            if (marker == key) {
                PokemonDisplay.remove(plugin, entity)
                entity.remove()
            }
        }
    }

    private fun configureStand(stand: ArmorStand) {
        stand.setMarker(false)
        stand.setBasePlate(false)
        stand.setVisible(false)
        stand.setGravity(false)
        stand.setInvulnerable(true)
        stand.setPersistent(true)
        stand.setCustomNameVisible(true)
    }
}

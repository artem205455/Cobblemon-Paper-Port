package com.cobblemon.paper.plugin.gui

import com.cobblemon.paper.engine.pokemon.Pokemon
import com.cobblemon.paper.engine.stats.Stats
import com.cobblemon.paper.engine.storage.StoreType
import com.cobblemon.paper.plugin.CobblemonPaperPlugin
import com.cobblemon.paper.plugin.command.PokemonCommands
import com.cobblemon.paper.plugin.session.PlayerSession
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.Bukkit
import org.bukkit.Material
import org.bukkit.entity.Player
import org.bukkit.event.inventory.InventoryClickEvent
import org.bukkit.inventory.Inventory
import org.bukkit.inventory.InventoryHolder
import org.bukkit.inventory.ItemStack
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

class PokemonStorageHolder(val type: StoreType) : InventoryHolder {
    private lateinit var inventory: Inventory

    override fun getInventory(): Inventory = inventory

    fun assign(inventory: Inventory) {
        this.inventory = inventory
    }
}

private data class Selection(val type: StoreType, val slot: Int)

/**
 * Server-side Party and PC inventory GUIs. Clicks move a selected Pokémon to
 * an empty slot or swap it with another one; shift-click moves it to the first
 * free slot of the other store.
 */
object PokemonGui {
    private val selections = ConcurrentHashMap<UUID, Selection>()

    fun open(plugin: CobblemonPaperPlugin, player: Player, type: StoreType) {
        val session = PokemonCommands.requireLoadedSession(plugin, player) ?: return
        selections.remove(player.uniqueId)
        render(player, session, type)
    }

    fun handleClick(plugin: CobblemonPaperPlugin, event: InventoryClickEvent) {
        val holder = event.view.topInventory.holder as? PokemonStorageHolder ?: return
        val player = event.whoClicked as? Player ?: return
        val top = event.view.topInventory
        if (event.clickedInventory !== top) {
            return
        }
        val rawSlot = event.rawSlot
        if (rawSlot !in 0 until top.size) {
            return
        }
        val session = PokemonCommands.requireLoadedSession(plugin, player) ?: return
        val stores = session.stores ?: return
        val store = stores.store(holder.type)
        if (rawSlot >= store.capacity) {
            return
        }

        val clicked = store.get(rawSlot)
        val selected = selections[player.uniqueId]
        if (selected == null) {
            if (clicked == null) {
                return
            }
            if (event.isShiftClick) {
                val targetType = opposite(holder.type)
                val placement = session.moveToFirstFree(holder.type, rawSlot, targetType)
                if (placement == null) {
                    player.sendMessage(
                        Component.text("${label(targetType)} is full.", NamedTextColor.RED)
                    )
                    return
                }
                plugin.sessions?.saveNow(session)
                player.sendMessage(
                    Component.text(
                        "Moved ${clicked.describe()} to ${label(placement.type)} slot ${placement.slot + 1}.",
                        NamedTextColor.GREEN,
                    )
                )
                render(player, session, holder.type)
            } else {
                selections[player.uniqueId] = Selection(holder.type, rawSlot)
                player.sendMessage(
                    Component.text(
                        "Selected ${clicked.describe()}. Click a destination slot to move or swap, " +
                            "or click it again to deselect.",
                        NamedTextColor.YELLOW,
                    )
                )
            }
            return
        }

        if (selected.type == holder.type && selected.slot == rawSlot) {
            selections.remove(player.uniqueId)
            player.sendMessage(Component.text("Selection cleared.", NamedTextColor.GRAY))
            return
        }

        val moving = stores.store(selected.type).get(selected.slot)
        if (moving == null) {
            selections.remove(player.uniqueId)
            return
        }
        if (!session.move(selected.type, selected.slot, holder.type, rawSlot)) {
            player.sendMessage(
                Component.text("Could not move ${moving.describe()} there.", NamedTextColor.RED)
            )
            return
        }

        selections.remove(player.uniqueId)
        plugin.sessions?.saveNow(session)
        val action = if (clicked == null) "Moved" else "Swapped"
        player.sendMessage(
            Component.text(
                "$action ${moving.describe()} to ${label(holder.type)} slot ${rawSlot + 1}.",
                NamedTextColor.GREEN,
            )
        )
        render(player, session, holder.type)
    }

    fun handleClose(player: Player) {
        selections.remove(player.uniqueId)
    }

    private fun render(player: Player, session: PlayerSession, type: StoreType) {
        val stores = session.stores ?: return
        val store = stores.store(type)
        val holder = PokemonStorageHolder(type)
        val size = maxOf(9, ((store.capacity + 8) / 9) * 9)
        val inventory = Bukkit.createInventory(holder, size, label(type) + " Storage")
        holder.assign(inventory)
        for (slot in 0 until store.capacity) {
            val pokemon = store.get(slot) ?: continue
            inventory.setItem(slot, icon(pokemon, selections[player.uniqueId] == Selection(type, slot)))
        }
        player.openInventory(inventory)
    }

    private fun icon(pokemon: Pokemon, selected: Boolean): ItemStack {
        val item = ItemStack(Material.PLAYER_HEAD)
        val meta = item.itemMeta ?: return item
        meta.displayName(Component.text(pokemon.describe(), NamedTextColor.YELLOW))
        val lore = mutableListOf<Component>()
        lore.add(
            Component.text(
                "${pokemon.species.name} (${pokemon.form.name})",
                NamedTextColor.GRAY,
            )
        )
        lore.add(
            Component.text(
                "Type: ${pokemon.form.types.joinToString("/") { it.path }} • " +
                    "Nature: ${pokemon.effectiveNature.identifier.path} • " +
                    "Gender: ${pokemon.gender.name.lowercase()}",
                NamedTextColor.GRAY,
            )
        )
        if (pokemon.shiny) lore.add(Component.text("Shiny", NamedTextColor.GOLD))
        if (pokemon.isAlpha) lore.add(Component.text("Alpha", NamedTextColor.LIGHT_PURPLE))
        lore.add(
            Component.text(
                "IVs: " + Stats.PERMANENT.joinToString("/") {
                    pokemon.ivs.getOrDefault(it).toString()
                },
                NamedTextColor.GRAY,
            )
        )
        lore.add(
            Component.text(
                "EVs: " + Stats.PERMANENT.joinToString("/") {
                    pokemon.evs.getOrDefault(it).toString()
                },
                NamedTextColor.GRAY,
            )
        )
        if (pokemon.moves.isNotEmpty()) {
            lore.add(
                Component.text(
                    "Moves: " + pokemon.moves.joinToString(", ") { it.move.path },
                    NamedTextColor.GRAY,
                )
            )
        }
        if (selected) {
            lore.add(Component.text("Selected", NamedTextColor.YELLOW))
        }
        lore.add(
            Component.text(
                "Click to select; shift-click to move to the other store.",
                NamedTextColor.DARK_GRAY,
            )
        )
        meta.lore(lore)
        item.itemMeta = meta
        return item
    }

    private fun opposite(type: StoreType): StoreType = when (type) {
        StoreType.PARTY -> StoreType.PC
        StoreType.PC -> StoreType.PARTY
    }

    private fun label(type: StoreType): String = when (type) {
        StoreType.PARTY -> "Party"
        StoreType.PC -> "PC"
    }
}

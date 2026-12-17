package com.cobblemon.paper.plugin.gui

import com.cobblemon.paper.engine.pokemon.Pokemon
import com.cobblemon.paper.engine.stats.Stats
import com.cobblemon.paper.engine.storage.StorageSizes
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
 * Full server-side Party/PC inventory GUI: the party row, the current PC box
 * of the 30 boxes, box navigation, selection/move/swap and shift-click
 * transfers between party and PC. Action buttons summarize, heal and evolve
 * the selected Pokémon; the Pokédex and battle GUIs are one click away.
 */
object PokemonGui {
    private val selections = ConcurrentHashMap<UUID, Selection>()
    private val boxPages = ConcurrentHashMap<UUID, Int>()

    /**
     * Players whose inventory is being replaced by [render]. Opening the new
     * inventory closes the old one and fires an InventoryCloseEvent, which must
     * not clear the selection made by the click that triggered the re-render.
     */
    private val reopening = ConcurrentHashMap.newKeySet<UUID>()

    fun open(plugin: CobblemonPaperPlugin, player: Player, type: StoreType) {
        val session = PokemonCommands.requireLoadedSession(plugin, player) ?: return
        selections.remove(player.uniqueId)
        if (type == StoreType.PC) {
            boxPages.putIfAbsent(player.uniqueId, 0)
        }
        render(plugin, player, session)
    }

    fun handleClick(plugin: CobblemonPaperPlugin, event: InventoryClickEvent) {
        val holder = event.view.topInventory.holder as? PokemonStorageHolder ?: return
        val player = event.whoClicked as? Player ?: return
        val top = event.view.topInventory
        if (event.clickedInventory !== top) return
        val rawSlot = event.rawSlot
        if (rawSlot !in 0 until top.size) return
        val session = PokemonCommands.requireLoadedSession(plugin, player) ?: return
        val stores = session.stores ?: return
        val box = currentBox(player)

        when (rawSlot) {
            in 0..5 -> clickSlot(plugin, player, session, StoreType.PARTY, rawSlot, event.isShiftClick)
            in 18..47 -> {
                val globalSlot = box * StorageSizes.PC_BOX_SIZE + (rawSlot - 18)
                clickSlot(plugin, player, session, StoreType.PC, globalSlot, event.isShiftClick)
            }
            7, 12 -> GameGuis.openPokedex(plugin, player)
            8, 53 -> player.closeInventory()
            9 -> selectedPokemon(session)?.let { sendSummary(player, it) }
            10 -> healSelected(plugin, player, session)
            11 -> evolveSelected(plugin, player, session)
            48 -> {
                boxPages[player.uniqueId] = (box - 1 + StorageSizes.PC_BOX_COUNT) % StorageSizes.PC_BOX_COUNT
                selections.remove(player.uniqueId)
                render(plugin, player, session)
            }
            50 -> {
                boxPages[player.uniqueId] = (box + 1) % StorageSizes.PC_BOX_COUNT
                selections.remove(player.uniqueId)
                render(plugin, player, session)
            }
            49 -> {
                val current = stores.pcBoxes.get(box)
                player.sendMessage(Component.text(
                    "Box ${box + 1}: ${current.name} (wallpaper ${current.wallpaper}). " +
                        "Rename with /cobblemon box ${box + 1} <name> or change the wallpaper with /cobblemon box ${box + 1} wallpaper <name>.",
                    NamedTextColor.GRAY,
                ))
            }
        }
    }

    private fun clickSlot(
        plugin: CobblemonPaperPlugin,
        player: Player,
        session: PlayerSession,
        clickedType: StoreType,
        clickedSlot: Int,
        shiftClick: Boolean,
    ) {
        val stores = session.stores ?: return
        val clicked = stores.store(clickedType).get(clickedSlot)
        val selected = selections[player.uniqueId]

        if (selected == null) {
            if (clicked == null) return
            if (shiftClick) {
                val targetType = opposite(clickedType)
                val placement = session.moveToFirstFree(clickedType, clickedSlot, targetType)
                if (placement == null) {
                    player.sendMessage(Component.text("${label(targetType)} is full.", NamedTextColor.RED))
                    return
                }
                plugin.sessions?.saveNow(session)
                player.sendMessage(Component.text(
                    "Moved ${clicked.describe()} to ${label(placement.type)} slot ${displaySlot(placement.type, placement.slot)}.",
                    NamedTextColor.GREEN,
                ))
                render(plugin, player, session)
            } else {
                selections[player.uniqueId] = Selection(clickedType, clickedSlot)
                player.sendMessage(Component.text(
                    "Selected ${clicked.describe()}. Click a destination slot to move or swap, or click it again to deselect.",
                    NamedTextColor.YELLOW,
                ))
                render(plugin, player, session)
            }
            return
        }

        if (selected.type == clickedType && selected.slot == clickedSlot) {
            selections.remove(player.uniqueId)
            player.sendMessage(Component.text("Selection cleared.", NamedTextColor.GRAY))
            render(plugin, player, session)
            return
        }

        val moving = stores.store(selected.type).get(selected.slot)
        if (moving == null) {
            selections.remove(player.uniqueId)
            render(plugin, player, session)
            return
        }
        if (!session.move(selected.type, selected.slot, clickedType, clickedSlot)) {
            player.sendMessage(Component.text("Could not move ${moving.describe()} there.", NamedTextColor.RED))
            return
        }
        selections.remove(player.uniqueId)
        plugin.sessions?.saveNow(session)
        val action = if (clicked == null) "Moved" else "Swapped"
        player.sendMessage(Component.text(
            "$action ${moving.describe()} to ${label(clickedType)} slot ${displaySlot(clickedType, clickedSlot)}.",
            NamedTextColor.GREEN,
        ))
        render(plugin, player, session)
    }

    private fun selectedPokemon(session: PlayerSession): Pokemon? {
        val selected = selections[session.uuid] ?: return null
        return session.stores?.store(selected.type)?.get(selected.slot)
    }

    private fun healSelected(plugin: CobblemonPaperPlugin, player: Player, session: PlayerSession) {
        val selected = selections[player.uniqueId]
        if (selected == null) {
            player.sendMessage(Component.text("Select a Pokémon first.", NamedTextColor.YELLOW))
            return
        }
        val pokemon = session.stores?.store(selected.type)?.get(selected.slot) ?: return
        pokemon.heal()
        session.markDirty()
        plugin.sessions?.saveNow(session)
        player.sendMessage(Component.text("Healed ${pokemon.describe()}.", NamedTextColor.GREEN))
        render(plugin, player, session)
    }

    private fun evolveSelected(plugin: CobblemonPaperPlugin, player: Player, session: PlayerSession) {
        val selected = selections[player.uniqueId]
        if (selected == null) {
            player.sendMessage(Component.text("Select a Pokémon first.", NamedTextColor.YELLOW))
            return
        }
        val game = plugin.games
        if (game == null) {
            player.sendMessage(Component.text("Cobblemon is still loading.", NamedTextColor.YELLOW))
            return
        }
        val evolved = game.tryEvolve(player, session, selected.type, selected.slot)
        if (evolved) plugin.sessions?.saveNow(session)
        selections.remove(player.uniqueId)
        render(plugin, player, session)
    }

    private fun sendSummary(player: Player, pokemon: Pokemon) {
        player.sendMessage(Component.text("Summary: ${pokemon.describe()}", NamedTextColor.GOLD))
        player.sendMessage(Component.text(
            "  Species: ${pokemon.species.name} • Form: ${pokemon.form.name} • Level: ${pokemon.level}",
            NamedTextColor.GRAY,
        ))
        player.sendMessage(Component.text(
            "  Types: ${pokemon.form.types.joinToString("/") { it.path }} • Ability: ${pokemon.abilityShowdownId}" +
                (if (pokemon.abilityIsHidden) " (hidden)" else ""),
            NamedTextColor.GRAY,
        ))
        player.sendMessage(Component.text(
            "  Nature: ${pokemon.effectiveNature.identifier.path} • Gender: ${pokemon.gender.name.lowercase()} • " +
                "Friendship: ${pokemon.friendship} • Tera: ${pokemon.teraType?.path ?: pokemon.form.primaryType.path}",
            NamedTextColor.GRAY,
        ))
        player.sendMessage(Component.text(
            "  HP: ${pokemon.currentHealth}/${pokemon.maxHealth} • Status: ${pokemon.status ?: "none"} • " +
                "Held item: ${pokemon.heldItem?.path ?: "none"}",
            NamedTextColor.GRAY,
        ))
        player.sendMessage(Component.text(
            "  Stats: " + Stats.PERMANENT.joinToString(" ") { "${it.identifier.path}=${pokemon.getStat(it)}" },
            NamedTextColor.GRAY,
        ))
        player.sendMessage(Component.text(
            "  IVs: " + Stats.PERMANENT.joinToString("/") { pokemon.ivs.getEffectiveBattleIV(it).toString() } +
                " • EVs: " + Stats.PERMANENT.joinToString("/") { pokemon.evs.getOrDefault(it).toString() },
            NamedTextColor.GRAY,
        ))
        if (pokemon.moves.isNotEmpty()) {
            player.sendMessage(Component.text(
                "  Moves: " + pokemon.moves.joinToString(", ") { "${it.move.path} (${it.pp}/${it.maxPp})" },
                NamedTextColor.GRAY,
            ))
        }
        if (pokemon.benchedMoves.isNotEmpty()) {
            player.sendMessage(Component.text(
                "  Benched moves: " + pokemon.benchedMoves.joinToString(", ") { it.path },
                NamedTextColor.GRAY,
            ))
        }
        if (pokemon.form.evolutions.isNotEmpty()) {
            player.sendMessage(Component.text(
                "  Evolutions: " + pokemon.form.evolutions.joinToString("; ") {
                    "${it.id} (${it.describeRequirements()})"
                },
                NamedTextColor.GRAY,
            ))
        }
    }

    private fun render(plugin: CobblemonPaperPlugin, player: Player, session: PlayerSession) {
        val stores = session.stores ?: return
        val box = currentBox(player)
        val boxInfo = stores.pcBoxes.get(box)
        val holder = PokemonStorageHolder(StoreType.PC)
        val inventory = Bukkit.createInventory(
            holder,
            54,
            Component.text("Pokémon Storage — Box ${box + 1}: ${boxInfo.name}"),
        )
        holder.assign(inventory)

        for (slot in 0 until StorageSizes.PARTY_SLOTS) {
            val pokemon = stores.party.get(slot) ?: continue
            inventory.setItem(slot, icon(
                pokemon,
                selections[player.uniqueId] == Selection(StoreType.PARTY, slot),
                "Party slot ${slot + 1}",
            ))
        }
        for (local in 0 until StorageSizes.PC_BOX_SIZE) {
            val global = box * StorageSizes.PC_BOX_SIZE + local
            val pokemon = stores.pc.get(global) ?: continue
            inventory.setItem(18 + local, icon(
                pokemon,
                selections[player.uniqueId] == Selection(StoreType.PC, global),
                "Box slot ${local + 1}",
            ))
        }

        inventory.setItem(7, button(Material.BOOK, "Pokédex", listOf("Open the Pokédex.")))
        inventory.setItem(8, button(Material.BARRIER, "Close", emptyList()))
        inventory.setItem(9, button(Material.PAPER, "Summary", listOf("Show details of the selected Pokémon.")))
        inventory.setItem(10, button(Material.GOLDEN_APPLE, "Heal", listOf("Heal the selected Pokémon.")))
        inventory.setItem(11, button(Material.BLAZE_POWDER, "Evolve", listOf("Try to evolve the selected Pokémon.")))
        inventory.setItem(48, button(Material.ARROW, "Previous box", emptyList()))
        inventory.setItem(49, button(Material.BOOK, "Box ${box + 1}: ${boxInfo.name}", listOf(
            "Wallpaper: ${boxInfo.wallpaper}",
            "30 boxes of 30 slots; use /cobblemon box to rename or change wallpaper.",
        )))
        inventory.setItem(50, button(Material.ARROW, "Next box", emptyList()))
        inventory.setItem(53, button(Material.BARRIER, "Close", emptyList()))
        reopening.add(player.uniqueId)
        try {
            player.openInventory(inventory)
        } finally {
            reopening.remove(player.uniqueId)
        }
    }

    private fun icon(pokemon: Pokemon, selected: Boolean, position: String): ItemStack {
        val item = ItemStack(Material.PLAYER_HEAD)
        val meta = item.itemMeta ?: return item
        meta.displayName(Component.text(pokemon.describe(), NamedTextColor.YELLOW))
        val lore = mutableListOf(
            Component.text(position, NamedTextColor.DARK_GRAY),
            Component.text(
                "${pokemon.species.name} (${pokemon.form.name}) • " +
                    pokemon.form.types.joinToString("/") { it.path },
                NamedTextColor.GRAY,
            ),
            Component.text(
                "HP ${pokemon.currentHealth}/${pokemon.maxHealth} • Status ${pokemon.status ?: "none"}",
                NamedTextColor.GRAY,
            ),
            Component.text(
                "Ability: ${pokemon.abilityShowdownId} • Held: ${pokemon.heldItem?.path ?: "none"}",
                NamedTextColor.GRAY,
            ),
        )
        if (pokemon.moves.isNotEmpty()) {
            lore.add(Component.text(
                "Moves: " + pokemon.moves.joinToString(", ") { "${it.move.path} ${it.pp}/${it.maxPp}" },
                NamedTextColor.GRAY,
            ))
        }
        if (selected) lore.add(Component.text("Selected", NamedTextColor.YELLOW))
        lore.add(Component.text("Click to select; shift-click to move to the other store.", NamedTextColor.DARK_GRAY))
        meta.lore(lore)
        item.itemMeta = meta
        return item
    }

    private fun button(material: Material, name: String, lore: List<String>): ItemStack {
        val item = ItemStack(material)
        val meta = item.itemMeta ?: return item
        meta.displayName(Component.text(name, NamedTextColor.GOLD))
        if (lore.isNotEmpty()) meta.lore(lore.map { Component.text(it, NamedTextColor.GRAY) })
        item.itemMeta = meta
        return item
    }

    private fun currentBox(player: Player): Int =
        (boxPages[player.uniqueId] ?: 0).coerceIn(0, StorageSizes.PC_BOX_COUNT - 1)

    private fun displaySlot(type: StoreType, slot: Int): String = when (type) {
        StoreType.PARTY -> "${slot + 1}"
        StoreType.PC -> "box ${StorageSizes.pcBoxOf(slot) + 1}, slot ${StorageSizes.pcSlotOf(slot) + 1}"
    }

    fun handleClose(player: Player) {
        if (reopening.contains(player.uniqueId)) return
        selections.remove(player.uniqueId)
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

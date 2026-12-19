package com.cobblemon.paper.plugin.gui

import com.cobblemon.paper.engine.moves.Moves
import com.cobblemon.paper.engine.pokemon.Pokemon
import com.cobblemon.paper.engine.stats.Stats
import com.cobblemon.paper.engine.storage.StorageSizes
import com.cobblemon.paper.engine.storage.StoreType
import com.cobblemon.paper.plugin.CobblemonPaperPlugin
import com.cobblemon.paper.plugin.audio.CobblemonSounds
import com.cobblemon.paper.plugin.command.PokemonCommands
import com.cobblemon.paper.plugin.session.PlayerSession
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.Bukkit
import org.bukkit.Material
import org.bukkit.entity.Player
import org.bukkit.event.inventory.InventoryClickEvent
import org.bukkit.event.inventory.InventoryDragEvent
import org.bukkit.inventory.Inventory
import org.bukkit.inventory.InventoryHolder
import org.bukkit.inventory.ItemStack
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

class PokemonStorageHolder(
    val type: StoreType,
    val search: String? = null,
    val page: Int = 0,
    val duel: Boolean = false,
) : InventoryHolder {
    private lateinit var inventory: Inventory

    override fun getInventory(): Inventory = inventory

    fun assign(inventory: Inventory) {
        this.inventory = inventory
    }
}

class PokemonDetailHolder(
    val type: StoreType,
    val slot: Int,
    val searchQuery: String? = null,
    val searchPage: Int = 0,
) : InventoryHolder {
    private lateinit var inventory: Inventory

    override fun getInventory(): Inventory = inventory

    fun assign(inventory: Inventory) {
        this.inventory = inventory
    }
}

private data class Selection(val type: StoreType, val slot: Int)

private data class SearchEntry(val type: StoreType, val slot: Int)

/**
 * Full server-side Party/PC inventory GUI: the party row, the current PC box
 * of the 30 boxes, box navigation, selection/move/swap, cursor drag-and-drop
 * and shift-click transfers between party and PC. The search button filters
 * all party and PC Pokémon through chat input; the summary button opens a
 * detailed Pokémon screen; heal, evolve and Pokédex are one click away.
 */
object PokemonGui {
    private const val SEARCH_PAGE_SIZE = 45
    private val selections = ConcurrentHashMap<UUID, Selection>()
    private val boxPages = ConcurrentHashMap<UUID, Int>()
    private val searchQueries = ConcurrentHashMap<UUID, String>()
    private val searchPages = ConcurrentHashMap<UUID, Int>()
    private val pendingSearch = ConcurrentHashMap.newKeySet<UUID>()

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
        CobblemonSounds.play(player, "pc.on", 0.7F)
        render(plugin, player, session)
    }

    fun isAwaitingSearch(player: Player): Boolean = pendingSearch.contains(player.uniqueId)

    fun clearState(uuid: UUID) {
        selections.remove(uuid)
        pendingSearch.remove(uuid)
        searchQueries.remove(uuid)
        searchPages.remove(uuid)
        boxPages.remove(uuid)
    }

    /** Handles the chat input promised by the search button. Returns true when it was consumed. */
    fun handleChatInput(plugin: CobblemonPaperPlugin, player: Player, raw: String): Boolean {
        if (!pendingSearch.remove(player.uniqueId)) return false
        val query = raw.trim()
        if (query.isEmpty() || query.equals("cancel", ignoreCase = true)) {
            player.sendMessage(Component.text("Search cancelled.", NamedTextColor.GRAY))
            val session = plugin.sessions?.session(player.uniqueId)
            if (session?.stores != null) render(plugin, player, session)
            return true
        }
        val session = PokemonCommands.requireLoadedSession(plugin, player) ?: return true
        val normalized = query.take(48)
        searchQueries[player.uniqueId] = normalized
        searchPages[player.uniqueId] = 0
        renderSearch(plugin, player, session, normalized, 0)
        return true
    }

    private fun beginSearch(plugin: CobblemonPaperPlugin, player: Player) {
        pendingSearch.add(player.uniqueId)
        CobblemonSounds.play(player, "pc.click", 0.8F)
        player.closeInventory()
        player.sendMessage(Component.text(
            "Type a species, nickname, type, ability, held item or move in chat to search your Party and PC, " +
                "or type 'cancel'.",
            NamedTextColor.GOLD,
        ))
    }

    fun handleClick(plugin: CobblemonPaperPlugin, event: InventoryClickEvent) {
        val top = event.view.topInventory
        val holder = top.holder as? PokemonStorageHolder ?: return
        val player = event.whoClicked as? Player ?: return
        val rawSlot = event.rawSlot
        val session = PokemonCommands.requireLoadedSession(plugin, player) ?: return
        val stores = session.stores ?: return
        val selected = selections[player.uniqueId]

        if (event.clickedInventory !== top) {
            if (rawSlot == -999 && selected != null) {
                event.isCancelled = true
                event.setCursor(null)
                selections.remove(player.uniqueId)
                player.sendMessage(Component.text("Selection cleared.", NamedTextColor.GRAY))
                CobblemonSounds.play(player, "pc.release", 0.7F)
            }
            return
        }
        if (rawSlot !in 0 until top.size) return

        if (isActionSlot(holder, rawSlot)) {
            handleActionClick(plugin, player, session, holder, rawSlot, event, selected)
            return
        }
        val destination = destinationOf(holder, rawSlot, session) ?: return
        val clickedPokemon = stores.store(destination.first).get(destination.second)
        if (holder.duel) {
            if (clickedPokemon == null) return
            event.isCancelled = true
            event.setCursor(null)
            plugin.duels?.choosePokemon(player, destination.first, destination.second, clickedPokemon)
            return
        }
        val clicked = clickedPokemon

        if (selected == null) {
            if (clicked == null) return
            if (event.isShiftClick) {
                event.isCancelled = true
                val targetType = opposite(destination.first)
                val placement = session.moveToFirstFree(destination.first, destination.second, targetType)
                if (placement == null) {
                    player.sendMessage(Component.text("${label(targetType)} is full.", NamedTextColor.RED))
                    return
                }
                plugin.sessions?.saveNow(session)
                player.sendMessage(Component.text(
                    "Moved ${clicked.describe()} to ${label(placement.type)} slot ${displaySlot(placement.type, placement.slot)}.",
                    NamedTextColor.GREEN,
                ))
                CobblemonSounds.play(player, "pc.drop", 0.7F)
                rerender(plugin, player, session, holder)
                return
            }
            if (event.isLeftClick() && event.cursor.type.isAir) {
                selections[player.uniqueId] = Selection(destination.first, destination.second)
                // Let the default container click move the icon onto the cursor; the
                // InventoryDragEvent/next click then performs the actual move.
                event.isCancelled = false
                player.sendMessage(Component.text(
                    "Selected ${clicked.describe()}. Drag to a slot or click a destination to move or swap.",
                    NamedTextColor.YELLOW,
                ))
                CobblemonSounds.play(player, "pc.grab", 0.7F)
                return
            }
            return
        }

        if (selected.type == destination.first && selected.slot == destination.second) {
            // Putting the carried icon back on its own slot: let the vanilla click do it.
            event.isCancelled = false
            selections.remove(player.uniqueId)
            player.sendMessage(Component.text("Selection cleared.", NamedTextColor.GRAY))
            CobblemonSounds.play(player, "pc.release", 0.7F)
            return
        }

        event.isCancelled = true
        val moving = stores.store(selected.type).get(selected.slot)
        if (moving == null) {
            selections.remove(player.uniqueId)
            event.setCursor(null)
            rerender(plugin, player, session, holder)
            return
        }
        if (!session.move(selected.type, selected.slot, destination.first, destination.second)) {
            player.sendMessage(Component.text("Could not move ${moving.describe()} there.", NamedTextColor.RED))
            return
        }
        selections.remove(player.uniqueId)
        event.setCursor(null)
        plugin.sessions?.saveNow(session)
        val action = if (clicked == null) "Moved" else "Swapped"
        player.sendMessage(Component.text(
            "$action ${moving.describe()} to ${label(destination.first)} slot " +
                "${displaySlot(destination.first, destination.second)}.",
            NamedTextColor.GREEN,
        ))
        CobblemonSounds.play(player, "pc.drop", 0.7F)
        rerender(plugin, player, session, holder)
    }

    /** Handles a vanilla drag (QUICK_CRAFT) over destination slots. */
    fun handleDrag(plugin: CobblemonPaperPlugin, event: InventoryDragEvent) {
        val top = event.view.topInventory
        val holder = top.holder as? PokemonStorageHolder ?: return
        val player = event.whoClicked as? Player ?: return
        event.isCancelled = true
        val selected = selections[player.uniqueId] ?: return
        val session = plugin.sessions?.session(player.uniqueId) ?: return
        val stores = session.stores ?: return
        var destination: Pair<StoreType, Int>? = null
        for (rawSlot in event.rawSlots) {
            if (rawSlot !in 0 until top.size) continue
            if (isActionSlot(holder, rawSlot)) continue
            val candidate = destinationOf(holder, rawSlot, session) ?: continue
            destination = candidate
            break
        }
        val target = destination ?: return
        val moving = stores.store(selected.type).get(selected.slot) ?: run {
            selections.remove(player.uniqueId)
            event.cursor = null
            return
        }
        val clicked = stores.store(target.first).get(target.second)
        if (!session.move(selected.type, selected.slot, target.first, target.second)) {
            player.sendMessage(Component.text("Could not move ${moving.describe()} there.", NamedTextColor.RED))
            return
        }
        selections.remove(player.uniqueId)
        event.cursor = null
        plugin.sessions?.saveNow(session)
        val action = if (clicked == null) "Moved" else "Swapped"
        player.sendMessage(Component.text(
            "$action ${moving.describe()} to ${label(target.first)} slot ${displaySlot(target.first, target.second)}.",
            NamedTextColor.GREEN,
        ))
        CobblemonSounds.play(player, "pc.drop", 0.7F)
        val query = holder.search
        val page = searchPages[player.uniqueId] ?: holder.page
        plugin.server.scheduler.runTask(plugin, Runnable {
            if (!player.isOnline) return@Runnable
            val current = plugin.sessions?.session(player.uniqueId) ?: return@Runnable
            if (current.stores == null) return@Runnable
            // A denied drag restores the pre-drag carried item; clear it before
            // the new window closes the old menu so the icon is not dropped
            // back into the player's inventory.
            player.setItemOnCursor(ItemStack(Material.AIR))
            if (query != null) renderSearch(plugin, player, current, query, page)
            else render(plugin, player, current)
        })
    }

    private fun isActionSlot(holder: PokemonStorageHolder, rawSlot: Int): Boolean {
        return if (holder.search != null) {
            rawSlot in 45..53
        } else {
            rawSlot in 7..12 || rawSlot in 48..50 || rawSlot == 53
        }
    }

    private fun destinationOf(
        holder: PokemonStorageHolder,
        rawSlot: Int,
        session: PlayerSession,
    ): Pair<StoreType, Int>? {
        val query = holder.search
        if (query != null) {
            if (rawSlot !in 0 until SEARCH_PAGE_SIZE) return null
            val entries = searchEntries(session, query)
            val entry = entries.getOrNull(holder.page * SEARCH_PAGE_SIZE + rawSlot) ?: return null
            return entry.type to entry.slot
        }
        val box = currentBoxFor(session.uuid)
        return when (rawSlot) {
            in 0..5 -> StoreType.PARTY to rawSlot
            in 18..47 -> StoreType.PC to box * StorageSizes.PC_BOX_SIZE + (rawSlot - 18)
            else -> null
        }
    }

    private fun handleActionClick(
        plugin: CobblemonPaperPlugin,
        player: Player,
        session: PlayerSession,
        holder: PokemonStorageHolder,
        rawSlot: Int,
        event: InventoryClickEvent,
        selected: Selection?,
    ) {
        event.isCancelled = true
        val carried = !event.cursor.type.isAir
        if (carried) event.setCursor(null)
        CobblemonSounds.play(player, "pc.click", 0.8F)
        val query = holder.search
        if (query != null) {
            when (rawSlot) {
                45 -> {
                    selections.remove(player.uniqueId)
                    searchQueries.remove(player.uniqueId)
                    searchPages.remove(player.uniqueId)
                    render(plugin, player, session)
                }
                46 -> {
                    searchPages[player.uniqueId] = (holder.page - 1).coerceAtLeast(0)
                    selections.remove(player.uniqueId)
                    renderSearch(plugin, player, session, query, searchPages[player.uniqueId] ?: 0)
                }
                47 -> {
                    searchPages[player.uniqueId] = holder.page + 1
                    selections.remove(player.uniqueId)
                    renderSearch(plugin, player, session, query, searchPages[player.uniqueId] ?: 0)
                }
                48 -> {
                    if (selected != null) {
                        openDetail(plugin, player, selected.type, selected.slot, query, holder.page)
                    } else {
                        player.sendMessage(Component.text("Select a search result first.", NamedTextColor.YELLOW))
                    }
                }
                53 -> player.closeInventory()
            }
            return
        }
        val box = currentBoxFor(session.uuid)
        when (rawSlot) {
            7, 12 -> {
                if (rawSlot == 7 && holder.duel) {
                    player.sendMessage(Component.text(
                        "Confirm your Pokémon before opening the Pokédex.",
                        NamedTextColor.YELLOW,
                    ))
                    return
                }
                selections.remove(player.uniqueId)
                if (rawSlot == 12) {
                    beginSearch(plugin, player)
                } else {
                    GameGuis.openPokedex(plugin, player)
                }
            }
            8, 53 -> {
                selections.remove(player.uniqueId)
                player.closeInventory()
            }
            9 -> {
                if (selected != null) {
                    openDetail(plugin, player, selected.type, selected.slot)
                } else {
                    player.sendMessage(Component.text("Select a Pokémon first.", NamedTextColor.YELLOW))
                }
            }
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
                val current = session.stores?.pcBoxes?.get(box) ?: return
                player.sendMessage(Component.text(
                    "Box ${box + 1}: ${current.name} (wallpaper ${current.wallpaper}). " +
                        "Rename with /cobblemon box ${box + 1} <name> or change the wallpaper with /cobblemon box ${box + 1} wallpaper <name>.",
                    NamedTextColor.GRAY,
                ))
            }
        }
    }

    /** Handles clicks in the detailed Pokémon screen. */
    fun handleDetailClick(plugin: CobblemonPaperPlugin, event: InventoryClickEvent) {
        val holder = event.view.topInventory.holder as? PokemonDetailHolder ?: return
        val player = event.whoClicked as? Player ?: return
        event.isCancelled = true
        CobblemonSounds.play(player, "pc.click", 0.8F)
        when (event.rawSlot) {
            45 -> {
                val session = plugin.sessions?.session(player.uniqueId) ?: return
                if (session.stores == null) return
                val query = holder.searchQuery
                if (query != null) {
                    renderSearch(plugin, player, session, query, holder.searchPage)
                } else {
                    render(plugin, player, session)
                }
            }
            53 -> player.closeInventory()
        }
    }

    private fun rerender(
        plugin: CobblemonPaperPlugin,
        player: Player,
        session: PlayerSession,
        holder: PokemonStorageHolder,
    ) {
        val query = holder.search
        if (query != null) {
            val page = searchPages[player.uniqueId] ?: holder.page
            renderSearch(plugin, player, session, query, page)
        } else {
            render(plugin, player, session)
        }
    }

    /** Rerenders the open duel selection GUI after the highlight changed. */
    fun refreshSelection(
        plugin: CobblemonPaperPlugin,
        player: Player,
        holder: PokemonStorageHolder,
    ) {
        val session = PokemonCommands.requireLoadedSession(plugin, player) ?: return
        if (session.stores == null) return
        rerender(plugin, player, session, holder)
    }

    private fun isSelected(
        plugin: CobblemonPaperPlugin,
        player: Player,
        duel: Boolean,
        type: StoreType,
        slot: Int,
    ): Boolean = if (duel) {
        plugin.duels?.isHighlighted(player.uniqueId, type, slot) == true
    } else {
        selections[player.uniqueId] == Selection(type, slot)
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
        CobblemonSounds.play(player, "pc.click", 0.8F)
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

    fun openDetail(
        plugin: CobblemonPaperPlugin,
        player: Player,
        type: StoreType,
        slot: Int,
        searchQuery: String? = null,
        searchPage: Int = 0,
    ) {
        val session = PokemonCommands.requireLoadedSession(plugin, player) ?: return
        val pokemon = session.stores?.store(type)?.get(slot) ?: run {
            player.sendMessage(Component.text("That slot is empty.", NamedTextColor.RED))
            return
        }
        val holder = PokemonDetailHolder(type, slot, searchQuery, searchPage)
        val inventory = Bukkit.createInventory(
            holder, 54, Component.text("Pokémon Details: ${pokemon.describe()}"),
        )
        holder.assign(inventory)
        inventory.setItem(0, icon(pokemon, false, "Selected Pokémon"))
        Stats.PERMANENT.forEachIndexed { index, stat ->
            inventory.setItem(9 + index, detailIcon(
                Material.PAPER,
                "${stat.identifier.path.replaceFirstChar { it.uppercase() }}: ${pokemon.getStat(stat)}",
                listOf(
                    "IV: ${pokemon.ivs.getEffectiveBattleIV(stat)} (base ${pokemon.ivs[stat]})",
                    "EV: ${pokemon.evs.getOrDefault(stat)}",
                    "Base stat: ${pokemon.form.baseStats[stat] ?: 0}",
                ),
            ))
        }
        pokemon.moves.take(4).forEachIndexed { index, moveSlot ->
            val template = Moves.getByName(moveSlot.move.path)
            inventory.setItem(18 + index, detailIcon(
                Material.IRON_SWORD,
                "Move ${index + 1}: ${moveSlot.move.path}",
                listOf(
                    "PP: ${moveSlot.pp}/${moveSlot.maxPp}",
                    "Type: ${template?.elementalType?.path ?: "unknown"} • Power: ${template?.power?.toInt() ?: 0}",
                ),
            ))
        }
        inventory.setItem(27, detailIcon(
            Material.POTION,
            "Ability: ${pokemon.abilityShowdownId}" + (if (pokemon.abilityIsHidden) " (hidden)" else ""),
            emptyList(),
        ))
        inventory.setItem(28, detailIcon(
            Material.COMPASS,
            "Nature: ${pokemon.effectiveNature.identifier.path}",
            listOf(
                "Gender: ${pokemon.gender.name.lowercase()}",
                "Friendship: ${pokemon.friendship}",
            ),
        ))
        inventory.setItem(29, detailIcon(
            Material.CHEST,
            "Held item: ${pokemon.heldItem?.path ?: "none"}",
            listOf("Tera type: ${pokemon.teraType?.path ?: pokemon.form.primaryType.path}"),
        ))
        inventory.setItem(30, detailIcon(
            Material.PLAYER_HEAD,
            "Caught ball: ${pokemon.caughtBall?.path ?: "unknown"}",
            listOf(
                "Level: ${pokemon.level}",
                "Experience: ${pokemon.experience}",
            ),
        ))
        inventory.setItem(31, detailIcon(
            Material.GOLDEN_APPLE,
            "HP: ${pokemon.currentHealth}/${pokemon.maxHealth}",
            listOf(
                "Status: ${pokemon.status ?: "none"}",
                "Species: ${pokemon.species.name} (${pokemon.form.name})",
            ),
        ))
        inventory.setItem(32, detailIcon(
            Material.BOOK,
            "Types: ${pokemon.form.types.joinToString("/") { it.path }}",
            listOf("Original trainer: ${pokemon.originalTrainerName ?: pokemon.originalTrainer ?: "unknown"}"),
        ))
        inventory.setItem(33, detailIcon(
            Material.NAME_TAG,
            "Nickname: ${pokemon.nickname ?: pokemon.species.name}",
            listOf("Shiny: ${pokemon.shiny} • Alpha: ${pokemon.isAlpha}"),
        ))
        if (pokemon.benchedMoves.isNotEmpty()) {
            inventory.setItem(34, detailIcon(
                Material.ENCHANTED_BOOK,
                "Benched moves",
                pokemon.benchedMoves.take(8).map { it.path },
            ))
        }
        inventory.setItem(45, button(Material.ARROW, "Back", listOf("Return to the storage GUI.")))
        inventory.setItem(53, button(Material.BARRIER, "Close", emptyList()))
        player.openInventory(inventory)
    }

    private fun searchEntries(session: PlayerSession, query: String): List<SearchEntry> {
        val stores = session.stores ?: return emptyList()
        val needle = query.trim().lowercase()
        if (needle.isEmpty()) return emptyList()
        val entries = mutableListOf<SearchEntry>()
        for (slot in 0 until StorageSizes.PARTY_SLOTS) {
            val pokemon = stores.party.get(slot) ?: continue
            if (matches(pokemon, needle)) entries.add(SearchEntry(StoreType.PARTY, slot))
        }
        for ((slot, pokemon) in stores.pc.slots.toSortedMap()) {
            if (matches(pokemon, needle)) entries.add(SearchEntry(StoreType.PC, slot))
        }
        return entries
    }

    private fun matches(pokemon: Pokemon, needle: String): Boolean {
        val fields = buildList {
            add(pokemon.species.id.path)
            add(pokemon.species.name)
            add(pokemon.form.name)
            pokemon.nickname?.let(::add)
            pokemon.form.types.forEach { add(it.path) }
            add(pokemon.abilityShowdownId)
            pokemon.heldItem?.let { add(it.path) }
            pokemon.teraType?.let { add(it.path) }
            pokemon.caughtBall?.let { add(it.path) }
            add(pokemon.gender.name)
            add(pokemon.effectiveNature.identifier.path)
            pokemon.originalTrainerName?.let(::add)
            pokemon.moves.forEach { add(it.move.path) }
            pokemon.form.labels.forEach(::add)
        }
        return fields.any { it.lowercase().contains(needle) }
    }

    private fun renderSearch(
        plugin: CobblemonPaperPlugin,
        player: Player,
        session: PlayerSession,
        query: String,
        page: Int,
    ) {
        val stores = session.stores ?: return
        val entries = searchEntries(session, query)
        val totalPages = ((entries.size + SEARCH_PAGE_SIZE - 1) / SEARCH_PAGE_SIZE).coerceAtLeast(1)
        val current = page.coerceIn(0, totalPages - 1)
        searchPages[player.uniqueId] = current
        val duel = plugin.duels?.isSelecting(player.uniqueId) == true
        val holder = PokemonStorageHolder(StoreType.PC, query, current, duel)
        val inventory = Bukkit.createInventory(
            holder, 54, Component.text("Pokémon Search: $query (${current + 1}/$totalPages)"),
        )
        holder.assign(inventory)
        val start = current * SEARCH_PAGE_SIZE
        for (offset in 0 until SEARCH_PAGE_SIZE) {
            val entry = entries.getOrNull(start + offset) ?: break
            val pokemon = stores.store(entry.type).get(entry.slot) ?: continue
            val selected = isSelected(plugin, player, duel, entry.type, entry.slot)
            inventory.setItem(offset, icon(pokemon, selected, positionLabel(entry), "Search result", duel))
        }
        if (entries.isEmpty()) {
            inventory.setItem(22, button(Material.BARRIER, "No Pokémon match '$query'", emptyList()))
        }
        inventory.setItem(45, button(Material.ARROW, "Back to box", listOf("Return to the PC box.")))
        if (current > 0) {
            inventory.setItem(46, button(Material.ARROW, "Previous page", emptyList()))
        }
        if (current + 1 < totalPages) {
            inventory.setItem(47, button(Material.ARROW, "Next page", emptyList()))
        }
        inventory.setItem(48, button(Material.PAPER, "Details", listOf("Open the selected search result.")))
        inventory.setItem(53, button(Material.BARRIER, "Close", emptyList()))
        player.openInventory(inventory)
    }

    private fun positionLabel(entry: SearchEntry): String = when (entry.type) {
        StoreType.PARTY -> "Party slot ${entry.slot + 1}"
        StoreType.PC -> "PC box ${StorageSizes.pcBoxOf(entry.slot) + 1}, slot ${StorageSizes.pcSlotOf(entry.slot) + 1}"
    }

    private fun render(plugin: CobblemonPaperPlugin, player: Player, session: PlayerSession) {
        val stores = session.stores ?: return
        val box = currentBoxFor(player.uniqueId)
        val boxInfo = stores.pcBoxes.get(box)
        val duel = plugin.duels?.isSelecting(player.uniqueId) == true
        val holder = PokemonStorageHolder(StoreType.PC, duel = duel)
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
                isSelected(plugin, player, duel, StoreType.PARTY, slot),
                "Party slot ${slot + 1}",
                "Party",
                duel,
            ))
        }
        for (local in 0 until StorageSizes.PC_BOX_SIZE) {
            val global = box * StorageSizes.PC_BOX_SIZE + local
            val pokemon = stores.pc.get(global) ?: continue
            inventory.setItem(18 + local, icon(
                pokemon,
                isSelected(plugin, player, duel, StoreType.PC, global),
                "Box slot ${local + 1}",
                "PC box ${box + 1}",
                duel,
            ))
        }

        inventory.setItem(7, button(Material.BOOK, "Pokédex", listOf("Open the Pokédex.")))
        inventory.setItem(8, button(Material.BARRIER, "Close", emptyList()))
        inventory.setItem(9, button(Material.PAPER, "Details", listOf("Show the detailed Pokémon screen.")))
        inventory.setItem(10, button(Material.GOLDEN_APPLE, "Heal", listOf("Heal the selected Pokémon.")))
        inventory.setItem(11, button(Material.BLAZE_POWDER, "Evolve", listOf("Try to evolve the selected Pokémon.")))
        inventory.setItem(12, button(Material.COMPASS, "Search", listOf("Search your Party and all PC boxes by name, type, ability, item or move.")))
        inventory.setItem(48, button(Material.ARROW, "Previous box", emptyList()))
        val boxItem = button(Material.BOOK, "Box ${box + 1}: ${boxInfo.name}", listOf(
            "Wallpaper: ${boxInfo.wallpaper}",
            "30 boxes of 30 slots; use /cobblemon box to rename or change wallpaper.",
        ))
        com.cobblemon.paper.plugin.resource.GeneratedResourcePack
            .wallpaperModelKey(boxInfo.wallpaper)
            ?.let { key ->
                val meta = boxItem.itemMeta
                if (meta != null) {
                    meta.setItemModel(org.bukkit.NamespacedKey(
                        com.cobblemon.paper.plugin.resource.GeneratedResourcePack.NAMESPACE, key,
                    ))
                    boxItem.itemMeta = meta
                }
            }
        inventory.setItem(49, boxItem)
        inventory.setItem(50, button(Material.ARROW, "Next box", emptyList()))
        inventory.setItem(53, button(Material.BARRIER, "Close", emptyList()))
        reopening.add(player.uniqueId)
        try {
            player.openInventory(inventory)
        } finally {
            reopening.remove(player.uniqueId)
        }
    }

    private fun icon(
        pokemon: Pokemon,
        selected: Boolean,
        position: String,
        storeLabel: String = "Party/PC",
        duel: Boolean = false,
    ): ItemStack {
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
        if (selected) {
            lore.add(Component.text(
                if (duel) "Selected — click again to confirm." else "Selected",
                NamedTextColor.YELLOW,
            ))
        }
        if (duel) {
            lore.add(Component.text(
                if (selected) "Click the same Pokémon again to confirm the duel choice."
                else "First click highlights; second click confirms the duel choice.",
                NamedTextColor.GOLD,
            ))
        } else {
            lore.add(Component.text(
                "Click to pick up; drag or click a destination to move; shift-click to move to the other store.",
                NamedTextColor.DARK_GRAY,
            ))
        }
        lore.add(Component.text(storeLabel, NamedTextColor.DARK_GRAY))
        meta.lore(lore)
        item.itemMeta = meta
        return item
    }

    private fun detailIcon(material: Material, name: String, lore: List<String>): ItemStack {
        val item = ItemStack(material)
        val meta = item.itemMeta ?: return item
        meta.displayName(Component.text(name, NamedTextColor.GOLD))
        if (lore.isNotEmpty()) meta.lore(lore.map { Component.text(it, NamedTextColor.GRAY) })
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

    private fun currentBox(player: Player): Int = currentBoxFor(player.uniqueId)

    private fun currentBoxFor(uuid: UUID): Int =
        (boxPages[uuid] ?: 0).coerceIn(0, StorageSizes.PC_BOX_COUNT - 1)

    private fun displaySlot(type: StoreType, slot: Int): String = when (type) {
        StoreType.PARTY -> "${slot + 1}"
        StoreType.PC -> "box ${StorageSizes.pcBoxOf(slot) + 1}, slot ${StorageSizes.pcSlotOf(slot) + 1}"
    }

    fun handleClose(plugin: CobblemonPaperPlugin, player: Player) {
        if (reopening.contains(player.uniqueId)) return
        val searching = pendingSearch.contains(player.uniqueId)
        selections.remove(player.uniqueId)
        searchQueries.remove(player.uniqueId)
        searchPages.remove(player.uniqueId)
        if (!searching) plugin.duels?.onGuiClosed(player.uniqueId)
        val cursor = player.itemOnCursor
        if (cursor != null && !cursor.type.isAir) {
            player.setItemOnCursor(ItemStack(Material.AIR))
        }
        CobblemonSounds.play(player, "pc.off", 0.7F)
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

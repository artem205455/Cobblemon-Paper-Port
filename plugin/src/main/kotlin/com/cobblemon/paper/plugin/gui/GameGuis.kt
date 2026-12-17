package com.cobblemon.paper.plugin.gui

import com.cobblemon.paper.engine.battles.ActorType
import com.cobblemon.paper.engine.battles.BattleAction
import com.cobblemon.paper.engine.battles.BattleActor
import com.cobblemon.paper.engine.pokedex.PokedexKey
import com.cobblemon.paper.plugin.CobblemonPaperPlugin
import com.cobblemon.paper.plugin.game.PokeballItems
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

class GameGuiHolder(val kind: String, val data: String? = null) : InventoryHolder {
    private lateinit var inventory: Inventory

    override fun getInventory(): Inventory = inventory

    fun assign(inventory: Inventory) {
        this.inventory = inventory
    }
}

/** Server-side Battle and Pokédex GUIs. */
object GameGuis {
    const val KIND_BATTLE = "battle"
    const val KIND_POKEDEX = "pokedex"
    private const val PAGE_SIZE = 45

    // ---------------------------------------------------------------------
    // Battle GUI
    // ---------------------------------------------------------------------

    fun openBattle(plugin: CobblemonPaperPlugin, player: Player) {
        val game = plugin.games ?: return
        val battle = com.cobblemon.paper.engine.battles.BattleManager.battleByPlayer(player.uniqueId) ?: run {
            player.sendMessage(Component.text("You are not in a battle.", NamedTextColor.RED))
            return
        }
        val actor = battle.participantOfPlayer(player.uniqueId) ?: return
        val holder = GameGuiHolder(KIND_BATTLE, battle.battleId.toString())
        val inventory = Bukkit.createInventory(holder, 54, Component.text("Battle — Turn ${battle.turn}"))
        holder.assign(inventory)

        val request = actor.request
        val moveset = request?.active?.firstOrNull()
        val active = actor.activePokemon.firstOrNull()?.battlePokemon
        if (active != null) {
            inventory.setItem(8, icon(
                Material.PLAYER_HEAD,
                active.name() + " Lv.${active.pokemon.level}",
                NamedTextColor.GOLD,
                listOf(
                    "HP ${active.health}/${active.maxHealth}",
                    "Ability: ${active.pokemon.abilityShowdownId}",
                    if (active.isAlive()) "Ready" else "Fainted",
                ),
            ))
        }
        if (request?.forceSwitch?.any { it } == true) {
            inventory.setItem(1, icon(Material.BOOK, "Switch in a Pokémon", NamedTextColor.YELLOW, listOf("Choose a party member below.")))
        } else if (moveset != null) {
            moveset.moves.take(4).forEachIndexed { index, option ->
                val template = com.cobblemon.paper.engine.moves.Moves.getByName(option.id)
                val type = template?.elementalType?.path ?: "unknown"
                inventory.setItem(index, icon(
                    Material.IRON_SWORD,
                    "${index + 1}. ${option.name}",
                    if (option.canUse()) NamedTextColor.AQUA else NamedTextColor.DARK_GRAY,
                    listOf(
                        "Type: $type • Power: ${template?.power?.toInt() ?: 0}",
                        "PP: ${option.pp}/${option.maxPp}" + (if (option.disabled) " (disabled)" else ""),
                        if (option.canUse()) "Click to use this move." else "Cannot be used.",
                    ),
                ))
            }
            inventory.setItem(4, icon(Material.FEATHER, "Move target", NamedTextColor.GRAY, listOf(
                "In doubles use /battle move <slot> [target].",
                "Targets: +1, -1, 1, 2 or a, b.",
            )))
        }

        val session = plugin.sessions?.session(player.uniqueId)
        val party = session?.stores?.party
        if (party != null) {
            for (slot in 0 until 6) {
                val pokemon = party.get(slot) ?: continue
                inventory.setItem(9 + slot, icon(
                    Material.PLAYER_HEAD,
                    "Switch: ${pokemon.describe()}",
                    if (pokemon.isFainted) NamedTextColor.DARK_GRAY else NamedTextColor.GREEN,
                    listOf(
                        "Party slot ${slot + 1}",
                        if (pokemon.isFainted) "Fainted" else "Click to switch in.",
                    ),
                ))
            }
        }

        if (battle.isPvW) {
            inventory.setItem(45, icon(
                Material.SNOWBALL,
                "Throw Poké Ball",
                NamedTextColor.AQUA,
                listOf("Uses the ball in your main hand.", "Or use /battle catch <ball>."),
            ))
            inventory.setItem(49, icon(Material.FEATHER, "Run away", NamedTextColor.YELLOW, listOf("Ends the wild battle.")))
        }
        inventory.setItem(48, icon(Material.BARRIER, "Forfeit", NamedTextColor.RED, listOf("Forfeit the battle.")))
        inventory.setItem(53, icon(Material.BOOK, "Close", NamedTextColor.GRAY, listOf("Battle continues in chat.")))
        player.openInventory(inventory)
    }

    private fun handleBattleClick(plugin: CobblemonPaperPlugin, player: Player, rawSlot: Int) {
        val game = plugin.games ?: return
        val actor: BattleActor = game.battleActor(player) ?: run {
            player.closeInventory()
            return
        }
        when (rawSlot) {
            in 0..3 -> {
                val option = actor.request?.active?.firstOrNull()?.moves?.getOrNull(rawSlot) ?: return
                if (!option.canUse()) return
                game.chooseMove(player, rawSlot + 1)
            }
            in 9..14 -> game.chooseSwitch(player, rawSlot - 8)
            45 -> game.chooseCatch(player, null)
            48 -> game.forfeit(player)
            49 -> game.flee(player)
            53 -> player.closeInventory()
        }
    }

    // ---------------------------------------------------------------------
    // Pokédex GUI
    // ---------------------------------------------------------------------

    fun openPokedex(plugin: CobblemonPaperPlugin, player: Player) {
        renderPokedex(plugin, player, null, 0)
    }

    private fun renderPokedex(plugin: CobblemonPaperPlugin, player: Player, dexId: String?, page: Int) {
        val game = plugin.games ?: return
        val session = plugin.sessions?.session(player.uniqueId)
        if (session == null || session.stores == null) {
            player.sendMessage(Component.text("Your Pokémon data is not loaded yet.", NamedTextColor.YELLOW))
            return
        }
        val pokedex = session.pokedex ?: return
        val holder = GameGuiHolder(KIND_POKEDEX, if (dexId == null) "list" else "$dexId|$page")
        if (dexId == null) {
            val dexes = game.pokedex.allDexes
            val inventory = Bukkit.createInventory(holder, 54, Component.text("Pokédex"))
            holder.assign(inventory)
            dexes.take(PAGE_SIZE).forEachIndexed { index, dex ->
                val seen = dex.entries.count { species ->
                    pokedex.records().any { it.seen && it.key.species == species }
                }
                val caught = dex.entries.count { species ->
                    pokedex.records().any { it.caught && it.key.species == species }
                }
                inventory.setItem(index, icon(
                    Material.BOOK,
                    dex.id.path.replaceFirstChar { it.uppercase() } + " Pokédex",
                    NamedTextColor.GOLD,
                    listOf("Seen: $seen/${dex.entries.size}", "Caught: $caught/${dex.entries.size}", "Click to open."),
                ))
            }
            inventory.setItem(53, icon(Material.BARRIER, "Close", NamedTextColor.GRAY, emptyList()))
            player.openInventory(inventory)
            return
        }
        val dex = game.pokedex.getDex(dexId) ?: run {
            renderPokedex(plugin, player, null, 0)
            return
        }
        val totalPages = ((dex.entries.size + PAGE_SIZE - 1) / PAGE_SIZE).coerceAtLeast(1)
        val currentPage = page.coerceIn(0, totalPages - 1)
        val inventory = Bukkit.createInventory(
            holder,
            54,
            Component.text("${dex.id.path.replaceFirstChar { it.uppercase() }} Pokédex (${currentPage + 1}/$totalPages)"),
        )
        holder.assign(inventory)
        val start = currentPage * PAGE_SIZE
        for (offset in 0 until PAGE_SIZE) {
            val speciesId = dex.entries.getOrNull(start + offset) ?: break
            val entry = game.pokedex.entryFor(speciesId)
            val species = game.species.get(speciesId)
            val name = species?.name ?: speciesId.path
            val lines = mutableListOf<String>()
            var anyCaught = false
            var anySeen = false
            if (entry != null) {
                entry.displayForms.forEachIndexed { formIndex, formName ->
                    val caught = entry.isUnlocked(pokedex, formIndex, caught = true)
                    val seen = entry.isUnlocked(pokedex, formIndex, caught = false)
                    if (caught) anyCaught = true
                    if (seen) anySeen = true
                    lines.add("$formName: ${if (caught) "Caught" else if (seen) "Seen" else "Unknown"}")
                }
            } else {
                val key = PokedexKey(speciesId)
                anyCaught = pokedex.isCaught(key)
                anySeen = pokedex.isSeen(key)
                lines.add(if (anyCaught) "Caught" else if (anySeen) "Seen" else "Unknown")
            }
            lines.add("Click for details.")
            inventory.setItem(offset, icon(
                Material.PLAYER_HEAD,
                "#${species?.nationalPokedexNumber ?: 0} $name",
                if (anyCaught) NamedTextColor.GREEN else if (anySeen) NamedTextColor.YELLOW else NamedTextColor.GRAY,
                lines,
            ))
        }
        inventory.setItem(45, icon(Material.BOOK, "All Pokédexes", NamedTextColor.GRAY, listOf("Back to the dex list.")))
        if (currentPage > 0) {
            inventory.setItem(46, icon(Material.ARROW, "Previous page", NamedTextColor.YELLOW, emptyList()))
        }
        if (currentPage + 1 < totalPages) {
            inventory.setItem(47, icon(Material.ARROW, "Next page", NamedTextColor.YELLOW, emptyList()))
        }
        inventory.setItem(53, icon(Material.BARRIER, "Close", NamedTextColor.GRAY, emptyList()))
        player.openInventory(inventory)
    }

    private fun handlePokedexClick(plugin: CobblemonPaperPlugin, player: Player, holder: GameGuiHolder, rawSlot: Int) {
        val game = plugin.games ?: return
        val data = holder.data ?: "list"
        if (rawSlot == 53) {
            player.closeInventory()
            return
        }
        if (data == "list") {
            val dexes = game.pokedex.allDexes
            val dex = dexes.getOrNull(rawSlot) ?: return
            renderPokedex(plugin, player, dex.id.path, 0)
            return
        }
        val parts = data.split('|')
        val dexId = parts.getOrNull(0) ?: return
        val page = parts.getOrNull(1)?.toIntOrNull() ?: 0
        val dex = game.pokedex.getDex(dexId) ?: return
        val totalPages = ((dex.entries.size + PAGE_SIZE - 1) / PAGE_SIZE).coerceAtLeast(1)
        when (rawSlot) {
            45 -> renderPokedex(plugin, player, null, 0)
            46 -> renderPokedex(plugin, player, dexId, (page - 1).coerceAtLeast(0))
            47 -> renderPokedex(plugin, player, dexId, (page + 1).coerceAtMost(totalPages - 1))
            in 0 until PAGE_SIZE -> {
                val speciesId = dex.entries.getOrNull(page * PAGE_SIZE + rawSlot) ?: return
                val entry = game.pokedex.entryFor(speciesId)
                val species = game.species.get(speciesId)
                val session = plugin.sessions?.session(player.uniqueId)
                val pokedex = session?.pokedex
                player.sendMessage(Component.text(
                    "#${species?.nationalPokedexNumber ?: 0} ${species?.name ?: speciesId.path}",
                    NamedTextColor.GOLD,
                ))
                if (entry != null && pokedex != null) {
                    entry.displayForms.forEachIndexed { formIndex, formName ->
                        val state = when {
                            entry.isUnlocked(pokedex, formIndex, caught = true) -> "Caught"
                            entry.isUnlocked(pokedex, formIndex, caught = false) -> "Seen"
                            else -> "Unknown"
                        }
                        player.sendMessage(Component.text("  $formName: $state", NamedTextColor.GRAY))
                    }
                }
                if (species != null) {
                    player.sendMessage(Component.text(
                        "  Types: ${species.types.joinToString("/") { it.path }} • Catch rate: ${species.catchRate}",
                        NamedTextColor.GRAY,
                    ))
                    player.sendMessage(Component.text(
                        "  Abilities: ${species.abilityPool.entries.joinToString(", ")}",
                        NamedTextColor.GRAY,
                    ))
                }
            }
        }
    }

    internal fun handleClick(plugin: CobblemonPaperPlugin, event: InventoryClickEvent, holder: GameGuiHolder) {
        val player = event.whoClicked as? Player ?: return
        val rawSlot = event.rawSlot
        if (rawSlot !in 0 until event.view.topInventory.size) return
        when (holder.kind) {
            KIND_BATTLE -> handleBattleClick(plugin, player, rawSlot)
            KIND_POKEDEX -> handlePokedexClick(plugin, player, holder, rawSlot)
        }
    }

    private fun icon(
        material: Material,
        name: String,
        color: NamedTextColor,
        lore: List<String>,
    ): ItemStack {
        val item = ItemStack(material)
        val meta = item.itemMeta ?: return item
        meta.displayName(Component.text(name, color))
        if (lore.isNotEmpty()) {
            meta.lore(lore.map { Component.text(it, NamedTextColor.GRAY) })
        }
        item.itemMeta = meta
        return item
    }
}

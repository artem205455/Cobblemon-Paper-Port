package com.cobblemon.paper.plugin.gui

import com.cobblemon.paper.engine.battles.ActorType
import com.cobblemon.paper.engine.battles.BattleAction
import com.cobblemon.paper.engine.battles.BattleActor
import com.cobblemon.paper.engine.items.GameItems
import com.cobblemon.paper.engine.moves.Moves
import com.cobblemon.paper.engine.moves.toShowdownId
import com.cobblemon.paper.engine.pokedex.PokedexKey
import com.cobblemon.paper.plugin.CobblemonPaperPlugin
import com.cobblemon.paper.plugin.audio.CobblemonSounds
import com.cobblemon.paper.plugin.blocks.PastureService
import com.cobblemon.paper.plugin.blocks.WorldBlockService
import com.cobblemon.paper.plugin.game.GameItemStacks
import com.cobblemon.paper.plugin.game.PokeballItems
import com.cobblemon.paper.plugin.game.SpawnEggItems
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

class GameGuiHolder(val kind: String, val data: String? = null) : InventoryHolder {
    private lateinit var inventory: Inventory

    override fun getInventory(): Inventory = inventory

    fun assign(inventory: Inventory) {
        this.inventory = inventory
    }
}

/** Server-side Battle, Pokédex, TM Machine and Pasture GUIs. */
object GameGuis {
    const val KIND_BATTLE = "battle"
    const val KIND_POKEDEX = "pokedex"
    const val KIND_TM_MACHINE = "tm_machine"
    const val KIND_PASTURE = "pasture"
    const val KIND_SPAWN_EGGS = "spawn_eggs"
    const val KIND_POKEBALLS = "pokeballs"
    private const val PAGE_SIZE = 45
    // Showdown target locators: positive slots are foes, negative slots are
    // the player's own side (in doubles -1 is slot a, the user, and -2 is the
    // ally in slot b).
    private val TARGET_LABELS = listOf(
        "+1" to "Foe 1",
        "+2" to "Foe 2",
        "-1" to "Ally a",
        "-2" to "Ally b",
    )
    private val targets = ConcurrentHashMap<UUID, String>()
    private val switchActive = ConcurrentHashMap<UUID, Int>()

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
        val doubles = battle.format.battleType.slotsPerActor > 1
        val holder = GameGuiHolder(KIND_BATTLE, battle.battleId.toString())
        val title = "Battle — Turn ${battle.turn}" + if (doubles) " (Doubles)" else ""
        val inventory = Bukkit.createInventory(holder, 54, Component.text(title))
        holder.assign(inventory)

        val request = actor.request
        val activeSlots = if (doubles) 2 else 1
        for (slotIndex in 0 until activeSlots) {
            val moveset = request?.active?.getOrNull(slotIndex)
            val active = actor.activePokemon.getOrNull(slotIndex)?.battlePokemon
            val infoSlot = if (doubles && slotIndex == 1) 17 else 8
            if (active != null) {
                val lore = mutableListOf(
                    "HP ${active.health}/${active.maxHealth}",
                    "Ability: ${active.pokemon.abilityShowdownId}",
                    if (active.isAlive()) "Ready" else "Fainted",
                )
                if (doubles) {
                    lore.add(
                        if ((switchActive[player.uniqueId] ?: 0) == slotIndex) "Selected for switching."
                        else "Click to select this active slot for a switch."
                    )
                }
                inventory.setItem(infoSlot, icon(
                    Material.PLAYER_HEAD,
                    (if (doubles) "Active ${slotIndex + 1}: " else "") +
                        active.name() + " Lv.${active.pokemon.level}",
                    NamedTextColor.GOLD,
                    lore,
                ))
            }
            val forceSwitch = request?.forceSwitch?.getOrNull(slotIndex) ?: false
            if (forceSwitch) continue
            if (moveset != null) {
                val base = if (slotIndex == 0) 0 else 9
                moveset.moves.take(4).forEachIndexed { index, option ->
                    val template = Moves.getByName(option.id)
                    val type = template?.elementalType?.path ?: "unknown"
                    val targetSuffix = if (doubles) " → ${targets[player.uniqueId] ?: "+1"}" else ""
                    inventory.setItem(base + index, icon(
                        Material.IRON_SWORD,
                        "${if (doubles) "[${slotIndex + 1}] " else ""}${index + 1}. ${option.name}$targetSuffix",
                        if (option.canUse()) NamedTextColor.AQUA else NamedTextColor.DARK_GRAY,
                        listOf(
                            "Type: $type • Power: ${template?.power?.toInt() ?: 0}",
                            "PP: ${option.pp}/${option.maxPp}" + (if (option.disabled) " (disabled)" else ""),
                            if (option.canUse()) "Click to use this move." else "Cannot be used.",
                        ),
                    ))
                }
            }
        }

        val selectedTarget = targets[player.uniqueId] ?: "+1"
        if (request?.forceSwitch?.any { it } == true) {
            inventory.setItem(1, icon(
                Material.BOOK, "Switch in a Pokémon", NamedTextColor.YELLOW,
                listOf("Choose a party member in the party row."),
            ))
        } else if (doubles) {
            inventory.setItem(4, icon(
                Material.FEATHER,
                "Target: $selectedTarget",
                NamedTextColor.GRAY,
                listOf(
                    "Click moves for active 1 and active 2.",
                    "Change the target with the target buttons below.",
                    "Or use /battle move <slot> [target].",
                ),
            ))
            TARGET_LABELS.forEachIndexed { index, (value, label) ->
                val selected = value == selectedTarget
                inventory.setItem(27 + index, icon(
                    Material.COMPASS, "Target $value: $label",
                    if (selected) NamedTextColor.GOLD else NamedTextColor.GRAY,
                    if (selected) listOf("Selected target.") else listOf("Click to target $label."),
                ))
            }
        } else {
            inventory.setItem(4, icon(
                Material.FEATHER, "Move target", NamedTextColor.GRAY,
                listOf(
                    "In doubles use /battle move <slot> [target].",
                    "Targets: +1 or +2 for foes, -1 or -2 for allies.",
                ),
            ))
        }

        val session = plugin.sessions?.session(player.uniqueId)
        val party = session?.stores?.party
        if (party != null) {
            val partyBase = if (doubles) 18 else 9
            val switching = (switchActive[player.uniqueId] ?: 0) + 1
            for (slot in 0 until 6) {
                val pokemon = party.get(slot) ?: continue
                val lore = mutableListOf("Party slot ${slot + 1}")
                if (doubles) lore.add("Switches active Pokémon $switching (click its info icon to change).")
                lore.add(if (pokemon.isFainted) "Fainted" else "Click to switch in.")
                inventory.setItem(partyBase + slot, icon(
                    Material.PLAYER_HEAD,
                    "Switch: ${pokemon.describe()}",
                    if (pokemon.isFainted) NamedTextColor.DARK_GRAY else NamedTextColor.GREEN,
                    lore,
                ))
            }
        }

        if (battle.isPvW) {
            inventory.setItem(45, icon(
                Material.SNOWBALL, "Throw Poké Ball", NamedTextColor.AQUA,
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
        val battle = com.cobblemon.paper.engine.battles.BattleManager.battleByPlayer(player.uniqueId) ?: run {
            player.closeInventory()
            return
        }
        val actor: BattleActor = game.battleActor(player) ?: run {
            player.closeInventory()
            return
        }
        val doubles = battle.format.battleType.slotsPerActor > 1
        if (doubles) {
            when (rawSlot) {
                in 0..3 -> {
                    val target = targets[player.uniqueId] ?: "+1"
                    game.chooseMove(player, rawSlot + 1, target, activeIndex = 0)
                }
                in 9..12 -> {
                    val target = targets[player.uniqueId] ?: "+1"
                    game.chooseMove(player, rawSlot - 8, target, activeIndex = 1)
                }
                in 18..23 -> game.chooseSwitch(player, rawSlot - 17, activeIndex = switchActive[player.uniqueId] ?: 0)
                8, 17 -> {
                    val index = if (rawSlot == 17) 1 else 0
                    switchActive[player.uniqueId] = index
                    player.sendMessage(Component.text(
                        "Party clicks will switch in active Pokémon ${index + 1}.", NamedTextColor.GRAY,
                    ))
                    game.reopenBattle(player)
                }
                in 27..32 -> {
                    val target = TARGET_LABELS.getOrNull(rawSlot - 27)?.first ?: return
                    targets[player.uniqueId] = target
                    game.reopenBattle(player)
                }
                45 -> game.chooseCatch(player, null)
                48 -> game.forfeit(player)
                49 -> game.flee(player)
                53 -> player.closeInventory()
            }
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
        val pokedex = session.pokedex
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
        CobblemonSounds.play(player, "gui.click", 0.8F)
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

    // ---------------------------------------------------------------------
    // TM Machine GUI
    // ---------------------------------------------------------------------

    fun openTmMachine(plugin: CobblemonPaperPlugin, player: Player, page: Int = 0) {
        val tms = GameItems.tms.all().sortedBy { it.movePath }
        val totalPages = ((tms.size + PAGE_SIZE - 1) / PAGE_SIZE).coerceAtLeast(1)
        val currentPage = page.coerceIn(0, totalPages - 1)
        val holder = GameGuiHolder(KIND_TM_MACHINE, currentPage.toString())
        val inventory = Bukkit.createInventory(
            holder, 54, Component.text("TM Machine (${currentPage + 1}/$totalPages)"),
        )
        holder.assign(inventory)
        val start = currentPage * PAGE_SIZE
        for (offset in 0 until PAGE_SIZE) {
            val tm = tms.getOrNull(start + offset) ?: break
            val missing = missingForTm(plugin, player, tm)
            val ingredientNames = tm.recipe.joinToString(", ") { entry ->
                "${GameItemStacks.displayName(GameItemStacks.normalize(entry.item.toString()))} x${entry.count}"
            }
            val lore = mutableListOf(
                "${tm.type.path} TM for ${tm.movePath}",
                "Recipe: blank_tm + $ingredientNames",
                "Count: ${tm.recipe.size} ingredient types",
            )
            if (missing.isEmpty()) {
                lore.add("Click to craft this TM.")
            } else {
                lore.add("Missing: ${missing.joinToString(", ")}")
            }
            inventory.setItem(offset, icon(
                Material.BOOK,
                GameItemStacks.displayName("tm:${tm.movePath}"),
                if (missing.isEmpty()) NamedTextColor.AQUA else NamedTextColor.GRAY,
                lore,
            ))
        }
        if (currentPage > 0) {
            inventory.setItem(45, icon(Material.ARROW, "Previous page", NamedTextColor.YELLOW, emptyList()))
        }
        inventory.setItem(49, icon(
            Material.PAPER,
            "Blank TM",
            NamedTextColor.GOLD,
            listOf(
                "Every TM recipe consumes one blank_tm.",
                "Give one with /cobblemon givegameitem <player> blank_tm 1.",
            ),
        ))
        if (currentPage + 1 < totalPages) {
            inventory.setItem(50, icon(Material.ARROW, "Next page", NamedTextColor.YELLOW, emptyList()))
        }
        inventory.setItem(53, icon(Material.BARRIER, "Close", NamedTextColor.GRAY, emptyList()))
        player.openInventory(inventory)
        CobblemonSounds.playAt(player, "block.tm_machine.open", player.location, 0.3F)
    }

    private fun missingForTm(
        plugin: CobblemonPaperPlugin,
        player: Player,
        tm: com.cobblemon.paper.engine.items.TechnicalMachine,
    ): List<String> {
        val missing = mutableListOf<String>()
        if (countItem(player, plugin, "blank_tm", forTm = true) < 1) missing.add("blank_tm")
        for (entry in tm.recipe) {
            val available = countItem(player, plugin, entry.item.toString(), forTm = false)
            if (available < entry.count) {
                missing.add("${GameItemStacks.displayName(GameItemStacks.normalize(entry.item.toString()))} x${entry.count - available}")
            }
        }
        return missing
    }

    private fun countItem(
        player: Player,
        plugin: CobblemonPaperPlugin,
        itemId: String,
        forTm: Boolean,
    ): Int {
        val wanted = toShowdownId(GameItemStacks.normalize(itemId))
        val contents = player.inventory.contents ?: return 0
        var total = 0
        for (stack in contents) {
            if (stack == null || stack.type.isAir) continue
            val identified = GameItemStacks.identify(plugin, stack)
            val actual = if (identified != null) {
                toShowdownId(GameItemStacks.normalize(identified))
            } else {
                toShowdownId(stack.type.key.toString())
            }
            if (actual == wanted) total += stack.amount
        }
        return total
    }

    private fun consumeItem(
        player: Player,
        plugin: CobblemonPaperPlugin,
        itemId: String,
        amount: Int,
    ): Boolean {
        val wanted = toShowdownId(GameItemStacks.normalize(itemId))
        var remaining = amount
        val contents = player.inventory.contents ?: return false
        for (index in contents.indices) {
            if (remaining <= 0) break
            val stack = contents[index] ?: continue
            if (stack.type.isAir) continue
            val identified = GameItemStacks.identify(plugin, stack)
            val actual = if (identified != null) {
                toShowdownId(GameItemStacks.normalize(identified))
            } else {
                toShowdownId(stack.type.key.toString())
            }
            if (actual != wanted) continue
            val take = minOf(remaining, stack.amount)
            remaining -= take
            if (take >= stack.amount) {
                player.inventory.setItem(index, null)
            } else {
                stack.amount = stack.amount - take
                player.inventory.setItem(index, stack)
            }
        }
        return remaining <= 0
    }

    private fun craftTm(
        plugin: CobblemonPaperPlugin,
        player: Player,
        page: Int,
        rawSlot: Int,
    ): Boolean {
        val tms = GameItems.tms.all().sortedBy { it.movePath }
        val tm = tms.getOrNull(page * PAGE_SIZE + rawSlot) ?: return false
        val missing = missingForTm(plugin, player, tm)
        if (missing.isNotEmpty()) {
            player.sendMessage(Component.text(
                "Missing for TM: ${missing.joinToString(", ")}", NamedTextColor.RED,
            ))
            return false
        }
        if (!consumeItem(player, plugin, "blank_tm", 1)) {
            player.sendMessage(Component.text("Missing a blank TM.", NamedTextColor.RED))
            return false
        }
        for (entry in tm.recipe) {
            if (!consumeItem(player, plugin, entry.item.toString(), entry.count)) {
                player.sendMessage(Component.text(
                    "Missing ${entry.item.path} x${entry.count}.", NamedTextColor.RED,
                ))
                return false
            }
        }
        val item = GameItemStacks.create(plugin, "tm:${tm.movePath}")
        if (item == null) {
            player.sendMessage(Component.text("Could not create the TM item.", NamedTextColor.RED))
            return false
        }
        WorldBlockService.dropOrGive(player, item)
        CobblemonSounds.playAt(player, "block.tm_machine.craft", player.location, 0.3F)
        player.sendMessage(Component.text(
            "Crafted ${GameItemStacks.displayName("tm:${tm.movePath}")}.", NamedTextColor.GREEN,
        ))
        return true
    }

    private fun handleTmMachineClick(
        plugin: CobblemonPaperPlugin,
        player: Player,
        holder: GameGuiHolder,
        rawSlot: Int,
    ) {
        val page = holder.data?.toIntOrNull() ?: 0
        val total = GameItems.tms.all().size
        val totalPages = ((total + PAGE_SIZE - 1) / PAGE_SIZE).coerceAtLeast(1)
        when (rawSlot) {
            45 -> openTmMachine(plugin, player, (page - 1).coerceAtLeast(0))
            50 -> openTmMachine(plugin, player, (page + 1).coerceAtMost(totalPages - 1))
            53 -> player.closeInventory()
            in 0 until PAGE_SIZE -> {
                if (craftTm(plugin, player, page, rawSlot)) {
                    openTmMachine(plugin, player, page)
                }
            }
        }
    }

    // ---------------------------------------------------------------------
    // Creative inventory — Poké Balls
    // ---------------------------------------------------------------------

    /** Paged creative-inventory style menu with every original Poké Ball item. */
    fun openPokeballs(plugin: CobblemonPaperPlugin, player: Player, page: Int) {
        val balls = PokeballItems.listNames()
        if (balls.isEmpty()) {
            player.sendMessage(Component.text("Poké Ball data is not loaded yet.", NamedTextColor.YELLOW))
            return
        }
        val totalPages = ((balls.size + PAGE_SIZE - 1) / PAGE_SIZE).coerceAtLeast(1)
        val currentPage = page.coerceIn(0, totalPages - 1)
        val holder = GameGuiHolder(KIND_POKEBALLS, currentPage.toString())
        val inventory = Bukkit.createInventory(
            holder,
            54,
            Component.text("Creative Inventory — Poké Balls (${currentPage + 1}/$totalPages)"),
        )
        holder.assign(inventory)
        val start = currentPage * PAGE_SIZE
        for (offset in 0 until PAGE_SIZE) {
            val id = balls.getOrNull(start + offset) ?: break
            val item = PokeballItems.create(plugin, id, 1) ?: continue
            inventory.setItem(offset, item)
        }
        if (currentPage > 0) {
            inventory.setItem(45, icon(Material.ARROW, "Previous page", NamedTextColor.YELLOW, emptyList()))
        }
        inventory.setItem(49, icon(
            Material.SNOWBALL,
            "Poké Balls: ${balls.size}",
            NamedTextColor.GOLD,
            listOf(
                "All original Cobblemon Poké Ball items.",
                "Click a ball to put it in your inventory.",
                "Use /pokemon eggs for the spawn-egg menu.",
            ),
        ))
        if (currentPage + 1 < totalPages) {
            inventory.setItem(50, icon(Material.ARROW, "Next page", NamedTextColor.YELLOW, emptyList()))
        }
        inventory.setItem(53, icon(Material.BARRIER, "Close", NamedTextColor.GRAY, emptyList()))
        player.openInventory(inventory)
    }

    private fun handlePokeballsClick(
        plugin: CobblemonPaperPlugin,
        player: Player,
        holder: GameGuiHolder,
        rawSlot: Int,
    ) {
        val page = holder.data?.toIntOrNull() ?: 0
        val balls = PokeballItems.listNames()
        val totalPages = ((balls.size + PAGE_SIZE - 1) / PAGE_SIZE).coerceAtLeast(1)
        when (rawSlot) {
            45 -> openPokeballs(plugin, player, (page - 1).coerceAtLeast(0))
            50 -> openPokeballs(plugin, player, (page + 1).coerceAtMost(totalPages - 1))
            53 -> player.closeInventory()
            in 0 until PAGE_SIZE -> {
                val id = balls.getOrNull(page * PAGE_SIZE + rawSlot) ?: return
                val item = PokeballItems.create(plugin, id, 1) ?: return
                WorldBlockService.dropOrGive(player, item)
            }
        }
    }

    // ---------------------------------------------------------------------
    // Creative spawn-egg menu
    // ---------------------------------------------------------------------

    /** Paged creative-inventory style menu with every Pokémon spawn egg. */
    fun openSpawnEggs(plugin: CobblemonPaperPlugin, player: Player, page: Int) {
        val species = SpawnEggItems.allEggSpecies(plugin)
        if (species.isEmpty()) {
            player.sendMessage(Component.text("Species data is not loaded yet.", NamedTextColor.YELLOW))
            return
        }
        val totalPages = ((species.size + PAGE_SIZE - 1) / PAGE_SIZE).coerceAtLeast(1)
        val currentPage = page.coerceIn(0, totalPages - 1)
        val holder = GameGuiHolder(KIND_SPAWN_EGGS, currentPage.toString())
        val inventory = Bukkit.createInventory(
            holder,
            54,
            Component.text("Creative Inventory — Spawn Eggs (${currentPage + 1}/$totalPages)"),
        )
        holder.assign(inventory)
        val start = currentPage * PAGE_SIZE
        for (offset in 0 until PAGE_SIZE) {
            val entry = species.getOrNull(start + offset) ?: break
            inventory.setItem(offset, SpawnEggItems.create(plugin, entry))
        }
        if (currentPage > 0) {
            inventory.setItem(45, icon(Material.ARROW, "Previous page", NamedTextColor.YELLOW, emptyList()))
        }
        inventory.setItem(49, icon(
            Material.EGG,
            "Spawn Eggs: ${species.size}",
            NamedTextColor.GOLD,
            listOf(
                "All implemented Pokémon spawn eggs, Pokédex order.",
                "Click an egg to put it in your inventory.",
                "Use it on a block to spawn a wild Pokémon Lv.${SpawnEggItems.SPAWN_LEVEL}.",
            ),
        ))
        if (currentPage + 1 < totalPages) {
            inventory.setItem(50, icon(Material.ARROW, "Next page", NamedTextColor.YELLOW, emptyList()))
        }
        inventory.setItem(53, icon(Material.BARRIER, "Close", NamedTextColor.GRAY, emptyList()))
        player.openInventory(inventory)
    }

    private fun handleSpawnEggsClick(
        plugin: CobblemonPaperPlugin,
        player: Player,
        holder: GameGuiHolder,
        rawSlot: Int,
    ) {
        val page = holder.data?.toIntOrNull() ?: 0
        val species = SpawnEggItems.allEggSpecies(plugin)
        val totalPages = ((species.size + PAGE_SIZE - 1) / PAGE_SIZE).coerceAtLeast(1)
        when (rawSlot) {
            45 -> openSpawnEggs(plugin, player, (page - 1).coerceAtLeast(0))
            50 -> openSpawnEggs(plugin, player, (page + 1).coerceAtMost(totalPages - 1))
            53 -> player.closeInventory()
            in 0 until PAGE_SIZE -> {
                val entry = species.getOrNull(page * PAGE_SIZE + rawSlot) ?: return
                WorldBlockService.dropOrGive(player, SpawnEggItems.create(plugin, entry))
            }
        }
    }

    // ---------------------------------------------------------------------
    // Pasture GUI
    // ---------------------------------------------------------------------

    fun openPasture(plugin: CobblemonPaperPlugin, player: Player, block: org.bukkit.block.Block) {
        val session = plugin.sessions?.session(player.uniqueId) ?: run {
            player.sendMessage(Component.text("Your Pokémon data is not loaded yet.", NamedTextColor.YELLOW))
            return
        }
        if (session.stores == null) {
            player.sendMessage(Component.text("Your Pokémon data is still loading.", NamedTextColor.YELLOW))
            return
        }
        val stored = PastureService.read(plugin, block)
        val holder = GameGuiHolder(KIND_PASTURE, PastureService.blockKey(block))
        val inventory = Bukkit.createInventory(
            holder, 54, Component.text("Pasture (${stored.size}/${PastureService.CAPACITY})"),
        )
        holder.assign(inventory)
        val party = session.stores?.party
        if (party != null) {
            for (slot in 0 until 6) {
                val pokemon = party.get(slot) ?: continue
                inventory.setItem(slot, icon(
                    Material.PLAYER_HEAD,
                    "Party ${slot + 1}: ${pokemon.describe()}",
                    if (pokemon.isFainted) NamedTextColor.DARK_GRAY else NamedTextColor.GREEN,
                    listOf("Click to move to the Pasture."),
                ))
            }
        }
        stored.forEachIndexed { index, pokemon ->
            inventory.setItem(9 + index, icon(
                Material.PLAYER_HEAD,
                "Pastured: ${pokemon.describe()}",
                if (pokemon.shiny) NamedTextColor.GOLD else NamedTextColor.AQUA,
                listOf("Click to withdraw to Party/PC."),
            ))
        }
        inventory.setItem(49, icon(
            Material.BARREL,
            "Pasture ${stored.size}/${PastureService.CAPACITY}",
            NamedTextColor.GOLD,
            listOf(
                "Deposit party Pokémon by clicking their party slot.",
                "Withdraw a pastured Pokémon into Party/PC.",
            ),
        ))
        inventory.setItem(53, icon(Material.BARRIER, "Close", NamedTextColor.GRAY, emptyList()))
        player.openInventory(inventory)
    }

    fun handlePastureClick(
        plugin: CobblemonPaperPlugin,
        player: Player,
        holder: GameGuiHolder,
        rawSlot: Int,
    ) {
        if (rawSlot == 53) {
            player.closeInventory()
            return
        }
        val block = PastureService.blockFromKey(plugin, holder.data)
        if (block == null) {
            player.sendMessage(Component.text("That Pasture block is no longer there.", NamedTextColor.RED))
            player.closeInventory()
            return
        }
        when (rawSlot) {
            in 0..5 -> {
                PastureService.deposit(plugin, player, block, rawSlot)
                openPasture(plugin, player, block)
            }
            in 9..24 -> {
                PastureService.withdraw(plugin, player, block, rawSlot - 9)
                if (block.state.type == Material.BARREL) openPasture(plugin, player, block)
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
            KIND_TM_MACHINE -> handleTmMachineClick(plugin, player, holder, rawSlot)
            KIND_PASTURE -> handlePastureClick(plugin, player, holder, rawSlot)
            KIND_SPAWN_EGGS -> handleSpawnEggsClick(plugin, player, holder, rawSlot)
            KIND_POKEBALLS -> handlePokeballsClick(plugin, player, holder, rawSlot)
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

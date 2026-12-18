package com.cobblemon.paper.plugin.blocks

import com.cobblemon.paper.engine.storage.StoreType
import com.cobblemon.paper.plugin.CobblemonPaperPlugin
import com.cobblemon.paper.plugin.gui.GameGuis
import com.cobblemon.paper.plugin.gui.PokemonGui
import com.cobblemon.paper.plugin.resource.GeneratedResourcePack
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.block.Block
import org.bukkit.block.Campfire
import org.bukkit.block.TileState
import org.bukkit.event.block.BlockBreakEvent
import org.bukkit.event.block.BlockPlaceEvent
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.meta.ItemMeta
import org.bukkit.persistence.PersistentDataContainer
import org.bukkit.persistence.PersistentDataType
import java.util.Locale

/** Paper block items and TileState payloads for the original Cobblemon machines. */
object WorldBlockService {
    const val BLOCK_KEY = "world_block"
    const val PASTURE_KEY = "pasture_pokemon"
    const val POT_INGREDIENTS_KEY = "pot_ingredients"
    const val POT_SEASONINGS_KEY = "pot_seasonings"
    val PERSISTED_KEYS = listOf(PASTURE_KEY, POT_INGREDIENTS_KEY, POT_SEASONINGS_KEY)

    enum class Kind { PC, HEALING_MACHINE, PASTURE, TM_MACHINE, CAMPFIRE_POT }

    data class BlockDefinition(
        val id: String,
        val material: Material,
        val displayName: String,
        val kind: Kind,
    )

    val DEFINITIONS: Map<String, BlockDefinition> = linkedMapOf(
        "pc" to BlockDefinition("pc", Material.ENDER_CHEST, "PC", Kind.PC),
        "healing_machine" to BlockDefinition(
            "healing_machine", Material.BLAST_FURNACE, "Healing Machine", Kind.HEALING_MACHINE,
        ),
        "pasture" to BlockDefinition("pasture", Material.BARREL, "Pasture", Kind.PASTURE),
        "tm_machine" to BlockDefinition("tm_machine", Material.FURNACE, "TM Machine", Kind.TM_MACHINE),
        "campfire_pot" to BlockDefinition(
            "campfire_pot", Material.CAMPFIRE, "Campfire Pot", Kind.CAMPFIRE_POT,
        ),
    )

    fun definition(id: String): BlockDefinition? =
        DEFINITIONS[id.trim().lowercase(Locale.ROOT)]

    private fun key(plugin: CobblemonPaperPlugin, name: String): NamespacedKey =
        NamespacedKey(plugin, name)

    fun createBlockItem(plugin: CobblemonPaperPlugin, rawId: String, count: Int = 1): ItemStack? {
        val definition = definition(rawId) ?: return null
        val item = ItemStack(definition.material, count.coerceIn(1, 64))
        val meta = item.itemMeta ?: return item
        meta.displayName(Component.text(definition.displayName, NamedTextColor.GOLD))
        meta.lore(listOf(Component.text("Cobblemon block", NamedTextColor.GRAY)))
        meta.persistentDataContainer.set(key(plugin, BLOCK_KEY), PersistentDataType.STRING, definition.id)
        meta.setItemModel(GeneratedResourcePack.blockModelKey(definition.id))
        meta.setCustomModelData(GeneratedResourcePack.blockModelDataId(definition.id))
        item.itemMeta = meta
        return item
    }

    fun identify(plugin: CobblemonPaperPlugin, stack: ItemStack?): String? {
        if (stack == null || stack.type.isAir) return null
        val id = stack.itemMeta?.persistentDataContainer
            ?.get(key(plugin, BLOCK_KEY), PersistentDataType.STRING) ?: return null
        return if (definition(id) != null) id else null
    }

    fun identify(plugin: CobblemonPaperPlugin, block: Block): String? {
        val state = block.state as? TileState ?: return null
        val id = state.persistentDataContainer
            .get(key(plugin, BLOCK_KEY), PersistentDataType.STRING) ?: return null
        return if (definition(id) != null) id else null
    }

    fun readData(plugin: CobblemonPaperPlugin, state: TileState, name: String): String? =
        state.persistentDataContainer.get(key(plugin, name), PersistentDataType.STRING)

    fun writeData(plugin: CobblemonPaperPlugin, state: TileState, name: String, value: String) {
        state.persistentDataContainer.set(key(plugin, name), PersistentDataType.STRING, value)
        state.update()
    }

    fun clearData(plugin: CobblemonPaperPlugin, state: TileState, vararg names: String) {
        for (name in names) state.persistentDataContainer.remove(key(plugin, name))
        state.update()
    }

    private fun copyItemDataToBlock(
        plugin: CobblemonPaperPlugin,
        item: ItemStack,
        state: TileState,
    ) {
        val source = item.itemMeta?.persistentDataContainer ?: return
        for (name in PERSISTED_KEYS) {
            source.get(key(plugin, name), PersistentDataType.STRING)?.let {
                state.persistentDataContainer.set(key(plugin, name), PersistentDataType.STRING, it)
            }
        }
    }

    private fun copyBlockDataToItem(
        plugin: CobblemonPaperPlugin,
        state: TileState,
        meta: ItemMeta,
    ) {
        for (name in PERSISTED_KEYS) {
            state.persistentDataContainer.get(key(plugin, name), PersistentDataType.STRING)?.let {
                meta.persistentDataContainer.set(key(plugin, name), PersistentDataType.STRING, it)
            }
        }
    }

    fun onPlace(plugin: CobblemonPaperPlugin, event: BlockPlaceEvent) {
        val id = identify(plugin, event.itemInHand) ?: return
        val definition = definition(id)
        val state = event.blockPlaced.state as? TileState
        if (definition == null || state == null) {
            event.isCancelled = true
            return
        }
        state.persistentDataContainer.set(key(plugin, BLOCK_KEY), PersistentDataType.STRING, id)
        copyItemDataToBlock(plugin, event.itemInHand, state)
        state.update()
        when (definition.kind) {
            Kind.PC, Kind.HEALING_MACHINE -> {
                // No extra block state beyond the marker key.
            }
            Kind.PASTURE -> PastureService.spawnMarkers(plugin, event.blockPlaced)
            Kind.TM_MACHINE -> {
                // TM Machine stores nothing in the block itself.
            }
            Kind.CAMPFIRE_POT -> {
                val campfireData = event.blockPlaced.blockData as? org.bukkit.block.data.type.Campfire
                if (campfireData != null) {
                    campfireData.setLit(true)
                    event.blockPlaced.setBlockData(campfireData)
                }
            }
        }
        attachDisplay(plugin, event.blockPlaced, id)
    }

    fun onBreak(plugin: CobblemonPaperPlugin, event: BlockBreakEvent) {
        val block = event.block
        val id = identify(plugin, block) ?: return
        val definition = definition(id) ?: return
        event.setDropItems(false)
        val item = createBlockItem(plugin, id) ?: return
        val state = block.state as? TileState
        if (state != null) {
            removeDisplay(plugin, state)
            val meta = item.itemMeta
            if (meta != null) {
                copyBlockDataToItem(plugin, state, meta)
                item.itemMeta = meta
            }
        }
        if (definition.kind == Kind.PASTURE) {
            PastureService.removeMarkers(plugin, block)
        }
        block.world.dropItemNaturally(block.location.add(0.5, 0.5, 0.5), item)
    }

    fun onChunkLoad(plugin: CobblemonPaperPlugin, chunk: org.bukkit.Chunk) {
        if (!plugin.isEngineReady) return
        try {
            // Entities load after ChunkLoadEvent; wait one tick so existing
            // markers and displays are visible before restoring them.
            plugin.server.scheduler.runTask(plugin, Runnable {
                if (!chunk.isLoaded) return@Runnable
                for (state in chunk.tileEntities) {
                    val block = state.block
                    val id = identify(plugin, block) ?: continue
                    if (id == "pasture") {
                        PastureService.spawnMarkers(plugin, block)
                    }
                    attachDisplay(plugin, block, id)
                }
            })
        } catch (_: RuntimeException) {
            // The plugin was disabled before the task could be scheduled.
        }
    }

    private const val DISPLAY_KEY = "world_block_display"

    private fun displayKey(plugin: CobblemonPaperPlugin): NamespacedKey =
        NamespacedKey(plugin, DISPLAY_KEY)

    /** Shows the original Cobblemon block model over a placed machine block. */
    private fun attachDisplay(plugin: CobblemonPaperPlugin, block: Block, id: String) {
        if (GeneratedResourcePack.originalModelForBlock(id) == null) return
        val state = block.state as? TileState ?: return
        val existingId = state.persistentDataContainer
            .get(displayKey(plugin), PersistentDataType.STRING)
        val existing = existingId?.let { raw ->
            try {
                org.bukkit.Bukkit.getEntity(java.util.UUID.fromString(raw)) as? org.bukkit.entity.ItemDisplay
            } catch (_: RuntimeException) {
                null
            }
        }
        val display = existing?.takeIf { it.isValid } ?: run {
            val created = block.world.spawn(
                block.location.clone().add(0.5, 0.0, 0.5),
                org.bukkit.entity.ItemDisplay::class.java,
            )
            created.isPersistent = false
            created.isInvulnerable = true
            state.persistentDataContainer.set(
                displayKey(plugin), PersistentDataType.STRING, created.uniqueId.toString(),
            )
            state.update()
            created
        }
        val item = ItemStack(Material.PAPER)
        val meta = item.itemMeta ?: return
        meta.setItemModel(GeneratedResourcePack.blockModelKey(id))
        item.itemMeta = meta
        display.setItemStack(item)
        display.setItemDisplayTransform(org.bukkit.entity.ItemDisplay.ItemDisplayTransform.NONE)
        display.transformation = org.bukkit.util.Transformation(
            org.joml.Vector3f(0f, 0f, 0f),
            org.joml.AxisAngle4f(0f, 0f, 1f, 0f),
            org.joml.Vector3f(1f, 1f, 1f),
            org.joml.AxisAngle4f(0f, 0f, 1f, 0f),
        )
    }

    private fun removeDisplay(plugin: CobblemonPaperPlugin, state: TileState) {
        val raw = state.persistentDataContainer
            .get(displayKey(plugin), PersistentDataType.STRING) ?: return
        try {
            org.bukkit.Bukkit.getEntity(java.util.UUID.fromString(raw))?.remove()
        } catch (_: RuntimeException) {
            // Ignore malformed legacy entity ids.
        }
        state.persistentDataContainer.remove(displayKey(plugin))
    }

    fun onInteract(plugin: CobblemonPaperPlugin, event: PlayerInteractEvent) {
        if (event.action != org.bukkit.event.block.Action.RIGHT_CLICK_BLOCK) return
        if (event.hand != EquipmentSlot.HAND) return
        val block = event.clickedBlock ?: return
        val id = identify(plugin, block) ?: return
        val definition = definition(id) ?: return
        val player = event.player
        event.isCancelled = true
        when (definition.kind) {
            Kind.PC -> {
                if (plugin.sessions?.session(player.uniqueId)?.stores != null) {
                    PokemonGui.open(plugin, player, StoreType.PC)
                } else {
                    player.sendMessage(Component.text(
                        "Your Pokémon data is not loaded yet.", NamedTextColor.YELLOW,
                    ))
                }
            }
            Kind.HEALING_MACHINE -> healParty(plugin, player, block)
            Kind.PASTURE -> PastureService.open(plugin, player, block)
            Kind.TM_MACHINE -> GameGuis.openTmMachine(plugin, player, 0)
            Kind.CAMPFIRE_POT -> {
                val stack = event.item?.takeIf { !it.type.isAir }
                    ?: player.inventory.itemInMainHand
                CampfirePotService.interact(
                    plugin = plugin,
                    player = player,
                    block = block,
                    stack = stack,
                    hand = event.hand ?: EquipmentSlot.HAND,
                    sneaking = player.isSneaking,
                )
            }
        }
    }

    private fun healParty(plugin: CobblemonPaperPlugin, player: org.bukkit.entity.Player, block: Block? = null) {
        val session = plugin.sessions?.session(player.uniqueId)
        val stores = session?.stores
        val game = plugin.game
        if (session == null || stores == null || game == null) {
            player.sendMessage(Component.text(
                "The Healing Machine cannot reach your Pokémon data yet.", NamedTextColor.YELLOW,
            ))
            return
        }
        var healed = 0
        for (slot in stores.party.slots.keys.toList()) {
            if (game.heal(session, StoreType.PARTY, slot) != null) healed++
        }
        plugin.sessions?.saveNow(session)
        if (healed > 0 && block != null) {
            com.cobblemon.paper.plugin.audio.CobblemonSounds.playAt(
                player, "block.healing_machine.active", block.location, 0.7F,
            )
        }
        player.sendMessage(Component.text(
            if (healed == 0) "Your party is empty." else "Healing Machine restored $healed party Pokémon.",
            if (healed == 0) NamedTextColor.GRAY else NamedTextColor.GREEN,
        ))
    }

    fun dropOrGive(player: org.bukkit.entity.Player, item: ItemStack) {
        val leftovers = player.inventory.addItem(item)
        for (leftover in leftovers.values) {
            player.world.dropItemNaturally(player.location, leftover)
        }
    }

    fun readJsonList(plugin: CobblemonPaperPlugin, state: TileState, name: String): MutableList<String> {
        val raw = readData(plugin, state, name) ?: return mutableListOf()
        return try {
            val parsed = com.google.gson.JsonParser.parseString(raw)
            if (!parsed.isJsonArray) return mutableListOf()
            parsed.asJsonArray.mapNotNull { element ->
                element.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString
            }.toMutableList()
        } catch (_: RuntimeException) {
            mutableListOf()
        }
    }

    fun writeJsonList(plugin: CobblemonPaperPlugin, state: TileState, name: String, values: List<String>) {
        val array = com.google.gson.JsonArray()
        values.forEach { array.add(it) }
        writeData(plugin, state, name, array.toString())
    }

    fun containerOf(block: Block): PersistentDataContainer? =
        (block.state as? TileState)?.persistentDataContainer
}

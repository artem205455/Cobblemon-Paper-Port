package com.cobblemon.paper.plugin.game

import com.cobblemon.paper.engine.battles.BattleMoveSetPreparer
import com.cobblemon.paper.engine.pokemon.PokemonFactory
import com.cobblemon.paper.engine.starter.StarterSelector
import com.cobblemon.paper.plugin.CobblemonPaperPlugin
import com.cobblemon.paper.plugin.blocks.WorldBlockService
import com.cobblemon.paper.plugin.session.PlayerSession
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.NamespacedKey
import org.bukkit.entity.Player
import org.bukkit.persistence.PersistentDataType
import kotlin.random.Random

/**
 * First-join starter: gives one ordinary Poké Ball containing a random common
 * Pokémon from the original species data. The claimed marker lives in the
 * player's persistent data container, so restarting the server does not give a
 * second starter, even if the player later empties their Party and PC.
 */
object StarterService {
    private fun claimedKey(plugin: CobblemonPaperPlugin) =
        NamespacedKey(plugin, "starter_claimed")

    fun maybeGiveStarter(plugin: CobblemonPaperPlugin, player: Player, session: PlayerSession) {
        val pdc = player.persistentDataContainer
        if (pdc.get(claimedKey(plugin), PersistentDataType.BYTE) == CLAIMED) return
        val stores = session.stores ?: return
        // Existing players who already have Pokémon do not receive a new
        // starter, but are marked so they will not get one after clearing.
        if (stores.party.slots.isNotEmpty() || stores.pc.slots.isNotEmpty()) {
            pdc.set(claimedKey(plugin), PersistentDataType.BYTE, CLAIMED)
            return
        }
        val registry = plugin.species ?: return
        val species = StarterSelector.choose(registry, Random.Default) ?: return
        val pokemon = PokemonFactory.create(
            species = species,
            level = StarterSelector.STARTER_LEVEL,
            originalTrainer = player.uniqueId.toString(),
            originalTrainerName = player.name,
        )
        BattleMoveSetPreparer.ensureMoves(pokemon)
        val ball = PokeballItems.createHolding(plugin, StarterSelector.STARTER_BALL, pokemon) ?: return
        pdc.set(claimedKey(plugin), PersistentDataType.BYTE, CLAIMED)
        WorldBlockService.dropOrGive(player, ball)
        player.sendMessage(
            Component.text(
                "A starter Poké Ball appeared in your inventory! " +
                    "It contains ${species.name} Lv.${StarterSelector.STARTER_LEVEL}. " +
                    "Right-click the Poké Ball to open it.",
                NamedTextColor.GOLD,
            )
        )
    }

    /**
     * Opens an occupied Poké Ball held in the main hand and places its Pokémon
     * into the player's Party (or PC when the Party is full). Returns true when
     * the held item was an occupied Poké Ball, even if storage was full.
     */
    fun releaseHeldBall(plugin: CobblemonPaperPlugin, player: Player): Boolean {
        val stack = player.inventory.itemInMainHand
        val pokemon = PokeballItems.storedPokemon(plugin, stack) ?: return false
        val ballId = PokeballItems.identify(plugin, stack) ?: "poke_ball"
        val session = plugin.sessions?.session(player.uniqueId)
        if (session == null || session.stores == null) {
            player.sendMessage(
                Component.text("Your Pokémon data is still loading.", NamedTextColor.YELLOW)
            )
            return true
        }
        val placement = session.place(pokemon)
        if (placement == null) {
            player.sendMessage(
                Component.text("Your Party and PC are full.", NamedTextColor.RED)
            )
            return true
        }
        val remaining = stack.amount - 1
        if (remaining <= 0) {
            player.inventory.setItemInMainHand(null)
        } else {
            stack.amount = remaining
            player.inventory.setItemInMainHand(stack)
        }
        val where = if (placement.type == com.cobblemon.paper.engine.storage.StoreType.PARTY) {
            "Party slot ${placement.slot + 1}"
        } else {
            "PC slot ${placement.slot + 1}"
        }
        val openedAt = player.location.clone().add(player.location.direction.clone().multiply(1.2))
        VisualEffects.sendOut(
            plugin,
            openedAt,
            ballId,
            pokemon.species.id.path,
            pokemon.form.name,
            pokemon.shiny,
        )
        player.sendMessage(
            Component.text(
                "Opened the Poké Ball: ${pokemon.describe()} joined your $where.",
                NamedTextColor.GREEN,
            )
        )
        plugin.sessions?.saveNow(session)
        return true
    }

    private const val CLAIMED: Byte = 1
}

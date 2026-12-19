package com.cobblemon.paper.plugin.duel

import com.cobblemon.paper.duel.state.DuelScreenModel
import com.cobblemon.paper.duel.state.DuelSession
import com.cobblemon.paper.plugin.CobblemonPaperPlugin
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.Bukkit
import org.bukkit.Material
import org.bukkit.entity.Player
import org.bukkit.inventory.Inventory
import org.bukkit.inventory.InventoryHolder
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.meta.SkullMeta
import java.util.UUID

enum class DuelScreenKind {
    INVITE,
    WAITING,
}

/** Holder identifying a clickable duel invitation or waiting/countdown screen. */
class DuelGuiHolder(val kind: DuelScreenKind, val duelId: String) : InventoryHolder {
    private lateinit var inventory: Inventory

    override fun getInventory(): Inventory = inventory

    fun assign(inventory: Inventory) {
        this.inventory = inventory
    }
}

/**
 * Renders the duel invitation (accept/decline for the challenged player) and
 * the shared waiting/countdown screen. The own player head is the bottom
 * centre slot 49, the opponent head is the top centre slot 4; a confirmed
 * head carries "Confirmed: <summary>" while the other shows
 * "Waiting for selection...".
 */
object DuelScreens {
    const val INVITE_ACCEPT_SLOT = 11
    const val INVITE_DECLINE_SLOT = 15
    const val WAITING_OPPONENT_SLOT = 4
    const val WAITING_OWN_SLOT = 49
    private const val INVITE_HEAD_SLOT = 4
    private const val WAITING_COUNTDOWN_SLOT = 22

    fun openInvite(plugin: CobblemonPaperPlugin, player: Player, session: DuelSession): Boolean {
        val holder = DuelGuiHolder(DuelScreenKind.INVITE, session.duelId)
        val inventory = Bukkit.createInventory(
            holder,
            27,
            Component.text("Duel invitation from ${session.requesterName}"),
        )
        holder.assign(inventory)
        inventory.setItem(INVITE_HEAD_SLOT, playerHead(
            session.requesterId,
            session.requesterName,
            listOf(
                Component.text("Wants to duel you.", NamedTextColor.GRAY),
                Component.text("Accept or decline below.", NamedTextColor.DARK_GRAY),
            ),
        ))
        inventory.setItem(INVITE_ACCEPT_SLOT, button(
            Material.LIME_WOOL,
            "Accept",
            listOf(Component.text("Accept the duel and choose your Pokémon.", NamedTextColor.GRAY)),
        ))
        inventory.setItem(INVITE_DECLINE_SLOT, button(
            Material.RED_WOOL,
            "Decline",
            listOf(Component.text("Decline the duel invitation.", NamedTextColor.GRAY)),
        ))
        return open(plugin, player, inventory)
    }

    fun openWaiting(plugin: CobblemonPaperPlugin, player: Player, model: DuelScreenModel): Boolean {
        val holder = DuelGuiHolder(DuelScreenKind.WAITING, model.duelId)
        val inventory = Bukkit.createInventory(holder, 54, Component.text(model.title))
        holder.assign(inventory)
        inventory.setItem(WAITING_OPPONENT_SLOT, playerHead(
            model.opponentId,
            headName(model.opponentName, model.opponentConfirmedSummary),
            listOf(confirmedOrWaiting(model.opponentConfirmedSummary)),
        ))
        inventory.setItem(WAITING_OWN_SLOT, playerHead(
            model.viewerId,
            headName(model.ownName, model.ownConfirmedSummary),
            listOf(confirmedOrWaiting(model.ownConfirmedSummary)),
        ))
        val seconds = model.countdownSeconds
        if (seconds != null) {
            inventory.setItem(WAITING_COUNTDOWN_SLOT, button(
                Material.CLOCK,
                "Starting in ${seconds}s",
                listOf(
                    Component.text(
                        "Both players confirmed. Teleporting to Duels when the countdown ends.",
                        NamedTextColor.GRAY,
                    ),
                    Component.text("Your Pokémon: ${model.ownConfirmedSummary ?: "locked"}", NamedTextColor.DARK_GRAY),
                    Component.text(
                        "Opponent: ${model.opponentConfirmedSummary ?: "locked"}",
                        NamedTextColor.DARK_GRAY,
                    ),
                ),
            ))
        }
        return open(plugin, player, inventory)
    }

    private fun headName(name: String, summary: String?): String =
        if (summary != null) "$name — $summary" else name

    private fun confirmedOrWaiting(summary: String?): Component =
        if (summary != null) {
            Component.text("Confirmed: $summary", NamedTextColor.GREEN)
        } else {
            Component.text("Waiting for selection...", NamedTextColor.YELLOW)
        }

    private fun open(plugin: CobblemonPaperPlugin, player: Player, inventory: Inventory): Boolean {
        if (!player.isOnline) return false
        return try {
            player.openInventory(inventory)
            true
        } catch (e: RuntimeException) {
            plugin.logger.warning("Could not open the duel screen for ${player.name}: ${e.message}")
            false
        }
    }

    private fun playerHead(playerId: UUID, name: String, lore: List<Component>): ItemStack {
        val item = ItemStack(Material.PLAYER_HEAD)
        val meta = item.itemMeta as? SkullMeta ?: return item
        meta.setOwningPlayer(Bukkit.getOfflinePlayer(playerId))
        meta.displayName(Component.text(name, NamedTextColor.GOLD))
        meta.lore(lore)
        item.itemMeta = meta
        return item
    }

    private fun button(material: Material, name: String, lore: List<Component>): ItemStack {
        val item = ItemStack(material)
        val meta = item.itemMeta ?: return item
        meta.displayName(Component.text(name, NamedTextColor.GOLD))
        if (lore.isNotEmpty()) meta.lore(lore)
        item.itemMeta = meta
        return item
    }
}

package com.cobblemon.paper.plugin.game

import com.cobblemon.paper.engine.battles.BattleAction
import com.cobblemon.paper.engine.battles.BattleActor
import com.cobblemon.paper.engine.battles.BattleChoiceException
import com.cobblemon.paper.engine.battles.BattleFormat
import com.cobblemon.paper.engine.battles.BattleListener
import com.cobblemon.paper.engine.battles.BattleManager
import com.cobblemon.paper.engine.battles.BattleOutcome
import com.cobblemon.paper.engine.battles.BattlePlayer
import com.cobblemon.paper.engine.battles.BattleRequest
import com.cobblemon.paper.engine.battles.BattleResult
import com.cobblemon.paper.engine.battles.CaptureResolution
import com.cobblemon.paper.engine.battles.PokemonBattle
import com.cobblemon.paper.engine.battles.showdown.GraalShowdownService
import com.cobblemon.paper.engine.battles.showdown.ShowdownArchive
import com.cobblemon.paper.engine.behaviour.BehaviourRegistry
import com.cobblemon.paper.engine.catching.CaptureAttempt
import com.cobblemon.paper.engine.catching.CaptureCalculator
import com.cobblemon.paper.engine.cooking.CookingRegistry
import com.cobblemon.paper.engine.core.Identifier
import com.cobblemon.paper.engine.data.GameDataLoader
import com.cobblemon.paper.engine.data.PokemonJsonCodec
import com.cobblemon.paper.engine.data.ShowdownGameData
import com.cobblemon.paper.engine.data.SpeciesRegistry
import com.cobblemon.paper.engine.evolution.EvolutionContext
import com.cobblemon.paper.engine.evolution.EvolutionService
import com.cobblemon.paper.engine.evolution.MoonPhase
import com.cobblemon.paper.engine.evolution.PartyMemberSnapshot
import com.cobblemon.paper.engine.evolution.Requirement
import com.cobblemon.paper.engine.items.GameItems
import com.cobblemon.paper.engine.moves.toShowdownId
import com.cobblemon.paper.engine.npc.NpcRegistry
import com.cobblemon.paper.engine.pokedex.PokedexRegistry
import com.cobblemon.paper.engine.pokemon.MoveSlot
import com.cobblemon.paper.engine.pokemon.Pokemon
import com.cobblemon.paper.engine.pokemon.PokemonFactory
import com.cobblemon.paper.engine.riding.RideSettingsRegistry
import com.cobblemon.paper.engine.spawning.SpawnContext
import com.cobblemon.paper.engine.spawning.SpawnRegistry
import com.cobblemon.paper.engine.storage.PcBoxes
import com.cobblemon.paper.engine.storage.StorageSizes
import com.cobblemon.paper.engine.storage.StoreType
import com.cobblemon.paper.engine.tags.TagRegistry
import com.cobblemon.paper.plugin.CobblemonPaperPlugin
import com.cobblemon.paper.plugin.gui.GameGuiHolder
import com.cobblemon.paper.plugin.gui.GameGuis
import com.cobblemon.paper.plugin.session.PlayerSession
import io.papermc.paper.registry.RegistryAccess
import io.papermc.paper.registry.RegistryKey
import io.papermc.paper.registry.tag.TagKey
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.Bukkit
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.block.Biome
import org.bukkit.entity.ArmorStand
import org.bukkit.entity.Entity
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.logging.Level
import kotlin.random.Random

class GameService private constructor(
    private val plugin: CobblemonPaperPlugin,
    private val showdown: GraalShowdownService?,
    val species: SpeciesRegistry,
    val codec: PokemonJsonCodec,
    val gameData: ShowdownGameData?,
    val pokedex: PokedexRegistry,
    val spawnRegistry: SpawnRegistry,
    val tags: TagRegistry,
    val behaviours: BehaviourRegistry = BehaviourRegistry.loadFromClasspath(),
    val npcs: NpcRegistry = NpcRegistry.loadFromClasspath(),
    val rideSettings: RideSettingsRegistry = RideSettingsRegistry.loadFromClasspath(),
    val cooking: CookingRegistry = CookingRegistry.loadFromClasspath(GameItems.berries.all()),
) : BattleListener {
    @Volatile private var tasksStarted = false
    @Volatile private var shuttingDown = false
    private val levelSnapshots = ConcurrentHashMap<UUID, Map<UUID, Int>>()
    private val wildEntities = ConcurrentHashMap<UUID, UUID>()
    private val pendingActions = ConcurrentHashMap<UUID, MutableMap<Int, BattleAction>>()
    private val spawner = WildSpawner(plugin, this)

    val isBattleReady: Boolean get() = showdown != null && gameData != null

    fun startTasks() {
        if (tasksStarted || shuttingDown) return
        tasksStarted = true
        if (isBattleReady) {
            plugin.server.scheduler.runTaskTimer(
                plugin,
                Runnable { BattleManager.tick() },
                1L,
                1L,
            )
        }
        spawner.start()
    }

    fun shutdown() {
        shuttingDown = true
        spawner.stop()
        if (isBattleReady) {
            try {
                BattleManager.stopAll()
            } catch (e: RuntimeException) {
                plugin.logger.log(Level.WARNING, "Failed to stop active battles", e)
            }
        }
        try {
            showdown?.closeConnection()
        } catch (e: RuntimeException) {
            plugin.logger.log(Level.WARNING, "Failed to close Showdown", e)
        }
    }

    fun onPlayerQuit(player: Player) {
        if (isBattleReady) {
            BattleManager.onPlayerQuit(player.uniqueId)
        }
    }

    // ---------------------------------------------------------------------
    // Wild entity tracking
    // ---------------------------------------------------------------------

    fun registerWildEntity(pokemonUuid: UUID, entityUuid: UUID) {
        wildEntities[pokemonUuid] = entityUuid
    }

    fun removeWildEntity(pokemonUuid: UUID) {
        val entityUuid = wildEntities.remove(pokemonUuid) ?: return
        plugin.wildBehaviour?.unregister(entityUuid)
        val entity = Bukkit.getEntity(entityUuid)
        if (entity is ArmorStand) PokemonDisplay.remove(plugin, entity)
        entity?.remove()
    }

    fun updateWildEntity(pokemon: Pokemon) {
        plugin.wildBehaviour?.syncPokemon(pokemon)
        val entityUuid = wildEntities[pokemon.uuid] ?: return
        val entity = Bukkit.getEntity(entityUuid) as? ArmorStand ?: return
        writeWildPayload(entity, pokemon)
    }

    fun writeWildPayload(entity: ArmorStand, pokemon: Pokemon) {
        entity.persistentDataContainer.set(
            NamespacedKey(plugin, WILD_KEY),
            PersistentDataType.STRING,
            codec.encode(pokemon).toString(),
        )
        entity.customName(
            Component.text(
                "${pokemon.nickname ?: pokemon.species.name} Lv.${pokemon.level}" +
                    (if (pokemon.shiny) " ✦" else "") + (if (pokemon.isAlpha) " α" else ""),
                if (pokemon.isAlpha) NamedTextColor.LIGHT_PURPLE else if (pokemon.shiny) NamedTextColor.GOLD else NamedTextColor.YELLOW,
            )
        )
    }

    fun readWildPokemon(entity: Entity): Pokemon? {
        val text = entity.persistentDataContainer.get(
            NamespacedKey(plugin, WILD_KEY),
            PersistentDataType.STRING,
        ) ?: return null
        return try {
            codec.decode(com.google.gson.JsonParser.parseString(text).asJsonObject)
        } catch (e: RuntimeException) {
            plugin.logger.log(Level.WARNING, "Invalid wild Pokémon payload on ${entity.uniqueId}", e)
            null
        }
    }

    // ---------------------------------------------------------------------
    // Battle entry points
    // ---------------------------------------------------------------------

    /** Spawns a wild Pokémon entity at [location]; used by fishing and commands. */
    fun spawnWildAt(
        species: com.cobblemon.paper.engine.pokemon.Species,
        level: Int,
        location: Location,
        random: Random = Random.Default,
    ): Boolean = spawner.spawnAt(species, level, location, random)

    fun startTrainerBattle(
        player: Player,
        trainerName: String,
        party: List<Pokemon>,
        format: BattleFormat = BattleFormat.GEN_9_SINGLES,
    ): PokemonBattle? {
        if (!isBattleReady) return null
        val session = requireSession(player) ?: return null
        if (BattleManager.battleByPlayer(player.uniqueId) != null) {
            player.sendMessage(Component.text("You are already in a battle.", NamedTextColor.RED))
            return null
        }
        val playerParty = session.partyPokemon()
        if (playerParty.none { !it.isFainted }) {
            player.sendMessage(Component.text("You have no Pokémon that can battle.", NamedTextColor.RED))
            return null
        }
        return try {
            BattleManager.startTrainer(
                BattlePlayer(player.uniqueId, player.name, playerParty),
                trainerName,
                party,
                format,
            )
        } catch (e: RuntimeException) {
            plugin.logger.log(Level.WARNING, "Could not start trainer battle for ${player.name}", e)
            player.sendMessage(Component.text("The trainer battle could not be started.", NamedTextColor.RED))
            null
        }
    }

    fun startWildBattle(player: Player, wild: Pokemon, entity: Entity?): PokemonBattle? {
        if (!isBattleReady) return null
        val session = requireSession(player) ?: return null
        if (BattleManager.battleByPlayer(player.uniqueId) != null) {
            player.sendMessage(Component.text("You are already in a battle.", NamedTextColor.RED))
            return null
        }
        val party = session.partyPokemon()
        if (party.none { !it.isFainted }) {
            player.sendMessage(Component.text("You have no Pokémon that can battle.", NamedTextColor.RED))
            return null
        }
        entity?.let { registerWildEntity(wild.uuid, it.uniqueId) }
        return try {
            val battle = BattleManager.startWild(
                BattlePlayer(player.uniqueId, player.name, party),
                wild,
            )
            levelSnapshots[battle.battleId] = party.associate { it.uuid to it.level }
            session.markSeen(wild)
            plugin.sessions?.saveNow(session)
            entity?.let { plugin.wildBehaviour?.pauseForBattle(it.uniqueId) }
            battle
        } catch (e: RuntimeException) {
            player.sendMessage(Component.text(e.message ?: "Could not start the battle.", NamedTextColor.RED))
            null
        }
    }

    fun startPvpBattle(
        player: Player,
        target: Player,
        selectedPokemon: Pokemon? = null,
        targetSelectedPokemon: Pokemon? = null,
    ): PokemonBattle? {
        if (!isBattleReady) return null
        val session1 = requireSession(player) ?: return null
        val session2 = requireSession(target) ?: return null
        if (BattleManager.battleByPlayer(player.uniqueId) != null ||
            BattleManager.battleByPlayer(target.uniqueId) != null
        ) {
            player.sendMessage(Component.text("One of the players is already in a battle.", NamedTextColor.RED))
            return null
        }
        val party1 = when {
            selectedPokemon != null -> listOf(selectedPokemon)
            targetSelectedPokemon != null -> listOfNotNull(session1.firstUsablePartyPokemon())
            else -> session1.partyPokemon()
        }
        val party2 = when {
            targetSelectedPokemon != null -> listOf(targetSelectedPokemon)
            selectedPokemon != null -> listOfNotNull(session2.firstUsablePartyPokemon())
            else -> session2.partyPokemon()
        }
        if (party1.none { !it.isFainted } || party2.none { !it.isFainted }) {
            player.sendMessage(Component.text("Both players need a Pokémon that can battle.", NamedTextColor.RED))
            return null
        }
        return try {
            val battle = BattleManager.startPvp(
                BattlePlayer(player.uniqueId, player.name, party1),
                BattlePlayer(target.uniqueId, target.name, party2),
            )
            levelSnapshots[battle.battleId] = party1.associate { it.uuid to it.level } + party2.associate { it.uuid to it.level }
            party2.forEach(session1::markSeen)
            party1.forEach(session2::markSeen)
            plugin.sessions?.saveNow(session1)
            plugin.sessions?.saveNow(session2)
            battle
        } catch (e: RuntimeException) {
            player.sendMessage(Component.text(e.message ?: "Could not start the battle.", NamedTextColor.RED))
            null
        }
    }

    private fun requireSession(player: Player): PlayerSession? {
        val session = plugin.sessions?.session(player.uniqueId)
        if (session == null) {
            player.sendMessage(Component.text("Your Pokémon data is not loaded yet.", NamedTextColor.YELLOW))
            return null
        }
        if (session.stores == null) {
            player.sendMessage(Component.text("Your Pokémon data is still loading.", NamedTextColor.YELLOW))
            return null
        }
        return session
    }

    // ---------------------------------------------------------------------
    // BattleListener
    // ---------------------------------------------------------------------

    override fun onBattleMessage(battle: PokemonBattle, message: String) {
        try {
            playBattleVisuals(battle, message)
        } catch (e: RuntimeException) {
            plugin.logger.log(Level.FINE, "Battle visual effect failed for '$message'", e)
        }
        val component = Component.text(message, NamedTextColor.GRAY)
        for (actor in battle.actors) {
            actor.playerId?.let(Bukkit::getPlayer)?.sendMessage(component)
        }
    }

    /** The wild marker stand participating in [battle], when the battle is wild. */
    private fun wildStandFor(battle: PokemonBattle): ArmorStand? {
        val wild = battle.actors.firstOrNull {
            it.type == com.cobblemon.paper.engine.battles.ActorType.WILD
        } ?: return null
        for (battlePokemon in wild.pokemonList) {
            val entityId = wildEntities[battlePokemon.pokemon.uuid] ?: continue
            val stand = (try { Bukkit.getEntity(entityId) } catch (_: RuntimeException) { null }) as? ArmorStand
            if (stand != null && stand.isValid) return stand
        }
        return null
    }

    private fun battleArena(battle: PokemonBattle): Location? {
        wildStandFor(battle)?.let { return it.location.clone() }
        for (actor in battle.actors) {
            val player = actor.playerId?.let(Bukkit::getPlayer) ?: continue
            return player.location.clone()
        }
        return null
    }

    /**
     * Synchronizes world visuals with Showdown battle messages: original move,
     * status and damage action effect timelines, original Snowstorm particle
     * effects and sounds, original named/faint rig animations and the original
     * send-out ball sequence. Vanilla bursts remain only where no original
     * effect exists.
     */
    private fun playBattleVisuals(battle: PokemonBattle, message: String) {
        val arena = battleArena(battle) ?: return
        val stand = wildStandFor(battle)
        val target = stand?.location ?: arena
        val wild = stand?.let { plugin.games?.readWildPokemon(it) }
        when {
            message.endsWith(" was sent out!") -> {
                if (stand != null && wild != null) {
                    VisualEffects.sendOut(
                        plugin,
                        stand.location,
                        wild.caughtBall?.path ?: "poke_ball",
                        wild.species.id.path,
                        wild.form.name,
                        wild.shiny,
                        battle = true,
                    )
                    PokemonDisplay.setStandBattle(plugin, stand.uniqueId, true)
                }
            }
            message.contains(" used ") && message.endsWith("!") -> {
                val moveName = message.substringAfter(" used ").removeSuffix("!")
                val moveId = toShowdownId(moveName)
                val template = try {
                    com.cobblemon.paper.engine.moves.Moves.getByName(moveId)
                } catch (_: RuntimeException) {
                    null
                }
                val moveType = template?.elementalType?.path
                val damageCategory = template?.damageCategory?.showdownId
                VisualEffects.battleMove(
                    plugin,
                    arena,
                    target,
                    stand?.uniqueId,
                    wild?.species?.id?.path,
                    moveId,
                    moveType,
                    damageCategory,
                )
            }
            message.endsWith(" took damage!") -> {
                VisualEffects.battleHit(plugin, target, stand?.uniqueId, target)
            }
            message.contains(" was afflicted with ") -> {
                val status = message.substringAfter(" was afflicted with ")
                    .removeSuffix("!")
                VisualEffects.battleStatus(plugin, target, stand?.uniqueId, status)
            }
            message.endsWith(" forfeited the battle.") -> {
                VisualEffects.battleEnd(arena, false)
            }
        }
    }

    override fun onFaint(
        battle: PokemonBattle,
        battlePokemon: com.cobblemon.paper.engine.battles.BattlePokemon,
    ) {
        val wild = battle.actors.firstOrNull {
            it.type == com.cobblemon.paper.engine.battles.ActorType.WILD
        } ?: return
        if (battlePokemon !in wild.pokemonList) return
        handleFaintVisual(battle)
    }

    private fun handleFaintVisual(battle: PokemonBattle) {
        val stand = wildStandFor(battle) ?: return
        val wild = plugin.games?.readWildPokemon(stand)
        PokemonDisplay.playStandState(
            plugin,
            stand.uniqueId,
            com.cobblemon.paper.engine.visual.PoseState.FAINT,
            4.0,
        )
        VisualEffects.battleFaint(stand.location, wild?.species?.id?.path, wild?.form?.name)
    }

    override fun onActorMessage(battle: PokemonBattle, actor: BattleActor, message: String) {
        actor.playerId?.let(Bukkit::getPlayer)?.sendMessage(Component.text(message, NamedTextColor.YELLOW))
    }

    override fun onTurn(battle: PokemonBattle, turn: Int) {
        // Turn messages are sent by the chat log; nothing extra is needed.
    }

    override fun onRequest(battle: PokemonBattle, actor: BattleActor, request: BattleRequest) {
        if (actor.type != com.cobblemon.paper.engine.battles.ActorType.PLAYER) return
        val player = actor.playerId?.let(Bukkit::getPlayer) ?: return
        if (!request.needsChoice) return
        pendingActions.remove(player.uniqueId)
        val doubles = battle.format.battleType.slotsPerActor > 1
        val moveset = request.active?.firstOrNull()
        val prompt = buildString {
            append("Your turn! ")
            if (request.forceSwitch.any { it }) {
                append("Choose a Pokémon to send out (/battle switch <slot>).")
            } else if (moveset != null) {
                if (doubles) append("[Doubles] ")
                append("Moves: ")
                append(moveset.moves.mapIndexedNotNull { index, option ->
                    if (option.canUse()) "${index + 1}. ${option.name} (${option.pp}/${option.maxPp})" else null
                }.joinToString(", "))
                if (doubles) {
                    append(" for active 1")
                    val second = request.active?.getOrNull(1)
                    if (second != null) {
                        append("; active 2: ")
                        append(second.moves.mapIndexedNotNull { index, option ->
                            if (option.canUse()) "${index + 1}. ${option.name} (${option.pp}/${option.maxPp})" else null
                        }.joinToString(", "))
                    }
                }
            }
        }
        player.sendMessage(Component.text(prompt, NamedTextColor.GOLD))
        // Always show the current turn: the player may still have the previous
        // turn's battle GUI open after the auto-choice resolved both slots.
        GameGuis.openBattle(plugin, player)
        try {
            plugin.server.scheduler.runTaskLater(plugin, Runnable {
                if (battle.ended || !actor.mustChoose) return@Runnable
                val current = actor.request ?: return@Runnable
                if (!current.needsChoice) return@Runnable
                val actions = autoActions(battle, actor, current)
                try {
                    battle.choose(actor, actions)
                } catch (_: BattleChoiceException) {
                    try {
                        battle.choose(actor, List(current.slotsNeedingChoice) { BattleAction.Default })
                    } catch (_: RuntimeException) {
                        // The battle may have ended between the request and this tick.
                    }
                } catch (_: RuntimeException) {
                    // The battle may have ended between the request and this tick.
                }
            }, AUTO_CHOOSE_DELAY_TICKS)
        } catch (_: RuntimeException) {
            // The plugin was disabled before the task could be scheduled.
        }
    }

    private fun autoActions(battle: PokemonBattle, actor: BattleActor, request: BattleRequest): List<BattleAction> {
        val doubles = battle.format.battleType.slotsPerActor > 1
        val actions = mutableListOf<BattleAction>()
        for (index in 0 until request.slotsNeedingChoice) {
            val forceSwitch = request.forceSwitch.getOrNull(index) ?: false
            if (forceSwitch) {
                val active = actor.activePokemon.mapNotNull { it.battlePokemon }.toSet()
                val candidate = actor.pokemonList.indexOfFirst { it.isAlive() && it !in active }
                actions.add(if (candidate >= 0) BattleAction.Switch(candidate) else BattleAction.Default)
                continue
            }
            val moveset = request.active?.getOrNull(index)
            val move = moveset?.moves?.firstOrNull { it.canUse() }
            if (move != null) {
                actions.add(BattleAction.Move(move.id, if (doubles) defaultTarget(move.id, index) else null))
            } else {
                actions.add(BattleAction.Default)
            }
        }
        return actions.ifEmpty { listOf(BattleAction.Default) }
    }

    private fun defaultTarget(moveId: String, activeIndex: Int = 0): String? {
        val template = com.cobblemon.paper.engine.moves.Moves.getByName(moveId) ?: return null
        return when (template.target) {
            com.cobblemon.paper.engine.moves.MoveTarget.self,
            com.cobblemon.paper.engine.moves.MoveTarget.allies,
            com.cobblemon.paper.engine.moves.MoveTarget.allySide,
            com.cobblemon.paper.engine.moves.MoveTarget.allyTeam,
            com.cobblemon.paper.engine.moves.MoveTarget.all,
            com.cobblemon.paper.engine.moves.MoveTarget.allAdjacent,
            com.cobblemon.paper.engine.moves.MoveTarget.allAdjacentFoes,
            com.cobblemon.paper.engine.moves.MoveTarget.foeSide -> null
            // Showdown target locators: positive for foes, negative for the
            // user's own side (slot a is the user, slot b the ally in doubles).
            com.cobblemon.paper.engine.moves.MoveTarget.adjacentAlly ->
                if (activeIndex == 0) "-2" else "-1"
            com.cobblemon.paper.engine.moves.MoveTarget.adjacentAllyOrSelf ->
                if (activeIndex == 0) "-1" else "-2"
            else -> "+1"
        }
    }

    override fun onBattleEnd(battle: PokemonBattle, result: BattleResult) {
        try {
            handleBattleEnd(battle, result)
        } catch (e: RuntimeException) {
            plugin.logger.log(Level.WARNING, "Failed to process battle end ${battle.battleId}", e)
        }
    }

    private fun handleBattleEnd(battle: PokemonBattle, result: BattleResult) {
        val arena = battleArena(battle)
        val outcomeText = when (result.outcome) {
            BattleOutcome.CAPTURE -> "The wild Pokémon was caught!"
            BattleOutcome.VICTORY -> "You won the battle!"
            BattleOutcome.FORFEIT -> "The battle was forfeited."
            BattleOutcome.FLED -> "You got away safely!"
            BattleOutcome.TIE -> "The battle was a tie!"
            BattleOutcome.STOPPED -> "The battle stopped."
        }
        for (actor in battle.actors) {
            val isWinner = result.winners.any { it === actor }
            val text = if (result.outcome == BattleOutcome.VICTORY) {
                if (isWinner) "You won the battle!" else "You lost the battle!"
            } else {
                outcomeText
            }
            actor.playerId?.let(Bukkit::getPlayer)?.sendMessage(
                Component.text(text, if (isWinner) NamedTextColor.GREEN else NamedTextColor.RED)
            )
        }

        wildStandFor(battle)?.let {
            PokemonDisplay.setStandBattle(plugin, it.uniqueId, false)
            plugin.wildBehaviour?.resumeAfterBattle(it.uniqueId)
        }
        val capture = result.capture
        if (result.outcome == BattleOutcome.CAPTURE && capture != null) {
            val winner = result.winners.firstOrNull { it.type == com.cobblemon.paper.engine.battles.ActorType.PLAYER }
            val player = winner?.playerId?.let(Bukkit::getPlayer)
            val session = player?.let { plugin.sessions?.session(it.uniqueId) }
            if (player != null && session != null && session.stores != null) {
                val pokemon = capture.target.pokemon
                pokemon.originalTrainer = player.uniqueId.toString()
                pokemon.originalTrainerName = player.name
                pokemon.caughtBall = PokeballItems.caughtBallIdentifier(capture.ball.path)
                val placement = session.place(pokemon)
                session.markCaught(pokemon)
                removeWildEntity(pokemon.uuid)
                if (placement == null) {
                    player.sendMessage(Component.text("Your party and PC are full; the caught Pokémon could not be stored.", NamedTextColor.RED))
                } else {
                    player.sendMessage(
                        Component.text(
                            "You caught ${pokemon.describe()} (${if (placement.type == StoreType.PARTY) "Party" else "PC"} slot ${placement.slot + 1}).",
                            NamedTextColor.GREEN,
                        )
                    )
                }
                plugin.sessions?.saveNow(session)
            }
        } else {
            handleWildAfterBattle(battle, result)
        }

        if (result.outcome == BattleOutcome.VICTORY) {
            giveWildDrops(battle, result)
        }

        checkEvolutionsAfterBattle(battle, result)

        for (actor in battle.actors) {
            val player = actor.playerId?.let(Bukkit::getPlayer) ?: continue
            pendingActions.remove(player.uniqueId)
            plugin.sessions?.session(player.uniqueId)?.let { session ->
                session.markDirty()
                plugin.sessions?.saveNow(session)
            }
        }
        levelSnapshots.remove(battle.battleId)
        if (arena != null) {
            VisualEffects.battleEnd(arena, result.outcome == BattleOutcome.VICTORY)
        }
    }

    private fun giveWildDrops(battle: PokemonBattle, result: BattleResult) {
        val wildActor = battle.actors.firstOrNull {
            it.type == com.cobblemon.paper.engine.battles.ActorType.WILD
        } ?: return
        if (wildActor.pokemonList.none { it.health <= 0 }) return
        val drops = wildActor.pokemonList.flatMap { battlePokemon ->
            battlePokemon.pokemon.form.drops.roll(battle.random)
        }
        if (drops.isEmpty()) return
        val player = result.winners.firstOrNull {
            it.type == com.cobblemon.paper.engine.battles.ActorType.PLAYER
        }?.playerId?.let(Bukkit::getPlayer) ?: return
        for ((item, quantity) in drops) {
            var remaining = quantity
            while (remaining > 0) {
                val count = remaining.coerceAtMost(64)
                val stack = DropItems.create(plugin, item.path, count) ?: break
                val leftovers = player.inventory.addItem(stack)
                for (leftover in leftovers.values) {
                    player.world.dropItemNaturally(player.location, leftover)
                }
                remaining -= count
            }
        }
        val totals = drops.groupBy({ it.first.path }, { it.second })
            .mapValues { (_, values) -> values.sum() }
        player.sendMessage(
            Component.text(
                "Drops: " + totals.entries.joinToString(", ") { "${it.key} x${it.value}" },
                NamedTextColor.GRAY,
            )
        )
    }

    private fun handleWildAfterBattle(battle: PokemonBattle, result: BattleResult) {
        val wildActor = battle.actors.firstOrNull { it.type == com.cobblemon.paper.engine.battles.ActorType.WILD } ?: return
        for (battlePokemon in wildActor.pokemonList) {
            val wild = battlePokemon.pokemon
            if (wildEntities[wild.uuid] == null) continue
            if (result.outcome == BattleOutcome.VICTORY && !battlePokemon.isAlive()) {
                removeWildEntity(wild.uuid)
            } else if (result.outcome == BattleOutcome.FLED || result.outcome == BattleOutcome.FORFEIT ||
                result.outcome == BattleOutcome.STOPPED
            ) {
                updateWildEntity(wild)
            } else {
                removeWildEntity(wild.uuid)
            }
        }
    }

    private fun checkEvolutionsAfterBattle(battle: PokemonBattle, result: BattleResult) {
        val snapshots = levelSnapshots[battle.battleId] ?: return
        for (actor in battle.actors) {
            if (actor.type != com.cobblemon.paper.engine.battles.ActorType.PLAYER) continue
            val player = actor.playerId?.let(Bukkit::getPlayer) ?: continue
            val session = plugin.sessions?.session(player.uniqueId) ?: continue
            if (session.stores == null) continue
            var changed = false
            for (pokemon in session.partyPokemon()) {
                val previousLevel = snapshots[pokemon.uuid] ?: continue
                if (pokemon.level > previousLevel) {
                    val context = contextFor(player, session, pokemon)
                    val candidate = EvolutionService.levelUpCandidates(pokemon, species, context)
                        .firstOrNull { !it.evolution.optional }
                        ?: EvolutionService.levelUpCandidates(pokemon, species, context).firstOrNull()
                    if (candidate != null && applyEvolution(player, session, pokemon, candidate)) {
                        changed = true
                    }
                }
            }
            if (changed) plugin.sessions?.saveNow(session)
        }
    }

    // ---------------------------------------------------------------------
    // Player actions on a battle
    // ---------------------------------------------------------------------

    fun chooseMove(player: Player, slotIndex: Int, target: String? = null, activeIndex: Int = 0) {
        val actor = battleActor(player) ?: return
        val battle = actor.battle
        val request = actor.request
        val moveset = request?.active?.getOrNull(activeIndex)
        if (moveset == null) {
            player.sendMessage(Component.text("You have no active moves right now.", NamedTextColor.RED))
            return
        }
        val option = moveset.moves.getOrNull(slotIndex - 1)
        if (option == null) {
            player.sendMessage(Component.text("There is no move in slot $slotIndex.", NamedTextColor.RED))
            return
        }
        val effectiveTarget = target ?: if (battle.format.battleType.slotsPerActor > 1) defaultTarget(option.id, activeIndex) else null
        submitAction(player, actor, activeIndex, BattleAction.Move(option.id, effectiveTarget))
    }

    fun chooseSwitch(player: Player, partySlot: Int, activeIndex: Int = 0) {
        val actor = battleActor(player) ?: return
        val index = actor.pokemonList.indexOfFirst {
            val session = plugin.sessions?.session(player.uniqueId)
            val slotOf = session?.partySlotOf(it.pokemon.uuid)
            slotOf != null && slotOf == partySlot - 1
        }
        if (index < 0) {
            player.sendMessage(Component.text("There is no Pokémon in party slot $partySlot.", NamedTextColor.RED))
            return
        }
        submitAction(player, actor, activeIndex, BattleAction.Switch(index))
    }

    private fun submitAction(player: Player, actor: BattleActor, activeIndex: Int, action: BattleAction) {
        val battle = actor.battle
        val request = actor.request ?: return
        val slots = request.slotsNeedingChoice
        if (battle.format.battleType.slotsPerActor <= 1 || slots <= 1) {
            choose(player, actor, listOf(action))
            return
        }
        val pending = pendingActions.computeIfAbsent(player.uniqueId) { mutableMapOf() }
        pending[activeIndex] = action
        val actions = mutableListOf<BattleAction>()
        for (index in 0 until slots) {
            val value = pending[index]
            if (value == null) {
                val forceSwitch = request.forceSwitch.getOrNull(index) ?: false
                if (forceSwitch) {
                    player.sendMessage(Component.text(
                        "Choose a party Pokémon for active slot ${index + 1}.", NamedTextColor.YELLOW,
                    ))
                    return
                }
                if (request.active?.getOrNull(index) != null) {
                    player.sendMessage(Component.text(
                        "Choose a move for active Pokémon ${index + 1}.", NamedTextColor.YELLOW,
                    ))
                    return
                }
                actions.add(BattleAction.Default)
            } else {
                actions.add(value)
            }
        }
        pendingActions.remove(player.uniqueId)
        choose(player, actor, actions)
    }

    fun reopenBattle(player: Player) {
        val holder = player.openInventory.topInventory.holder
        if (holder is GameGuiHolder && holder.kind == GameGuis.KIND_BATTLE) {
            GameGuis.openBattle(plugin, player)
        }
    }

    fun chooseCatch(player: Player, ballId: String? = null) {
        val actor = battleActor(player) ?: return
        val ball = ballId ?: PokeballItems.identify(plugin, player.inventory.itemInMainHand)
        if (ball == null) {
            player.sendMessage(Component.text("Hold a Poké Ball in your main hand or use /battle catch <ball>.", NamedTextColor.RED))
            return
        }
        val target = wildStandFor(actor.battle)?.location
            ?: player.location.clone().add(player.location.direction.clone().multiply(4.0))
        VisualEffects.throwBall(plugin, player, target, ball)
        choose(player, actor, listOf(BattleAction.Catch(PokeballItems.caughtBallIdentifier(ball))))
    }

    private fun choose(player: Player, actor: BattleActor, actions: List<BattleAction>) {
        try {
            actor.battle.choose(actor, actions)
            player.closeInventory()
        } catch (e: BattleChoiceException) {
            player.sendMessage(Component.text(e.message ?: "Invalid choice.", NamedTextColor.RED))
        }
    }

    fun forfeit(player: Player) {
        val actor = battleActor(player) ?: return
        actor.battle.forfeit(actor)
        player.closeInventory()
    }

    fun flee(player: Player) {
        val actor = battleActor(player) ?: return
        try {
            actor.battle.flee(actor)
            player.closeInventory()
        } catch (e: BattleChoiceException) {
            player.sendMessage(Component.text(e.message ?: "You cannot flee now.", NamedTextColor.RED))
        }
    }

    fun battleActor(player: Player): BattleActor? {
        val battle = BattleManager.battleByPlayer(player.uniqueId)
        if (battle == null) {
            player.sendMessage(Component.text("You are not in a battle.", NamedTextColor.RED))
            return null
        }
        return battle.participantOfPlayer(player.uniqueId)
    }

    // ---------------------------------------------------------------------
    // Capture resolution
    // ---------------------------------------------------------------------

    fun resolveCapture(battle: PokemonBattle, actor: BattleActor, ball: Identifier): CaptureResolution? {
        val player = actor.playerId?.let(Bukkit::getPlayer) ?: return null
        val session = plugin.sessions?.session(player.uniqueId) ?: return null
        val target = battle.sideOf(actor).opposite.activePokemon.firstOrNull { it.isAlive() }?.battlePokemon
            ?: return null
        val ballId = PokeballItems.normalize(ball.path) ?: return null
        val slot = findBallSlot(player, ballId) ?: return null
        consumeSlot(player, slot)
        val context = ballContext(player, session, battle.turn, target.pokemon, actor, drag = false)
        val bonus = PokeballItems.catchBonus(ballId, target.pokemon, context)
        val attempt = CaptureAttempt(
            catchRate = target.pokemon.form.catchRate,
            maxHealth = target.maxHealth,
            currentHealth = target.health.coerceIn(0, target.maxHealth),
            level = target.pokemon.level,
            status = target.pokemon.status,
            ballBonus = bonus.bonus,
            guaranteed = bonus.guaranteed,
            inBattle = true,
            highestPartyLevel = actor.pokemonList.maxOfOrNull { it.pokemon.level } ?: 100,
            maxPokemonLevel = 100,
            caughtCount = session.caughtSpeciesCount(),
            alreadyOwned = session.isSpeciesCaught(target.pokemon.species.id),
        )
        val result = CaptureCalculator.calculate(attempt, Random.Default)
        val stand = wildEntities[target.pokemon.uuid]?.let { entityId ->
            (try { Bukkit.getEntity(entityId) } catch (_: RuntimeException) { null }) as? ArmorStand
        }
        val captureLocation = stand?.location
            ?: player.location.clone().add(player.location.direction.clone().multiply(4.0))
        VisualEffects.capture(plugin, captureLocation, ballId, result.shakes, result.success)
        return CaptureResolution(ball, target, result, consumed = true)
    }

    fun attemptWorldCapture(player: Player, pokemon: Pokemon, entity: Entity?, ballId: String): Boolean {
        val session = requireSession(player) ?: return false
        val id = PokeballItems.normalize(ballId) ?: return false
        val slot = findBallSlot(player, id) ?: run {
            player.sendMessage(Component.text("You have no ${PokeballItems.BALLS[id]} to throw.", NamedTextColor.RED))
            return false
        }
        consumeSlot(player, slot)
        val context = ballContext(player, session, 1, pokemon, null, drag = false)
        val bonus = PokeballItems.catchBonus(id, pokemon, context)
        val attempt = CaptureAttempt(
            catchRate = pokemon.form.catchRate,
            maxHealth = pokemon.maxHealth,
            currentHealth = pokemon.currentHealth.coerceIn(0, pokemon.maxHealth),
            level = pokemon.level,
            status = pokemon.status,
            ballBonus = bonus.bonus,
            guaranteed = bonus.guaranteed,
            inBattle = false,
            highestPartyLevel = session.partyPokemon().maxOfOrNull { it.level } ?: 100,
            maxPokemonLevel = 100,
            caughtCount = session.caughtSpeciesCount(),
            alreadyOwned = session.isSpeciesCaught(pokemon.species.id),
        )
        val result = CaptureCalculator.calculate(attempt, Random.Default)
        val targetLocation = entity?.location?.clone()
            ?: player.location.clone().add(player.location.direction.clone().multiply(4.0))
        (entity as? ArmorStand)?.let { stand ->
            plugin.wildBehaviour?.onPokeballHit(stand, pokemon, player)
        }
        VisualEffects.throwBall(plugin, player, targetLocation, id)
        VisualEffects.capture(plugin, targetLocation, id, result.shakes, result.success, delayTicks = 8L)
        if (result.success) {
            pokemon.originalTrainer = player.uniqueId.toString()
            pokemon.originalTrainerName = player.name
            pokemon.caughtBall = PokeballItems.caughtBallIdentifier(id)
            val placement = session.place(pokemon)
            session.markCaught(pokemon)
            removeWildEntity(pokemon.uuid)
            if (placement == null) {
                player.sendMessage(Component.text("You caught ${pokemon.describe()} but your storage is full!", NamedTextColor.RED))
            } else {
                player.sendMessage(
                    Component.text(
                        "Gotcha! ${pokemon.describe()} was caught (${if (placement.type == StoreType.PARTY) "Party" else "PC"} slot ${placement.slot + 1}).",
                        NamedTextColor.GREEN,
                    )
                )
            }
            plugin.sessions?.saveNow(session)
        } else {
            player.sendMessage(Component.text(captureShakeMessage(result.shakes), NamedTextColor.YELLOW))
        }
        return result.success
    }

    private fun captureShakeMessage(shakes: Int): String = when (shakes) {
        0 -> "Oh no! The Pokémon broke free!"
        1 -> "Aww! It appeared to be caught!"
        2 -> "Aargh! Almost had it!"
        else -> "Gah! It was so close, too!"
    }

    private fun findBallSlot(player: Player, ballId: String): Int? {
        val contents = player.inventory.contents ?: return null
        for ((index, stack) in contents.withIndex()) {
            if (stack == null) continue
            if (PokeballItems.identify(plugin, stack) == ballId) return index
        }
        return null
    }

    private fun consumeSlot(player: Player, slot: Int) {
        val stack = player.inventory.getItem(slot) ?: return
        if (stack.amount <= 1) {
            player.inventory.setItem(slot, null)
        } else {
            stack.amount = stack.amount - 1
            player.inventory.setItem(slot, stack)
        }
    }

    private fun ballContext(
        player: Player,
        session: PlayerSession,
        turn: Int,
        target: Pokemon,
        actor: BattleActor?,
        drag: Boolean,
    ): BallContext {
        val world = player.world
        val location = player.location
        val time = (world.time % 24000).toInt()
        val lead = actor?.pokemonList?.maxOfOrNull { it.pokemon.level }
            ?: session.partyPokemon().maxOfOrNull { it.level } ?: 100
        val existingLead = session.partyPokemon().firstOrNull { !it.isFainted }
        val sameSpeciesOppositeGender = existingLead != null &&
            existingLead.species.id == target.species.id && existingLead.gender != target.gender &&
            existingLead.gender != com.cobblemon.paper.engine.pokemon.Gender.GENDERLESS &&
            target.gender != com.cobblemon.paper.engine.pokemon.Gender.GENDERLESS
        val moonStone = target.species.evolutions.any { evolution ->
            evolution.requiredContext?.contains("moon_stone") == true ||
                evolution.requirements.any {
                    it is Requirement.HeldItem && "moonstone" in it.item.ids
                }
        }
        return BallContext(
            turn = turn,
            inWater = player.isInWater || drag,
            isNight = time >= 13800 || time < 0,
            lightLevel = location.block.lightFromBlocks.toInt(),
            isFishing = false,
            alreadyCaught = session.isSpeciesCaught(target.species.id),
            highestPartyLevel = lead,
            sameSpeciesOppositeGender = sameSpeciesOppositeGender,
            evolvesWithMoonStone = moonStone,
            ultraBeast = target.species.labels.any { it.contains("ultra_beast", ignoreCase = true) },
        )
    }

    // ---------------------------------------------------------------------
    // Evolution context and application
    // ---------------------------------------------------------------------

    fun contextFor(
        player: Player,
        session: PlayerSession,
        pokemon: Pokemon,
        usedItem: Identifier? = null,
        tradedPokemon: PartyMemberSnapshot? = null,
    ): EvolutionContext {
        val world = player.world
        val location = player.location
        val biome = world.getBiome(location)
        val biomeId = Identifier.tryParse(biome.key.toString())
        val time = (world.time % 24000).toInt()
        val moonPhase = MoonPhase.fromIndex(((world.fullTime / 24000L) % 8L).toInt()).name
        val party = session.partyPokemon()
            .filter { it.uuid != pokemon.uuid }
            .map { PartyMemberSnapshot.of(it) }
        val ownerHeldItem = PokeballItems.identifyHeldItem(plugin, player.inventory.itemInMainHand)
            ?.let { Identifier.cobblemon(toShowdownId(it)) }
        return EvolutionContext(
            usedItem = usedItem,
            biome = biomeId,
            biomeMatches = { spec -> matchesBiome(biome, spec) },
            structureMatches = { spec -> structureMatches(world, location, spec) },
            world = dimensionOf(world),
            timeOfDay = time,
            moonPhase = moonPhase,
            isRaining = world.hasStorm(),
            isThundering = world.isThundering(),
            party = party,
            ownerHeldItem = ownerHeldItem,
            advancement = { id -> hasAdvancement(player, id) },
            lastDefeated = emptyList(),
            tradedPokemon = tradedPokemon,
        )
    }

    fun structureMatches(world: org.bukkit.World, location: Location, spec: String): Boolean {
        val raw = spec.trim()
        if (raw.isEmpty()) return false
        return try {
            val chunk = world.getChunkAt(location.blockX shr 4, location.blockZ shr 4)
            val generated = chunk.structures
            if (generated.isEmpty()) return false
            val registry = RegistryAccess.registryAccess().getRegistry(RegistryKey.STRUCTURE)
            if (raw.startsWith("#")) {
                val key = NamespacedKey.fromString(raw.removePrefix("#")) ?: return false
                val tagKey = TagKey.create(RegistryKey.STRUCTURE, key)
                if (!registry.hasTag(tagKey)) return false
                val structures = registry.getTagValues(tagKey)
                    .mapNotNull { registry.getKey(it) }
                    .toSet()
                generated.any { registry.getKey(it.structure) in structures }
            } else {
                val key = NamespacedKey.fromString(raw) ?: return false
                generated.any { registry.getKey(it.structure) == key }
            }
        } catch (_: Exception) {
            false
        }
    }

    fun matchesBiome(biome: Biome, spec: String): Boolean {
        val raw = spec.trim()
        if (raw.startsWith("#")) {
            val tag = raw.removePrefix("#")
            val tagId = Identifier.tryParse(tag)
            if (tagId != null && tagId.namespace == Identifier.COBBLEMON_NAMESPACE) {
                val biomeId = Identifier.tryParse(biome.key.toString()) ?: return false
                return tags.matches("biome", raw, biomeId) { _, reference, id ->
                    id == biomeId && vanillaBiomeTag(biome, reference)
                }
            }
            return vanillaBiomeTag(biome, tag)
        }
        return biome.key.toString().equals(raw, ignoreCase = true) ||
            biome.key.value().equals(raw.substringAfter(':'), ignoreCase = true)
    }

    fun dimensionOf(world: org.bukkit.World): Identifier = when (world.name.lowercase()) {
        "world" -> Identifier("minecraft", "overworld")
        "world_nether" -> Identifier("minecraft", "the_nether")
        "world_the_end" -> Identifier("minecraft", "the_end")
        else -> Identifier("minecraft", world.name.lowercase().replace(' ', '_'))
    }

    private fun hasAdvancement(player: Player, id: Identifier): Boolean = try {
        val key = NamespacedKey.fromString(id.toString()) ?: return false
        val advancement = Bukkit.getAdvancement(key) ?: return false
        player.getAdvancementProgress(advancement).isDone
    } catch (_: RuntimeException) {
        false
    }

    fun vanillaBiomeTag(biome: Biome, tag: String): Boolean {
        val name = tag.substringAfter(':').lowercase()
        val path = biome.key.value().lowercase()
        fun isOne(vararg names: String) = names.any { path == it }
        return when (name) {
            "is_overworld" -> !isOne(
                "nether_wastes", "crimson_forest", "warped_forest", "soul_sand_valley", "basalt_deltas",
                "the_end", "end_highlands", "end_midlands", "end_barrens", "small_end_islands", "the_void"
            )
            "is_nether" -> isOne("nether_wastes", "crimson_forest", "warped_forest", "soul_sand_valley", "basalt_deltas")
            "is_end" -> isOne("the_end", "end_highlands", "end_midlands", "end_barrens", "small_end_islands", "the_void")
            "is_jungle" -> isOne("jungle", "sparse_jungle", "bamboo_jungle")
            "is_forest" -> isOne(
                "forest", "birch_forest", "dark_forest", "flower_forest", "old_growth_birch_forest",
                "old_growth_pine_taiga", "old_growth_spruce_taiga", "taiga", "snowy_taiga",
                "windswept_forest", "grove", "cherry_grove", "pale_garden"
            )
            "is_taiga" -> isOne("taiga", "snowy_taiga", "old_growth_pine_taiga", "old_growth_spruce_taiga")
            "is_beach" -> isOne("beach", "snowy_beach", "stony_shore")
            "is_spooky" -> isOne("dark_forest", "swamp", "mangrove_swamp", "pale_garden")
            "is_tropical_island" -> isOne("jungle", "sparse_jungle", "bamboo_jungle", "beach", "warm_ocean")
            "is_freezing", "is_snowy" -> isOne(
                "snowy_plains", "snowy_beach", "snowy_taiga", "frozen_peaks", "jagged_peaks",
                "snowy_slopes", "ice_spikes", "frozen_ocean", "deep_frozen_ocean", "frozen_river", "grove"
            )
            "is_savanna" -> isOne("savanna", "savanna_plateau", "windswept_savanna")
            "is_badlands" -> isOne("badlands", "eroded_badlands", "wooded_badlands")
            "is_desert" -> isOne("desert")
            "is_swamp" -> isOne("swamp", "mangrove_swamp")
            "is_river" -> isOne("river", "frozen_river")
            "is_ocean" -> path.contains("ocean")
            "is_plains" -> isOne("plains", "sunflower_plains", "meadow")
            "is_mountain" -> isOne(
                "windswept_hills", "windswept_gravelly_hills", "windswept_forest", "jagged_peaks",
                "frozen_peaks", "stony_peaks", "snowy_slopes", "meadow", "grove", "cherry_grove"
            )
            "is_hills" -> isOne("windswept_hills", "windswept_gravelly_hills", "windswept_forest", "meadow", "cherry_grove")
            "is_peak" -> isOne("jagged_peaks", "frozen_peaks", "stony_peaks", "snowy_slopes")
            "is_cave" -> isOne("lush_caves", "dripstone_caves", "deep_dark")
            "is_wet" -> isOne(
                "swamp", "mangrove_swamp", "jungle", "sparse_jungle", "bamboo_jungle", "river",
                "frozen_river", "beach", "snowy_beach", "stony_shore"
            ) || path.contains("ocean")
            "is_dry" -> isOne("desert", "badlands", "eroded_badlands", "wooded_badlands", "savanna", "savanna_plateau", "windswept_savanna")
            else -> path.contains(name.removePrefix("is_"))
        }
    }

    fun blockMatches(material: Material, spec: String): Boolean {
        val raw = spec.trim()
        if (raw.startsWith("#")) {
            val tag = raw.removePrefix("#")
            val tagId = Identifier.tryParse(tag)
            val blockId = Identifier("minecraft", material.key.value().lowercase())
            if (tagId != null && tagId.namespace == Identifier.COBBLEMON_NAMESPACE) {
                return tags.matches("block", raw, blockId) { _, reference, _ ->
                    vanillaBlockTag(material, reference)
                }
            }
            return vanillaBlockTag(material, tag)
        }
        return material.key.toString().equals(raw, ignoreCase = true) ||
            material.key.value().equals(raw.substringAfter(':'), ignoreCase = true)
    }

    private fun vanillaBlockTag(material: Material, tag: String): Boolean {
        val name = tag.substringAfter(':').lowercase()
        val key = material.key.value().lowercase()
        fun anyOf(vararg names: String) = names.any { key == it || key.endsWith("_$it") }
        return when (name) {
            "base_stone_overworld" -> anyOf("stone", "granite", "diorite", "andesite", "deepslate", "tuff")
            "base_stone_nether" -> anyOf("netherrack", "basalt", "blackstone", "soul_soil", "soul_sand")
            "dirt" -> anyOf("dirt", "grass_block", "podzol", "coarse_dirt", "mycelium", "rooted_dirt", "moss_block", "mud", "muddy_mangrove_roots")
            "sand" -> anyOf("sand", "red_sand", "suspicious_sand")
            "ice" -> anyOf("ice", "packed_ice", "blue_ice", "frosted_ice")
            "snow" -> anyOf("snow", "snow_block", "powder_snow")
            "coral_blocks" -> key.contains("coral_block")
            "animals_spawnable_on" -> key == "grass_block"
            "crystal_sound_blocks" -> key.contains("amethyst")
            "valid_spawn" -> material.isSolid && !material.isAir
            else -> false
        }
    }

    /** Runs an evolution for the Pokémon in [slot] (0-based) of [type]. */
    fun tryEvolve(
        player: Player,
        session: PlayerSession,
        type: StoreType,
        slot: Int,
        evolutionId: String? = null,
        usedItem: Identifier? = null,
    ): Boolean {
        val store = session.stores?.store(type) ?: return false
        val pokemon = store.get(slot) ?: run {
            player.sendMessage(Component.text("That slot is empty.", NamedTextColor.RED))
            return false
        }
        val context = contextFor(player, session, pokemon, usedItem = usedItem)
        val candidates = if (usedItem != null) {
            EvolutionService.itemCandidates(pokemon, species, context)
        } else {
            EvolutionService.candidates(pokemon, species, context)
        }
        if (candidates.isEmpty()) {
            val all = EvolutionService.candidates(pokemon, species, EvolutionContext())
            if (all.isEmpty()) {
                player.sendMessage(Component.text("${pokemon.describe()} has no evolution.", NamedTextColor.GRAY))
            } else {
                player.sendMessage(
                    Component.text(
                        "No evolution is ready. Requirements: " +
                            all.joinToString("; ") { "${it.evolution.id}: ${it.evolution.describeRequirements()}" },
                        NamedTextColor.YELLOW,
                    )
                )
            }
            return false
        }
        val candidate = if (evolutionId != null) {
            candidates.firstOrNull {
                it.evolution.id.equals(evolutionId, ignoreCase = true) ||
                    it.evolution.result.species.path.equals(evolutionId, ignoreCase = true)
            } ?: candidates.firstOrNull { !it.evolution.optional }
        } else {
            candidates.firstOrNull { !it.evolution.optional } ?: candidates.first()
        }
        if (candidate == null) {
            player.sendMessage(Component.text("No matching evolution is ready.", NamedTextColor.YELLOW))
            return false
        }
        val applied = applyEvolution(player, session, pokemon, candidate)
        if (!applied && com.cobblemon.paper.engine.item.HeldItemEffects.preventsEvolution(pokemon.heldItem)) {
            player.sendMessage(Component.text("${pokemon.describe()} is holding an Everstone and cannot evolve.", NamedTextColor.YELLOW))
        }
        return applied
    }

    fun applyEvolution(
        player: Player,
        session: PlayerSession,
        pokemon: Pokemon,
        candidate: EvolutionService.Candidate,
    ): Boolean {
        val before = pokemon.describe()
        val applied = EvolutionService.apply(pokemon, candidate) ?: return false
        session.markSeen(pokemon)
        session.markCaught(pokemon)
        session.markDirty()
        player.sendMessage(
            Component.text(
                "$before evolved into ${pokemon.describe()}!" +
                    (if (applied.learnedMoves.isNotEmpty()) " Learned: ${applied.learnedMoves.joinToString { it.path }}." else ""),
                NamedTextColor.GREEN,
            )
        )
        val shed = candidate.shed
        if (shed != null) {
            val shedPokemon = PokemonFactory.create(
                species = shed.species,
                level = pokemon.level,
                form = shed.form,
                originalTrainer = player.uniqueId.toString(),
                originalTrainerName = player.name,
                random = Random.Default,
            )
            val placement = session.place(shedPokemon)
            if (placement != null) {
                session.markCaught(shedPokemon)
                player.sendMessage(Component.text("A ${shedPokemon.species.name} appeared in your party!", NamedTextColor.GREEN))
            }
        }
        return true
    }

    /** Sets a numeric species feature such as `gimmighoul_coins` or `gimmighoul_netherite`. */
    fun setFeature(player: Player, pokemon: Pokemon, name: String, value: Int): Boolean {
        val key = name.trim().lowercase().replace(' ', '_')
        if (key.isBlank() || value < 0) {
            player.sendMessage(Component.text("Feature name and value must be valid (value >= 0).", NamedTextColor.RED))
            return false
        }
        pokemon.features[key] = value
        player.sendMessage(Component.text("${pokemon.describe()} feature $key set to $value.", NamedTextColor.GREEN))
        return true
    }

    fun setAbility(player: Player, pokemon: Pokemon, name: String): Boolean {
        val normalized = toShowdownId(name)
        if (normalized.isBlank()) return false
        if (!pokemon.form.abilityPool.contains(normalized) && normalized !in setOf("noability")) {
            player.sendMessage(
                Component.text(
                    "Available abilities: " + pokemon.form.abilityPool.entries.joinToString(", "),
                    NamedTextColor.YELLOW,
                )
            )
            return false
        }
        pokemon.setAbility(normalized)
        player.sendMessage(Component.text("${pokemon.describe()} now has ability ${normalized}.", NamedTextColor.GREEN))
        return true
    }

    fun setMove(player: Player, pokemon: Pokemon, slot: Int, moveName: String): Boolean {
        if (slot !in 1..Pokemon.MAX_MOVE_SLOTS) return false
        val template = com.cobblemon.paper.engine.moves.Moves.getByName(moveName) ?: run {
            player.sendMessage(Component.text("Unknown move '$moveName'.", NamedTextColor.RED))
            return false
        }
        val moveId = Identifier.cobblemon(template.name)
        val newSlot = MoveSlot(moveId, template.pp, template.pp)
        if (slot <= pokemon.moves.size) {
            pokemon.moves[slot - 1] = newSlot
        } else if (pokemon.moves.size < Pokemon.MAX_MOVE_SLOTS) {
            pokemon.moves.add(newSlot)
        } else {
            player.sendMessage(Component.text("Move slot $slot is empty; the Pokémon already knows four moves.", NamedTextColor.RED))
            return false
        }
        player.sendMessage(Component.text("${pokemon.describe()} can now use ${template.displayName}.", NamedTextColor.GREEN))
        return true
    }

    fun setHeldItem(player: Player, pokemon: Pokemon, itemName: String): Boolean {
        if (itemName.equals("none", true) || itemName.equals("clear", true)) {
            pokemon.swapHeldItem(null)
            player.sendMessage(Component.text("${pokemon.describe()} is no longer holding an item.", NamedTextColor.GREEN))
            return true
        }
        val id = toShowdownId(itemName.substringAfter(':'))
        val template = com.cobblemon.paper.engine.item.HeldItems.get(id) ?: run {
            player.sendMessage(Component.text("Unknown held item '$itemName'.", NamedTextColor.RED))
            return false
        }
        pokemon.swapHeldItem(template.id)
        player.sendMessage(Component.text("${pokemon.describe()} is now holding ${template.name}.", NamedTextColor.GREEN))
        return true
    }

    fun tradePartySlot(
        player: Player,
        session: PlayerSession,
        slot: Int,
        targetPlayer: Player,
        targetSession: PlayerSession,
        targetSlot: Int,
    ): Boolean {
        val stores = session.stores ?: return false
        val targetStores = targetSession.stores ?: return false
        val moving = stores.party.get(slot) ?: run {
            player.sendMessage(Component.text("Your party slot ${slot + 1} is empty.", NamedTextColor.RED))
            return false
        }
        val received = targetStores.party.get(targetSlot) ?: run {
            player.sendMessage(Component.text("${targetPlayer.name}'s party slot ${targetSlot + 1} is empty.", NamedTextColor.RED))
            return false
        }
        session.stores = stores.withStore(stores.party.withSlot(slot, received))
        targetSession.stores = targetStores.withStore(targetStores.party.withSlot(targetSlot, moving))
        session.markDirty()
        targetSession.markDirty()

        val receivedSnapshot = PartyMemberSnapshot.of(received)
        val givenSnapshot = PartyMemberSnapshot.of(moving)
        val trades = listOf(
            Triple(Pair(player, session), received, givenSnapshot),
            Triple(Pair(targetPlayer, targetSession), moving, receivedSnapshot),
        )
        for ((who, pokemon, traded) in trades) {
            val (owner, ownerSession) = who
            val context = contextFor(owner, ownerSession, pokemon, tradedPokemon = traded)
            val candidate = EvolutionService.tradeCandidates(pokemon, species, context)
                .firstOrNull { !it.evolution.optional }
                ?: EvolutionService.tradeCandidates(pokemon, species, context).firstOrNull()
            if (candidate != null) {
                applyEvolution(owner, ownerSession, pokemon, candidate)
            }
        }
        player.sendMessage(Component.text("Trade complete: ${moving.describe()} for ${received.describe()}.", NamedTextColor.GREEN))
        targetPlayer.sendMessage(Component.text("Trade complete: ${moving.describe()} for ${received.describe()}.", NamedTextColor.GREEN))
        plugin.sessions?.saveNow(session)
        plugin.sessions?.saveNow(targetSession)
        return true
    }

    companion object {
        private const val WILD_KEY = "wild_pokemon"
        private const val AUTO_CHOOSE_DELAY_TICKS = 60L

        fun boot(
            plugin: CobblemonPaperPlugin,
            species: SpeciesRegistry,
            codec: PokemonJsonCodec,
        ): GameService {
            val loader = GameService::class.java.classLoader
            val metadata = ShowdownArchive.readMetadata(
                loader.getResourceAsStream("data/cobblemon/showdown.json")
                    ?: error("data/cobblemon/showdown.json is missing from the plugin JAR")
            )
            val showdownDir = plugin.dataFolder.resolve("showdown")
            loader.getResourceAsStream("data/cobblemon/showdown.zip")?.use { zip ->
                ShowdownArchive.install(zip, metadata, showdownDir)
            } ?: error("data/cobblemon/showdown.zip is missing from the plugin JAR")
            val showdown = GraalShowdownService(
                showdownDir = showdownDir,
                graalDir = plugin.dataFolder.resolve("graaljs"),
            )
            try {
                showdown.openConnection()
                showdown.indicateSpeciesInitialized()
                val data = GameDataLoader.load(showdown)
                GameItems.preload()
                val rideSettings = RideSettingsRegistry.loadFromClasspath()
                val cooking = CookingRegistry.loadFromClasspath(GameItems.berries.all())
                val npcs = NpcRegistry.loadFromClasspath()
                val game = GameService(
                    plugin = plugin,
                    showdown = showdown,
                    species = species,
                    codec = codec,
                    gameData = data,
                    pokedex = PokedexRegistry.loadFromClasspath(),
                    spawnRegistry = SpawnRegistry.loadFromClasspath(),
                    tags = TagRegistry.loadFromClasspath(),
                    npcs = npcs,
                    rideSettings = rideSettings,
                    cooking = cooking,
                )
                BattleManager.install(
                    showdownService = showdown,
                    battleListener = game,
                    resolver = { battle, actor, ball -> game.resolveCapture(battle, actor, ball) },
                    rng = Random.Default,
                )
                plugin.logger.info(
                    "Showdown ready: ${data.moves} moves, ${data.abilities} abilities, ${data.heldItems} held items, " +
                        "type chart ${data.typeChart.size} types, " +
                        "${GameItems.tms.size} TMs, ${GameItems.berries.size} berries, " +
                        "${GameItems.fossils.size} fossils, ${game.npcs.size} NPC trainers, " +
                        "${cooking.recipes.size} cooking recipes, ${cooking.seasonings.size} seasonings, " +
                        "${rideSettings.size} ride settings" +
                        (if (data.errors.isNotEmpty()) " (${data.errors.size} skipped: ${data.errors.first()})" else "")
                )
                return game
            } catch (e: RuntimeException) {
                showdown.closeConnection()
                throw e
            } catch (e: Error) {
                showdown.closeConnection()
                throw e
            }
        }
    }
}

package com.cobblemon.paper.plugin.command

import com.cobblemon.paper.engine.battles.BattleAction
import com.cobblemon.paper.engine.battles.BattleManager
import com.cobblemon.paper.engine.battles.BattleMoveSetPreparer
import com.cobblemon.paper.engine.core.Identifier
import com.cobblemon.paper.engine.evolution.EvolutionService
import com.cobblemon.paper.engine.pokemon.Pokemon
import com.cobblemon.paper.engine.pokemon.PokemonFactory
import com.cobblemon.paper.engine.pokemon.Species
import com.cobblemon.paper.engine.stats.Stats
import com.cobblemon.paper.engine.storage.PokemonStoreSnapshot
import com.cobblemon.paper.engine.storage.StorageSizes
import com.cobblemon.paper.engine.storage.StoreType
import com.cobblemon.paper.plugin.CobblemonPaperPlugin
import com.cobblemon.paper.plugin.config.ReloadResult
import com.cobblemon.paper.plugin.gameplay.CaptureSettings
import com.cobblemon.paper.plugin.gameplay.PokeBallCatalog
import com.cobblemon.paper.plugin.gui.PokemonGui
import com.cobblemon.paper.plugin.session.PlayerSession
import com.mojang.brigadier.Command
import com.mojang.brigadier.arguments.IntegerArgumentType
import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import com.mojang.brigadier.context.CommandContext
import io.papermc.paper.command.brigadier.CommandSourceStack
import io.papermc.paper.command.brigadier.Commands
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.Bukkit
import org.bukkit.command.CommandSender
import org.bukkit.entity.Player
import java.util.concurrent.CompletableFuture

object PokemonCommands {
    fun pokemonCommand(plugin: CobblemonPaperPlugin): LiteralArgumentBuilder<CommandSourceStack> =
        Commands.literal("pokemon")
            .requires { source -> source.sender.hasPermission(Permissions.COMMAND_POKEMON) }
            .executes { context -> openPartyGui(plugin, context.source.sender) }
            .then(spawnEggSubcommand(plugin, "eggs"))
            .then(pokeballMenuSubcommand(plugin, "creative"))
            .then(pokeballMenuSubcommand(plugin, "balls"))
            .then(
                Commands.literal("list")
                    .requires { source -> source.sender.hasPermission(Permissions.COMMAND_POKEMON) }
                    .executes { context -> listAll(plugin, context.source.sender) }
            )
            .then(
                Commands.literal("send")
                    .requires { source -> source.sender.hasPermission(Permissions.COMMAND_POKEMON) }
                    .then(
                        Commands.argument("slot", IntegerArgumentType.integer(1, StorageSizes.PARTY_SLOTS))
                            .executes { context ->
                                sendFollower(
                                    plugin,
                                    context.source.sender,
                                    IntegerArgumentType.getInteger(context, "slot"),
                                )
                            }
                    )
            )
            .then(
                Commands.literal("follow")
                    .requires { source -> source.sender.hasPermission(Permissions.COMMAND_POKEMON) }
                    .then(
                        Commands.argument("slot", IntegerArgumentType.integer(1, StorageSizes.PARTY_SLOTS))
                            .executes { context ->
                                sendFollower(
                                    plugin,
                                    context.source.sender,
                                    IntegerArgumentType.getInteger(context, "slot"),
                                )
                            }
                    )
            )
            .then(
                Commands.literal("recall")
                    .requires { source -> source.sender.hasPermission(Permissions.COMMAND_POKEMON) }
                    .executes { context -> recallFollower(plugin, context.source.sender) }
            )
            .then(
                Commands.literal("info")
                    .requires { source -> source.sender.hasPermission(Permissions.COMMAND_POKEMON) }
                    .then(
                        Commands.literal("party")
                            .then(
                                Commands.argument("slot", IntegerArgumentType.integer(1, StorageSizes.PARTY_SLOTS))
                                    .executes { context ->
                                        showSlot(
                                            plugin,
                                            context.source.sender,
                                            StoreType.PARTY,
                                            IntegerArgumentType.getInteger(context, "slot"),
                                        )
                                    }
                            )
                    )
                    .then(
                        Commands.literal("pc")
                            .then(
                                Commands.argument("slot", IntegerArgumentType.integer(1, StorageSizes.PC_SLOTS))
                                    .executes { context ->
                                        showSlot(
                                            plugin,
                                            context.source.sender,
                                            StoreType.PC,
                                            IntegerArgumentType.getInteger(context, "slot"),
                                        )
                                    }
                            )
                    )
            )
            .then(
                Commands.literal("heal")
                    .requires { source -> source.sender.hasPermission(Permissions.COMMAND_POKEMON) }
                    .executes { context -> healAll(plugin, context.source.sender) }
                    .then(
                        Commands.argument("slot", IntegerArgumentType.integer(1, StorageSizes.PARTY_SLOTS))
                            .executes { context ->
                                healSlot(
                                    plugin,
                                    context.source.sender,
                                    IntegerArgumentType.getInteger(context, "slot"),
                                )
                            }
                    )
            )
            .then(
                Commands.literal("evolve")
                    .requires { source -> source.sender.hasPermission(Permissions.COMMAND_POKEMON) }
                    .then(
                        Commands.argument("slot", IntegerArgumentType.integer(1, StorageSizes.PARTY_SLOTS))
                            .executes { context ->
                                evolve(
                                    plugin,
                                    context.source.sender,
                                    IntegerArgumentType.getInteger(context, "slot"),
                                    null,
                                )
                            }
                            .then(
                                Commands.argument("item", StringArgumentType.word())
                                    .executes { context ->
                                        evolve(
                                            plugin,
                                            context.source.sender,
                                            IntegerArgumentType.getInteger(context, "slot"),
                                            StringArgumentType.getString(context, "item"),
                                        )
                                    }
                            )
                    )
            )
            .then(
                Commands.literal("dex")
                    .requires { source -> source.sender.hasPermission(Permissions.COMMAND_POKEMON) }
                    .executes { context -> showDex(plugin, context.source.sender, null) }
                    .then(
                        Commands.argument("dex", StringArgumentType.word())
                            .suggests { _, builder ->
                                val runtime = plugin.runtime
                                if (runtime != null) {
                                    val prefix = builder.remaining.lowercase()
                                    runtime.pokedex.allDexes
                                        .map { it.id.path }
                                        .filter { it.startsWith(prefix) }
                                        .sorted()
                                        .forEach { builder.suggest(it) }
                                }
                                CompletableFuture.completedFuture(builder.build())
                            }
                            .executes { context ->
                                showDex(
                                    plugin,
                                    context.source.sender,
                                    StringArgumentType.getString(context, "dex"),
                                )
                            }
                    )
            )
            .then(
                Commands.literal("catch")
                    .requires { source -> source.sender.hasPermission(Permissions.COMMAND_ADMIN) }
                    .then(
                        Commands.argument("player", StringArgumentType.word())
                            .suggests { _, builder ->
                                val prefix = builder.remaining.lowercase()
                                Bukkit.getOnlinePlayers()
                                    .map { it.name }
                                    .filter { it.lowercase().startsWith(prefix) }
                                    .sorted()
                                    .forEach { builder.suggest(it) }
                                CompletableFuture.completedFuture(builder.build())
                            }
                            .then(
                                Commands.argument("species", StringArgumentType.word())
                                    .suggests { _, builder ->
                                        suggestSpecies(plugin, builder)
                                        CompletableFuture.completedFuture(builder.build())
                                    }
                                    .executes { context -> catchWild(plugin, context, 10, "poke_ball") }
                                    .then(
                                        Commands.argument("level", IntegerArgumentType.integer(1, 100))
                                            .executes { context ->
                                                catchWild(
                                                    plugin,
                                                    context,
                                                    IntegerArgumentType.getInteger(context, "level"),
                                                    "poke_ball",
                                                )
                                            }
                                            .then(
                                                Commands.argument("ball", StringArgumentType.word())
                                                    .suggests { _, builder ->
                                                        val prefix = builder.remaining.lowercase()
                                                        PokeBallCatalog.all()
                                                            .map { it.id.path }
                                                            .filter { it.startsWith(prefix) }
                                                            .sorted()
                                                            .forEach { builder.suggest(it) }
                                                        CompletableFuture.completedFuture(builder.build())
                                                    }
                                                    .executes { context ->
                                                        catchWild(
                                                            plugin,
                                                            context,
                                                            IntegerArgumentType.getInteger(context, "level"),
                                                            StringArgumentType.getString(context, "ball"),
                                                        )
                                                    }
                                            )
                                    )
                            )
                    )
            )
            .then(
                Commands.literal("battle")
                    .requires { source -> source.sender.hasPermission(Permissions.COMMAND_POKEMON) }
                    .then(
                        Commands.argument("slot", IntegerArgumentType.integer(1, StorageSizes.PARTY_SLOTS))
                            .then(
                                Commands.argument("species", StringArgumentType.word())
                                    .suggests { _, builder ->
                                        suggestSpecies(plugin, builder)
                                        CompletableFuture.completedFuture(builder.build())
                                    }
                                    .executes { context -> battleWild(plugin, context, 5) }
                                    .then(
                                        Commands.argument("level", IntegerArgumentType.integer(1, 100))
                                            .executes { context ->
                                                battleWild(
                                                    plugin,
                                                    context,
                                                    IntegerArgumentType.getInteger(context, "level"),
                                                )
                                            }
                                    )
                            )
                    )
            )
            .then(
                Commands.literal("flee")
                    .requires { source -> source.sender.hasPermission(Permissions.COMMAND_POKEMON) }
                    .executes { context -> fleeOrForfeit(plugin, context.source.sender, forfeit = false) }
            )
            .then(
                Commands.literal("forfeit")
                    .requires { source -> source.sender.hasPermission(Permissions.COMMAND_POKEMON) }
                    .executes { context -> fleeOrForfeit(plugin, context.source.sender, forfeit = true) }
            )
            .then(
                Commands.literal("give")
                    .requires { source ->
                        source.sender.hasPermission(Permissions.COMMAND_GIVE) ||
                            source.sender.hasPermission(Permissions.COMMAND_ADMIN)
                    }
                    .then(
                        Commands.argument("player", StringArgumentType.word())
                            .suggests { _, builder ->
                                val prefix = builder.remaining.lowercase()
                                Bukkit.getOnlinePlayers()
                                    .map { it.name }
                                    .filter { it.lowercase().startsWith(prefix) }
                                    .sorted()
                                    .forEach { builder.suggest(it) }
                                CompletableFuture.completedFuture(builder.build())
                            }
                            .then(
                                Commands.argument("species", StringArgumentType.word())
                                    .suggests { _, builder ->
                                        suggestSpecies(plugin, builder)
                                        CompletableFuture.completedFuture(builder.build())
                                    }
                                    .executes { context -> give(plugin, context, 1) }
                                    .then(
                                        Commands.argument("level", IntegerArgumentType.integer(1, 100))
                                            .executes { context ->
                                                give(
                                                    plugin,
                                                    context,
                                                    IntegerArgumentType.getInteger(context, "level"),
                                                )
                                            }
                                    )
                            )
                    )
            )
            .then(
                Commands.literal("reload")
                    .requires { source -> source.sender.hasPermission(Permissions.ADMIN_RELOAD) }
                    .executes { context -> reload(plugin, context.source.sender) }
            )

    fun pcCommand(plugin: CobblemonPaperPlugin): LiteralArgumentBuilder<CommandSourceStack> =
        Commands.literal("pc")
            .requires { source -> source.sender.hasPermission(Permissions.COMMAND_PC) }
            .executes { context -> openPcGui(plugin, context.source.sender) }
            .then(
                Commands.argument("slot", IntegerArgumentType.integer(1, StorageSizes.PC_SLOTS))
                    .executes { context ->
                        showSlot(
                            plugin,
                            context.source.sender,
                            StoreType.PC,
                            IntegerArgumentType.getInteger(context, "slot"),
                        )
                    }
            )

    private fun suggestSpecies(plugin: CobblemonPaperPlugin, builder: com.mojang.brigadier.suggestion.SuggestionsBuilder) {
        val registry = plugin.species ?: return
        val prefix = builder.remaining.lowercase()
        registry.all().asSequence()
            .map { it.id.path }
            .filter { it.startsWith(prefix) }
            .sorted()
            .take(50)
            .forEach { builder.suggest(it) }
    }

    private fun spawnEggSubcommand(
        plugin: CobblemonPaperPlugin,
        literal: String,
    ): LiteralArgumentBuilder<CommandSourceStack> =
        Commands.literal(literal)
            .requires { source -> source.sender.hasPermission(Permissions.COMMAND_POKEMON) }
            .executes { context -> openSpawnEggs(plugin, context.source.sender, 1) }
            .then(
                Commands.argument("page", IntegerArgumentType.integer(1, 1000))
                    .executes { context ->
                        openSpawnEggs(
                            plugin,
                            context.source.sender,
                            IntegerArgumentType.getInteger(context, "page"),
                        )
                    }
            )

    private fun pokeballMenuSubcommand(
        plugin: CobblemonPaperPlugin,
        literal: String,
    ): LiteralArgumentBuilder<CommandSourceStack> =
        Commands.literal(literal)
            .requires { source -> source.sender.hasPermission(Permissions.COMMAND_POKEMON) }
            .executes { context -> openPokeballs(plugin, context.source.sender, 1) }
            .then(
                Commands.argument("page", IntegerArgumentType.integer(1, 1000))
                    .executes { context ->
                        openPokeballs(
                            plugin,
                            context.source.sender,
                            IntegerArgumentType.getInteger(context, "page"),
                        )
                    }
            )

    private fun openPokeballs(plugin: CobblemonPaperPlugin, sender: CommandSender, page: Int): Int {
        val player = sender as? Player
        if (player == null) {
            sender.sendMessage(Component.text("Only players can open the Poké Ball menu.", NamedTextColor.RED))
            return 0
        }
        if (!plugin.isEngineReady) {
            return unavailable(sender)
        }
        com.cobblemon.paper.plugin.gui.GameGuis.openPokeballs(plugin, player, page - 1)
        return Command.SINGLE_SUCCESS
    }

    private fun openSpawnEggs(plugin: CobblemonPaperPlugin, sender: CommandSender, page: Int): Int {
        val player = sender as? Player
        if (player == null) {
            sender.sendMessage(Component.text("Only players can open the spawn egg menu.", NamedTextColor.RED))
            return 0
        }
        if (!plugin.isEngineReady) {
            return unavailable(sender)
        }
        com.cobblemon.paper.plugin.gui.GameGuis.openSpawnEggs(plugin, player, page - 1)
        return Command.SINGLE_SUCCESS
    }

    private fun openPartyGui(plugin: CobblemonPaperPlugin, sender: CommandSender): Int {
        val player = sender as? Player ?: return showParty(plugin, sender)
        if (requireLoadedSession(plugin, sender) == null) {
            return 0
        }
        plugin.duels?.cancelSelection(player.uniqueId)
        PokemonGui.open(plugin, player, StoreType.PARTY)
        return Command.SINGLE_SUCCESS
    }

    private fun openPcGui(plugin: CobblemonPaperPlugin, sender: CommandSender): Int {
        val player = sender as? Player ?: return showPc(plugin, sender)
        if (requireLoadedSession(plugin, sender) == null) {
            return 0
        }
        plugin.duels?.cancelSelection(player.uniqueId)
        PokemonGui.open(plugin, player, StoreType.PC)
        return Command.SINGLE_SUCCESS
    }

    private fun showParty(plugin: CobblemonPaperPlugin, sender: CommandSender): Int {
        val session = requireLoadedSession(plugin, sender) ?: return 0
        val party = session.stores?.party ?: return 0
        sender.sendMessage(
            Component.text("Party (${party.slots.size}/${party.capacity}):", NamedTextColor.GOLD)
        )
        appendStore(sender, party)
        return Command.SINGLE_SUCCESS
    }

    private fun listAll(plugin: CobblemonPaperPlugin, sender: CommandSender): Int {
        val session = requireLoadedSession(plugin, sender) ?: return 0
        val stores = session.stores ?: return 0
        sender.sendMessage(
            Component.text("Party (${stores.party.slots.size}/${stores.party.capacity}):", NamedTextColor.GOLD)
        )
        appendStore(sender, stores.party)
        sender.sendMessage(
            Component.text("PC (${stores.pc.slots.size}/${stores.pc.capacity}):", NamedTextColor.GOLD)
        )
        appendStore(sender, stores.pc)
        return Command.SINGLE_SUCCESS
    }

    private fun showPc(plugin: CobblemonPaperPlugin, sender: CommandSender): Int {
        val session = requireLoadedSession(plugin, sender) ?: return 0
        val pc = session.stores?.pc ?: return 0
        sender.sendMessage(
            Component.text("PC (${pc.slots.size}/${pc.capacity}):", NamedTextColor.GOLD)
        )
        appendStore(sender, pc)
        return Command.SINGLE_SUCCESS
    }

    private fun showSlot(
        plugin: CobblemonPaperPlugin,
        sender: CommandSender,
        type: StoreType,
        slotNumber: Int,
    ): Int {
        val session = requireLoadedSession(plugin, sender) ?: return 0
        val store = session.stores?.store(type) ?: return 0
        val pokemon = store.get(slotNumber - 1)
        if (pokemon == null) {
            sender.sendMessage(
                Component.text("${label(type)} slot $slotNumber is empty.", NamedTextColor.GRAY)
            )
            return Command.SINGLE_SUCCESS
        }
        sender.sendMessage(Component.text("${label(type)} slot $slotNumber:", NamedTextColor.GOLD))
        sendDetails(sender, pokemon)
        return Command.SINGLE_SUCCESS
    }

    private fun appendStore(sender: CommandSender, store: PokemonStoreSnapshot) {
        if (store.slots.isEmpty()) {
            sender.sendMessage(Component.text("  (empty)", NamedTextColor.GRAY))
            return
        }
        for ((slot, pokemon) in store.slots.toSortedMap()) {
            sender.sendMessage(Component.text("  ${slot + 1}. ${pokemon.describe()}", NamedTextColor.GRAY))
        }
    }

    private fun sendDetails(sender: CommandSender, pokemon: Pokemon) {
        sender.sendMessage(Component.text("  ${pokemon.describe()}", NamedTextColor.WHITE))
        val flags = buildList {
            add("nature: ${pokemon.effectiveNature.identifier.path}")
            add("gender: ${pokemon.gender.name.lowercase()}")
            add("friendship: ${pokemon.friendship}")
            pokemon.ability?.let { add("ability: ${it.path}") }
            pokemon.teraType?.let { add("tera: ${it.path}") }
            if (pokemon.shiny) add("shiny")
            if (pokemon.isAlpha) add("alpha")
            if (pokemon.gmaxFactor) add("gmax")
        }
        sender.sendMessage(Component.text("  ${flags.joinToString(", ")}", NamedTextColor.GRAY))
        val ivs = Stats.PERMANENT.joinToString("/") { pokemon.ivs.getOrDefault(it).toString() }
        val evs = Stats.PERMANENT.joinToString("/") { pokemon.evs.getOrDefault(it).toString() }
        sender.sendMessage(Component.text("  IVs: $ivs", NamedTextColor.GRAY))
        sender.sendMessage(Component.text("  EVs: $evs", NamedTextColor.GRAY))
        if (pokemon.moves.isNotEmpty()) {
            val moves = pokemon.moves.joinToString(", ") { "${it.move.path} (${it.pp}/${it.maxPp})" }
            sender.sendMessage(Component.text("  Moves: $moves", NamedTextColor.GRAY))
        }
        if (pokemon.benchedMoves.isNotEmpty()) {
            sender.sendMessage(
                Component.text(
                    "  Benched moves: ${pokemon.benchedMoves.joinToString(", ") { it.path }}",
                    NamedTextColor.GRAY,
                )
            )
        }
        pokemon.nickname?.let {
            sender.sendMessage(Component.text("  Nickname: $it", NamedTextColor.GRAY))
        }
        pokemon.heldItem?.let {
            sender.sendMessage(Component.text("  Held item: ${it.path}", NamedTextColor.GRAY))
        }
        pokemon.status?.let {
            sender.sendMessage(Component.text("  Status: $it", NamedTextColor.GRAY))
        }
    }

    private fun sendFollower(plugin: CobblemonPaperPlugin, sender: CommandSender, slotNumber: Int): Int {
        val player = sender as? Player ?: run {
            sender.sendMessage(Component.text("Only players can send out a Pokémon.", NamedTextColor.RED))
            return 0
        }
        val service = plugin.followers ?: return unavailable(sender)
        return if (service.release(player, slotNumber)) Command.SINGLE_SUCCESS else 0
    }

    private fun recallFollower(plugin: CobblemonPaperPlugin, sender: CommandSender): Int {
        val player = sender as? Player ?: run {
            sender.sendMessage(Component.text("Only players can recall a Pokémon.", NamedTextColor.RED))
            return 0
        }
        val service = plugin.followers ?: return unavailable(sender)
        return if (service.recall(player)) Command.SINGLE_SUCCESS else 0
    }

    private fun healAll(plugin: CobblemonPaperPlugin, sender: CommandSender): Int {
        val session = requireLoadedSession(plugin, sender) ?: return 0
        val game = plugin.game ?: return unavailable(sender)
        val stores = session.stores ?: return 0
        var healed = 0
        for (slot in stores.party.slots.keys.toList()) {
            if (game.heal(session, StoreType.PARTY, slot) != null) {
                healed++
            }
        }
        plugin.sessions?.saveNow(session)
        sender.sendMessage(
            Component.text(
                if (healed == 0) "Your party is empty." else "Healed $healed party Pokémon.",
                if (healed == 0) NamedTextColor.GRAY else NamedTextColor.GREEN,
            )
        )
        return Command.SINGLE_SUCCESS
    }

    private fun healSlot(plugin: CobblemonPaperPlugin, sender: CommandSender, slotNumber: Int): Int {
        val session = requireLoadedSession(plugin, sender) ?: return 0
        val game = plugin.game ?: return unavailable(sender)
        val pokemon = game.heal(session, StoreType.PARTY, slotNumber - 1)
        if (pokemon == null) {
            sender.sendMessage(Component.text("Party slot $slotNumber is empty.", NamedTextColor.GRAY))
            return Command.SINGLE_SUCCESS
        }
        plugin.sessions?.saveNow(session)
        sender.sendMessage(Component.text("Healed ${pokemon.describe()}.", NamedTextColor.GREEN))
        return Command.SINGLE_SUCCESS
    }

    private fun evolve(
        plugin: CobblemonPaperPlugin,
        sender: CommandSender,
        slotNumber: Int,
        itemName: String?,
    ): Int {
        val session = requireLoadedSession(plugin, sender) ?: return 0
        val game = plugin.game ?: return unavailable(sender)
        val player = sender as? Player ?: return 0
        val pokemon = session.stores?.party?.get(slotNumber - 1)
        if (pokemon == null) {
            sender.sendMessage(Component.text("Party slot $slotNumber is empty.", NamedTextColor.GRAY))
            return Command.SINGLE_SUCCESS
        }
        val usedItem = itemName?.let { Identifier.tryParse(it) }
        if (itemName != null && usedItem == null) {
            sender.sendMessage(Component.text("Invalid item identifier '$itemName'.", NamedTextColor.RED))
            return 0
        }
        val timeOfDay = (player.world.time % 24000L).toInt()
        val context = game.evolutionContext(
            session = session,
            pokemon = pokemon,
            usedItem = usedItem,
            timeOfDay = timeOfDay,
        )
        val applied = game.evolve(session, StoreType.PARTY, slotNumber - 1, context)
        if (applied == null) {
            sender.sendMessage(
                Component.text(
                    "No evolution is ready for party slot $slotNumber. " +
                        "Check level, friendship, time of day, held/used item and other requirements.",
                    NamedTextColor.YELLOW,
                )
            )
            return Command.SINGLE_SUCCESS
        }
        val candidate = applied.candidate
        val formSuffix = if (candidate.form.name != "Normal") " (${candidate.form.name})" else ""
        sender.sendMessage(
            Component.text(
                "${candidate.evolution.result.species.path} evolution: " +
                    "${pokemon.species.name}$formSuffix is now ready!",
                NamedTextColor.GREEN,
            )
        )
        if (applied.learnedMoves.isNotEmpty()) {
            sender.sendMessage(
                Component.text(
                    "Learned: ${applied.learnedMoves.joinToString(", ") { it.path }}",
                    NamedTextColor.GRAY,
                )
            )
        }
        applied.consumedHeldItem?.let {
            sender.sendMessage(Component.text("Consumed held item: ${it.path}", NamedTextColor.GRAY))
        }
        plugin.sessions?.saveNow(session)
        return Command.SINGLE_SUCCESS
    }

    private fun showDex(plugin: CobblemonPaperPlugin, sender: CommandSender, dexName: String?): Int {
        val session = requireLoadedSession(plugin, sender) ?: return 0
        val runtime = plugin.runtime ?: return unavailable(sender)
        val game = plugin.game ?: return unavailable(sender)
        if (dexName == null) {
            sender.sendMessage(Component.text("Pokédex progress:", NamedTextColor.GOLD))
            for (dex in runtime.pokedex.allDexes) {
                val progress = game.dexProgress(session, dex)
                sender.sendMessage(
                    Component.text(
                        "  ${dex.id.path}: ${progress.seen}/${progress.total} seen, " +
                            "${progress.caught}/${progress.total} caught",
                        NamedTextColor.GRAY,
                    )
                )
            }
            return Command.SINGLE_SUCCESS
        }
        val dex = runtime.pokedex.getDex(dexName)
        if (dex == null) {
            sender.sendMessage(Component.text("Unknown dex '$dexName'.", NamedTextColor.RED))
            return 0
        }
        val progress = game.dexProgress(session, dex)
        sender.sendMessage(
            Component.text(
                "${dex.id.path}: ${progress.seen}/${progress.total} seen, " +
                    "${progress.caught}/${progress.total} caught",
                NamedTextColor.GOLD,
            )
        )
        val caught = dex.entries.filter { speciesId ->
            session.pokedex.records().any { it.key.species == speciesId && it.caught }
        }.map { it.path }
        if (caught.isNotEmpty()) {
            val shown = caught.take(30).joinToString(", ") + if (caught.size > 30) ", ..." else ""
            sender.sendMessage(Component.text("  Caught: $shown", NamedTextColor.GRAY))
        }
        return Command.SINGLE_SUCCESS
    }

    private fun catchWild(
        plugin: CobblemonPaperPlugin,
        context: CommandContext<CommandSourceStack>,
        level: Int,
        ballName: String,
    ): Int {
        val sender = context.source.sender
        val playerName = StringArgumentType.getString(context, "player")
        val speciesName = StringArgumentType.getString(context, "species")
        val target = Bukkit.getOnlinePlayers().firstOrNull { it.name.equals(playerName, ignoreCase = true) }
        if (target == null) {
            sender.sendMessage(Component.text("Player '$playerName' is not online.", NamedTextColor.RED))
            return 0
        }
        val runtime = plugin.runtime ?: return unavailable(sender)
        val game = plugin.game ?: return unavailable(sender)
        val species = resolveSpecies(runtime.species, speciesName)
        if (species == null) {
            sender.sendMessage(Component.text("Unknown species '$speciesName'.", NamedTextColor.RED))
            return 0
        }
        val ball = PokeBallCatalog.get(ballName)
        if (ball == null) {
            sender.sendMessage(Component.text("Unknown Poke Ball '$ballName'.", NamedTextColor.RED))
            return 0
        }
        val session = loadedSessionFor(plugin, target, sender) ?: return 0
        val time = (target.world.time % 24000L).toInt()
        val previouslyCaught = session.pokedex.records().any { record ->
            record.key.species == species.id && record.caught
        }
        val outcome = game.capture(
            session = session,
            species = species,
            level = level,
            ball = ball,
            settings = CaptureSettings(
                turn = 1,
                inBattle = false,
                isNight = time in 13000..23000,
                previouslyCaught = previouslyCaught,
            ),
        )
        if (outcome == null) {
            sender.sendMessage(
                Component.text(
                    "${target.name}'s party and PC are full, or their data is not loaded yet.",
                    NamedTextColor.RED,
                )
            )
            return 0
        }
        val capture = outcome.capture
        val summary = when {
            capture.success && capture.critical -> "critical capture"
            capture.success -> "caught"
            else -> "escaped after ${capture.shakes} shake(s)"
        }
        sender.sendMessage(
            Component.text(
                "${species.name} Lv.$level with ${ball.name}: $summary.",
                if (capture.success) NamedTextColor.GREEN else NamedTextColor.YELLOW,
            )
        )
        if (capture.success) {
            val placement = outcome.placement
            if (placement != null) {
                val where = "${label(placement.type)} slot ${placement.slot + 1}"
                val message = Component.text(
                    "Caught ${outcome.pokemon.describe()} ($where).",
                    NamedTextColor.GREEN,
                )
                sender.sendMessage(message)
                if (sender !== target) target.sendMessage(message)
            }
        }
        plugin.sessions?.saveNow(session)
        return Command.SINGLE_SUCCESS
    }

    private fun battleWild(
        plugin: CobblemonPaperPlugin,
        context: CommandContext<CommandSourceStack>,
        level: Int,
    ): Int {
        val sender = context.source.sender
        val slotNumber = IntegerArgumentType.getInteger(context, "slot")
        val speciesName = StringArgumentType.getString(context, "species")
        val session = requireLoadedSession(plugin, sender) ?: return 0
        val runtime = plugin.runtime ?: return unavailable(sender)
        val games = plugin.games ?: return unavailable(sender)
        val player = sender as? Player ?: return 0
        val species = resolveSpecies(runtime.species, speciesName)
        if (species == null) {
            sender.sendMessage(Component.text("Unknown species '$speciesName'.", NamedTextColor.RED))
            return 0
        }
        val party = session.stores?.party
        if (party == null || party.get(slotNumber - 1) == null) {
            sender.sendMessage(Component.text("Party slot $slotNumber is empty.", NamedTextColor.RED))
            return 0
        }
        if (session.firstUsablePartyPokemon() == null) {
            sender.sendMessage(Component.text("You have no Pokémon that can battle.", NamedTextColor.RED))
            return 0
        }
        val wild = PokemonFactory.create(species = species, level = level)
        BattleMoveSetPreparer.ensureMoves(wild)
        val battle = games.startWildBattle(player, wild, null)
        if (battle == null) {
            return 0
        }
        sender.sendMessage(
            Component.text(
                "A wild ${species.name} Lv.$level appeared! The battle uses Showdown; " +
                    "use /pokemon flee or /pokemon forfeit to leave it.",
                NamedTextColor.GOLD,
            )
        )
        return Command.SINGLE_SUCCESS
    }

    private fun fleeOrForfeit(plugin: CobblemonPaperPlugin, sender: CommandSender, forfeit: Boolean): Int {
        val session = requireLoadedSession(plugin, sender) ?: return 0
        val player = sender as? Player ?: return 0
        val games = plugin.games ?: return unavailable(sender)
        val battle = BattleManager.battleByPlayer(player.uniqueId)
        if (battle == null) {
            sender.sendMessage(Component.text("You are not in a battle.", NamedTextColor.YELLOW))
            return Command.SINGLE_SUCCESS
        }
        val actor = battle.participantOfPlayer(player.uniqueId)
        if (actor == null) {
            sender.sendMessage(Component.text("You are not a participant in this battle.", NamedTextColor.RED))
            return 0
        }
        if (battle.ended) {
            sender.sendMessage(Component.text("The battle is already over.", NamedTextColor.GRAY))
            return Command.SINGLE_SUCCESS
        }
        if (forfeit) {
            games.forfeit(player)
            sender.sendMessage(Component.text("You forfeited the battle.", NamedTextColor.YELLOW))
        } else {
            games.flee(player)
            sender.sendMessage(Component.text("You tried to flee the battle.", NamedTextColor.YELLOW))
        }
        session.markDirty()
        plugin.sessions?.saveNow(session)
        return Command.SINGLE_SUCCESS
    }

    private fun give(
        plugin: CobblemonPaperPlugin,
        context: CommandContext<CommandSourceStack>,
        level: Int,
    ): Int {
        val sender = context.source.sender
        if (!plugin.isEngineReady) {
            sender.sendMessage(Component.text(UNAVAILABLE_MESSAGE, NamedTextColor.RED))
            return 0
        }

        val playerName = StringArgumentType.getString(context, "player")
        val speciesName = StringArgumentType.getString(context, "species")
        val target = Bukkit.getOnlinePlayers().firstOrNull {
            it.name.equals(playerName, ignoreCase = true)
        }
        if (target == null) {
            sender.sendMessage(Component.text("Player '$playerName' is not online.", NamedTextColor.RED))
            return 0
        }

        val registry = plugin.species
        if (registry == null) {
            sender.sendMessage(Component.text("Species data is not loaded yet.", NamedTextColor.YELLOW))
            return 0
        }
        val species = resolveSpecies(registry, speciesName)
        if (species == null) {
            sender.sendMessage(Component.text("Unknown species '$speciesName'.", NamedTextColor.RED))
            return 0
        }

        val session = loadedSessionFor(plugin, target, sender) ?: return 0

        val pokemon = PokemonFactory.create(
            species = species,
            level = level,
            originalTrainer = target.uniqueId.toString(),
            originalTrainerName = target.name,
        )
        BattleMoveSetPreparer.ensureMoves(pokemon)
        val placement = try {
            session.place(pokemon)
        } catch (e: IllegalStateException) {
            sender.sendMessage(Component.text(e.message ?: "Could not store Pokémon.", NamedTextColor.RED))
            return 0
        }
        if (placement == null) {
            sender.sendMessage(
                Component.text("${target.name}'s party and PC are full.", NamedTextColor.RED)
            )
            return 0
        }

        val where = "${label(placement.type)} slot ${placement.slot + 1}"
        sender.sendMessage(
            Component.text("Gave ${pokemon.describe()} to ${target.name} ($where).", NamedTextColor.GREEN)
        )
        target.sendMessage(
            Component.text("You received ${pokemon.describe()} ($where).", NamedTextColor.GREEN)
        )
        plugin.sessions?.saveNow(session)
        return Command.SINGLE_SUCCESS
    }

    private fun reload(plugin: CobblemonPaperPlugin, sender: CommandSender): Int {
        return when (val result = plugin.reloadRuntimeConfig()) {
            is ReloadResult.Success -> {
                sender.sendMessage(
                    Component.text(
                        "Configuration reloaded. Save interval: ${result.saveIntervalSeconds}s. " +
                            "Database changes require a server restart.",
                        NamedTextColor.GREEN,
                    )
                )
                Command.SINGLE_SUCCESS
            }
            is ReloadResult.Failure -> {
                sender.sendMessage(
                    Component.text("Configuration reload failed: ${result.reason}", NamedTextColor.RED)
                )
                0
            }
        }
    }

    internal fun requireLoadedSession(
        plugin: CobblemonPaperPlugin,
        sender: CommandSender,
    ): PlayerSession? {
        if (!plugin.isEngineReady) {
            sender.sendMessage(Component.text(UNAVAILABLE_MESSAGE, NamedTextColor.RED))
            return null
        }
        val player = sender as? Player
        if (player == null) {
            sender.sendMessage(Component.text("Only players can use this command.", NamedTextColor.RED))
            return null
        }
        val service = plugin.sessions
        if (service == null) {
            sender.sendMessage(Component.text(UNAVAILABLE_MESSAGE, NamedTextColor.RED))
            return null
        }
        val session = service.session(player.uniqueId)
        if (session == null) {
            sender.sendMessage(
                Component.text("Your Pokémon data is not loaded yet. Try again in a moment.", NamedTextColor.YELLOW)
            )
            return null
        }
        session.loadError?.let { error ->
            sender.sendMessage(
                Component.text(
                    "Your Pokémon data could not be loaded: ${error.message ?: error.javaClass.simpleName}",
                    NamedTextColor.RED,
                )
            )
            return null
        }
        if (session.stores == null) {
            sender.sendMessage(
                Component.text("Your Pokémon data is still loading. Try again in a moment.", NamedTextColor.YELLOW)
            )
            return null
        }
        return session
    }

    private fun loadedSessionFor(
        plugin: CobblemonPaperPlugin,
        target: Player,
        sender: CommandSender,
    ): PlayerSession? {
        val service = plugin.sessions
        if (service == null) {
            sender.sendMessage(Component.text(UNAVAILABLE_MESSAGE, NamedTextColor.RED))
            return null
        }
        val session = service.session(target.uniqueId)
        if (session == null) {
            sender.sendMessage(
                Component.text("${target.name}'s Pokémon data is not loaded yet.", NamedTextColor.YELLOW)
            )
            return null
        }
        session.loadError?.let { error ->
            sender.sendMessage(
                Component.text(
                    "${target.name}'s Pokémon data could not be loaded: " +
                        (error.message ?: error.javaClass.simpleName),
                    NamedTextColor.RED,
                )
            )
            return null
        }
        if (session.stores == null) {
            sender.sendMessage(
                Component.text("${target.name}'s Pokémon data is still loading.", NamedTextColor.YELLOW)
            )
            return null
        }
        return session
    }

    private fun resolveSpecies(registry: com.cobblemon.paper.engine.data.SpeciesRegistry, name: String): Species? =
        registry.get(name) ?: registry.getByShowdownName(name)

    private fun unavailable(sender: CommandSender): Int {
        sender.sendMessage(Component.text(UNAVAILABLE_MESSAGE, NamedTextColor.RED))
        return 0
    }

    private fun label(type: StoreType): String = when (type) {
        StoreType.PARTY -> "Party"
        StoreType.PC -> "PC"
    }

    private const val UNAVAILABLE_MESSAGE =
        "Cobblemon storage is unavailable. Check the server log for the database error."
}

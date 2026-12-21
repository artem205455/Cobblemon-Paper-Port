package com.cobblemon.paper.plugin.command

import com.cobblemon.paper.engine.battles.BattleFormat
import com.cobblemon.paper.engine.battles.BattleManager
import com.cobblemon.paper.engine.core.Identifier
import com.cobblemon.paper.engine.fishing.Fishing
import com.cobblemon.paper.engine.items.GameItems
import com.cobblemon.paper.engine.moves.toShowdownId
import com.cobblemon.paper.engine.pokemon.Pokemon
import com.cobblemon.paper.engine.spawning.SpawnContext
import com.cobblemon.paper.engine.storage.StoreType
import com.cobblemon.paper.plugin.CobblemonPaperPlugin
import com.cobblemon.paper.plugin.game.GameItemStacks
import com.cobblemon.paper.plugin.game.PokeballItems
import com.cobblemon.paper.plugin.game.PokemonEggItems
import com.cobblemon.paper.plugin.gui.GameGuis
import com.cobblemon.paper.plugin.session.PlayerSession
import com.mojang.brigadier.Command
import com.mojang.brigadier.arguments.IntegerArgumentType
import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import io.papermc.paper.command.brigadier.CommandSourceStack
import io.papermc.paper.command.brigadier.Commands
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.Bukkit
import org.bukkit.GameMode
import org.bukkit.Material
import org.bukkit.command.CommandSender
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import kotlin.random.Random

object GameCommands {
    fun battleCommand(plugin: CobblemonPaperPlugin): LiteralArgumentBuilder<CommandSourceStack> =
        Commands.literal("battle")
            .requires { it.sender.hasPermission(Permissions.COMMAND_POKEMON) }
            .executes { context ->
                val player = context.source.sender as? Player ?: return@executes 0
                val game = plugin.games ?: return@executes unavailable(player)
                game.battleActor(player) ?: return@executes 0
                GameGuis.openBattle(plugin, player)
                Command.SINGLE_SUCCESS
            }
            .then(
                Commands.literal("move")
                    .then(
                        Commands.argument("slot", IntegerArgumentType.integer(1, 4))
                            .executes { context ->
                                val player = context.source.sender as? Player ?: return@executes 0
                                val game = plugin.games ?: return@executes unavailable(player)
                                game.chooseMove(player, IntegerArgumentType.getInteger(context, "slot"))
                                Command.SINGLE_SUCCESS
                            }
                            .then(
                                Commands.argument("target", StringArgumentType.word())
                                    .executes { context ->
                                        val player = context.source.sender as? Player ?: return@executes 0
                                        val game = plugin.games ?: return@executes unavailable(player)
                                        game.chooseMove(
                                            player,
                                            IntegerArgumentType.getInteger(context, "slot"),
                                            StringArgumentType.getString(context, "target"),
                                        )
                                        Command.SINGLE_SUCCESS
                                    }
                            )
                    )
            )
            .then(
                Commands.literal("switch")
                    .then(
                        Commands.argument("slot", IntegerArgumentType.integer(1, 6))
                            .executes { context ->
                                val player = context.source.sender as? Player ?: return@executes 0
                                val game = plugin.games ?: return@executes unavailable(player)
                                game.chooseSwitch(player, IntegerArgumentType.getInteger(context, "slot"))
                                Command.SINGLE_SUCCESS
                            }
                    )
            )
            .then(
                Commands.literal("catch")
                    .executes { context ->
                        val player = context.source.sender as? Player ?: return@executes 0
                        val game = plugin.games ?: return@executes unavailable(player)
                        game.chooseCatch(player, null)
                        Command.SINGLE_SUCCESS
                    }
                    .then(
                        Commands.argument("ball", StringArgumentType.word())
                            .executes { context ->
                                val player = context.source.sender as? Player ?: return@executes 0
                                val game = plugin.games ?: return@executes unavailable(player)
                                game.chooseCatch(player, StringArgumentType.getString(context, "ball"))
                                Command.SINGLE_SUCCESS
                            }
                    )
            )
            .then(
                Commands.literal("forfeit").executes { context ->
                    val player = context.source.sender as? Player ?: return@executes 0
                    val game = plugin.games ?: return@executes unavailable(player)
                    game.forfeit(player)
                    Command.SINGLE_SUCCESS
                }
            )
            .then(
                Commands.literal("flee").executes { context ->
                    val player = context.source.sender as? Player ?: return@executes 0
                    val game = plugin.games ?: return@executes unavailable(player)
                    game.flee(player)
                    Command.SINGLE_SUCCESS
                }
            )
            .then(
                Commands.literal("status").executes { context ->
                    val player = context.source.sender as? Player ?: return@executes 0
                    val battle = BattleManager.battleByPlayer(player.uniqueId)
                    if (battle == null) {
                        player.sendMessage(Component.text("You are not in a battle.", NamedTextColor.RED))
                        return@executes 0
                    }
                    val actor = battle.participantOfPlayer(player.uniqueId) ?: return@executes 0
                    val active = actor.activePokemon.firstOrNull()?.battlePokemon
                    player.sendMessage(Component.text(
                        "Battle ${battle.battleId} • Turn ${battle.turn} • " +
                            (active?.let { "${it.name()} ${it.health}/${it.maxHealth}" } ?: "no active Pokémon"),
                        NamedTextColor.GOLD,
                    ))
                    Command.SINGLE_SUCCESS
                }
            )

    fun pokedexCommand(plugin: CobblemonPaperPlugin): LiteralArgumentBuilder<CommandSourceStack> =
        Commands.literal("pokedex")
            .requires { it.sender.hasPermission(Permissions.COMMAND_POKEMON) }
            .executes { context ->
                val player = context.source.sender as? Player ?: return@executes 0
                GameGuis.openPokedex(plugin, player)
                Command.SINGLE_SUCCESS
            }
            .then(
                Commands.literal("list").executes { context ->
                    val sender = context.source.sender
                    val player = sender as? Player
                    val session = if (player != null) {
                        PokemonCommands.requireLoadedSession(plugin, sender)
                    } else {
                        null
                    }
                    if (player == null) {
                        sender.sendMessage(Component.text("Only players can view their Pokédex.", NamedTextColor.RED))
                        return@executes 0
                    }
                    if (session == null) return@executes 0
                    val game = plugin.games ?: return@executes unavailable(sender)
                    sender.sendMessage(Component.text(
                        "Pokédex: caught ${session.caughtSpeciesCount()} species.",
                        NamedTextColor.GOLD,
                    ))
                    for (dex in game.pokedex.allDexes) {
                        val pokedex = session.pokedex
                        val seen = dex.entries.count { species -> pokedex.records().any { it.seen && it.key.species == species } }
                        val caught = dex.entries.count { species -> pokedex.records().any { it.caught && it.key.species == species } }
                        sender.sendMessage(Component.text(
                            "  ${dex.id.path}: seen $seen/${dex.entries.size}, caught $caught/${dex.entries.size}",
                            NamedTextColor.GRAY,
                        ))
                    }
                    Command.SINGLE_SUCCESS
                }
            )

    fun managementCommand(plugin: CobblemonPaperPlugin): LiteralArgumentBuilder<CommandSourceStack> =
        Commands.literal("cobblemon")
            .requires { it.sender.hasPermission(Permissions.COMMAND_POKEMON) }
            .then(
                Commands.literal("ability")
                    .then(
                        Commands.argument("slot", IntegerArgumentType.integer(1, 6))
                            .then(
                                Commands.argument("ability", StringArgumentType.word())
                                    .executes { context ->
                                        val player = context.source.sender as? Player ?: return@executes 0
                                        val session = PokemonCommands.requireLoadedSession(plugin, player) ?: return@executes 0
                                        val game = plugin.games ?: return@executes unavailable(player)
                                        val pokemon = session.stores?.party?.get(slot(context)) ?: return@executes emptySlot(player)
                                        if (game.setAbility(player, pokemon, StringArgumentType.getString(context, "ability"))) {
                                            save(plugin, session)
                                            Command.SINGLE_SUCCESS
                                        } else {
                                            0
                                        }
                                    }
                            )
                    )
            )
            .then(
                Commands.literal("feature")
                    .then(
                        Commands.argument("slot", IntegerArgumentType.integer(1, 6))
                            .then(
                                Commands.argument("feature", StringArgumentType.word())
                                    .then(
                                        Commands.argument("value", IntegerArgumentType.integer(0, 1_000_000))
                                            .executes { context ->
                                                val player = context.source.sender as? Player ?: return@executes 0
                                                val session = PokemonCommands.requireLoadedSession(plugin, player) ?: return@executes 0
                                                val game = plugin.games ?: return@executes unavailable(player)
                                                val pokemon = session.stores?.party?.get(slot(context)) ?: return@executes emptySlot(player)
                                                val feature = StringArgumentType.getString(context, "feature")
                                                val value = IntegerArgumentType.getInteger(context, "value")
                                                if (game.setFeature(player, pokemon, feature, value)) {
                                                    save(plugin, session)
                                                    Command.SINGLE_SUCCESS
                                                } else {
                                                    0
                                                }
                                            }
                                    )
                            )
                    )
            )
            .then(
                Commands.literal("move")
                    .then(
                        Commands.argument("slot", IntegerArgumentType.integer(1, 6))
                            .then(
                                Commands.argument("moveSlot", IntegerArgumentType.integer(1, 4))
                                    .then(
                                        Commands.argument("move", StringArgumentType.word())
                                            .executes { context ->
                                                val player = context.source.sender as? Player ?: return@executes 0
                                                val session = PokemonCommands.requireLoadedSession(plugin, player) ?: return@executes 0
                                                val game = plugin.games ?: return@executes unavailable(player)
                                                val pokemon = session.stores?.party?.get(slot(context)) ?: return@executes emptySlot(player)
                                                if (game.setMove(
                                                        player,
                                                        pokemon,
                                                        IntegerArgumentType.getInteger(context, "moveSlot"),
                                                        StringArgumentType.getString(context, "move"),
                                                    )
                                                ) {
                                                    save(plugin, session)
                                                    Command.SINGLE_SUCCESS
                                                } else {
                                                    0
                                                }
                                            }
                                    )
                            )
                    )
            )
            .then(
                Commands.literal("item")
                    .then(
                        Commands.argument("slot", IntegerArgumentType.integer(1, 6))
                            .then(
                                Commands.argument("item", StringArgumentType.word())
                                    .executes { context ->
                                        val player = context.source.sender as? Player ?: return@executes 0
                                        val session = PokemonCommands.requireLoadedSession(plugin, player) ?: return@executes 0
                                        val game = plugin.games ?: return@executes unavailable(player)
                                        val pokemon = session.stores?.party?.get(slot(context)) ?: return@executes emptySlot(player)
                                        if (game.setHeldItem(player, pokemon, StringArgumentType.getString(context, "item"))) {
                                            save(plugin, session)
                                            Command.SINGLE_SUCCESS
                                        } else {
                                            0
                                        }
                                    }
                            )
                    )
            )
            .then(
                Commands.literal("evolve")
                    .then(
                        Commands.argument("slot", IntegerArgumentType.integer(1, 6))
                            .executes { context ->
                                evolveCommand(plugin, context, null)
                            }
                            .then(
                                Commands.argument("evolution", StringArgumentType.word())
                                    .executes { context ->
                                        evolveCommand(plugin, context, StringArgumentType.getString(context, "evolution"))
                                    }
                            )
                    )
            )
            .then(
                Commands.literal("useitem")
                    .then(
                        Commands.argument("slot", IntegerArgumentType.integer(1, 6))
                            .then(
                                Commands.argument("item", StringArgumentType.word())
                                    .executes { context ->
                                        val player = context.source.sender as? Player ?: return@executes 0
                                        val session = PokemonCommands.requireLoadedSession(plugin, player) ?: return@executes 0
                                        val game = plugin.games ?: return@executes unavailable(player)
                                        val itemId = toShowdownId(StringArgumentType.getString(context, "item"))
                                        if (itemId.isBlank()) {
                                            player.sendMessage(Component.text("Unknown item.", NamedTextColor.RED))
                                            return@executes 0
                                        }
                                        val consumed = consumeMainHandHeldItem(plugin, player, itemId)
                                        val ok = game.tryEvolve(
                                            player,
                                            session,
                                            StoreType.PARTY,
                                            slot(context),
                                            null,
                                            Identifier.cobblemon(itemId),
                                        )
                                        if (!ok && consumed) {
                                            player.sendMessage(Component.text("The item had no effect.", NamedTextColor.YELLOW))
                                        }
                                        if (ok) save(plugin, session)
                                        if (ok) Command.SINGLE_SUCCESS else 0
                                    }
                            )
                    )
            )
            .then(
                Commands.literal("heal")
                    .then(
                        Commands.argument("slot", IntegerArgumentType.integer(1, 6))
                            .executes { context ->
                                val player = context.source.sender as? Player ?: return@executes 0
                                val session = PokemonCommands.requireLoadedSession(plugin, player) ?: return@executes 0
                                val pokemon = session.stores?.party?.get(slot(context)) ?: return@executes emptySlot(player)
                                pokemon.heal()
                                save(plugin, session)
                                player.sendMessage(Component.text("Healed ${pokemon.describe()}.", NamedTextColor.GREEN))
                                Command.SINGLE_SUCCESS
                            }
                    )
            )
            .then(
                Commands.literal("rename")
                    .then(
                        Commands.argument("slot", IntegerArgumentType.integer(1, 6))
                            .then(
                                Commands.argument("name", StringArgumentType.greedyString())
                                    .executes { context ->
                                        val player = context.source.sender as? Player ?: return@executes 0
                                        val session = PokemonCommands.requireLoadedSession(plugin, player) ?: return@executes 0
                                        val pokemon = session.stores?.party?.get(slot(context)) ?: return@executes emptySlot(player)
                                        val name = StringArgumentType.getString(context, "name").trim()
                                        if (name.isBlank() || name.equals("clear", true)) {
                                            pokemon.nickname = null
                                        } else {
                                            pokemon.nickname = name.take(32)
                                        }
                                        save(plugin, session)
                                        player.sendMessage(Component.text("Renamed to ${pokemon.describe()}.", NamedTextColor.GREEN))
                                        Command.SINGLE_SUCCESS
                                    }
                            )
                    )
            )
            .then(
                Commands.literal("breed")
                    .then(
                        Commands.argument("slotA", IntegerArgumentType.integer(1, 6))
                            .then(
                                Commands.argument("slotB", IntegerArgumentType.integer(1, 6))
                                    .executes { context ->
                                        val player = context.source.sender as? Player ?: return@executes 0
                                        val session = PokemonCommands.requireLoadedSession(plugin, player) ?: return@executes 0
                                        val game = plugin.game ?: return@executes unavailable(player)
                                        val slotA = IntegerArgumentType.getInteger(context, "slotA") - 1
                                        val slotB = IntegerArgumentType.getInteger(context, "slotB") - 1
                                        if (slotA == slotB) {
                                            player.sendMessage(Component.text(
                                                "Choose two different party slots.",
                                                NamedTextColor.RED,
                                            ))
                                            return@executes 0
                                        }
                                        val egg = game.breed(session, slotA, slotB)
                                        if (egg == null) {
                                            player.sendMessage(Component.text(
                                                "Those Pokémon cannot breed.",
                                                NamedTextColor.RED,
                                            ))
                                            return@executes 0
                                        }
                                        val item = PokemonEggItems.create(plugin, egg)
                                        if (item == null) {
                                            player.sendMessage(Component.text(
                                                "Pokémon eggs are not available yet.",
                                                NamedTextColor.RED,
                                            ))
                                            return@executes 0
                                        }
                                        give(player, item)
                                        player.sendMessage(Component.text(
                                            "Received a ${egg.pokemon.species.name} Egg " +
                                                "(${egg.steps} steps to hatch).",
                                            NamedTextColor.GREEN,
                                        ))
                                        Command.SINGLE_SUCCESS
                                    }
                            )
                    )
            )
            .then(
                Commands.literal("tm")
                    .then(
                        Commands.argument("slot", IntegerArgumentType.integer(1, 6))
                            .then(
                                Commands.argument("move", StringArgumentType.word())
                                    .executes { context ->
                                        val player = context.source.sender as? Player ?: return@executes 0
                                        val session = PokemonCommands.requireLoadedSession(plugin, player) ?: return@executes 0
                                        val pokemon = session.stores?.party?.get(slot(context)) ?: return@executes emptySlot(player)
                                        val move = toShowdownId(StringArgumentType.getString(context, "move"))
                                        val expected = "tm:$move"
                                        if (GameItemStacks.identify(plugin, player.inventory.itemInMainHand) != expected) {
                                            player.sendMessage(Component.text(
                                                "Hold the ${GameItemStacks.displayName(expected)} in your main hand.",
                                                NamedTextColor.RED,
                                            ))
                                            return@executes 0
                                        }
                                        val outcome = GameItems.useTechnicalMachine(pokemon, move)
                                        if (!outcome.applied) {
                                            player.sendMessage(Component.text(outcome.message, NamedTextColor.RED))
                                            return@executes 0
                                        }
                                        if (player.gameMode != GameMode.CREATIVE) consumeMainHand(player, 1)
                                        save(plugin, session)
                                        com.cobblemon.paper.plugin.audio.CobblemonSounds.play(player, "item.tm.use", 0.6F)
                                        player.sendMessage(Component.text(outcome.message, NamedTextColor.GREEN))
                                        Command.SINGLE_SUCCESS
                                    }
                            )
                    )
            )
            .then(
                Commands.literal("usegameitem")
                    .then(
                        Commands.argument("slot", IntegerArgumentType.integer(1, 6))
                            .then(
                                Commands.argument("item", StringArgumentType.word())
                                    .executes { context -> useGameItemCommand(plugin, context, null) }
                                    .then(
                                        Commands.argument("move", StringArgumentType.word())
                                            .executes { context ->
                                                useGameItemCommand(
                                                    plugin,
                                                    context,
                                                    StringArgumentType.getString(context, "move"),
                                                )
                                            }
                                    )
                            )
                    )
            )
            .then(
                Commands.literal("useberry")
                    .then(
                        Commands.argument("slot", IntegerArgumentType.integer(1, 6))
                            .then(
                                Commands.argument("berry", StringArgumentType.word())
                                    .executes { context ->
                                        val player = context.source.sender as? Player ?: return@executes 0
                                        val session = PokemonCommands.requireLoadedSession(plugin, player) ?: return@executes 0
                                        val pokemon = session.stores?.party?.get(slot(context)) ?: return@executes emptySlot(player)
                                        val raw = StringArgumentType.getString(context, "berry")
                                        val normalized = GameItemStacks.normalize(raw)
                                        if (GameItems.berries.get(normalized) == null) {
                                            player.sendMessage(Component.text("Unknown berry '$raw'.", NamedTextColor.RED))
                                            return@executes 0
                                        }
                                        if (GameItemStacks.identify(plugin, player.inventory.itemInMainHand) != normalized) {
                                            player.sendMessage(Component.text(
                                                "Hold ${GameItemStacks.displayName(normalized)} in your main hand.",
                                                NamedTextColor.RED,
                                            ))
                                            return@executes 0
                                        }
                                        val outcome = GameItems.useBerry(pokemon, normalized)
                                        if (!outcome.applied) {
                                            player.sendMessage(Component.text(outcome.message, NamedTextColor.RED))
                                            return@executes 0
                                        }
                                        if (player.gameMode != GameMode.CREATIVE) consumeMainHand(player, 1)
                                        save(plugin, session)
                                        player.sendMessage(Component.text(outcome.message, NamedTextColor.GREEN))
                                        Command.SINGLE_SUCCESS
                                    }
                            )
                    )
            )
            .then(
                Commands.literal("fossil")
                    .executes { context ->
                        val player = context.source.sender as? Player ?: return@executes 0
                        val session = PokemonCommands.requireLoadedSession(plugin, player) ?: return@executes 0
                        val species = plugin.species ?: return@executes unavailable(player)
                        val main = GameItemStacks.identify(plugin, player.inventory.itemInMainHand)
                        val off = GameItemStacks.identify(plugin, player.inventory.itemInOffHand)
                        val usedMain = main != null && GameItems.fossils.forItem(main).isNotEmpty()
                        val usedOff = off != null && GameItems.fossils.forItem(off).isNotEmpty()
                        val items = buildList {
                            if (usedMain) add(main!!)
                            if (usedOff) add(off!!)
                        }
                        if (items.isEmpty()) {
                            player.sendMessage(Component.text(
                                "Hold fossil items in your main hand and off hand.",
                                NamedTextColor.RED,
                            ))
                            return@executes 0
                        }
                        val revived = GameItems.reviveFossil(items, species) ?: run {
                            player.sendMessage(Component.text(
                                "Those fossils do not form a known fossil Pokémon.",
                                NamedTextColor.RED,
                            ))
                            return@executes 0
                        }
                        revived.pokemon.originalTrainer = player.uniqueId.toString()
                        revived.pokemon.originalTrainerName = player.name
                        if (session.place(revived.pokemon) == null) {
                            player.sendMessage(Component.text(
                                "Your party and PC are full.",
                                NamedTextColor.RED,
                            ))
                            return@executes 0
                        }
                        session.markSeen(revived.pokemon)
                        session.markCaught(revived.pokemon)
                        if (player.gameMode != GameMode.CREATIVE) {
                            if (usedMain) consumeMainHand(player, 1)
                            if (usedOff) consumeOffHand(player, 1)
                        }
                        save(plugin, session)
                        player.sendMessage(Component.text(
                            "Revived ${revived.pokemon.describe()} from ${revived.fossil.id.path}!",
                            NamedTextColor.GREEN,
                        ))
                        Command.SINGLE_SUCCESS
                    }
            )
            .then(
                Commands.literal("fish")
                    .executes { context -> fishCommand(plugin, context, 0) }
                    .then(
                        Commands.argument("lure", IntegerArgumentType.integer(0, 5))
                            .executes { context ->
                                fishCommand(
                                    plugin,
                                    context,
                                    IntegerArgumentType.getInteger(context, "lure"),
                                )
                            }
                    )
            )
            .then(
                Commands.literal("resourcepack")
                    .requires { it.sender.hasPermission(Permissions.COMMAND_ADMIN) }
                    .executes { context ->
                        val sender = context.source.sender
                        val host = plugin.resourcePackHost
                        if (host == null) {
                            sender.sendMessage(Component.text(
                                "The resource pack builder is not available.",
                                NamedTextColor.RED,
                            ))
                            return@executes 0
                        }
                        sender.sendMessage(Component.text(
                            "Generating the resource pack in the background...",
                            NamedTextColor.GRAY,
                        ))
                        val accepted = host.regenerate { pack, error ->
                            plugin.runMain {
                                if (error != null) {
                                    sender.sendMessage(Component.text(
                                        "Could not generate the resource pack: " +
                                            (error.message ?: error.javaClass.simpleName),
                                        NamedTextColor.RED,
                                    ))
                                } else if (pack != null) {
                                    sender.sendMessage(Component.text(
                                        "Generated ${pack.path} with ${pack.fileCount} files for ${pack.items.size} items. " +
                                            "SHA1 ${pack.sha1}",
                                        NamedTextColor.GREEN,
                                    ))
                                    sender.sendMessage(Component.text(
                                        "Host the ZIP and set its URL and SHA1 in config.yml resourcePack settings, " +
                                            "or set resourcePack.host.enabled: true to serve it from the built-in HTTP host.",
                                        NamedTextColor.GRAY,
                                    ))
                                }
                            }
                        }
                        if (!accepted) {
                            sender.sendMessage(Component.text(
                                "Resource pack generation is already running; try again when it finishes.",
                                NamedTextColor.YELLOW,
                            ))
                        }
                        Command.SINGLE_SUCCESS
                    }
            )
            .then(
                Commands.literal("givegameitem")
                    .requires { it.sender.hasPermission(Permissions.COMMAND_ADMIN) }
                    .then(
                        Commands.argument("player", StringArgumentType.word())
                            .then(
                                Commands.argument("item", StringArgumentType.word())
                                    .executes { context -> giveGameItem(plugin, context, 1) }
                                    .then(
                                        Commands.argument("count", IntegerArgumentType.integer(1, 64))
                                            .executes { context ->
                                                giveGameItem(
                                                    plugin,
                                                    context,
                                                    IntegerArgumentType.getInteger(context, "count"),
                                                )
                                            }
                                    )
                            )
                    )
            )
            .then(
                Commands.literal("trainer")
                    .then(
                        Commands.argument("npc", StringArgumentType.word())
                            .executes { context ->
                                trainerBattleCommand(plugin, context, BattleFormat.GEN_9_SINGLES)
                            }
                            .then(
                                Commands.literal("doubles").executes { context ->
                                    trainerBattleCommand(plugin, context, BattleFormat.GEN_9_DOUBLES)
                                }
                            )
                    )
            )
            .then(
                Commands.literal("trade")
                    .then(
                        Commands.argument("player", StringArgumentType.word())
                            .then(
                                Commands.argument("yourSlot", IntegerArgumentType.integer(1, 6))
                                    .then(
                                        Commands.argument("theirSlot", IntegerArgumentType.integer(1, 6))
                                            .executes { context ->
                                                val player = context.source.sender as? Player ?: return@executes 0
                                                val name = StringArgumentType.getString(context, "player")
                                                val target = Bukkit.getOnlinePlayers().firstOrNull {
                                                    it.name.equals(name, ignoreCase = true)
                                                }
                                                if (target == null) {
                                                    player.sendMessage(Component.text("Player '$name' is not online.", NamedTextColor.RED))
                                                    return@executes 0
                                                }
                                                if (target === player) {
                                                    player.sendMessage(Component.text("You cannot trade with yourself.", NamedTextColor.RED))
                                                    return@executes 0
                                                }
                                                val game = plugin.games ?: return@executes unavailable(player)
                                                if (!game.isBattleReady) return@executes unavailable(player)
                                                if (BattleManager.battleByPlayer(player.uniqueId) != null ||
                                                    BattleManager.battleByPlayer(target.uniqueId) != null
                                                ) {
                                                    player.sendMessage(Component.text("Both players must be outside battles.", NamedTextColor.RED))
                                                    return@executes 0
                                                }
                                                val session = PokemonCommands.requireLoadedSession(plugin, player) ?: return@executes 0
                                                val targetSession = plugin.sessions?.session(target.uniqueId) ?: return@executes 0
                                                if (targetSession.stores == null) {
                                                    player.sendMessage(Component.text("${target.name}'s data is still loading.", NamedTextColor.YELLOW))
                                                    return@executes 0
                                                }
                                                if (game.tradePartySlot(
                                                        player,
                                                        session,
                                                        IntegerArgumentType.getInteger(context, "yourSlot") - 1,
                                                        target,
                                                        targetSession,
                                                        IntegerArgumentType.getInteger(context, "theirSlot") - 1,
                                                    )
                                                ) Command.SINGLE_SUCCESS else 0
                                            }
                                    )
                            )
                    )
            )
            .then(
                Commands.literal("battle")
                    .then(
                        Commands.argument("player", StringArgumentType.word())
                            .executes { context ->
                                val player = context.source.sender as? Player ?: return@executes 0
                                val name = StringArgumentType.getString(context, "player")
                                val target = Bukkit.getOnlinePlayers().firstOrNull {
                                    it.name.equals(name, ignoreCase = true)
                                }
                                if (target == null || target === player) {
                                    player.sendMessage(Component.text("Choose another online player.", NamedTextColor.RED))
                                    return@executes 0
                                }
                                val game = plugin.games ?: return@executes unavailable(player)
                                if (!game.isBattleReady) return@executes unavailable(player)
                                if (game.startPvpBattle(player, target) != null) Command.SINGLE_SUCCESS else 0
                            }
                    )
            )
            .then(
                Commands.literal("ball")
                    .then(
                        Commands.argument("ball", StringArgumentType.word())
                            .executes { context ->
                                giveBall(
                                    plugin,
                                    context.source.sender,
                                    context.source.sender as? Player,
                                    StringArgumentType.getString(context, "ball"),
                                    1,
                                )
                            }
                            .then(
                                Commands.argument("count", IntegerArgumentType.integer(1, 64))
                                    .executes { context ->
                                        giveBall(
                                            plugin,
                                            context.source.sender,
                                            context.source.sender as? Player,
                                            StringArgumentType.getString(context, "ball"),
                                            IntegerArgumentType.getInteger(context, "count"),
                                        )
                                    }
                            )
                    )
            )
            .then(
                Commands.literal("giveball")
                    .requires { it.sender.hasPermission(Permissions.COMMAND_ADMIN) }
                    .then(
                        Commands.argument("player", StringArgumentType.word())
                            .then(
                                Commands.argument("ball", StringArgumentType.word())
                                    .executes { context ->
                                        val target = online(context.source.sender, StringArgumentType.getString(context, "player"))
                                            ?: return@executes 0
                                        giveBall(
                                            plugin,
                                            context.source.sender,
                                            target,
                                            StringArgumentType.getString(context, "ball"),
                                            1,
                                        )
                                    }
                                    .then(
                                        Commands.argument("count", IntegerArgumentType.integer(1, 64))
                                            .executes { context ->
                                                val target = online(context.source.sender, StringArgumentType.getString(context, "player"))
                                                    ?: return@executes 0
                                                giveBall(
                                                    plugin,
                                                    context.source.sender,
                                                    target,
                                                    StringArgumentType.getString(context, "ball"),
                                                    IntegerArgumentType.getInteger(context, "count"),
                                                )
                                            }
                                    )
                            )
                    )
            )
            .then(
                Commands.literal("giveitem")
                    .requires { it.sender.hasPermission(Permissions.COMMAND_ADMIN) }
                    .then(
                        Commands.argument("player", StringArgumentType.word())
                            .then(
                                Commands.argument("item", StringArgumentType.word())
                                    .executes { context ->
                                        val sender = context.source.sender
                                        val target = online(sender, StringArgumentType.getString(context, "player")) ?: return@executes 0
                                        val item = PokeballItems.createHeldItem(plugin, StringArgumentType.getString(context, "item"))
                                        if (item == null) {
                                            sender.sendMessage(Component.text("Unknown held item.", NamedTextColor.RED))
                                            return@executes 0
                                        }
                                        give(target, item)
                                        sender.sendMessage(Component.text("Gave ${item.itemMeta?.displayName() ?: "item"} to ${target.name}.", NamedTextColor.GREEN))
                                        Command.SINGLE_SUCCESS
                                    }
                            )
                    )
            )
            .then(
                Commands.literal("box")
                    .then(
                        Commands.argument("box", IntegerArgumentType.integer(1, 30))
                            .then(
                                Commands.literal("wallpaper")
                                    .then(
                                        Commands.argument("wallpaper", StringArgumentType.word())
                                            .executes { context ->
                                                val player = context.source.sender as? Player ?: return@executes 0
                                                val session = PokemonCommands.requireLoadedSession(plugin, player) ?: return@executes 0
                                                val index = IntegerArgumentType.getInteger(context, "box") - 1
                                                val wallpaper = StringArgumentType.getString(context, "wallpaper")
                                                val changed = try {
                                                    session.updateBoxes { it.withWallpaper(index, wallpaper) }
                                                } catch (e: IllegalArgumentException) {
                                                    player.sendMessage(Component.text(e.message ?: "Invalid wallpaper.", NamedTextColor.RED))
                                                    return@executes 0
                                                }
                                                if (!changed) {
                                                    player.sendMessage(Component.text("The wallpaper is already set.", NamedTextColor.YELLOW))
                                                } else {
                                                    save(plugin, session)
                                                    player.sendMessage(Component.text("Box ${index + 1} wallpaper set to $wallpaper.", NamedTextColor.GREEN))
                                                }
                                                Command.SINGLE_SUCCESS
                                            }
                                    )
                            )
                            .then(
                                Commands.argument("name", StringArgumentType.greedyString())
                                    .executes { context ->
                                        val player = context.source.sender as? Player ?: return@executes 0
                                        val session = PokemonCommands.requireLoadedSession(plugin, player) ?: return@executes 0
                                        val index = IntegerArgumentType.getInteger(context, "box") - 1
                                        val name = StringArgumentType.getString(context, "name")
                                        val changed = try {
                                            session.updateBoxes { it.withName(index, name) }
                                        } catch (e: IllegalArgumentException) {
                                            player.sendMessage(Component.text(e.message ?: "Invalid box name.", NamedTextColor.RED))
                                            return@executes 0
                                        }
                                        if (changed) {
                                            save(plugin, session)
                                            player.sendMessage(Component.text("Box ${index + 1} renamed to '${name.trim()}'.", NamedTextColor.GREEN))
                                        }
                                        Command.SINGLE_SUCCESS
                                    }
                            )
                    )
            )
            .then(
                Commands.literal("giveblock")
                    .requires { it.sender.hasPermission(Permissions.COMMAND_POKEMON) }
                    .then(
                        Commands.argument("block", StringArgumentType.word())
                            .suggests { _, builder ->
                                val prefix = builder.remaining.lowercase()
                                com.cobblemon.paper.plugin.blocks.WorldBlockService.DEFINITIONS.keys
                                    .filter { it.startsWith(prefix) }
                                    .sorted()
                                    .forEach { builder.suggest(it) }
                                java.util.concurrent.CompletableFuture.completedFuture(builder.build())
                            }
                            .executes { context -> giveBlockCommand(plugin, context, 1) }
                            .then(
                                Commands.argument("count", IntegerArgumentType.integer(1, 64))
                                    .executes { context ->
                                        giveBlockCommand(
                                            plugin, context,
                                            IntegerArgumentType.getInteger(context, "count"),
                                        )
                                    }
                            )
                    )
            )
            .then(
                Commands.literal("tmmachine")
                    .requires { it.sender.hasPermission(Permissions.COMMAND_POKEMON) }
                    .executes { context ->
                        val player = context.source.sender as? Player ?: return@executes 0
                        val game = plugin.games ?: return@executes unavailable(player)
                        GameGuis.openTmMachine(plugin, player, 0)
                        Command.SINGLE_SUCCESS
                    }
            )
            .then(
                Commands.literal("cook")
                    .requires { it.sender.hasPermission(Permissions.COMMAND_POKEMON) }
                    .then(
                        Commands.argument("recipe", StringArgumentType.word())
                            .suggests { _, builder ->
                                val game = plugin.games
                                if (game != null) {
                                    val prefix = builder.remaining.lowercase()
                                    game.cooking.recipes.map { it.id }
                                        .filter { it.lowercase().startsWith(prefix) }
                                        .sorted()
                                        .take(50)
                                        .forEach { builder.suggest(it) }
                                }
                                java.util.concurrent.CompletableFuture.completedFuture(builder.build())
                            }
                            .executes { context -> cookCommand(plugin, context, null) }
                            .then(
                                Commands.argument("seasonings", StringArgumentType.greedyString())
                                    .executes { context ->
                                        cookCommand(plugin, context, StringArgumentType.getString(context, "seasonings"))
                                    }
                            )
                    )
            )
            .then(
                Commands.literal("usecooked")
                    .requires { it.sender.hasPermission(Permissions.COMMAND_POKEMON) }
                    .then(
                        Commands.argument("slot", IntegerArgumentType.integer(1, 6))
                            .executes { context ->
                                val player = context.source.sender as? Player ?: return@executes 0
                                com.cobblemon.paper.plugin.blocks.CampfirePotService.applyCooked(
                                    plugin, player, IntegerArgumentType.getInteger(context, "slot") - 1,
                                )
                                Command.SINGLE_SUCCESS
                            }
                    )
            )
            .then(
                Commands.literal("ride")
                    .requires { it.sender.hasPermission(Permissions.COMMAND_POKEMON) }
                    .then(
                        Commands.argument("slot", IntegerArgumentType.integer(1, 6))
                            .executes { context ->
                                val player = context.source.sender as? Player ?: return@executes 0
                                val service = plugin.riding ?: return@executes unavailable(player)
                                if (!plugin.isEngineReady) return@executes unavailable(player)
                                if (service.ride(player, IntegerArgumentType.getInteger(context, "slot"))) {
                                    Command.SINGLE_SUCCESS
                                } else {
                                    0
                                }
                            }
                    )
            )
            .then(
                Commands.literal("dismount")
                    .requires { it.sender.hasPermission(Permissions.COMMAND_POKEMON) }
                    .executes { context ->
                        val player = context.source.sender as? Player ?: return@executes 0
                        val service = plugin.riding ?: return@executes unavailable(player)
                        if (service.dismount(player)) Command.SINGLE_SUCCESS else 0
                    }
            )
            .then(
                Commands.literal("send")
                    .requires { it.sender.hasPermission(Permissions.COMMAND_POKEMON) }
                    .then(
                        Commands.argument("slot", IntegerArgumentType.integer(1, 6))
                            .executes { context ->
                                val player = context.source.sender as? Player ?: return@executes 0
                                val service = plugin.followers ?: return@executes unavailable(player)
                                if (service.release(player, IntegerArgumentType.getInteger(context, "slot"))) {
                                    Command.SINGLE_SUCCESS
                                } else {
                                    0
                                }
                            }
                    )
            )
            .then(
                Commands.literal("recall")
                    .requires { it.sender.hasPermission(Permissions.COMMAND_POKEMON) }
                    .executes { context ->
                        val player = context.source.sender as? Player ?: return@executes 0
                        val service = plugin.followers ?: return@executes unavailable(player)
                        if (service.recall(player)) Command.SINGLE_SUCCESS else 0
                    }
            )
            .then(
                Commands.literal("npc")
                    .requires { it.sender.hasPermission(Permissions.COMMAND_POKEMON) }
                    .then(
                        Commands.literal("spawn")
                            .then(
                                Commands.argument("npc", StringArgumentType.word())
                                    .suggests { _, builder ->
                                        val game = plugin.games
                                        if (game != null) {
                                            val prefix = builder.remaining.lowercase()
                                            game.npcs.all().map { it.id.path }
                                                .filter { it.startsWith(prefix) }
                                                .sorted()
                                                .forEach { builder.suggest(it) }
                                        }
                                        java.util.concurrent.CompletableFuture.completedFuture(builder.build())
                                    }
                                    .executes { context ->
                                        val player = context.source.sender as? Player ?: return@executes 0
                                        val service = plugin.worldNpcs ?: return@executes unavailable(player)
                                        if (!plugin.isEngineReady) return@executes unavailable(player)
                                        val placement = service.spawnAt(
                                            player, StringArgumentType.getString(context, "npc"),
                                        ) ?: return@executes 0
                                        Command.SINGLE_SUCCESS
                                    }
                            )
                    )
                    .then(
                        Commands.literal("list")
                            .executes { context ->
                                val sender = context.source.sender
                                val service = plugin.worldNpcs ?: return@executes unavailable(sender)
                                val placements = service.all()
                                if (placements.isEmpty()) {
                                    sender.sendMessage(Component.text(
                                        "No world trainers are spawned.", NamedTextColor.GRAY,
                                    ))
                                } else {
                                    for (placement in placements) {
                                        sender.sendMessage(Component.text(
                                            "${placement.id} ${placement.npcId} ${placement.name} @ " +
                                                "${placement.world} ${"%.1f".format(placement.x)}, " +
                                                "${"%.1f".format(placement.y)}, ${"%.1f".format(placement.z)}",
                                            NamedTextColor.GRAY,
                                        ))
                                    }
                                }
                                Command.SINGLE_SUCCESS
                            }
                    )
                    .then(
                        Commands.literal("remove")
                            .then(
                                Commands.argument("trainer", StringArgumentType.greedyString())
                                    .executes { context ->
                                        val player = context.source.sender as? Player ?: return@executes 0
                                        val service = plugin.worldNpcs ?: return@executes unavailable(player)
                                        if (service.remove(
                                                player, StringArgumentType.getString(context, "trainer"),
                                            )
                                        ) Command.SINGLE_SUCCESS else 0
                                    }
                            )
                    )
            )
            .then(
                Commands.literal("migrate")
                    .requires { it.sender.hasPermission(Permissions.COMMAND_ADMIN) }
                    .then(
                        Commands.literal("world")
                            .then(
                                Commands.argument("directory", StringArgumentType.greedyString())
                                    .executes { context ->
                                        val sender = context.source.sender
                                        val service = plugin.migration ?: return@executes unavailable(sender)
                                        val raw = StringArgumentType.getString(context, "directory").trim()
                                        val path = try {
                                            java.nio.file.Paths.get(raw)
                                        } catch (e: RuntimeException) {
                                            sender.sendMessage(Component.text(
                                                "Invalid directory '$raw': ${e.message}", NamedTextColor.RED,
                                            ))
                                            return@executes 0
                                        }
                                        sender.sendMessage(Component.text(
                                            "Migrating old world data from $path...", NamedTextColor.GRAY,
                                        ))
                                        service.migrateWorld(path) { result ->
                                            sender.sendMessage(Component.text(
                                                result.summary(),
                                                if (result.errors.isEmpty()) NamedTextColor.GREEN else NamedTextColor.YELLOW,
                                            ))
                                            for (error in result.errors.take(5)) {
                                                sender.sendMessage(Component.text("  $error", NamedTextColor.GRAY))
                                            }
                                        }
                                        Command.SINGLE_SUCCESS
                                    }
                            )
                    )
                    .then(
                        Commands.literal("db")
                            .then(
                                Commands.argument("player", StringArgumentType.word())
                                    .then(
                                        Commands.argument("path", StringArgumentType.greedyString())
                                            .executes { context -> migrateCommand(plugin, context, mongo = true) }
                                    )
                            )
                    )
                    .then(
                        Commands.literal("file")
                            .then(
                                Commands.argument("player", StringArgumentType.word())
                                    .then(
                                        Commands.argument("path", StringArgumentType.greedyString())
                                            .executes { context -> migrateCommand(plugin, context, mongo = false) }
                                    )
                            )
                    )
            )

    private fun migrateCommand(
        plugin: CobblemonPaperPlugin,
        context: com.mojang.brigadier.context.CommandContext<CommandSourceStack>,
        mongo: Boolean,
    ): Int {
        val sender = context.source.sender
        val service = plugin.migration ?: return unavailable(sender)
        val input = StringArgumentType.getString(context, "player")
        val player = service.resolvePlayer(input) ?: run {
            sender.sendMessage(Component.text("Unknown player '$input'.", NamedTextColor.RED))
            return 0
        }
        val raw = StringArgumentType.getString(context, "path").trim()
        val path = try {
            java.nio.file.Paths.get(raw)
        } catch (e: RuntimeException) {
            sender.sendMessage(Component.text("Invalid path '$raw': ${e.message}", NamedTextColor.RED))
            return 0
        }
        sender.sendMessage(Component.text(
            "Migrating ${if (mongo) "old MongoDB export" else "old Pokémon file"} from $path for $input...",
            NamedTextColor.GRAY,
        ))
        val callback: (com.cobblemon.paper.plugin.migration.LegacyMigrationService.Result) -> Unit = { result ->
            sender.sendMessage(Component.text(
                result.summary(),
                if (result.errors.isEmpty()) NamedTextColor.GREEN else NamedTextColor.YELLOW,
            ))
            for (error in result.errors.take(5)) {
                sender.sendMessage(Component.text("  $error", NamedTextColor.GRAY))
            }
        }
        if (mongo) {
            service.migrateDatabase(path, player, callback)
        } else {
            service.migrateFile(path, player, mongo = false, callback = callback)
        }
        return Command.SINGLE_SUCCESS
    }

    private fun trainerBattleCommand(
        plugin: CobblemonPaperPlugin,
        context: com.mojang.brigadier.context.CommandContext<CommandSourceStack>,
        format: BattleFormat,
    ): Int {
        val player = context.source.sender as? Player ?: return 0
        val game = plugin.games ?: return unavailable(player)
        val npcId = StringArgumentType.getString(context, "npc")
        val npc = game.npcs.get(npcId)
        if (npc == null) {
            player.sendMessage(Component.text("Unknown trainer '$npcId'.", NamedTextColor.RED))
            return 0
        }
        if (!npc.canChallenge) {
            player.sendMessage(Component.text(
                "${npc.displayName} cannot be challenged.",
                NamedTextColor.YELLOW,
            ))
            return 0
        }
        val party = npc.buildParty(game.species, Random.Default)
        if (party.isEmpty()) {
            player.sendMessage(Component.text(
                "${npc.displayName} has no Pokémon to battle with.",
                NamedTextColor.RED,
            ))
            return 0
        }
        val name = npc.names.firstOrNull() ?: npc.displayName
        if (game.startTrainerBattle(player, name, party, format) == null) return 0
        val suffix = if (format.battleType.slotsPerActor > 1) " in a doubles battle" else ""
        player.sendMessage(Component.text(
            "Trainer $name challenged you with ${party.size} Pokémon$suffix!",
            NamedTextColor.GOLD,
        ))
        return Command.SINGLE_SUCCESS
    }

    private fun giveBlockCommand(
        plugin: CobblemonPaperPlugin,
        context: com.mojang.brigadier.context.CommandContext<CommandSourceStack>,
        count: Int,
    ): Int {
        val player = context.source.sender as? Player ?: return 0
        val raw = StringArgumentType.getString(context, "block")
        val definition = com.cobblemon.paper.plugin.blocks.WorldBlockService.definition(raw)
        if (definition == null) {
            player.sendMessage(Component.text(
                "Unknown block '$raw'. Available: " +
                    com.cobblemon.paper.plugin.blocks.WorldBlockService.DEFINITIONS.keys.joinToString(", "),
                NamedTextColor.RED,
            ))
            return 0
        }
        val item = com.cobblemon.paper.plugin.blocks.WorldBlockService.createBlockItem(plugin, definition.id, count)
        if (item == null) {
            player.sendMessage(Component.text("Could not create the block item.", NamedTextColor.RED))
            return 0
        }
        give(player, item)
        player.sendMessage(Component.text(
            "Gave $count ${definition.displayName} (${definition.id}).", NamedTextColor.GREEN,
        ))
        return Command.SINGLE_SUCCESS
    }

    private fun cookCommand(
        plugin: CobblemonPaperPlugin,
        context: com.mojang.brigadier.context.CommandContext<CommandSourceStack>,
        seasonings: String?,
    ): Int {
        val player = context.source.sender as? Player ?: return 0
        val game = plugin.games ?: return unavailable(player)
        val recipeId = StringArgumentType.getString(context, "recipe")
        val recipe = game.cooking.recipe(recipeId) ?: run {
            player.sendMessage(Component.text(
                "Unknown campfire pot recipe '$recipeId'.", NamedTextColor.RED,
            ))
            return 0
        }
        val seasoningItems = mutableListOf<String>()
        seasonings?.split(' ', ',')?.map { it.trim() }?.filter { it.isNotEmpty() }?.forEach { raw ->
            if (raw.equals("none", ignoreCase = true)) return@forEach
            val definition = game.cooking.seasoningFor(raw) ?: run {
                player.sendMessage(Component.text("Unknown seasoning '$raw'.", NamedTextColor.RED))
                return 0
            }
            seasoningItems.add(definition.ingredient)
        }
        val cooked = game.cooking.cook(recipe, seasoningItems)
        val item = com.cobblemon.paper.plugin.blocks.CampfirePotService.createCookedItem(plugin, cooked) ?: run {
            player.sendMessage(Component.text("Could not create the cooked item.", NamedTextColor.RED))
            return 0
        }
        give(player, item)
        player.sendMessage(Component.text(
            com.cobblemon.paper.plugin.blocks.CampfirePotService.cookedMessage(plugin, cooked),
            NamedTextColor.GREEN,
        ))
        return Command.SINGLE_SUCCESS
    }

    private fun useGameItemCommand(
        plugin: CobblemonPaperPlugin,
        context: com.mojang.brigadier.context.CommandContext<CommandSourceStack>,
        move: String?,
    ): Int {
        val player = context.source.sender as? Player ?: return 0
        val session = PokemonCommands.requireLoadedSession(plugin, player) ?: return 0
        val pokemon = session.stores?.party?.get(slot(context)) ?: return emptySlot(player)
        val raw = StringArgumentType.getString(context, "item")
        val normalized = GameItemStacks.normalize(raw)
        if (GameItemStacks.identify(plugin, player.inventory.itemInMainHand) != normalized) {
            player.sendMessage(Component.text(
                "Hold ${GameItemStacks.displayName(normalized)} in your main hand.",
                NamedTextColor.RED,
            ))
            return 0
        }
        val outcome = when {
            normalized.startsWith("tm:") ->
                GameItems.useTechnicalMachine(pokemon, normalized.substringAfter(':'))
            GameItems.berries.get(normalized) != null ->
                GameItems.useBerry(pokemon, normalized)
            else ->
                GameItems.useItem(normalized, pokemon, move?.let(::toShowdownId))
        }
        if (!outcome.applied) {
            player.sendMessage(Component.text(outcome.message, NamedTextColor.RED))
            return 0
        }
        if (player.gameMode != GameMode.CREATIVE) {
            consumeMainHand(player, 1)
            outcome.replacement?.let { replacement ->
                val item = if (replacement.path == "glass_bottle") {
                    ItemStack(Material.GLASS_BOTTLE)
                } else {
                    GameItemStacks.create(plugin, replacement.path)
                }
                if (item != null) give(player, item)
            }
        }
        save(plugin, session)
        player.sendMessage(Component.text(outcome.message, NamedTextColor.GREEN))
        return Command.SINGLE_SUCCESS
    }

    private fun fishCommand(
        plugin: CobblemonPaperPlugin,
        context: com.mojang.brigadier.context.CommandContext<CommandSourceStack>,
        lureLevel: Int,
    ): Int {
        val player = context.source.sender as? Player ?: return 0
        val game = plugin.games ?: return unavailable(player)
        val held = GameItemStacks.identify(plugin, player.inventory.itemInMainHand)
        val rod = held?.let { GameItems.pokeRods.get(it) }
        if (rod == null) {
            player.sendMessage(Component.text("Hold a Poké Rod in your main hand.", NamedTextColor.RED))
            return 0
        }
        val world = player.world
        val origin = if (player.isInWater) {
            player.location.clone()
        } else {
            player.location.clone().add(player.location.direction.clone().setY(0.0).normalize().multiply(3.0))
        }
        val block = origin.block
        val surfaceY = world.getHighestBlockYAt(origin.blockX, origin.blockZ)
        val surfaceBlock = world.getBlockAt(origin.blockX, surfaceY, origin.blockZ)
        val offhandRaw = GameItemStacks.identify(plugin, player.inventory.itemInOffHand)
        val offhandId = offhandRaw?.let { GameItemStacks.normalize(it) }
        val bait = offhandId
            ?.takeIf { it.contains("snack") || it.contains("bait") }
            ?.let { Identifier.cobblemon(it) }
        // Fishing spawns at the water surface above the targeted column, never at
        // the player's feet (which may be on the shore or inside the water).
        val spawnLocation = origin.clone().apply {
            x = blockX + 0.5
            z = blockZ + 0.5
            y = (surfaceY + 1).toDouble()
        }
        val base = SpawnContext(
            positionType = "fishing",
            biomeMatches = { spec -> game.matchesBiome(world.getBiome(origin), spec) },
            baseBlockMatches = { spec -> game.blockMatches(surfaceBlock.type, spec) },
            nearbyBlockMatches = { spec -> game.blockMatches(surfaceBlock.type, spec) },
            structureMatches = { spec -> game.structureMatches(world, origin, spec) },
            skyLight = surfaceBlock.lightFromSky.toInt(),
            blockLight = surfaceBlock.lightFromBlocks.toInt(),
            y = spawnLocation.blockY,
            depth = (world.seaLevel - spawnLocation.blockY).coerceAtLeast(0),
            timeOfDay = (world.time % 24000).toInt(),
            isRaining = world.hasStorm(),
            isThundering = world.isThundering(),
            isPokeSnack = offhandId?.contains("snack") == true,
            isFishing = true,
            dimension = game.dimensionOf(world),
            canSeeSky = true,
            lureLevel = lureLevel,
            bait = bait,
            fluidMatches = { spec ->
                val id = toShowdownId(spec)
                when {
                    id.contains("water") -> surfaceBlock.type == Material.WATER || player.isInWater
                    id.contains("lava") -> surfaceBlock.type == Material.LAVA
                    else -> false
                }
            },
            moonPhase = ((world.fullTime / 24000L) % 8L).toInt(),
            isSlimeChunk = origin.chunk.isSlimeChunk,
            x = origin.blockX,
            rodType = rod.id,
        )
        val pick = Fishing.choose(game.spawnRegistry, base, lureLevel)
        if (pick == null) {
            player.sendMessage(Component.text("No Pokémon are biting here.", NamedTextColor.YELLOW))
            return 0
        }
        val species = game.species.get(pick.entry.species) ?: return 0
        if (!game.spawnWildAt(species, pick.level, spawnLocation)) {
            player.sendMessage(Component.text("The Pokémon could not be spawned here.", NamedTextColor.RED))
            return 0
        }
        player.sendMessage(Component.text(
            "Something is biting! ${species.name} Lv.${pick.level} appeared (${rod.id.path}, lure $lureLevel).",
            NamedTextColor.AQUA,
        ))
        return Command.SINGLE_SUCCESS
    }

    private fun giveGameItem(
        plugin: CobblemonPaperPlugin,
        context: com.mojang.brigadier.context.CommandContext<CommandSourceStack>,
        count: Int,
    ): Int {
        val sender = context.source.sender
        val target = online(sender, StringArgumentType.getString(context, "player")) ?: return 0
        val raw = StringArgumentType.getString(context, "item")
        if (!GameItems.isKnownItem(raw)) {
            sender.sendMessage(Component.text("Unknown Cobblemon item '$raw'.", NamedTextColor.RED))
            return 0
        }
        val normalized = GameItemStacks.normalize(raw)
        val item = GameItemStacks.create(plugin, raw, count)
        if (item == null) {
            sender.sendMessage(Component.text("Unknown Cobblemon item '$raw'.", NamedTextColor.RED))
            return 0
        }
        give(target, item)
        sender.sendMessage(Component.text(
            "Gave $count ${GameItemStacks.displayName(normalized)} to ${target.name}.",
            NamedTextColor.GREEN,
        ))
        return Command.SINGLE_SUCCESS
    }

    private fun consumeMainHand(player: Player, count: Int) {
        val inventory = player.inventory
        val stack = inventory.itemInMainHand
        if (stack.amount <= count) {
            inventory.setItemInMainHand(ItemStack(Material.AIR))
        } else {
            stack.amount = stack.amount - count
            inventory.setItemInMainHand(stack)
        }
    }

    private fun consumeOffHand(player: Player, count: Int) {
        val inventory = player.inventory
        val stack = inventory.itemInOffHand
        if (stack.amount <= count) {
            inventory.setItemInOffHand(ItemStack(Material.AIR))
        } else {
            stack.amount = stack.amount - count
            inventory.setItemInOffHand(stack)
        }
    }

    private fun evolveCommand(
        plugin: CobblemonPaperPlugin,
        context: com.mojang.brigadier.context.CommandContext<CommandSourceStack>,
        evolutionId: String?,
    ): Int {
        val player = context.source.sender as? Player ?: return 0
        val session = PokemonCommands.requireLoadedSession(plugin, player) ?: return 0
        val game = plugin.games ?: return unavailable(player)
        val successful = game.tryEvolve(
            player,
            session,
            StoreType.PARTY,
            IntegerArgumentType.getInteger(context, "slot") - 1,
            evolutionId,
        )
        if (successful) save(plugin, session)
        return if (successful) Command.SINGLE_SUCCESS else 0
    }

    private fun giveBall(
        plugin: CobblemonPaperPlugin,
        sender: CommandSender,
        target: Player?,
        ballArgument: String,
        count: Int,
    ): Int {
        if (target == null) {
            sender.sendMessage(Component.text("Only players can receive Poké Balls.", NamedTextColor.RED))
            return 0
        }
        val ballId = PokeballItems.normalize(ballArgument)
        if (ballId == null) {
            sender.sendMessage(Component.text("Unknown Poké Ball '$ballArgument'.", NamedTextColor.RED))
            return 0
        }
        val item = PokeballItems.create(plugin, ballId, count)
        if (item == null) {
            sender.sendMessage(Component.text("Unknown Poké Ball '$ballArgument'.", NamedTextColor.RED))
            return 0
        }
        give(target, item)
        sender.sendMessage(Component.text(
            "Gave $count ${PokeballItems.BALLS.getValue(ballId)} to ${target.name}.",
            NamedTextColor.GREEN,
        ))
        return Command.SINGLE_SUCCESS
    }

    private fun slot(context: com.mojang.brigadier.context.CommandContext<CommandSourceStack>): Int =
        IntegerArgumentType.getInteger(context, "slot") - 1

    private fun save(plugin: CobblemonPaperPlugin, session: PlayerSession) {
        session.markDirty()
        plugin.sessions?.saveNow(session)
    }

    private fun consumeMainHandHeldItem(
        plugin: CobblemonPaperPlugin,
        player: Player,
        itemId: String,
    ): Boolean {
        val stack = player.inventory.itemInMainHand
        val held = PokeballItems.identifyHeldItem(plugin, stack) ?: return false
        if (toShowdownId(held) != itemId) return false
        if (stack.amount <= 1) {
            player.inventory.setItemInMainHand(ItemStack(Material.AIR))
        } else {
            stack.amount = stack.amount - 1
            player.inventory.setItemInMainHand(stack)
        }
        return true
    }

    private fun online(sender: CommandSender, name: String): Player? {
        val target = Bukkit.getOnlinePlayers().firstOrNull { it.name.equals(name, ignoreCase = true) }
        if (target == null) sender.sendMessage(Component.text("Player '$name' is not online.", NamedTextColor.RED))
        return target
    }

    private fun give(player: Player, item: ItemStack) {
        val leftover = player.inventory.addItem(item)
        for (stack in leftover.values) {
            player.world.dropItem(player.location, stack)
        }
    }

    private fun emptySlot(player: Player): Int {
        player.sendMessage(Component.text("That party slot is empty.", NamedTextColor.RED))
        return 0
    }

    private fun unavailable(sender: CommandSender): Int {
        sender.sendMessage(Component.text(
            "Cobblemon engine is not ready yet. Check the server log.",
            NamedTextColor.RED,
        ))
        return 0
    }
}

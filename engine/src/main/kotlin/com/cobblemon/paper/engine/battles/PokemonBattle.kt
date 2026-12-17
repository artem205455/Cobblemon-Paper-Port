/*
 * Copyright (C) 2023 Cobblemon Contributors
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 *
 * Server-side Showdown battle. Every turn, move, switch, state change and
 * result is produced by the real Showdown simulator; this class only routes
 * choices to it, interprets its protocol messages and mirrors the state back
 * onto the Cobblemon Pokémon model.
 */
package com.cobblemon.paper.engine.battles

import com.cobblemon.paper.engine.battles.showdown.ShowdownService
import com.cobblemon.paper.engine.core.Identifier
import com.cobblemon.paper.engine.item.HeldItemProvider
import com.cobblemon.paper.engine.moves.MoveTemplate
import com.cobblemon.paper.engine.moves.MoveTarget
import com.cobblemon.paper.engine.moves.Moves
import com.cobblemon.paper.engine.moves.toShowdownId
import com.cobblemon.paper.engine.pokemon.MoveSlot
import com.cobblemon.paper.engine.stats.Stats
import com.google.gson.JsonParser
import java.util.UUID
import java.util.logging.Level
import java.util.logging.Logger
import kotlin.random.Random

class PokemonBattle internal constructor(
    val battleId: UUID,
    val format: BattleFormat,
    side1Actors: List<BattleActor>,
    side2Actors: List<BattleActor>,
    val isPvW: Boolean,
    val isPvP: Boolean,
    private val service: ShowdownService,
    private val listener: BattleListener,
    private val captureResolver: CaptureResolver?,
    val random: Random,
) {
    val side1 = BattleSide(side1Actors)
    val side2 = BattleSide(side2Actors)
    val sides: List<BattleSide> = listOf(side1, side2)
    val actors: List<BattleActor> = side1Actors + side2Actors

    var turn: Int = 0
        private set
    var ticks: Int = 0
        private set
    var ended: Boolean = false
        private set
    var started: Boolean = false
        private set

    var winners: List<BattleActor> = emptyList()
        private set
    var losers: List<BattleActor> = emptyList()
        private set
    var forfeitedBy: BattleActor? = null
        private set
    var fled: Boolean = false
        private set
    var captureSucceeded: Boolean = false
        private set

    private val logLines = mutableListOf<String>()
    val chatLog: MutableList<String> = mutableListOf()
    val unhandledMessages: MutableSet<String> = mutableSetOf()

    private var pendingCapture: PendingCapture? = null
    private var finalCapture: CaptureResolution? = null
    private var captureActor: BattleActor? = null
    private var captureDeadline: Int = -1
    private var endDeadline: Int = -1

    private var lastMovePokemon: BattlePokemon? = null
    private var lastMoveActor: BattleActor? = null
    private var lastMoveTarget: ActiveBattlePokemon? = null
    private var faintCounter: Int = 0

    init {
        side1.attach(this)
        side2.attach(this)
        for (actor in actors) {
            actor.battle = this
            repeat(format.battleType.slotsPerActor) {
                actor.activePokemon.add(ActiveBattlePokemon(actor))
            }
        }
    }

    fun sideOf(actor: BattleActor): BattleSide =
        if (side1.actors.any { it === actor }) side1 else side2

    fun oppositeOf(side: BattleSide): BattleSide = if (side === side1) side2 else side1

    fun actor(showdownId: String): BattleActor? =
        actors.firstOrNull { it.showdownId == showdownId }

    fun actorByUuid(uuid: UUID): BattleActor? = actors.firstOrNull { it.uuid == uuid }

    fun participantOfPlayer(playerId: UUID): BattleActor? =
        actors.firstOrNull { it.playerId == playerId }

    /** Starts the real Showdown stream for this battle. */
    internal fun start() {
        if (started || ended) return
        val messages = mutableListOf<String>()
        messages.add(">start { \"format\": ${format.toFormatJson()} }")

        var actorIndex = 1
        for (actor in side1.actors) {
            actor.showdownId = "p$actorIndex"
            actorIndex += 2
        }
        actorIndex = 2
        for (actor in side2.actors) {
            actor.showdownId = "p$actorIndex"
            actorIndex += 2
        }

        for (actor in actors.sortedBy { it.showdownId }) {
            val name = escapeJson(actor.uuid.toString())
            val team = BattleTeamPacker.pack(actor.pokemonList)
            messages.add(">player ${actor.showdownId} {\"name\":\"$name\",\"team\":\"$team\"}")
        }
        started = true
        service.startBattle(battleId, messages.toTypedArray())
    }

    /**
     * Picks an action list for a player's pending request. Actions are per
     * active slot; missing trailing slots default to `default`. Validation
     * errors throw [BattleChoiceException] and leave the request pending so
     * the player can choose again.
     */
    fun choose(actor: BattleActor, actions: List<BattleAction>) {
        if (ended) throw BattleChoiceException("The battle is already over.")
        if (!actor.mustChoose) throw BattleChoiceException("You do not need to choose an action right now.")
        val request = actor.request ?: throw BattleChoiceException("You do not have a pending request.")
        if (actor.pendingChoices != null) throw BattleChoiceException("You have already chosen an action for this turn.")
        if (actions.isEmpty()) throw BattleChoiceException("You must choose an action.")
        val slots = request.slotsNeedingChoice
        if (actions.size > slots) throw BattleChoiceException("Too many actions for this request.")
        if (pendingCapture != null && actions.any { it is BattleAction.Catch }) {
            throw BattleChoiceException("A capture is already resolving.")
        }

        val validated = mutableListOf<BattleAction>()
        var catchResolution: CaptureResolution? = null
        try {
            for (index in 0 until slots) {
            val action = actions.getOrNull(index) ?: BattleAction.Default
            val forceSwitch = request.forceSwitch.getOrNull(index) ?: false
            val moveset = request.active?.getOrNull(index)
            when (action) {
                is BattleAction.Catch -> {
                    if (!isPvW) throw BattleChoiceException("You can only catch Pokémon in a wild battle.")
                    if (actor.type != ActorType.PLAYER) throw BattleChoiceException("Only players can throw Poké Balls.")
                    if (index != 0 || slots != 1) throw BattleChoiceException("Catching is only supported in a single active slot.")
                    if (forceSwitch) throw BattleChoiceException("Switch in a Pokémon before throwing a Poké Ball.")
                    if (captureSucceeded) throw BattleChoiceException("The wild Pokémon was already caught.")
                    val resolver = captureResolver ?: throw BattleChoiceException("Capturing is unavailable.")
                    val resolution = resolver(this, actor, action.ball)
                        ?: throw BattleChoiceException("You have no usable ${action.ball.path.replace('_', ' ')}.")
                    val target = resolution.target
                    val targetActive = oppositeOf(actor.getSide()).activePokemon.firstOrNull {
                        it.battlePokemon === target
                    } ?: throw BattleChoiceException("The target is not on the battlefield.")
                    if (!target.isAlive()) throw BattleChoiceException("The target has already fainted.")
                    if (resolution.consumed) actor.itemsUsed.add(resolution.ball)
                    catchResolution = resolution
                    // The active Pokémon passes while the ball captures; if
                    // the ball fails the wild Pokémon takes its turn.
                    validated.add(BattleAction.Pass)
                    pendingCapture = PendingCapture(actor, index, targetActive, resolution)
                }
                is BattleAction.Move -> {
                    if (forceSwitch) throw BattleChoiceException("You must switch in a Pokémon.")
                    if (moveset == null) throw BattleChoiceException("No moves are available.")
                    val wanted = toShowdownId(action.moveId)
                    val option = moveset.moves.firstOrNull {
                        it.id == wanted || toShowdownId(it.name) == wanted
                    } ?: throw BattleChoiceException("Your Pokémon does not know ${action.moveId}.")
                    if (!option.canUse()) throw BattleChoiceException("${option.name} cannot be used (no PP or disabled).")
                    action.target?.let { target ->
                        if (!TARGET_PATTERN.matches(target)) {
                            throw BattleChoiceException("Invalid target '$target'; use +1 or +2 for foes, -1 or -2 for allies.")
                        }
                    }
                    validated.add(BattleAction.Move(option.id, action.target))
                }
                is BattleAction.Switch -> {
                    val target = actor.pokemonList.getOrNull(action.partyIndex)
                        ?: throw BattleChoiceException("There is no Pokémon in party slot ${action.partyIndex + 1}.")
                    if (!target.isAlive()) throw BattleChoiceException("${target.name()} cannot be sent out.")
                    if (actor.activePokemon.any { it.battlePokemon === target }) {
                        throw BattleChoiceException("${target.name()} is already on the battlefield.")
                    }
                    if (!forceSwitch && moveset?.trapped == true) {
                        throw BattleChoiceException("${actor.activePokemon.getOrNull(index)?.battlePokemon?.name() ?: "Your Pokémon"} is trapped and cannot switch.")
                    }
                    validated.add(BattleAction.Switch(action.partyIndex))
                }
                BattleAction.Pass -> {
                    if (forceSwitch) throw BattleChoiceException("You must switch in a Pokémon.")
                    validated.add(BattleAction.Pass)
                }
                BattleAction.Default -> validated.add(BattleAction.Default)
                BattleAction.Forfeit -> {
                    forfeit(actor)
                    return
                }
            }
            }
        } catch (e: BattleChoiceException) {
            pendingCapture = null
            throw e
        }
        if (catchResolution != null && pendingCapture?.resolution !== catchResolution) {
            throw BattleChoiceException("A capture is already resolving.")
        }
        actor.pendingChoices = validated
        actor.mustChoose = false
        checkDispatch()
    }

    /** Forfeits the battle for [actor]; a wild battle flee uses [flee]. */
    fun forfeit(actor: BattleActor) {
        if (ended) return
        if (forfeitedBy != null) return
        forfeitedBy = actor
        actor.request = null
        actor.mustChoose = false
        actor.pendingChoices = null
        for (other in actors) {
            if (other !== actor) {
                other.request = null
                other.mustChoose = false
                other.pendingChoices = null
            }
        }
        pendingCapture = null
        service.send(battleId, arrayOf(">forcelose ${actor.showdownId}"))
        display("${actor.displayName.ifBlank { actor.showdownId }} forfeited the battle.")
        endDeadline = ticks + 100
    }

    /** Runs away from a wild battle, keeping the wild Pokémon in the world. */
    fun flee(actor: BattleActor) {
        if (ended) return
        if (!isPvW) throw BattleChoiceException("You can only run from a wild battle.")
        fled = true
        forfeitedBy = actor
        val wildActors = side1.actors.filter { it.type == ActorType.WILD } +
            side2.actors.filter { it.type == ActorType.WILD }
        val playerActors = actors.filter { it.type == ActorType.PLAYER }
        finish(BattleOutcome.FLED, wildActors, playerActors)
    }

    internal fun handleMessage(rawMessage: String) {
        if (ended) {
            return
        }
        val lines = rawMessage.split("\n")
        if (lines.isEmpty()) return
        logLines.add(rawMessage)
        when (lines[0].trim()) {
            "update" -> processUpdateBlock(lines.drop(1))
            "sideupdate" -> {
                val sideId = lines.getOrNull(1)?.trim()
                val actor = sideId?.let { actor(it) }
                if (actor == null) {
                    LOGGER.warning("Showdown sideupdate has an unknown side '$sideId'")
                    return
                }
                for (line in lines.drop(2)) {
                    processSideLine(actor, line)
                }
            }
            else -> processUpdateBlock(lines)
        }
        checkDispatch()
    }

    /** Processes queued Showdown output, deadlines and pending dispatches. */
    internal fun tick() {
        if (ended) return
        ticks++
        if (captureDeadline > 0 && ticks >= captureDeadline) {
            val actor = captureActor
            if (actor != null) {
                val wildActors = actors.filter { it.type == ActorType.WILD }
                finish(BattleOutcome.CAPTURE, listOf(actor), wildActors)
            }
        }
        if (!ended && endDeadline > 0 && ticks >= endDeadline) {
            val forfeiter = forfeitedBy
            if (forfeiter != null && forfeitedBy != null) {
                val remaining = actors.filter { it !== forfeiter }
                when {
                    fled -> finish(BattleOutcome.FLED, remaining.filter { it.type == ActorType.WILD }, listOf(forfeiter))
                    else -> finish(BattleOutcome.FORFEIT, remaining, listOf(forfeiter))
                }
            } else {
                finish(BattleOutcome.STOPPED, emptyList(), actors)
            }
        }
        if (!ended) {
            checkDispatch()
        }
    }

    /** Stops the battle without a winner, for shutdown or a disconnect. */
    internal fun stop() {
        if (ended) return
        finish(BattleOutcome.STOPPED, emptyList(), actors)
    }

    private fun processSideLine(actor: BattleActor, line: String) {
        val fields = line.split("|")
        if (fields.size < 2) return
        when (fields[1]) {
            "request" -> {
                val json = line.substringAfter("|request|")
                try {
                    val request = BattleRequest.parse(JsonParser.parseString(json).asJsonObject)
                    handleRequest(actor, request)
                } catch (e: RuntimeException) {
                    LOGGER.log(Level.WARNING, "Could not parse a Showdown request", e)
                }
            }
            "error" -> {
                val text = fields.drop(2).joinToString("|").trim()
                notifyActor(actor, text)
            }
            else -> processUpdateLine(line, display = true)
        }
    }

    private fun processUpdateBlock(lines: List<String>) {
        var index = 0
        while (index < lines.size) {
            val line = lines[index]
            if (line.isBlank()) {
                index++
                continue
            }
            val fields = line.split("|")
            if (fields.size >= 2 && fields[1] == "split") {
                val privateLine = lines.getOrNull(index + 1)
                val publicLine = lines.getOrNull(index + 2)
                if (publicLine != null) {
                    processUpdateLine(publicLine, display = true)
                }
                if (privateLine != null) {
                    processUpdateLine(privateLine, display = false)
                }
                index += 3
            } else {
                processUpdateLine(line, display = true)
                index++
            }
        }
    }

    private fun handleRequest(actor: BattleActor, request: BattleRequest) {
        actor.request = request
        actor.pendingChoices = null
        actor.mustChoose = false

        request.side?.pokemon?.forEachIndexed { index, pokemonRequest ->
            val battlePokemon = actor.pokemonList.getOrNull(index) ?: return@forEachIndexed
            if (battlePokemon.gone) return@forEachIndexed
            val condition = pokemonRequest.condition
            if (condition.fainted) {
                if (battlePokemon.health > 0) {
                    battlePokemon.health = 0
                }
                if (battlePokemon.faintedAt == null) {
                    battlePokemon.faintedAt = faintCounter++
                }
            } else {
                battlePokemon.health = condition.hp
                battlePokemon.pokemon.status = condition.statusCode()
            }
        }

        seatActivesFromRequest(actor, request)

        request.active?.forEachIndexed { index, moveset ->
            val battlePokemon = actor.activePokemon.getOrNull(index)?.battlePokemon ?: return@forEachIndexed
            for (option in moveset.moves) {
                syncPp(battlePokemon, option)
            }
        }

        updateFacedOpponents()
        notifyListener { listener.onRequest(this, actor, request) }

        if (request.needsChoice) {
            if (actor.type != ActorType.PLAYER) {
                actor.mustChoose = true
                val actions = try {
                    BattleAi.choose(this, actor, request, random)
                } catch (e: RuntimeException) {
                    LOGGER.log(Level.WARNING, "Battle AI failed, using default choices", e)
                    emptyList()
                }
                try {
                    choose(actor, actions)
                } catch (e: RuntimeException) {
                    LOGGER.log(Level.WARNING, "Wild choice was rejected, using default", e)
                    try {
                        choose(actor, emptyList())
                    } catch (fallback: RuntimeException) {
                        LOGGER.log(Level.WARNING, "Default choice was rejected", fallback)
                    }
                }
            } else {
                actor.mustChoose = true
            }
        }
    }

    /**
     * Showdown can deliver the first turn's request before the switch lines of
     * the same batch. Seat the active Pokémon from the request's side data so
     * listeners (the battle GUI) already see them; later requests are left to
     * the switch lines, which know the exact active slot.
     */
    private fun seatActivesFromRequest(actor: BattleActor, request: BattleRequest) {
        val entries = request.side?.pokemon?.filter { it.active } ?: return
        if (entries.isEmpty()) return
        if (actor.activePokemon.any { it.battlePokemon != null }) return
        entries.forEachIndexed { index, entry ->
            val slot = actor.activePokemon.getOrNull(index) ?: return@forEachIndexed
            val target = resolveSwitchPokemon(actor, entry.details, slot) ?: return@forEachIndexed
            slot.battlePokemon = target
            target.willBeSwitchedIn = false
            target.health = entry.condition.hp
            target.pokemon.status = entry.condition.statusCode()
        }
    }

    private fun syncPp(battlePokemon: BattlePokemon, option: MoveOption) {
        val moves = battlePokemon.pokemon.moves
        val index = moves.indexOfFirst { toShowdownId(it.move.path) == option.id }
        if (index < 0) return
        val current = moves[index]
        val maxPp = if (option.maxPp > 0) option.maxPp else current.maxPp
        val pp = option.pp.coerceIn(0, maxPp)
        if (current.pp != pp || current.maxPp != maxPp) {
            moves[index] = MoveSlot(current.move, pp, maxPp)
        }
    }

    private fun checkDispatch() {
        if (ended || forfeitedBy != null) return
        val requiring = actors.filter { it.request?.needsChoice == true }
        if (requiring.isEmpty()) return
        if (requiring.any { it.pendingChoices == null }) return
        // Wait until every actor that still has a Pokémon on the field has
        // received its request for this turn, so both choices (and a capture
        // command) are sent in the same turn.
        if (actors.any { it.request == null && it.pokemonList.any { battlePokemon -> battlePokemon.isAlive() } }) {
            return
        }

        val capture = pendingCapture
        pendingCapture = null
        if (capture != null) {
            val resolution = capture.resolution
            val target = resolution.target
            if (resolution.result.success) {
                target.gone = true
                captureSucceeded = true
                captureActor = capture.actor
                finalCapture = resolution
                val pnx = capture.targetActive.pnx()
                service.send(battleId, arrayOf(">capture $pnx"))
                display(
                    "${capture.actor.displayName.ifBlank { "The trainer" }} caught ${target.name()} " +
                        "in a ${resolution.ball.path.replace('_', ' ')}!"
                )
                captureDeadline = ticks + 80
            } else {
                val shakes = resolution.result.shakes
                val text = when (shakes) {
                    0 -> "Oh no! The Pokémon broke free!"
                    1 -> "Aww! It appeared to be caught!"
                    2 -> "Aargh! Almost had it!"
                    else -> "Gah! It was so close, too!"
                }
                display(text)
            }
        }

        val messages = mutableListOf<String>()
        for (actor in requiring.sortedBy { it.showdownId }) {
            val request = actor.request ?: continue
            val choices = actor.pendingChoices ?: continue
            val rendered = choices.mapIndexed { index, action ->
                renderAction(actor, request, index, action)
            }
            messages.add(">${actor.showdownId} ${rendered.joinToString(", ")}")
        }
        for (actor in actors) {
            if (actor.request != null || actor in requiring) {
                actor.request = null
                actor.pendingChoices = null
                actor.mustChoose = false
            }
        }
        if (messages.isNotEmpty()) {
            service.send(battleId, messages.toTypedArray())
        }
    }

    private fun renderAction(
        actor: BattleActor,
        request: BattleRequest,
        slotIndex: Int,
        action: BattleAction,
    ): String = when (action) {
        is BattleAction.Move -> {
            val moveset = request.active?.getOrNull(slotIndex)
                ?: throw BattleChoiceException("No moveset for active slot $slotIndex.")
            val moveIndex = moveset.moves.indexOfFirst { it.id == action.moveId }
            if (moveIndex < 0) throw BattleChoiceException("Move ${action.moveId} is not in the request.")
            val base = "move ${moveIndex + 1}"
            if (action.target != null) "$base ${action.target}" else base
        }
        is BattleAction.Switch -> "switch ${action.partyIndex + 1}"
        BattleAction.Pass -> "pass"
        BattleAction.Default -> "default"
        is BattleAction.Catch -> "pass"
        BattleAction.Forfeit -> "forfeit"
    }

    private fun processUpdateLine(line: String, display: Boolean) {
        val fields = line.split("|")
        if (fields.size < 2) return
        val id = fields[1]
        val args = fields.drop(2).map { it.trim() }
        when (id) {
            "", "t:", "player", "teamsize", "gametype", "gen", "tier", "rated",
            "clearpoke", "poke", "teampreview", "start", "rule", "upkeep", "-anim" -> Unit
            "turn" -> {
                val newTurn = args.firstOrNull()?.toIntOrNull() ?: return
                turn = newTurn
                updateFacedOpponents()
                notifyListener { listener.onTurn(this, newTurn) }
                if (display) display("Turn $newTurn")
            }
            "switch", "drag", "replace" -> handleSwitch(args, display)
            "faint" -> handleFaint(args, display)
            "-damage" -> handleDamage(args, display)
            "-heal" -> handleHeal(args, display)
            "-sethp" -> handleHeal(args, display)
            "-status" -> handleStatus(args, display)
            "-curestatus" -> handleCureStatus(args, display)
            "-boost" -> handleBoost(args, display, -1)
            "-unboost" -> handleBoost(args, display, 1)
            "-setboost" -> handleSetBoost(args, display)
            "-clearboost" -> handleClearBoost(args, display)
            "-clearallboost" -> {
                for (actor in actors) actor.activePokemon.forEach { it.battlePokemon?.statChanges?.clear() }
                if (display) display("All stat changes were eliminated!")
            }
            "-clearnegativeboost" -> handleClearNegativeBoost(args, display)
            "-invertboost" -> handleInvertBoost(args, display)
            "-copyboost" -> handleCopyBoost(args, display)
            "-swapboost" -> handleSwapBoost(args, display)
            "move" -> handleMove(args, display)
            "-crit" -> handleCrit(args, display)
            "cant" -> if (display) display("${pokemonName(args.firstOrNull())} can't move!")
            "-miss" -> if (display) display("${pokemonName(args.firstOrNull())} avoided the attack!")
            "-immune" -> if (display) display("${pokemonName(args.firstOrNull())} is immune!")
            "-fail" -> if (display) {
                display("But it failed!")
            }
            "-resisted" -> if (display) display("It's not very effective...")
            "-supereffective" -> if (display) display("It's super effective!")
            "-start", "-end", "-activate", "-prepare", "-mustrecharge", "-singlemove",
            "-singleturn", "-fieldstart", "-fieldend", "-fieldactivate", "-sidestart", "-sideend",
            "-weather", "-swapsideconditions", "-transform", "-formechange", "detailschange",
            "-mega", "-terastallize", "-endability", "-cureteam", "-notarget", "-ohko",
            "-legend", "-primal", "-burst", "-hitcount", "-nothing" -> displayBattleEffect(id, args, display)
            "-ability" -> handleAbility(args, display)
            "-item" -> handleItem(args, display)
            "-enditem" -> handleEndItem(args, display)
            "win" -> handleWin(args)
            "tie" -> finish(BattleOutcome.TIE, emptyList(), actors)
            "message" -> display(args.joinToString("|"))
            "html", "raw", "uhtml", "bigerror" -> display(args.joinToString("|"))
            "error" -> display(args.joinToString("|"))
            else -> {
                unhandledMessages.add(id)
            }
        }
    }

    private fun handleSwitch(args: List<String>, display: Boolean) {
        val ident = args.getOrNull(0) ?: return
        val details = args.getOrNull(1) ?: return
        val condition = args.getOrNull(2)?.let(BattleCondition::parse) ?: return
        val (actor, slot) = actorAndSlot(ident) ?: return
        val target = resolveSwitchPokemon(actor, details, slot)
        if (target != null) {
            slot.battlePokemon = target
            target.willBeSwitchedIn = false
            if (!target.gone) {
                target.health = condition.hp
                target.pokemon.status = condition.statusCode()
            }
        }
        updateFacedOpponents()
        if (display) {
            val name = target?.name() ?: details.substringBefore(',')
            display("$name was sent out!")
        }
    }

    private fun resolveSwitchPokemon(
        actor: BattleActor,
        details: String,
        slot: ActiveBattlePokemon,
    ): BattlePokemon? {
        val detailSpecies = toShowdownId(details.substringBefore(','))
        val activeOthers = actor.activePokemon.filter { it !== slot }.mapNotNull { it.battlePokemon }.toSet()
        val candidates = actor.pokemonList.filter { bp ->
            bp.isAlive() && bp !in activeOthers &&
                (toShowdownId(ShowdownNaming.showdownId(bp.pokemon)) == detailSpecies ||
                    toShowdownId(bp.pokemon.species.id.path) == detailSpecies)
        }
        return candidates.firstOrNull()
            ?: actor.pokemonList.firstOrNull { it.isAlive() && it !in activeOthers }
            ?: actor.pokemonList.firstOrNull { bp ->
                toShowdownId(ShowdownNaming.showdownId(bp.pokemon)) == detailSpecies
            }
    }

    private fun handleFaint(args: List<String>, display: Boolean) {
        val ident = args.getOrNull(0) ?: return
        val (_, slot) = actorAndSlot(ident) ?: return
        val battlePokemon = slot.battlePokemon ?: return
        slot.battlePokemon = null
        if (!battlePokemon.gone) {
            battlePokemon.health = 0
            battlePokemon.faintedAt = faintCounter++
            if (display) display("${battlePokemon.name()} fainted!")
            notifyListener { listener.onFaint(this, battlePokemon) }
        }
    }

    private fun handleDamage(args: List<String>, display: Boolean) {
        val ident = args.getOrNull(0) ?: return
        val condition = args.getOrNull(1)?.let(BattleCondition::parse) ?: return
        val (_, slot) = actorAndSlot(ident) ?: return
        val battlePokemon = slot.battlePokemon ?: return
        if (battlePokemon.gone) return
        val previous = battlePokemon.health
        val difference = previous - condition.hp
        val fromRecoil = args.drop(2).any { it.contains("recoil", ignoreCase = true) }
        if (fromRecoil && difference > 0) {
            battlePokemon.recoilTaken += difference
        }
        if (condition.hp > 0 && difference > 0) {
            battlePokemon.damageTaken += difference
        }
        battlePokemon.health = condition.hp
        battlePokemon.pokemon.status = condition.statusCode()
        if (display) display("${battlePokemon.name()} took damage!")
    }

    private fun handleHeal(args: List<String>, display: Boolean) {
        val ident = args.getOrNull(0) ?: return
        val condition = args.getOrNull(1)?.let(BattleCondition::parse) ?: return
        val (_, slot) = actorAndSlot(ident) ?: return
        val battlePokemon = slot.battlePokemon ?: return
        if (battlePokemon.gone) return
        battlePokemon.health = condition.hp
        battlePokemon.pokemon.status = condition.statusCode()
        if (display) display("${battlePokemon.name()} was healed!")
    }

    private fun handleStatus(args: List<String>, display: Boolean) {
        val ident = args.getOrNull(0) ?: return
        val status = ShowdownNaming.statusCode(args.getOrNull(1)) ?: args.getOrNull(1) ?: return
        val (_, slot) = actorAndSlot(ident) ?: return
        val battlePokemon = slot.battlePokemon ?: return
        if (battlePokemon.gone) return
        battlePokemon.pokemon.status = status
        if (display) display("${battlePokemon.name()} was afflicted with $status!")
    }

    private fun handleCureStatus(args: List<String>, display: Boolean) {
        val ident = args.getOrNull(0) ?: return
        val (_, slot) = actorAndSlot(ident) ?: return
        val battlePokemon = slot.battlePokemon ?: return
        battlePokemon.pokemon.status = null
        if (display) display("${battlePokemon.name()} was cured!")
    }

    private fun handleBoost(args: List<String>, display: Boolean, sign: Int) {
        val ident = args.getOrNull(0) ?: return
        val stat = Stats.fromKey(args.getOrNull(1) ?: return) ?: return
        val amount = args.getOrNull(2)?.toIntOrNull() ?: return
        val (_, slot) = actorAndSlot(ident) ?: return
        val battlePokemon = slot.battlePokemon ?: return
        val current = battlePokemon.statChanges[stat] ?: 0
        battlePokemon.statChanges[stat] = (current + amount * sign).coerceIn(-6, 6)
        if (display) display("${battlePokemon.name()}'s ${stat.identifier.path} changed!")
    }

    private fun handleSetBoost(args: List<String>, display: Boolean) {
        val (_, slot) = actorAndSlot(args.getOrNull(0) ?: return) ?: return
        val stat = Stats.fromKey(args.getOrNull(1) ?: return) ?: return
        val amount = args.getOrNull(2)?.toIntOrNull() ?: return
        val battlePokemon = slot.battlePokemon ?: return
        battlePokemon.statChanges[stat] = amount.coerceIn(-6, 6)
        if (display) display("${battlePokemon.name()}'s ${stat.identifier.path} was set!")
    }

    private fun handleClearBoost(args: List<String>, display: Boolean) {
        val (_, slot) = actorAndSlot(args.getOrNull(0) ?: return) ?: return
        slot.battlePokemon?.statChanges?.clear()
        if (display) display("Stat changes were cleared!")
    }

    private fun handleClearNegativeBoost(args: List<String>, display: Boolean) {
        val (_, slot) = actorAndSlot(args.getOrNull(0) ?: return) ?: return
        val battlePokemon = slot.battlePokemon ?: return
        battlePokemon.statChanges.entries.removeIf { it.value < 0 }
        if (display) display("${battlePokemon.name()}'s negative stat changes were cleared!")
    }

    private fun handleInvertBoost(args: List<String>, display: Boolean) {
        val (_, slot) = actorAndSlot(args.getOrNull(0) ?: return) ?: return
        val battlePokemon = slot.battlePokemon ?: return
        battlePokemon.statChanges.replaceAll { _, value -> -value }
        if (display) display("${battlePokemon.name()}'s stat changes were inverted!")
    }

    private fun handleCopyBoost(args: List<String>, display: Boolean) {
        val (_, source) = actorAndSlot(args.getOrNull(0) ?: return) ?: return
        val (_, target) = actorAndSlot(args.getOrNull(1) ?: return) ?: return
        val from = source.battlePokemon ?: return
        val to = target.battlePokemon ?: return
        to.statChanges.clear()
        to.statChanges.putAll(from.statChanges)
        if (display) display("${to.name()} copied ${from.name()}'s stat changes!")
    }

    private fun handleSwapBoost(args: List<String>, display: Boolean) {
        val (_, source) = actorAndSlot(args.getOrNull(0) ?: return) ?: return
        val (_, target) = actorAndSlot(args.getOrNull(1) ?: return) ?: return
        val a = source.battlePokemon ?: return
        val b = target.battlePokemon ?: return
        val swapped = a.statChanges.toMap()
        a.statChanges.clear()
        a.statChanges.putAll(b.statChanges)
        b.statChanges.clear()
        b.statChanges.putAll(swapped)
        if (display) display("${a.name()} and ${b.name()} swapped stat changes!")
    }

    private fun handleMove(args: List<String>, display: Boolean) {
        val ident = args.getOrNull(0) ?: return
        val moveName = args.getOrNull(1) ?: return
        val (actor, slot) = actorAndSlot(ident) ?: return
        val battlePokemon = slot.battlePokemon ?: return
        val moveId = toShowdownId(moveName)
        battlePokemon.lastMove = Identifier.cobblemon(moveId)
        battlePokemon.moveUseCounts[moveId] = (battlePokemon.moveUseCounts[moveId] ?: 0) + 1
        lastMovePokemon = battlePokemon
        lastMoveActor = actor
        lastMoveTarget = args.getOrNull(2)?.let { targetIdent ->
            actorAndSlot(targetIdent)?.second
        }
        if (display) display("${battlePokemon.name()} used $moveName!")
    }

    private fun handleCrit(args: List<String>, display: Boolean) {
        val attacker = lastMovePokemon
        if (attacker != null) {
            attacker.criticalHits++
        }
        if (display) display("A critical hit!")
    }

    private fun handleAbility(args: List<String>, display: Boolean) {
        val ident = args.getOrNull(0) ?: return
        val ability = args.getOrNull(1) ?: return
        if (display) display("${pokemonName(ident)}'s $ability activated!")
    }

    private fun handleItem(args: List<String>, display: Boolean) {
        val ident = args.getOrNull(0) ?: return
        val item = args.getOrNull(1) ?: return
        val (_, slot) = actorAndSlot(ident) ?: return
        val battlePokemon = slot.battlePokemon ?: return
        battlePokemon.pokemon.heldItem = HeldItemProvider.cobblemonIdentifier(item)
        if (display) display("${battlePokemon.name()} obtained a $item!")
    }

    private fun handleEndItem(args: List<String>, display: Boolean) {
        val ident = args.getOrNull(0) ?: return
        val item = args.getOrNull(1) ?: return
        val (_, slot) = actorAndSlot(ident) ?: return
        val battlePokemon = slot.battlePokemon ?: return
        val current = battlePokemon.pokemon.heldItem
        if (current != null && toShowdownId(current.path) == toShowdownId(item)) {
            battlePokemon.pokemon.heldItem = null
        }
        if (display) display("${battlePokemon.name()}'s $item was consumed!")
    }

    private fun handleFormChange(args: List<String>, display: Boolean) {
        val ident = args.getOrNull(0) ?: return
        val (_, slot) = actorAndSlot(ident) ?: return
        val battlePokemon = slot.battlePokemon ?: return
        if (display) display("${battlePokemon.name()} changed form!")
    }

    private fun displayBattleEffect(id: String, args: List<String>, display: Boolean) {
        if (!display) return
        val text = when (id) {
            "-weather" -> "The weather changed to ${args.firstOrNull() ?: "unknown"}!"
            "-fieldstart" -> "The field became ${args.firstOrNull() ?: "affected"}!"
            "-fieldend" -> "The field effect ended!"
            "-sidestart" -> "Side condition: ${args.drop(1).joinToString(" ")}"
            "-sideend" -> "A side condition ended!"
            "-start" -> "A new effect started: ${args.drop(1).joinToString(" ")}"
            "-end" -> "An effect ended: ${args.drop(1).joinToString(" ")}"
            "-activate" -> "An effect activated: ${args.drop(1).joinToString(" ")}"
            "-mega" -> "${pokemonName(args.firstOrNull())} Mega Evolved!"
            "-terastallize" -> "${pokemonName(args.firstOrNull())} Terastallized!"
            "-transform" -> "${pokemonName(args.firstOrNull())} transformed!"
            "-formechange", "detailschange" -> "${pokemonName(args.firstOrNull())} changed form!"
            else -> args.joinToString(" ").ifBlank { id.removePrefix("-") }
        }
        display(text)
    }

    private fun handleWin(args: List<String>) {
        if (ended) return
        val word = args.firstOrNull() ?: ""
        var winner = actors.firstOrNull {
            it.showdownId == word || it.uuid.toString() == word || it.displayName == word
        }
        if (winner == null) {
            winner = actors.firstOrNull { actor ->
                actor.pokemonList.any { it.isAlive() } &&
                    actor.getSide().opposite.actors.all { other ->
                        other.pokemonList.none { it.isAlive() }
                    }
            }
        }
        if (winner == null) {
            winner = actors.firstOrNull { it.pokemonList.any { pokemon -> pokemon.isAlive() } }
        }
        val winnerActors = listOfNotNull(winner)
        val loserActors = if (winner != null) oppositeOf(winner.getSide()).actors else actors
        val outcome = when {
            captureSucceeded -> BattleOutcome.CAPTURE
            fled -> BattleOutcome.FLED
            forfeitedBy != null -> BattleOutcome.FORFEIT
            winner != null -> BattleOutcome.VICTORY
            else -> BattleOutcome.TIE
        }
        finish(outcome, winnerActors, loserActors)
    }

    private fun finish(
        outcome: BattleOutcome,
        winnerActors: List<BattleActor>,
        loserActors: List<BattleActor>,
    ) {
        if (ended) return
        ended = true
        winners = winnerActors
        losers = loserActors
        val rewards = try {
            BattleRewards.apply(this)
        } catch (e: RuntimeException) {
            LOGGER.log(Level.WARNING, "Failed to apply battle rewards", e)
            emptyList()
        }
        val result = BattleResult(
            battleId = battleId,
            outcome = outcome,
            winners = winners,
            losers = losers,
            forfeitedBy = forfeitedBy,
            capture = if (outcome == BattleOutcome.CAPTURE) finalCapture else null,
            rewards = rewards,
        )
        try {
            service.endBattle(battleId)
        } catch (e: RuntimeException) {
            LOGGER.log(Level.WARNING, "Failed to end the Showdown battle $battleId", e)
        }
        notifyListener { listener.onBattleEnd(this, result) }
    }

    private fun actorAndSlot(ident: String): Pair<BattleActor, ActiveBattlePokemon>? {
        val pnx = ident.substringBefore(':').trim()
        val actor = actors.firstOrNull { pnx.startsWith(it.showdownId) } ?: return null
        val slot = actor.activeForPnx(pnx) ?: return null
        return actor to slot
    }

    private fun pokemonName(ident: String?): String {
        if (ident == null) return "The Pokémon"
        val (_, slot) = actorAndSlot(ident) ?: return ident.substringAfter(':', ident)
        return slot.battlePokemon?.name() ?: ident.substringAfter(':', "The Pokémon")
    }

    private fun updateFacedOpponents() {
        for (side in sides) {
            val opposite = side.opposite
            val active = side.activePokemon.mapNotNull { it.battlePokemon }.filter { it.isAlive() }
            val opposing = opposite.activePokemon.mapNotNull { it.battlePokemon }.filter { it.isAlive() }
            for (pokemon in active) {
                pokemon.facedOpponents.addAll(opposing)
            }
        }
    }

    private fun display(message: String) {
        chatLog.add(message)
        notifyListener { listener.onBattleMessage(this, message) }
    }

    private fun notifyActor(actor: BattleActor, message: String) {
        chatLog.add(message)
        notifyListener { listener.onActorMessage(this, actor, message) }
    }

    private inline fun notifyListener(action: () -> Unit) {
        try {
            action()
        } catch (e: RuntimeException) {
            LOGGER.log(Level.WARNING, "Battle listener threw an exception", e)
        }
    }

    private fun escapeJson(value: String): String =
        value.replace("\\", "\\\\").replace("\"", "\\\"")

    private data class PendingCapture(
        val actor: BattleActor,
        val slotIndex: Int,
        val targetActive: ActiveBattlePokemon,
        val resolution: CaptureResolution,
    )

    companion object {
        private val LOGGER: Logger = Logger.getLogger("CobblemonPaper-Battle")
        private val TARGET_PATTERN = Regex("[+-]?[1-3]")
    }
}

/** A simple in-engine AI: picks the strongest usable attacking move, else any usable move. */
object BattleAi {
    fun choose(
        battle: PokemonBattle,
        actor: BattleActor,
        request: BattleRequest,
        random: Random,
    ): List<BattleAction> {
        val actions = mutableListOf<BattleAction>()
        val slots = request.slotsNeedingChoice
        for (index in 0 until slots) {
            val forceSwitch = request.forceSwitch.getOrNull(index) ?: false
            if (forceSwitch) {
                val active = actor.activePokemon.mapNotNull { it.battlePokemon }.toSet()
                val switchIndex = actor.pokemonList.indexOfFirst { it.isAlive() && it !in active }
                actions.add(
                    if (switchIndex >= 0) BattleAction.Switch(switchIndex) else BattleAction.Default
                )
                continue
            }
            val moveset = request.active?.getOrNull(index)
            if (moveset == null) {
                actions.add(BattleAction.Default)
                continue
            }
            val usable = moveset.moves.filter { it.canUse() }
            if (usable.isEmpty()) {
                actions.add(BattleAction.Default)
                continue
            }
            val attacking = usable.filter { option ->
                val template = Moves.getByName(option.id)
                template != null && template.power > 0.0 &&
                    template.damageCategory != com.cobblemon.paper.engine.moves.DamageCategory.STATUS
            }
            val pool = if (attacking.isNotEmpty()) attacking else usable
            val chosen = pool[random.nextInt(pool.size)]
            val target = aiTarget(battle, request, index, chosen)
            actions.add(BattleAction.Move(chosen.id, target))
        }
        return actions
    }

    private fun aiTarget(
        battle: PokemonBattle,
        request: BattleRequest,
        slotIndex: Int,
        option: MoveOption,
    ): String? {
        if (battle.format.battleType.slotsPerActor <= 1) return null
        val template = Moves.getByName(option.id) ?: return null
        return when (template.target) {
            MoveTarget.self, MoveTarget.allies, MoveTarget.allySide, MoveTarget.allyTeam, MoveTarget.all,
            MoveTarget.allAdjacent, MoveTarget.allAdjacentFoes, MoveTarget.foeSide -> null
            // Showdown target locators: positive for foes, negative for the
            // user's own side (slot a is the user, slot b the ally in doubles).
            MoveTarget.adjacentAlly -> if (slotIndex == 0) "-2" else "-1"
            MoveTarget.adjacentAllyOrSelf -> if (slotIndex == 0) "-1" else "-2"
            else -> "+1"
        }
    }
}

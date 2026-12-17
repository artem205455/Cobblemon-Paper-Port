/*
 * Copyright (C) 2023 Cobblemon Contributors
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 *
 * Server-side battle model. The Showdown protocol structures and the packed
 * team format follow the original Cobblemon battle code.
 */
package com.cobblemon.paper.engine.battles

import com.cobblemon.paper.engine.catching.CaptureResult
import com.cobblemon.paper.engine.core.Identifier
import com.cobblemon.paper.engine.pokemon.Pokemon
import com.cobblemon.paper.engine.stats.Stat
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import java.util.UUID

enum class BattleType(val showdown: String, val slotsPerActor: Int) {
    SINGLES("singles", 1),
    DOUBLES("doubles", 2),
}

data class BattleFormat(
    val battleType: BattleType = BattleType.SINGLES,
    val mod: String = "cobblemon",
    val gen: Int = 9,
    val ruleSet: Set<String> = setOf("Obtainable", "+Past", "+Unobtainable"),
) {
    fun toFormatJson(): String = buildString {
        append("{\"mod\":\"").append(mod).append("\",")
        append("\"gameType\":\"").append(battleType.showdown).append("\",")
        append("\"gen\":").append(gen).append(',')
        append("\"ruleset\":[")
        append(ruleSet.joinToString(",") { "\"$it\"" })
        append("],\"effectType\":\"Format\"}")
    }

    companion object {
        val GEN_9_SINGLES = BattleFormat()
        val GEN_9_DOUBLES = BattleFormat(battleType = BattleType.DOUBLES)
    }
}

enum class ActorType { PLAYER, WILD, TRAINER }

class BattlePokemon(val pokemon: Pokemon) {
    var health: Int
        get() = pokemon.currentHealth
        set(value) {
            pokemon.currentHealth = value
        }

    val maxHealth: Int get() = pokemon.maxHealth
    val uuid: UUID get() = pokemon.uuid

    var gone: Boolean = false
    var faintedAt: Int? = null
    var willBeSwitchedIn: Boolean = false
    var illusion: BattlePokemon? = null
    val statChanges: MutableMap<Stat, Int> = mutableMapOf()
    val facedOpponents: MutableSet<BattlePokemon> = mutableSetOf()

    /** Evolution progress accumulated during this battle. */
    var lastMove: Identifier? = null
    val moveUseCounts: MutableMap<String, Int> = mutableMapOf()
    var criticalHits: Int = 0
    var damageTaken: Int = 0
    var recoilTaken: Int = 0

    fun isAlive(): Boolean = health > 0 && !gone

    fun name(): String = pokemon.nickname?.takeIf { it.isNotBlank() } ?: pokemon.species.name
}

class ActiveBattlePokemon(val actor: BattleActor) {
    var battlePokemon: BattlePokemon? = null

    fun isAlive(): Boolean = battlePokemon?.isAlive() ?: false

    fun pnx(): String = "${actor.showdownId}${letter()}"

    fun letter(): Char {
        val index = actor.activePokemon.indexOf(this)
        return if (index in 0..5) 'a' + index else 'a'
    }
}

class BattleActor(
    val uuid: UUID,
    val type: ActorType,
    val pokemonList: List<BattlePokemon>,
    val playerId: UUID? = null,
    val displayName: String = "",
) {
    lateinit var showdownId: String
    lateinit var battle: PokemonBattle

    val activePokemon: MutableList<ActiveBattlePokemon> = mutableListOf()

    var request: BattleRequest? = null
    var mustChoose: Boolean = false
    var pendingChoices: MutableList<BattleAction>? = null

    val itemsUsed: MutableList<Identifier> = mutableListOf()

    fun getSide(): BattleSide = battle.sideOf(this)

    fun getPlayerUUIDs(): List<UUID> = playerId?.let { listOf(it) } ?: emptyList()

    fun isForPlayer(uuid: UUID): Boolean = playerId == uuid

    fun activeForPnx(pnx: String): ActiveBattlePokemon? {
        if (!pnx.startsWith(showdownId)) return null
        val suffix = pnx.removePrefix(showdownId)
        val index = if (suffix.isEmpty()) 0 else suffix[0] - 'a'
        return activePokemon.getOrNull(index)
    }

    fun activeSlotIndex(slot: ActiveBattlePokemon): Int = activePokemon.indexOf(slot)
}

class BattleSide(val actors: List<BattleActor>) {
    private var battleRef: PokemonBattle? = null

    internal fun attach(battle: PokemonBattle) {
        battleRef = battle
    }

    val activePokemon: List<ActiveBattlePokemon> get() = actors.flatMap { it.activePokemon }

    val opposite: BattleSide get() = battleRef?.oppositeOf(this) ?: this
}

data class BattlePlayer(
    val uuid: UUID,
    val name: String,
    val party: List<Pokemon>,
)

data class BattleCondition(val hp: Int, val maxHp: Int, val status: String?, val fainted: Boolean) {
    companion object {
        fun parse(text: String): BattleCondition {
            val parts = text.trim().split(Regex("\\s+"))
            val health = parts.firstOrNull() ?: "0/1"
            val pieces = health.split('/')
            val hp = pieces.getOrNull(0)?.toIntOrNull() ?: 0
            val maxHp = pieces.getOrNull(1)?.toIntOrNull() ?: hp.coerceAtLeast(1)
            val status = parts.getOrNull(1)?.takeIf { it.isNotBlank() }
            return BattleCondition(hp, maxHp, status, status == "fnt" || hp <= 0)
        }
    }

    fun statusCode(): String? = status?.takeIf { it != "fnt" }
}

data class MoveOption(
    val id: String,
    val name: String,
    val pp: Int,
    val maxPp: Int,
    val disabled: Boolean,
    val target: String?,
) {
    fun canUse(): Boolean = !disabled && pp > 0
}

data class ActiveMoveset(
    val moves: List<MoveOption>,
    val trapped: Boolean = false,
)

data class PokemonRequest(
    val ident: String,
    val details: String,
    val condition: BattleCondition,
    val active: Boolean,
    val item: String?,
    val ability: String?,
    val teraType: String?,
    val reviving: Boolean,
)

data class SideRequest(val name: String?, val pokemon: List<PokemonRequest>)

data class BattleRequest(
    val wait: Boolean = false,
    val active: List<ActiveMoveset>? = null,
    val forceSwitch: List<Boolean> = emptyList(),
    val side: SideRequest? = null,
    val rqid: Long? = null,
) {
    val slotsNeedingChoice: Int
        get() = maxOf(active?.size ?: 0, forceSwitch.size)

    val needsChoice: Boolean
        get() = !wait && slotsNeedingChoice > 0

    companion object {
        fun parse(json: JsonObject): BattleRequest {
            val wait = json.bool("wait") ?: false
            val active = json.get("active")?.takeIf { it.isJsonArray }?.asJsonArray?.map { element ->
                val moveset = element.takeIf { it.isJsonObject }?.asJsonObject ?: return@map ActiveMoveset(emptyList())
                val moves = moveset.get("moves")?.takeIf { it.isJsonArray }?.asJsonArray?.map { moveElement ->
                    val move = moveElement.asJsonObject
                    val name = move.string("move") ?: ""
                    val id = move.string("id") ?: name.lowercase().filter { it.isLetterOrDigit() }
                    MoveOption(
                        id = id,
                        name = name,
                        pp = move.int("pp") ?: 0,
                        maxPp = move.int("maxpp") ?: 0,
                        disabled = move.bool("disabled") ?: false,
                        target = move.string("target"),
                    )
                } ?: emptyList()
                ActiveMoveset(moves, moveset.bool("trapped") ?: false)
            }
            val forceSwitch = json.get("forceSwitch")?.takeIf { it.isJsonArray }?.asJsonArray
                ?.map { it.isJsonPrimitive && it.asJsonPrimitive.isBoolean && it.asBoolean } ?: emptyList()
            val side = json.get("side")?.takeIf { it.isJsonObject }?.asJsonObject?.let { sideJson ->
                val pokemon = sideJson.get("pokemon")?.takeIf { it.isJsonArray }?.asJsonArray?.mapNotNull { element ->
                    if (!element.isJsonObject) return@mapNotNull null
                    val p = element.asJsonObject
                    val ident = p.string("ident") ?: return@mapNotNull null
                    val condition = BattleCondition.parse(p.string("condition") ?: "0/1 fnt")
                    PokemonRequest(
                        ident = ident,
                        details = p.string("details") ?: "",
                        condition = condition,
                        active = p.bool("active") ?: false,
                        item = p.string("item")?.takeIf { it.isNotBlank() && it != "(none)" },
                        ability = p.string("ability")?.takeIf { it.isNotBlank() },
                        teraType = p.string("teraType")?.takeIf { it.isNotBlank() },
                        reviving = p.bool("reviving") ?: false,
                    )
                } ?: emptyList()
                SideRequest(sideJson.string("name"), pokemon)
            }
            return BattleRequest(
                wait = wait,
                active = active,
                forceSwitch = forceSwitch,
                side = side,
                rqid = json.double("rqid")?.toLong(),
            )
        }

        private fun JsonObject.string(key: String): String? =
            get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString

        private fun JsonObject.int(key: String): Int? =
            get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asInt

        private fun JsonObject.double(key: String): Double? =
            get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asDouble

        private fun JsonObject.bool(key: String): Boolean? =
            get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isBoolean }?.asBoolean
    }
}

sealed interface BattleAction {
    data class Move(val moveId: String, val target: String? = null) : BattleAction
    data class Switch(val partyIndex: Int) : BattleAction
    data class Catch(val ball: Identifier) : BattleAction
    object Pass : BattleAction
    object Default : BattleAction
    object Forfeit : BattleAction
}

class BattleChoiceException(message: String) : RuntimeException(message)

data class CaptureResolution(
    val ball: Identifier,
    val target: BattlePokemon,
    val result: CaptureResult,
    val consumed: Boolean,
)

typealias CaptureResolver = (PokemonBattle, BattleActor, Identifier) -> CaptureResolution?

enum class BattleOutcome { CAPTURE, VICTORY, FORFEIT, FLED, TIE, STOPPED }

data class BattleResult(
    val battleId: UUID,
    val outcome: BattleOutcome,
    val winners: List<BattleActor>,
    val losers: List<BattleActor>,
    val forfeitedBy: BattleActor? = null,
    val capture: CaptureResolution? = null,
    val rewards: List<BattleReward> = emptyList(),
)

data class BattleReward(
    val actor: BattleActor,
    val pokemon: BattlePokemon,
    val experience: Int,
    val evs: Map<Stat, Int>,
)

interface BattleListener {
    fun onBattleMessage(battle: PokemonBattle, message: String) {}
    fun onActorMessage(battle: PokemonBattle, actor: BattleActor, message: String) {
        onBattleMessage(battle, message)
    }
    fun onRequest(battle: PokemonBattle, actor: BattleActor, request: BattleRequest) {}
    fun onTurn(battle: PokemonBattle, turn: Int) {}
    fun onFaint(battle: PokemonBattle, battlePokemon: BattlePokemon) {}
    fun onBattleEnd(battle: PokemonBattle, result: BattleResult) {}
}

@Suppress("unused")
private fun JsonArray.objects(): List<JsonObject> =
    mapNotNull { it.takeIf(JsonElement::isJsonObject)?.asJsonObject }

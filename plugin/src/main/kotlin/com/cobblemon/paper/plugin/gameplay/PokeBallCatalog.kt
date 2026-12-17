package com.cobblemon.paper.plugin.gameplay

import com.cobblemon.paper.engine.core.Identifier
import com.cobblemon.paper.engine.pokemon.Pokemon
import com.cobblemon.paper.engine.stats.Stats
import com.cobblemon.paper.engine.types.ElementalType
import java.util.Locale
import kotlin.math.min

/**
 * World facts used to resolve a Poke Ball's catch multiplier. The engine
 * `CaptureCalculator` receives the final multiplier, so the original ball
 * conditions are evaluated here before the capture roll.
 */
data class BallContext(
    val target: Pokemon,
    val highestPartyLevel: Int = 1,
    val caughtCount: Int = 0,
    val alreadyOwned: Boolean = false,
    val previouslyCaught: Boolean = false,
    val turn: Int = 1,
    val inBattle: Boolean = false,
    val isFishing: Boolean = false,
    val isSubmerged: Boolean = false,
    val isNight: Boolean = false,
    val lightLevel: Int = 15,
    val isRaining: Boolean = false,
    val isThundering: Boolean = false,
)

data class CaptureBall(
    val id: Identifier,
    val name: String,
    val guaranteed: Boolean = false,
    private val bonus: (BallContext) -> Float = { 1F },
) {
    fun bonus(context: BallContext): Float = bonus.invoke(context).coerceAtLeast(0F)
}

/**
 * Catalog of the original Poke Balls with their catch-rate behavior. Effects
 * that only change friendship or healing are left to the capture/recall code;
 * the battle and condition multipliers follow the original ball rules.
 */
object PokeBallCatalog {
    private val balls: Map<String, CaptureBall> = build()

    fun get(name: String): CaptureBall? =
        balls[name.trim().lowercase(Locale.ROOT).substringAfter(':')]

    fun require(name: String): CaptureBall = get(name) ?: error("Unknown Poke Ball '$name'")

    fun all(): Collection<CaptureBall> = balls.values

    private fun build(): Map<String, CaptureBall> {
        val map = LinkedHashMap<String, CaptureBall>()
        fun add(
            path: String,
            guaranteed: Boolean = false,
            bonus: (BallContext) -> Float = { 1F },
        ) {
            val id = Identifier.cobblemon(path)
            map[path] = CaptureBall(id, humanize(path), guaranteed, bonus)
        }

        add("poke_ball")
        add("slate_ball")
        add("azure_ball")
        add("verdant_ball")
        add("roseate_ball")
        add("citrine_ball")
        add("great_ball") { 1.5F }
        add("ultra_ball") { 2F }
        add("master_ball", guaranteed = true)
        add("safari_ball") { 1.5F }
        add("sport_ball") { 1.5F }
        add("park_ball") { 1.5F }
        add("fast_ball") { context ->
            val speed = context.target.species.baseStats[Stats.SPEED] ?: 0
            if (speed >= 100) 4F else 1F
        }
        add("level_ball") { context ->
            when {
                context.highestPartyLevel > context.target.level * 4 -> 8F
                context.highestPartyLevel > context.target.level * 2 -> 4F
                context.highestPartyLevel > context.target.level -> 2F
                else -> 1F
            }
        }
        add("lure_ball") { context -> if (context.isFishing) 5F else 1F }
        add("heavy_ball") { context ->
            when {
                context.target.species.weight < 100F -> 1F
                context.target.species.weight < 200F -> 1.5F
                context.target.species.weight < 300F -> 2F
                else -> 2.5F
            }
        }
        add("love_ball") { 1F }
        add("friend_ball")
        add("moon_ball") { 1F }
        add("net_ball") { context ->
            val matches = context.target.form.types.any { type ->
                val elemental = ElementalType.fromIdentifier(type)
                elemental == ElementalType.WATER || elemental == ElementalType.BUG
            }
            if (matches) 3.5F else 1F
        }
        add("dive_ball") { context ->
            if (context.isFishing || context.isSubmerged) 3.5F else 1F
        }
        add("nest_ball") { context -> if (context.target.level < 20) 3.5F else 1F }
        add("repeat_ball") { context -> if (context.previouslyCaught) 3F else 1F }
        add("timer_ball") { context -> min(4F, 1F + context.turn * (1229F / 4096F)) }
        add("luxury_ball")
        add("premier_ball")
        add("dusk_ball") { context ->
            if (context.isNight || context.lightLevel <= 8) 3F else 1F
        }
        add("heal_ball")
        add("quick_ball") { context -> if (context.turn == 1) 5F else 1F }
        add("cherish_ball")
        add("dream_ball") { context ->
            val status = context.target.status?.lowercase(Locale.ROOT)
            if (status == "sleep" || status == "freeze" || status == "frozen") 4F else 1F
        }
        add("beast_ball") { context ->
            val ultraBeast = context.target.species.labels.any {
                it.equals("ultra_beast", ignoreCase = true)
            }
            if (ultraBeast) 5F else 0.1F
        }
        add("ancient_poke_ball")
        add("ancient_citrine_ball")
        add("ancient_verdant_ball")
        add("ancient_azure_ball")
        add("ancient_roseate_ball")
        add("ancient_slate_ball")
        add("ancient_ivory_ball")
        add("ancient_great_ball") { 1.5F }
        add("ancient_ultra_ball") { 2F }
        add("ancient_heavy_ball")
        add("ancient_leaden_ball") { 1.5F }
        add("ancient_gigaton_ball") { 2F }
        add("ancient_feather_ball")
        add("ancient_wing_ball") { 1.5F }
        add("ancient_jet_ball") { 2F }
        add("ancient_origin_ball", guaranteed = true)
        return map
    }

    private fun humanize(path: String): String =
        path.split('_', '-').filter { it.isNotEmpty() }
            .joinToString(" ") { part -> part.replaceFirstChar { it.uppercase(Locale.ROOT) } }
}

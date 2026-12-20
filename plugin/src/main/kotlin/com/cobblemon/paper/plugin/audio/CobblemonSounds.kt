package com.cobblemon.paper.plugin.audio

import com.google.gson.JsonParser
import net.kyori.adventure.key.Key
import net.kyori.adventure.sound.Sound
import org.bukkit.Location
import org.bukkit.entity.Player

/**
 * Plays the original Cobblemon sound events (from the original `sounds.json`
 * shipped in the generated resource pack). Unknown events are ignored.
 */
object CobblemonSounds {
    private const val SOUNDS_JSON = "data/cobblemon/port-assets/assets/cobblemon/sounds.json"
    private val events: Set<String>? by lazy {
        val stream = CobblemonSounds::class.java.classLoader.getResourceAsStream(SOUNDS_JSON)
            ?: return@lazy null
        try {
            stream.bufferedReader(Charsets.UTF_8).use { reader ->
                JsonParser.parseReader(reader).asJsonObject.keySet().toSet()
            }
        } catch (_: RuntimeException) {
            null
        }
    }

    fun has(event: String): Boolean {
        val keys = events ?: return true
        return event in keys || "cobblemon.$event" in keys
    }

    fun play(player: Player, event: String, volume: Float = 0.7F, pitch: Float = 1F) {
        if (!has(event)) return
        try {
            val sound = Sound.sound(Key.key("cobblemon:$event"), Sound.Source.PLAYER, volume, pitch)
            player.playSound(sound)
        } catch (_: RuntimeException) {
            // A client without the resource pack simply does not hear the sound.
        }
    }

    fun playAt(player: Player, event: String, location: Location, volume: Float = 0.7F, pitch: Float = 1F) {
        if (!has(event)) return
        try {
            val sound = Sound.sound(Key.key("cobblemon:$event"), Sound.Source.PLAYER, volume, pitch)
            player.playSound(sound, location.x, location.y, location.z)
        } catch (_: RuntimeException) {
            // A client without the resource pack simply does not hear the sound.
        }
    }

    /** Plays an original sound event for every player near [location]. */
    fun playNearby(location: Location, event: String, volume: Float = 0.7F, pitch: Float = 1F, radius: Double = 32.0) {
        if (!has(event)) return
        val world = location.world ?: return
        try {
            for (player in world.getNearbyEntities(location, radius, radius, radius).filterIsInstance<Player>()) {
                playAt(player, event, location, volume, pitch)
            }
        } catch (_: RuntimeException) {
            // The world may be unloading.
        }
    }

    /** Plays the first existing sound event of [events] at [location]. */
    fun playFirstNearby(
        location: Location,
        events: Collection<String>,
        volume: Float = 0.7F,
        pitch: Float = 1F,
        radius: Double = 32.0,
    ): String? {
        for (event in events) {
            if (has(event)) {
                playNearby(location, event, volume, pitch, radius)
                return event
            }
        }
        return null
    }

    /** Plays the first existing sound event of [events] for one player. */
    fun playFirst(player: Player, events: Collection<String>, volume: Float = 0.7F, pitch: Float = 1F): String? {
        for (event in events) {
            if (has(event)) {
                play(player, event, volume, pitch)
                return event
            }
        }
        return null
    }

    /**
     * Plays the original species cry (`pokemon.<species>.cry`), trying the
     * original form-specific event first, then the ambient event.
     */
    fun playCry(
        location: Location,
        speciesId: String,
        formName: String? = null,
        volume: Float = 0.8F,
        pitch: Float = 1F,
    ): Boolean {
        val base = speciesId.trim().lowercase().substringAfter(':')
        if (base.isBlank()) return false
        val candidates = linkedSetOf<String>()
        if (!formName.isNullOrBlank() && !formName.equals("normal", ignoreCase = true)) {
            val form = formName.trim().lowercase().replace(Regex("[^a-z0-9]+"), "_")
            val aliases = linkedSetOf(form)
            when (form) {
                "alolan" -> aliases.add("alola")
                "galarian" -> aliases.add("galar")
                "hisuian" -> aliases.add("hisui")
                "paldean" -> aliases.add("paldea")
                "alola" -> aliases.add("alolan")
                "galar" -> aliases.add("galarian")
                "hisui" -> aliases.add("hisuian")
                "paldea" -> aliases.add("paldean")
            }
            for (alias in aliases) {
                candidates.add("pokemon.${base}_${alias}.cry")
            }
        }
        candidates.add("pokemon.$base.cry")
        candidates.add("pokemon.$base.ambient")
        return playFirstNearby(location, candidates, volume, pitch) != null
    }

    /** Plays the original actor (and optionally target) sound events of a move. */
    fun playMove(
        location: Location,
        moveId: String,
        target: Boolean = false,
        volume: Float = 0.8F,
    ): Boolean {
        val id = moveId.trim().lowercase().replace(Regex("[^a-z0-9]+"), "")
        if (id.isBlank()) return false
        val events = linkedSetOf<String>()
        if (target) {
            events.add("move.$id.target")
            events.add("move.$id.target_1")
            events.add("move.$id.target_2")
            events.add("move.$id.target_3")
        } else {
            events.add("move.$id.actor")
            events.add("move.$id.actor_1")
            events.add("move.$id.actor_2")
            events.add("move.$id.actor_3")
        }
        for (event in events) {
            if (has(event)) {
                playNearby(location, event, volume)
                return true
            }
        }
        return false
    }
}
